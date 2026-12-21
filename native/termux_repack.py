#!/usr/bin/env python3
"""Downloads Android binaries from the Termux package repository and repacks them for the app.

Termux publishes .deb packages built for the prefix /data/data/com.termux/files/usr. This script

  1. reads the repository index for one ABI and resolves the dependency closure of a tool,
  2. downloads the .deb files and verifies each against the SHA256 listed in the index,
  3. unpacks them into one directory tree (the Termux prefix becomes the package root),
  4. adds a small launcher script per tool (it sets LD_LIBRARY_PATH, SSL_CERT_FILE and, for Python, PYTHONHOME,
     because the Termux build looks for its libraries under the Termux prefix, which does not exist in this app),
  5. writes <id>-<version>-<abi>.zip, the layout that native/make_manifest.py publishes and the app installs.

Termux binaries find their shared libraries by name through LD_LIBRARY_PATH; anything the tool reads from a
hard-coded /data/data/com.termux path will not exist. The app only marks a tool installed after its own
version test runs successfully, so a package that does not work on a device is reported as failed, never installed.

Usage: termux_repack.py --abi arm64-v8a --out dist [--packages ffmpeg,aria2c,python3,busybox]
"""
import argparse
import gzip
import hashlib
import io
import lzma
import os
import re
import shutil
import sys
import tarfile
import time
import urllib.error
import urllib.request
import zipfile

REPOS = [
    "https://packages.termux.dev/apt/termux-main",
    "https://packages-cf.termux.dev/apt/termux-main",
]
ARCH = {"arm64-v8a": "aarch64", "armeabi-v7a": "arm", "x86_64": "x86_64"}
ELF_MACHINE = {"aarch64": 183, "arm": 40, "x86_64": 62}
PREFIX = "data/data/com.termux/files/usr"

# Needed only inside Termux itself, or far too large for what this app uses.
EXCLUDED = {
    "termux-tools", "termux-exec", "termux-keyring", "termux-licenses", "termux-core", "termux-am",
    "termux-am-socket", "dpkg", "apt", "python-pip", "python-ensurepip-wheels",
}

# id -> Termux packages to install, the package whose version names the zip, and the programs it provides.
# A program is (name the app uses, file in bin/ of the Termux package, extra arguments for the launcher).
PACKAGES = {
    "ffmpeg": {
        "roots": ["ffmpeg"], "version_of": "ffmpeg",
        "programs": [("ffmpeg", "ffmpeg", []), ("ffprobe", "ffprobe", [])],
    },
    "aria2c": {
        "roots": ["aria2", "ca-certificates"], "version_of": "aria2",
        "programs": [("aria2c", "aria2c", ['"--ca-certificate=$root/etc/tls/cert.pem"'])],
    },
    "python3": {
        "roots": ["python", "ca-certificates"], "version_of": "python",
        "programs": [("python3", "python3", [])], "python": True,
    },
    "busybox": {
        "roots": ["busybox"], "version_of": "busybox",
        "programs": [("busybox", "busybox", [])],
    },
}

# Removed from every package: headers, docs, static libraries and other build-time or reading material.
PRUNE_DIRS = [
    "include", "share/doc", "share/man", "share/info", "share/locale", "share/bash-completion", "share/zsh",
    "share/licenses", "lib/pkgconfig", "lib/cmake", "var", "tmp",
]
PRUNE_PYTHON_NAMES = {"test", "idlelib", "tkinter", "turtledemo", "ensurepip", "lib2to3"}


class RepackError(Exception):
    pass


def log(message):
    print(message, flush=True)


# ---------------------------------------------------------------- repository index

def fetch(url, retries=3):
    last = None
    for attempt in range(retries):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": "script-manager-repack"})
            with urllib.request.urlopen(request, timeout=120) as response:
                return response.read()
        except urllib.error.HTTPError as error:
            if error.code == 404:
                raise
            last = error
        except (urllib.error.URLError, TimeoutError, ConnectionError) as error:
            last = error
        time.sleep(2 * (attempt + 1))
    raise RepackError("Cannot download %s: %s" % (url, last))


