#!/usr/bin/env python3
"""Generate assets/tuneswap/metadata/vanilla_tracks.json.

Sources
-------
* title / artist: the vanilla en_us.json inside the 26.3 client jar (authoritative in game text)
* album / album track number / duration: the Minecraft Wiki "Music" page, transcribed below
  (https://minecraft.wiki/w/Music, verified 2026-12)

Any field the wiki does not provide stays null - the UI shows a dash instead of guessing.

Usage:
    python tools/gen_metadata.py path/to/26.3.jar src/main/resources/assets/tuneswap/metadata
"""
import json
import sys
import unicodedata
import zipfile
from pathlib import Path

VOL_ALPHA = "Minecraft - Volume Alpha"
VOL_BETA = "Minecraft - Volume Beta"
OGS = "Minecraft: {} (Original Game Soundtrack)"

# title -> (artist, album, album track no, "m:ss")
WIKI = {
    # Overworld
    "Aerie": ("Lena Raine", OGS.format("The Wild Update"), 2, "4:56"),
    "Aria Math": ("C418", VOL_BETA, 13, "5:09"),
    "Ancestry": ("Lena Raine", OGS.format("Caves & Cliffs"), 3, "5:43"),
    "A Familiar Room": ("Aaron Cherof", OGS.format("Trails & Tales"), 2, "4:01"),
    "An Ordinary Day": ("Kumi Tanioka", OGS.format("Caves & Cliffs"), 10, "5:31"),
    "Below and Above": ("Amos Roddy", OGS.format("Chase the Skies"), 2, "3:32"),
    "Biome Fest": ("C418", VOL_BETA, 8, "6:17"),
    "Blind Spots": ("C418", VOL_BETA, 4, "5:31"),
    "Broken Clocks": ("Amos Roddy", OGS.format("Chase the Skies"), 4, "3:33"),
    "Bromeliad": ("Aaron Cherof", OGS.format("Trails & Tales"), 3, "5:12"),
    "Clark": ("C418", VOL_ALPHA, 14, "3:11"),
    "Comforting Memories": ("Kumi Tanioka", OGS.format("Caves & Cliffs"), 9, "4:35"),
    "Crescent Dunes": ("Aaron Cherof", OGS.format("Trails & Tales"), 4, "4:08"),
    "Danny": ("C418", VOL_ALPHA, 21, "4:14"),
    "Deeper": ("Lena Raine", OGS.format("Tricky Trials"), 7, "5:03"),
    "Dreiton": ("C418", VOL_BETA, 18, "8:16"),
    "Dry Hands": ("C418", VOL_ALPHA, 12, "1:08"),
    "Ebb": ("fingerspit", OGS.format("Chaos Cubed"), 2, "5:06"),
    "Echo in the Wind": ("Aaron Cherof", OGS.format("Trails & Tales"), 1, "4:56"),
    "Eld Unknown": ("Lena Raine", OGS.format("Tricky Trials"), 8, "4:56"),
    "Endless": ("Lena Raine", OGS.format("Tricky Trials"), 9, "6:42"),
    "Featherfall": ("Aaron Cherof", OGS.format("Tricky Trials"), 1, "5:45"),
    "Firebugs": ("Lena Raine", OGS.format("The Wild Update"), 1, "5:12"),
    "Fireflies": ("Amos Roddy", OGS.format("Chase the Skies"), 5, "2:35"),
    "Floating Dream": ("Kumi Tanioka", OGS.format("Caves & Cliffs"), 8, "3:26"),
    "Haggstrom": ("C418", VOL_ALPHA, 7, "3:24"),
    "Haunt Muskie": ("C418", VOL_BETA, 10, "6:00"),
    "Home": ("fingerspit", OGS.format("Chaos Cubed"), 3, "6:20"),
    "Infinite Amethyst": ("Lena Raine", OGS.format("Caves & Cliffs"), 5, "4:31"),
    "Key": ("C418", VOL_ALPHA, 1, "1:05"),
    "komorebi": ("Kumi Tanioka", OGS.format("Tricky Trials"), 4, "4:48"),
    "Labyrinthine": ("Lena Raine", OGS.format("The Wild Update"), 3, "5:24"),
    "Left to Bloom": ("Lena Raine", OGS.format("Caves & Cliffs"), 2, "5:42"),
    "Lilypad": ("Amos Roddy", OGS.format("Chase the Skies"), 1, "3:55"),
    "Living Mice": ("C418", VOL_ALPHA, 5, "2:57"),
    "Memories": ("fingerspit", OGS.format("Chaos Cubed"), 1, "4:05"),
    "Mice on Venus": ("C418", VOL_ALPHA, 11, "4:41"),
    "Minecraft": ("C418", VOL_ALPHA, 8, "4:14"),
    "Nightly": ("fingerspit", OGS.format("Chaos Cubed"), 5, "5:02"),
    "One More Day": ("Lena Raine", OGS.format("Caves & Cliffs"), 6, "4:38"),
    "O's Piano": ("Amos Roddy", OGS.format("Chase the Skies"), 3, "4:35"),
    "OxYgène": ("C418", VOL_ALPHA, 9, "1:05"),
    "pokopoko": ("Kumi Tanioka", OGS.format("Tricky Trials"), 5, "5:04"),
    "Puzzlebox": ("Aaron Cherof", OGS.format("Tricky Trials"), 3, "4:59"),
    "Shores": ("fingerspit", OGS.format("Chaos Cubed"), 4, "5:20"),
    "Stand Tall": ("Lena Raine", OGS.format("Caves & Cliffs"), 1, "5:08"),
    "Subwoofer Lullaby": ("C418", VOL_ALPHA, 3, "3:28"),
    "Sweden": ("C418", VOL_ALPHA, 18, "3:35"),
    "Taswell": ("C418", VOL_BETA, 16, "8:34"),
    "Watcher": ("Aaron Cherof", OGS.format("Tricky Trials"), 2, "5:32"),
    "Wending": ("Lena Raine", OGS.format("Caves & Cliffs"), 4, "5:14"),
    "Wet Hands": ("C418", VOL_ALPHA, 13, "1:30"),
    "yakusoku": ("Kumi Tanioka", OGS.format("Tricky Trials"), 6, "4:31"),
    # Underwater
    "Axolotl": ("C418", None, None, "5:03"),
    "Dragon Fish": ("C418", None, None, "6:13"),
    "Shuniji": ("C418", None, None, "4:04"),
    # Nether
    "Ballad of the Cats": ("C418", VOL_BETA, 15, "4:34"),
    "Chrysopoeia": ("Lena Raine", OGS.format("Nether Update"), 1, "4:03"),
    "Concrete Halls": ("C418", VOL_BETA, 7, "4:13"),
    "Dead Voxel": ("C418", VOL_BETA, 3, "4:55"),
    "Rubedo": ("Lena Raine", OGS.format("Nether Update"), 2, "5:12"),
    "So Below": ("Lena Raine", OGS.format("Nether Update"), 3, "5:19"),
    "Warmth": ("C418", VOL_BETA, 11, "3:58"),
    # End
    "Boss": ("C418", None, None, "5:46"),
    "The End": ("C418", VOL_BETA, 19, "15:03"),
    # Extras
    "Alpha": ("C418", VOL_BETA, 2, "10:02"),
    "Beginning 2": ("C418", VOL_BETA, 17, "2:55"),
    "Floating Trees": ("C418", VOL_BETA, 12, "4:04"),
    "Moog City 2": ("C418", VOL_BETA, 6, "2:59"),
    "Mutation": ("C418", VOL_BETA, 9, "3:04"),
}


