# TuneSwap - SMTC sidecar (primary backend)
#
# Protocol (PLAN 5.14.2): read one command per line from stdin ("poll" / "quit"),
# write exactly one JSON object per line to stdout.
#
# Requires Windows 10 1809+ and a PowerShell that is allowed to Add-Type the .NET
# runtime. When that is blocked (Constrained Language Mode / AppLocker) we emit a
# single "error" line and exit - the mod then reports the feature as unavailable.

$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.Encoding]::UTF8
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8

function Write-Line([hashtable]$payload) {
	[Console]::Out.WriteLine(($payload | ConvertTo-Json -Compress -Depth 4))
	[Console]::Out.Flush()
}

function Fail([string]$message) {
	Write-Line @{ status = 'ERROR'; message = $message; caps = @() }
	exit 1
}

try {
	Add-Type -AssemblyName System.Runtime.WindowsRuntime | Out-Null
	$null = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime]
} catch {
	Fail "WinRT projection unavailable: $($_.Exception.Message)"
}

$asTaskGeneric = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object {
		$_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and
		$_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1'
	})[0]

function Await($operation, $resultType) {
	$asTask = $asTaskGeneric.MakeGenericMethod($resultType)
	$task = $asTask.Invoke($null, @($operation))
	$task.Wait(-1) | Out-Null
	return $task.Result
}

$sessionManagerType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]
$playbackStatusType = [Windows.Media.Control.GlobalSystemMediaTransportControlsSessionPlaybackStatus]

try {
	$manager = Await ($sessionManagerType::RequestAsync()) $sessionManagerType
} catch {
	Fail "RequestAsync failed: $($_.Exception.Message)"
}

$sequence = 0
$lastArtHash = ''
$lastArtBase64 = ''

function Get-ArtInfo($thumbnail) {
	if ($null -eq $thumbnail) { return @{ hash = ''; base64 = '' } }
	try {
		$stream = Await ($thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
		$size = [int]$stream.Size
		if ($size -le 0 -or $size -gt 262144) { return @{ hash = ''; base64 = '' } }
		$reader = [Windows.Storage.Streams.DataReader]::new($stream.GetInputStreamAt(0))
		$null = Await ($reader.LoadAsync($size)) ([uint32])
		$buffer = New-Object byte[] $size
		$reader.ReadBytes($buffer)
		$reader.Dispose()
		$stream.Dispose()

		$sha1 = [System.Security.Cryptography.SHA1]::Create()
		$hashBytes = $sha1.ComputeHash($buffer)
		$hash = -join ($hashBytes[0..5] | ForEach-Object { $_.ToString('x2') })
		return @{ hash = $hash; base64 = [Convert]::ToBase64String($buffer) }
	} catch {
		return @{ hash = ''; base64 = '' }
	}
}

while ($true) {
	$line = [Console]::In.ReadLine()
	if ($null -eq $line) { break }
	$line = $line.Trim()
	if ($line -eq 'quit') { break }
	if ($line -ne 'poll' -and $line -ne '') { continue }

	$sequence++
	$sessions = @($manager.GetSessions())
	$chosen = $null
	foreach ($candidate in $sessions) {
		if ($candidate.GetPlaybackInfo().PlaybackStatus -eq $playbackStatusType::Playing) { $chosen = $candidate; break }
	}
	if ($null -eq $chosen -and $sessions.Count -gt 0) { $chosen = $sessions[0] }

	if ($null -eq $chosen) {
		Write-Line @{ seq = $sequence; status = 'IDLE'; app = ''; title = ''; artist = ''; album = ''; caps = @() }
		continue
	}

	try {
		$props = Await ($chosen.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
		$timeline = $chosen.GetTimelineProperties()
		$info = $chosen.GetPlaybackInfo()

		$durationMs = 0
		$positionMs = 0
		if ($null -ne $timeline) {
			$durationMs = [int]($timeline.EndTime - $timeline.StartTime).TotalMilliseconds
			$positionMs = [int]($timeline.Position - $timeline.StartTime).TotalMilliseconds
			if ($durationMs -lt 0) { $durationMs = 0 }
			if ($positionMs -lt 0) { $positionMs = 0 }
		}

		$caps = @('title')
		if ($props.Artist) { $caps += 'artist' }
		if ($props.AlbumTitle) { $caps += 'album' }
		if ($durationMs -gt 0) { $caps += 'progress' }

		$duration = 0
		if ($durationMs -gt 0) { $duration = [math]::Round($durationMs / 1000.0, 1) }

		$payload = @{
			seq        = $sequence
			status     = if ($info.PlaybackStatus -eq $playbackStatusType::Playing) { 'PLAYING' } else { 'PAUSED' }
			app        = $chosen.SourceAppUserModelId
			title      = $props.Title
			artist     = $props.Artist
			album      = $props.AlbumTitle
			albumArtist = $props.AlbumArtist
			trackNo    = 0
			durationMs = $durationMs
			positionMs = $positionMs
			rate       = 1.0
			artHash    = ''
			caps       = $caps
		}

		$art = Get-ArtInfo $props.Thumbnail
		if ($art.base64) {
			$caps += 'art'
			$payload.caps = $caps
			if ($art.hash -ne $lastArtHash) {
				$lastArtHash = $art.hash
				$lastArtBase64 = $art.base64
				$payload.artHash = $art.hash
				$payload.art = $lastArtBase64
			} else {
				$payload.artHash = $lastArtHash
			}
		}

		Write-Line $payload
	} catch {
		Write-Line @{ seq = $sequence; status = 'ERROR'; message = $_.Exception.Message; caps = @() }
	}
}