def parse_packages(text):
    """Parses an apt Packages file into {name: {field: value}}."""
    entries = {}
    for block in text.split("\n\n"):
        fields = {}
        key = None
        for line in block.splitlines():
            if not line:
                continue
            if line[0] in " \t":
                if key:
                    fields[key] += "\n" + line.strip()
                continue
            name, sep, value = line.partition(":")
            if sep:
                key = name.strip()
                fields[key] = value.strip()
        if "Package" in fields:
            entries.setdefault(fields["Package"], fields)
    return entries


def load_index(repos, arch):
    last = None
    for repo in repos:
        base = "%s/dists/stable/main/binary-%s/Packages" % (repo, arch)
        for suffix, opener in ((".xz", lzma.decompress), (".gz", gzip.decompress), ("", None)):
            try:
                data = fetch(base + suffix, retries=2)
            except (urllib.error.HTTPError, RepackError) as error:
                last = error
                continue
            text = (opener(data) if opener else data).decode("utf-8", "replace")
            index = parse_packages(text)
            if index:
                return repo, index
    raise RepackError("Cannot read the Termux package index for %s: %s" % (arch, last))


def parse_depends(value):
    """'a (>= 1), b | c' -> [['a'], ['b', 'c']]"""
    groups = []
    for part in (value or "").split(","):
        alternatives = [re.sub(r"\s*\(.*?\)", "", item).strip() for item in part.split("|")]
        alternatives = [item for item in alternatives if item]
        if alternatives:
            groups.append(alternatives)
    return groups


def resolve(index, roots):
    """Returns the package names needed for [roots], dependencies first is not required."""
    providers = {}
    for name, fields in index.items():
        for provided in parse_depends(fields.get("Provides", "")):
            providers.setdefault(provided[0], name)
    chosen = []
    seen = set()
    queue = list(roots)
    while queue:
        name = queue.pop(0)
        if name in seen or name in EXCLUDED:
            continue
        if name not in index:
            if name in providers:
                queue.append(providers[name])
                continue
            raise RepackError("Package '%s' is not in the Termux repository." % name)
        seen.add(name)
        chosen.append(name)
        fields = index[name]
        for group in parse_depends(fields.get("Pre-Depends", "")) + parse_depends(fields.get("Depends", "")):
            if any(item in seen for item in group):
                continue
            pick = next((item for item in group if item in index and item not in EXCLUDED), None)
            if pick is None:
                pick = next((providers[item] for item in group if item in providers), None)
            if pick is None:
                if all(item in EXCLUDED for item in group):
                    continue
                log("warning: dependency %s of %s is not in the repository; skipped" % (group, name))
                continue
            queue.append(pick)
    return chosen


def clean_version(raw):
    """'2:7.1.1-3' -> '7.1.1' (no epoch, no Termux revision), safe for a file name."""
    version = re.sub(r"^\d+:", "", raw)
    version = re.sub(r"-\d+$", "", version)
    return re.sub(r"[^0-9A-Za-z.+_-]", "_", version)


# ---------------------------------------------------------------- .deb handling

def download_deb(repo, fields, cache):
    filename = fields["Filename"]
    target = os.path.join(cache, os.path.basename(filename))
    expected = fields.get("SHA256", "").lower()
    if os.path.isfile(target) and (not expected or sha256_file(target) == expected):
        return target
    data = fetch("%s/%s" % (repo, filename))
    if expected and hashlib.sha256(data).hexdigest() != expected:
        raise RepackError("SHA256 mismatch for %s." % filename)
    os.makedirs(cache, exist_ok=True)
    with open(target, "wb") as handle:
        handle.write(data)
    return target


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def read_ar(data):
    if data[:8] != b"!<arch>\n":
        raise RepackError("Not a .deb (ar) file.")
    position = 8
    while position + 60 <= len(data):
        header = data[position:position + 60]
        name = header[:16].decode("ascii", "replace").strip().rstrip("/")
        size = int(header[48:58].decode("ascii").strip())
        position += 60
        yield name, data[position:position + size]
        position += size + (size % 2)