def norm(text: str) -> str:
    decomposed = unicodedata.normalize("NFKD", text)
    stripped = "".join(c for c in decomposed if not unicodedata.combining(c))
    return "".join(c for c in stripped.lower() if c.isalnum())


def to_seconds(value: str) -> int:
    minutes, seconds = value.split(":")
    return int(minutes) * 60 + int(seconds)


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2

    jar = Path(sys.argv[1])
    out_dir = Path(sys.argv[2])
    with zipfile.ZipFile(jar) as archive:
        lang = json.loads(archive.read("assets/minecraft/lang/en_us.json").decode("utf-8"))

    wiki_by_norm = {norm(title): (title, data) for title, data in WIKI.items()}

    tracks = {}
    missing = []
    for key, value in sorted(lang.items()):
        if not (key.startswith("music.") or key.startswith("jukebox_song.")):
            continue
        if " - " in value:
            artist, title = value.split(" - ", 1)
            artist, title = artist.strip(), title.strip()
        else:
            artist, title = None, value.strip()

        entry = {"title": title, "artist": artist, "album": None, "album_track_no": None, "duration_sec": None}
        wiki = wiki_by_norm.get(norm(title))
        if wiki is not None:
            _, (wiki_artist, album, track_no, length) = wiki
            entry["album"] = album
            entry["album_track_no"] = track_no
            entry["duration_sec"] = to_seconds(length)
            if wiki_artist != artist:
                print(f"artist mismatch for {key}: lang={artist!r} wiki={wiki_artist!r}")
        else:
            missing.append((key, title, artist))
        tracks[key] = entry

    payload = {
        "schema": 1,
        "source": "https://minecraft.wiki/w/Music",
        "verified_at": "2026-12",
        "coverage": {
            "entries": len(tracks),
            "with_album": sum(1 for t in tracks.values() if t["album"]),
            "with_duration": sum(1 for t in tracks.values() if t["duration_sec"]),
            "missing": len(missing),
        },
        "tracks": tracks,
    }

    out_dir.mkdir(parents=True, exist_ok=True)
    target = out_dir / "vanilla_tracks.json"
    target.write_text(json.dumps(payload, indent="\t", ensure_ascii=False) + "\n", encoding="utf-8")

    print(f"wrote {target} ({len(tracks)} entries)")
    for key, title, artist in missing:
        print(f"  no wiki match: {key} = {artist} - {title}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
