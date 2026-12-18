#!/usr/bin/env python3
"""Builds manifest.json for the app's Binary Manager (schema version 1).

Sources:
  * ffmpeg-, aria2c- and python3-<version>-<abi>.zip files found in --dist (built by native/build_*.sh), published at
    https://github.com/<repo>/releases/download/<tag>/<file>
  * the latest official yt-dlp release (URL and SHA-256 from its SHA2-256SUMS asset)
  * --extra: a JSON list of ready-made package objects (aria2c, python3, ...), see docs/BINARY_PACKAGES.md

Only the Python standard library is used.
"""
import argparse
import datetime
import hashlib
import json
import os
import re
import sys
import urllib.request

ABIS = ("arm64-v8a", "armeabi-v7a", "x86_64")
# <id>-<version>-<abi>.zip files built by build_ffmpeg.sh, build_aria2c.sh and build_python.sh
BUILT_NAME = re.compile(
    r"^(?P<id>ffmpeg|aria2c|python3)-(?P<version>[0-9A-Za-z.+_-]+)-(?P<abi>arm64-v8a|armeabi-v7a|x86_64)\.zip$"
)
# What each built package provides (paths inside the zip) and which extra files must be executable.
BUILT_LAYOUT = {
    "ffmpeg": ([("ffmpeg", "bin/ffmpeg"), ("ffprobe", "bin/ffprobe")], []),
    "aria2c": ([("aria2c", "bin/aria2c")], ["bin/aria2c.bin"]),
    "python3": ([("python3", "bin/python3")], ["bin/python3.bin"]),
}
SHA256 = re.compile(r"^[0-9a-fA-F]{64}$")


def http_get(url):
    request = urllib.request.Request(url, headers={"User-Agent": "script-manager-manifest"})
    token = os.environ.get("GITHUB_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        request.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(request, timeout=60) as response:
        return response.read()


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def built_packages(dist, repo, tag):
    packages = []
    for name in sorted(os.listdir(dist)):
        match = BUILT_NAME.match(name)
        if not match:
            continue
        provides, executables = BUILT_LAYOUT[match.group("id")]
        path = os.path.join(dist, name)
        packages.append({
            "id": match.group("id"),
            "version": match.group("version"),
            "abi": match.group("abi"),
            "url": "https://github.com/%s/releases/download/%s/%s" % (repo, tag, name),
            "sha256": sha256_of(path),
            "size": os.path.getsize(path),
            "format": "zip",
            "provides": [{"binary": binary, "path": rel} for binary, rel in provides],
            "executables": list(executables),
        })
    return packages


def ytdlp_package():
    release = json.loads(http_get("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"))
    tag = release["tag_name"]
    assets = {asset["name"]: asset for asset in release["assets"]}
    sums = http_get(assets["SHA2-256SUMS"]["browser_download_url"]).decode("utf-8")
    sha = None
    for line in sums.splitlines():
        parts = line.split()
        if len(parts) == 2 and parts[1].lstrip("*") == "yt-dlp":
            sha = parts[0]
    if not sha or not SHA256.match(sha):
        raise SystemExit("Could not find the SHA-256 of the yt-dlp asset in SHA2-256SUMS")
    asset = assets["yt-dlp"]
    return {
        "id": "yt-dlp",
        "version": tag,
        "abi": "any",
        "url": asset["browser_download_url"],
        "sha256": sha,
        "size": asset["size"],
        "format": "raw",
        "provides": [{"binary": "yt-dlp", "path": "yt-dlp", "runner": "python3"}],
        "executables": [],
    }


def load_extra(path):
    if not path or not os.path.isfile(path):
        return []
    with open(path, "r", encoding="utf-8") as handle:
        extra = json.load(handle)
    for package in extra:
        for key in ("id", "version", "abi", "url", "sha256", "format", "provides"):
            if key not in package:
                raise SystemExit("extra package %r is missing %r" % (package.get("id"), key))
        if not SHA256.match(package["sha256"]):
            raise SystemExit("extra package %r has an invalid sha256" % package["id"])
        if not package["url"].startswith("https://"):
            raise SystemExit("extra package %r must use an https URL" % package["id"])
    return extra


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--repo", required=True, help="owner/name of the repository that hosts the release")
    parser.add_argument("--tag", required=True, help="release tag that holds the package files")
    parser.add_argument("--dist", required=True, help="directory with ffmpeg-/aria2c-/python3-<version>-<abi>.zip files")
    parser.add_argument("--extra", default="", help="JSON file with additional package objects")
    parser.add_argument("--skip-ytdlp", action="store_true")
    parser.add_argument("--out", default="manifest.json")
    args = parser.parse_args()

    packages = built_packages(args.dist, args.repo, args.tag)
    if not args.skip_ytdlp:
        packages.append(ytdlp_package())
    packages.extend(load_extra(args.extra))
    if not packages:
        raise SystemExit("No packages found; refusing to write an empty manifest")

    manifest = {
        "schema_version": 1,
        "generated_at": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "packages": packages,
    }
    with open(args.out, "w", encoding="utf-8") as handle:
        json.dump(manifest, handle, indent=2)
        handle.write("\n")
    print("Wrote %s with %d packages" % (args.out, len(packages)))


if __name__ == "__main__":
    sys.exit(main())