def strip_archive_prefix(name):
    """'./data/data/com.termux/files/usr/bin/x' -> 'bin/x'; None when the path is outside the Termux prefix."""
    while name.startswith("./") or name.startswith("/"):
        name = name[2:] if name.startswith("./") else name[1:]
    if name == PREFIX:
        return ""
    if name.startswith(PREFIX + "/"):
        return name[len(PREFIX) + 1:]
    return None


def is_inside(root, path):
    root = os.path.realpath(root)
    path = os.path.realpath(path)
    return path == root or path.startswith(root + os.sep)


def extract_deb(path, root, links):
    """Unpacks the Termux prefix of one .deb into [root]. Symlinks and hard links are recorded in [links]."""
    with open(path, "rb") as handle:
        data = handle.read()
    for name, body in read_ar(data):
        if not name.startswith("data.tar"):
            continue
        if name.endswith(".zst"):
            raise RepackError("%s uses zstd compression, which this script does not support." % os.path.basename(path))
        with tarfile.open(fileobj=io.BytesIO(body), mode="r:*") as tar:
            for member in tar:
                relative = strip_archive_prefix(member.name)
                if not relative:
                    continue
                destination = os.path.join(root, relative)
                if not is_inside(root, destination):
                    raise RepackError("Unsafe path in %s: %s" % (os.path.basename(path), member.name))
                if member.isdir():
                    os.makedirs(destination, exist_ok=True)
                elif member.isfile():
                    os.makedirs(os.path.dirname(destination), exist_ok=True)
                    source = tar.extractfile(member)
                    with open(destination, "wb") as out:
                        shutil.copyfileobj(source, out)
                    os.chmod(destination, 0o755 if member.mode & 0o111 else 0o644)
                elif member.issym():
                    links.append((destination, member.linkname, False))
                elif member.islnk():
                    links.append((destination, member.linkname, True))
        return
    raise RepackError("%s has no data member." % os.path.basename(path))


def materialize_links(root, links):
    """A zip cannot hold symlinks, so each link becomes a copy of its target (several passes for link chains)."""
    pending = list(links)
    while pending:
        remaining = []
        for destination, target, is_hard in pending:
            if is_hard or target.startswith("/"):
                relative = strip_archive_prefix(target)
                resolved = os.path.join(root, relative) if relative else None
            else:
                resolved = os.path.normpath(os.path.join(os.path.dirname(destination), target))
            if resolved is None or not is_inside(root, resolved):
                continue  # points outside the prefix: not usable here
            if not os.path.lexists(resolved):
                remaining.append((destination, target, is_hard))
                continue
            if os.path.lexists(destination):
                continue
            os.makedirs(os.path.dirname(destination), exist_ok=True)
            if os.path.isdir(resolved):
                shutil.copytree(resolved, destination)
            else:
                shutil.copy2(resolved, destination)
        if len(remaining) == len(pending):
            break  # no progress: the rest points at files that do not exist
        pending = remaining


def prune(root):
    for relative in PRUNE_DIRS:
        shutil.rmtree(os.path.join(root, relative), ignore_errors=True)
    for current, dirs, files in os.walk(root):
        in_python_lib = re.search(r"/lib/python3[^/]*(/|$)", current.replace(os.sep, "/") + "/") is not None
        for name in list(dirs):
            if in_python_lib and name in PRUNE_PYTHON_NAMES:
                shutil.rmtree(os.path.join(current, name), ignore_errors=True)
                dirs.remove(name)
        for name in files:
            if name.endswith((".a", ".la")):
                os.remove(os.path.join(current, name))


# ---------------------------------------------------------------- package assembly

def launcher_text(real_name, extra_args, python):
    lines = [
        "#!/system/bin/sh",
        'dir=$(cd "$(dirname "$0")" && pwd)',
        'root=$(dirname "$dir")',
        'export LD_LIBRARY_PATH="$root/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"',
        'export SSL_CERT_FILE="$root/etc/tls/cert.pem"',
    ]
    if python:
        lines += ['export PYTHONHOME="$root"', "export PYTHONNOUSERSITE=1"]
    lines.append('exec "$dir/%s.bin" %s"$@"' % (real_name, "".join(arg + " " for arg in extra_args)))
    return "\n".join(lines) + "\n"


