# Binary packages and manifest (schema version 1)

The Binary Manager downloads tools from a **manifest** (`manifest.json`) that you host over HTTPS,
normally as a GitHub Release asset. The app never downloads a tool that is not listed in the manifest,
and never unpacks or runs a download before its SHA-256 matches.

Set the manifest URL in the app (Settings > Binary manifest URL) or at build time with
`-PmanifestUrl=https://...` (the GitHub Actions workflow does this).

## Manifest

```json
{
  "schema_version": 1,
  "generated_at": "2026-01-01T00:00:00Z",
  "packages": [
    {
      "id": "ffmpeg",
      "version": "<version>",
      "abi": "arm64-v8a",
      "url": "https://github.com/<owner>/<repo>/releases/download/binaries/ffmpeg-<version>-arm64-v8a.zip",
      "sha256": "<64 hex characters>",
      "size": 12345678,
      "format": "zip",
      "provides": [
        { "binary": "ffmpeg",  "path": "bin/ffmpeg" },
        { "binary": "ffprobe", "path": "bin/ffprobe" }
      ],
      "executables": []
    }
  ]
}
```

(The placeholders above are an illustration, not real data.)

| Field | Rules |
|---|---|
| `id` | `a-z0-9_-`, max 40 characters |
| `version` | letters, digits, `.` `_` `+` `-`, max 40 characters. Newer versions must compare higher (7.1.1 > 7.1, 2025.01.02 > 2024.12.06) |
| `abi` | `arm64-v8a`, `armeabi-v7a`, `x86_64`, or `any` (platform independent files) |
| `url` | must start with `https://`; redirects must stay on https |
| `sha256` | 64 hex characters, mandatory |
| `size` | optional, bytes; checked against the server's answer |
| `format` | `zip` (unpacked) or `raw` (one file saved as-is, flat file name) |
| `provides` | binaries from this package: `ffmpeg`, `ffprobe`, `ffplay`, `yt-dlp`, `aria2c`, `python3`, `busybox`. `path` is relative inside the package |
| `runner` | only for `yt-dlp`: must be `python3`. The app writes a launcher that runs the file through the Python runtime |
| `executables` | extra relative paths that must be marked executable |

Invalid packages are skipped with a warning; unknown binary names are ignored.
Several packages may share the same `version` for different ABIs; the app picks the best ABI for the device.
FFmpeg and FFprobe can share one package: each is tested and shown separately.

## Package requirements

- Binaries must be built for **Android (bionic libc)**. Ordinary Linux (glibc) binaries do not run on Android.
- Every binary in `provides` must run when started directly, without environment variables. If a tool needs
  `LD_LIBRARY_PATH` or similar, ship a small `#!/system/bin/sh` wrapper that finds its own directory
  (`dir=$(cd "$(dirname "$0")" && pwd)`) and `exec`s the real program.
- `--version` (or `-version` for the FFmpeg tools) must exit with code 0 and print a recognizable version:
  `ffmpeg version 7.1`, `ffprobe version 7.1`, `aria2 version 1.37.0`, `Python 3.12.4`, `BusyBox v1.36.1 ...` (the test runs `busybox --help`), or a yt-dlp date `2025.01.15`.
  Installation fails if this test does not pass.
- Files inside a ZIP must use relative paths without `..`. Limits: 5000 files, 1 GB per file, 2 GB total.

## How the app installs a package

1. Pick the newest package (or the chosen version) that provides the binary and matches the device ABI.
2. If the binary has a runner (yt-dlp needs `python3`) and it is not installed, install that first.
3. Download to `files/downloads/binaries/*.part`; an interrupted download resumes with a Range request.
4. Verify the SHA-256. A mismatch deletes the download.
5. Unpack into a staging directory, then move to `files/bin/pkgs/<id>/<version>/`.
6. Write a launcher `files/bin/current/<name>` and run it with `--version`.
7. Only after that test passes the binary is stored as installed (with the version the program reported).

`files/bin/current` is the directory that scripts will get on `PATH` (Phase 6).

## What is and is not supplied by this repository

Run the **Native binaries** workflow (Actions tab > Native binaries > Run workflow) once. It publishes the
packages and `manifest.json` to the release `binaries`; until then the app shows "HTTP 404" in the Binary Manager.

- **FFmpeg + FFprobe** (`native/build_ffmpeg.sh`): minimal build, no external codec libraries, no TLS, three ABIs.
- **yt-dlp**: taken from the official yt-dlp GitHub release (URL and SHA-256 from its `SHA2-256SUMS` file).
  It is a Python program and only works once the Python package below exists.
- **aria2c** (`native/build_aria2c.sh`, experimental): static build with OpenSSL for https, no metalink, no c-ares,
  three ABIs. `bin/aria2c` is a wrapper that passes the bundled CA bundle to `bin/aria2c.bin`.
- **Python** (`native/build_python.sh`, experimental): CPython 3.13+ built with its own `Android/android.py`.
  Only `arm64-v8a` and `x86_64` (CPython does not support 32-bit Android), so yt-dlp does not work on 32-bit phones.
  Whether the resulting `python3` starts from a shell is proven only by the app's install test.
- The build jobs are independent. A failed aria2c or Python job does not stop FFmpeg from being published;
  the manifest lists whatever was built. Packages you built yourself go into `native/extra-packages.json`.
- **FFplay** is not supported (needs SDL display and audio).
- None of these builds have been run by the author.
