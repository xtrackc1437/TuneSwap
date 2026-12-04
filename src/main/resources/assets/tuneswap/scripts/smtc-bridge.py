#!/usr/bin/env python3
"""TuneSwap - SMTC sidecar (reference / fallback backend).

Same protocol as smtc-bridge.ps1: one command per line on stdin ("poll" / "quit"),
one JSON object per line on stdout.

Requires the PyWinRT packages:

    pip install winrt-Windows.Media.Control winrt-Windows.Storage.Streams winrt-Windows.Foundation

Use it through config: "system": { "backend": "python" }.
"""
import asyncio
import base64
import hashlib
import json
import sys

try:
    from winrt.windows.media.control import (
        GlobalSystemMediaTransportControlsSessionManager as SessionManager,
        GlobalSystemMediaTransportControlsSessionPlaybackStatus as PlaybackStatus,
    )
except Exception as error:  # pragma: no cover - depends on the host
    print(json.dumps({"status": "ERROR", "message": f"PyWinRT unavailable: {error}", "caps": []}), flush=True)
    sys.exit(1)


def emit(payload: dict) -> None:
    print(json.dumps(payload, ensure_ascii=False), flush=True)


async def read_art(thumbnail):
    if thumbnail is None:
        return "", ""
    try:
        stream = await thumbnail.open_read_async()
        size = int(stream.size)
        if size <= 0 or size > 262144:
            return "", ""
        buffer = bytearray(size)
        from winrt.windows.storage.streams import DataReader

        reader = DataReader(stream.get_input_stream_at(0))
        await reader.load_async(size)
        reader.read_bytes(buffer)
        digest = hashlib.sha1(bytes(buffer)).hexdigest()[:12]
        return digest, base64.b64encode(bytes(buffer)).decode("ascii")
    except Exception:
        return "", ""


async def poll(sequence: int, state: dict) -> None:
    manager = await SessionManager.request_async()
    sessions = list(manager.get_sessions())
    chosen = next(
        (s for s in sessions if s.get_playback_info().playback_status == PlaybackStatus.PLAYING),
        sessions[0] if sessions else None,
    )
    if chosen is None:
        emit({"seq": sequence, "status": "IDLE", "app": "", "title": "", "artist": "", "album": "", "caps": []})
        return

    properties = await chosen.try_get_media_properties_async()
    timeline = chosen.get_timeline_properties()
    playback = chosen.get_playback_info()

    duration_ms = 0
    position_ms = 0
    if timeline is not None:
        duration_ms = max(0, int((timeline.end_time - timeline.start_time).total_seconds() * 1000))
        position_ms = max(0, int((timeline.position - timeline.start_time).total_seconds() * 1000))

    caps = ["title"]
    if properties.artist:
        caps.append("artist")
    if properties.album_title:
        caps.append("album")
    if duration_ms > 0:
        caps.append("progress")

    payload = {
        "seq": sequence,
        "status": "PLAYING" if playback.playback_status == PlaybackStatus.PLAYING else "PAUSED",
        "app": chosen.source_app_user_model_id,
        "title": properties.title or "",
        "artist": properties.artist or "",
        "album": properties.album_title or "",
        "albumArtist": properties.album_artist or "",
        "trackNo": 0,
        "durationMs": duration_ms,
        "positionMs": position_ms,
        "rate": 1.0,
        "artHash": "",
        "caps": caps,
    }

    digest, art = await read_art(properties.thumbnail)
    if art:
        caps.append("art")
        payload["caps"] = caps
        payload["artHash"] = digest
        if digest != state.get("art_hash"):
            state["art_hash"] = digest
            payload["art"] = art

    emit(payload)


def main() -> None:
    state = {"art_hash": ""}
    sequence = 0
    for line in sys.stdin:
        command = line.strip()
        if command == "quit":
            break
        if command not in ("poll", ""):
            continue
        sequence += 1
        try:
            asyncio.run(poll(sequence, state))
        except Exception as error:
            emit({"seq": sequence, "status": "ERROR", "message": str(error), "caps": []})


if __name__ == "__main__":
    main()
