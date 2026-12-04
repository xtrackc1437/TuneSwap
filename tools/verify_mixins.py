#!/usr/bin/env python3
"""Static check that every mixin target/member still exists in a Minecraft jar.

Compilation cannot catch this: mixin targets are resolved at runtime, and on 26.x there is no
mapping layer to validate them during the build. This script mirrors what the mod declares.

Usage:
    python tools/verify_mixins.py path/to/26.3.jar
"""
import re
import subprocess
import sys
import os
from pathlib import Path

JAVAP = str(Path(os.environ.get("JAVA_HOME", "")) / "bin" / "javap")
if not Path(JAVAP).exists():
    JAVAP = "javap"

# (mixin file, target class, ["member patterns"])
CHECKS = [
    ("MinecraftMixin", "net.minecraft.client.Minecraft", ["getSituationalMusic()", "getMusicVolume()"]),
    ("SoundManagerMixin", "net.minecraft.client.sounds.SoundManager", ["getSoundEvent(net.minecraft.resources.Identifier)"]),
    ("MusicManagerMixin", "net.minecraft.client.sounds.MusicManager", ["getCurrentMusicTranslationKey()"]),
    ("SoundBufferLibraryMixin", "net.minecraft.client.sounds.SoundBufferLibrary",
     ["getStream(net.minecraft.resources.Identifier, boolean)"]),
    ("MusicManagerAccessor", "net.minecraft.client.sounds.MusicManager", ["currentMusic", "nextSongDelay"]),
    ("WeighedSoundEventsAccessor", "net.minecraft.client.sounds.WeighedSoundEvents", ["list"]),
]


def javap(jar: str, target: str) -> str:
    result = subprocess.run([JAVAP, "-p", "-cp", jar, target], capture_output=True, text=True)
    return result.stdout


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    jar = sys.argv[1]
    failures = 0

    for mixin, target, members in CHECKS:
        dump = javap(jar, target)
        if not dump.strip():
            print(f"FAIL {mixin}: target {target} not found in jar")
            failures += 1
            continue
        squashed = re.sub(r"\s+", " ", dump)
        for member in members:
            if member.endswith("()"):
                name = re.escape(member[:-2])
                ok = re.search(rf"\b{name}\(", squashed) is not None
            elif "(" in member:
                name = re.escape(member.split("(")[0])
                ok = re.search(rf"\b{name}\(", squashed) is not None
            else:
                ok = re.search(rf"\b{re.escape(member)};", squashed) is not None
            status = "ok  " if ok else "FAIL"
            print(f"{status} {mixin}: {target}#{member}")
            if not ok:
                failures += 1

    print(f"\n{len(CHECKS)} mixins checked, {failures} failure(s)")
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