def check_elf(path, arch):
    with open(path, "rb") as handle:
        head = handle.read(20)
    if head[:4] != b"\x7fELF":
        raise RepackError("%s is not an ELF program." % os.path.basename(path))
    machine = int.from_bytes(head[18:20], "little")
    if machine != ELF_MACHINE[arch]:
        raise RepackError("%s is built for machine %d, expected %d (%s)." % (
            os.path.basename(path), machine, ELF_MACHINE[arch], arch))


def build_package(package_id, abi, repo, index, out_dir, cache):
    spec = PACKAGES[package_id]
    arch = ARCH[abi]
    names = resolve(index, spec["roots"])
    log("%s (%s): %d Termux packages: %s" % (package_id, abi, len(names), ", ".join(names)))
    version = clean_version(index[spec["version_of"]]["Version"])

    work = os.path.join(out_dir, ".work-%s-%s" % (package_id, abi))
    shutil.rmtree(work, ignore_errors=True)
    os.makedirs(work)
    try:
        links = []
        for name in names:
            extract_deb(download_deb(repo, index[name], cache), work, links)
        materialize_links(work, links)
        prune(work)

        bin_dir = os.path.join(work, "bin")
        os.makedirs(bin_dir, exist_ok=True)
        provided = {}
        for program, real_file, extra in spec["programs"]:
            source = os.path.join(bin_dir, real_file)
            if not os.path.isfile(source):
                raise RepackError("The Termux package has no bin/%s." % real_file)
            check_elf(source, arch)
            provided[real_file] = (program, extra)
        # keep only the programs this package provides; the real file is renamed to <name>.bin
        for entry in os.listdir(bin_dir):
            path = os.path.join(bin_dir, entry)
            if entry not in provided:
                if os.path.isdir(path):
                    shutil.rmtree(path)
                else:
                    os.remove(path)
        for real_file, (program, extra) in provided.items():
            os.replace(os.path.join(bin_dir, real_file), os.path.join(bin_dir, real_file + ".bin"))
            launcher = os.path.join(bin_dir, real_file)
            with open(launcher, "w", newline="\n") as handle:
                handle.write(launcher_text(real_file, extra, bool(spec.get("python"))))
            os.chmod(launcher, 0o755)
            os.chmod(os.path.join(bin_dir, real_file + ".bin"), 0o755)

        os.makedirs(out_dir, exist_ok=True)
        zip_path = os.path.join(out_dir, "%s-%s-%s.zip" % (package_id, version, abi))
        write_zip(work, zip_path)
        log("wrote %s (%.1f MB)" % (zip_path, os.path.getsize(zip_path) / 1e6))
        return zip_path
    finally:
        shutil.rmtree(work, ignore_errors=True)


def write_zip(root, zip_path):
    with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED, compresslevel=6) as archive:
        for current, dirs, files in os.walk(root):
            dirs.sort()
            for name in sorted(files):
                path = os.path.join(current, name)
                archive.write(path, os.path.relpath(path, root).replace(os.sep, "/"))


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--abi", required=True, choices=sorted(ARCH))
    parser.add_argument("--out", required=True)
    parser.add_argument("--packages", default=",".join(PACKAGES))
    parser.add_argument("--cache", default=".termux-cache")
    parser.add_argument("--repo", action="append", help="repository base URL (default: the official Termux mirrors)")
    args = parser.parse_args(argv)

    wanted = [item.strip() for item in args.packages.split(",") if item.strip()]
    unknown = [item for item in wanted if item not in PACKAGES]
    if unknown:
        parser.error("unknown package(s): %s" % ", ".join(unknown))

    repo, index = load_index(args.repo or REPOS, ARCH[args.abi])
    log("Termux index for %s: %d packages (%s)" % (ARCH[args.abi], len(index), repo))
    failed = []
    for package_id in wanted:
        try:
            build_package(package_id, args.abi, repo, index, os.path.abspath(args.out), args.cache)
        except (RepackError, OSError, tarfile.TarError, zipfile.BadZipFile) as error:
            failed.append(package_id)
            print("::error title=%s %s::%s" % (package_id, args.abi, error), flush=True)
    if failed:
        log("Failed: %s" % ", ".join(failed))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
