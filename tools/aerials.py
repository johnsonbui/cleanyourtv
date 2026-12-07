#!/usr/bin/env python3
"""Download Apple TV aerial clips as live wallpapers for the launcher's wallpapers/ collection.

Usage: aerials.py list                          the clips Apple lists, by category and place
       aerials.py get <folder> <place>...       download the first clip of each place, e.g. Hawaii Iceland
       aerials.py get <folder> --all <place>... every clip of those places

Each clip is Apple's 1080p SDR HEVC file (about 120 to 400 MB, a few minutes long), saved as
aerial-NN-<place>.mp4. With ffmpeg on PATH it is remuxed to MP4 without an audio track (no re-encode);
without it the .mov is renamed, which Android plays the same. Then put them on the TV:

    adb push <folder>/aerial-*.mp4 /sdcard/Android/data/com.gathin.tvhome/files/wallpapers/

and force-stop the launcher (or push the theme again) so Home reads the collection anew. A theme push
leaves .mp4 files alone; remove them with adb shell rm. They are Apple's videos: for your own TV only,
never commit them.

sylvan.apple.com is signed by Apple's own root, which is not in the usual trust stores (and not in
Android's, which is why the launcher plays local files instead of streaming). The script fetches that
root from www.apple.com over normal verified HTTPS and the intermediate from certs.apple.com, and
verifies the video server against them; it never turns verification off.
"""
import io
import json
import os
import re
import shutil
import ssl
import subprocess
import sys
import tarfile
import tempfile
import urllib.request

MANIFEST = "https://sylvan.apple.com/Aerials/resources-16.tar"
ROOT = "https://www.apple.com/appleca/AppleIncRootCertificate.cer"
INTERMEDIATE = "http://certs.apple.com/appleserverauthca1.der"


def apple_context():
    context = ssl.create_default_context()
    root = urllib.request.urlopen(ROOT, timeout=30).read()
    context.load_verify_locations(cadata=root)
    # The intermediate travels over plain HTTP, but it only counts if Apple's root signed it.
    context.load_verify_locations(cadata=urllib.request.urlopen(INTERMEDIATE, timeout=30).read())
    return context


def entries(context):
    data = urllib.request.urlopen(MANIFEST, context=context, timeout=60).read()
    with tarfile.open(fileobj=io.BytesIO(data)) as tar:
        manifest = json.load(tar.extractfile("entries.json"))
    categories = {c["id"]: c["localizedNameKey"].replace("AerialCategory", "") for c in manifest["categories"]}
    clips = []
    for asset in manifest["assets"]:
        url = asset.get("url-1080-SDR")
        if not url:
            continue
        category = categories.get((asset.get("categories") or [""])[0], "")
        clips.append((category, asset["accessibilityLabel"], url))
    return clips


def slug(text):
    return re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")


def download(context, url, path):
    with urllib.request.urlopen(url, context=context, timeout=60) as response, open(path + ".part", "wb") as out:
        shutil.copyfileobj(response, out, 1024 * 1024)
    os.replace(path + ".part", path)


def main(argv):
    if len(argv) < 2 or argv[1] in ("-h", "--help"):
        print(__doc__)
        return 0 if len(argv) >= 2 else 2
    context = apple_context()
    clips = entries(context)
    if argv[1] == "list":
        for category, label, _ in sorted(clips):
            print(f"{category:11} {label}")
        return 0
    if argv[1] != "get" or len(argv) < 4:
        print(__doc__, file=sys.stderr)
        return 2
    folder = argv[2]
    every = "--all" in argv[3:]
    places = [p for p in argv[3:] if p != "--all"]
    os.makedirs(folder, exist_ok=True)
    ffmpeg = shutil.which("ffmpeg")
    number = len([n for n in os.listdir(folder) if n.startswith("aerial-")]) + 1
    for place in places:
        matches = [c for c in clips if c[1].lower() == place.lower()]
        if not matches:
            print(f"no clip is called {place} (aerials.py list shows the names)", file=sys.stderr)
            return 1
        for _, label, url in (matches if every else matches[:1]):
            name = f"aerial-{number:02d}-{slug(label)}.mp4"
            target = os.path.join(folder, name)
            print(f"{label}: {url}")
            with tempfile.TemporaryDirectory() as work:
                source = os.path.join(work, "clip.mov")
                download(context, url, source)
                if ffmpeg:
                    subprocess.run([ffmpeg, "-v", "error", "-y", "-i", source, "-map", "0:v:0", "-c", "copy",
                                    "-an", "-tag:v", "hvc1", "-movflags", "+faststart", target], check=True)
                else:
                    shutil.move(source, target)
            print(f"  -> {target} ({os.path.getsize(target) // (1024 * 1024)} MB)")
            number += 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
