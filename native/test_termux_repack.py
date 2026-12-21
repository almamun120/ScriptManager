"""Offline tests for termux_repack.py: a fake Termux repository is served from a local HTTP server."""
import gzip
import hashlib
import http.server
import io
import os
import sys
import tarfile
import tempfile
import threading
import unittest
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import termux_repack as tr  # noqa: E402

P = "./data/data/com.termux/files/usr/"


def elf(machine):
    return b"\x7fELF" + bytes(14) + machine.to_bytes(2, "little") + bytes(100)


def make_deb(files, symlinks=(), hardlinks=()):
    """files: {path under prefix: bytes or (bytes, mode)}"""
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w:xz") as tar:
        for path, content in files.items():
            mode = 0o644
            if isinstance(content, tuple):
                content, mode = content
            info = tarfile.TarInfo(P + path)
            info.size = len(content)
            info.mode = mode
            tar.addfile(info, io.BytesIO(content))
        for path, target in symlinks:
            info = tarfile.TarInfo(P + path)
            info.type = tarfile.SYMTYPE
            info.linkname = target
            tar.addfile(info)
        for path, target in hardlinks:
            info = tarfile.TarInfo(P + path)
            info.type = tarfile.LNKTYPE
            info.linkname = P + target
            tar.addfile(info)
    data = buffer.getvalue()

    def member(name, body):
        header = name.ljust(16) + "0".ljust(12) + "0".ljust(6) + "0".ljust(6) + "100644".ljust(8)
        header += str(len(body)).ljust(10) + "`\n"
        return header.encode() + body + (b"\n" if len(body) % 2 else b"")

    return b"!<arch>\n" + member("debian-binary", b"2.0\n") + member("data.tar.xz", data)


class Handler(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass


class RepackTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.root = tempfile.mkdtemp()
        repo = os.path.join(cls.root, "repo")
        os.makedirs(os.path.join(repo, "pool"))
        os.makedirs(os.path.join(repo, "dists/stable/main/binary-aarch64"))
        debs = {
            "ffmpeg": make_deb({
                "bin/ffmpeg": (elf(183), 0o755), "bin/ffprobe": (elf(183), 0o755), "bin/extra-tool": (b"x", 0o755),
                "include/ffmpeg.h": b"h", "share/doc/ffmpeg/README": b"d",
            }),
            "libfoo": make_deb({"lib/libfoo.so.1.2": elf(183)}, symlinks=[("lib/libfoo.so.1", "libfoo.so.1.2"),
                                                                            ("lib/libfoo.so", "libfoo.so.1")]),
            "libbar": make_deb({"lib/libbar.so": elf(183), "lib/libbar.a": b"static"}),
            "termux-tools": make_deb({"bin/termux-setup-storage": b"x"}),
            "python": make_deb({"bin/python3.13": (elf(183), 0o755), "lib/python3.13/os.py": b"#",
                                "lib/python3.13/test/test_x.py": b"#", "lib/python3.13/idlelib/x.py": b"#"},
                               symlinks=[("bin/python3", "python3.13"), ("bin/python", "python3")]),
            "ca-certificates": make_deb({"etc/tls/cert.pem": b"CERT"}),
            "wrongarch": make_deb({"bin/aria2c": (elf(40), 0o755)}),
        }
        entries = []
        meta = {
            "ffmpeg": ("2:7.1.1-3", "libfoo (>= 1.0) | libbar, libbar, termux-tools"),
            "libfoo": ("1.2", ""), "libbar": ("0.9", ""), "termux-tools": ("1.0", ""),
            "python": ("3.13.5-1", "libfoo"), "ca-certificates": ("1:2025", ""), "wrongarch": ("1.0", ""),
        }
        for name, data in debs.items():
            filename = "pool/%s_x_aarch64.deb" % name
            with open(os.path.join(repo, filename), "wb") as handle:
                handle.write(data)
            version, depends = meta[name]
            entries.append("Package: %s\nVersion: %s\nArchitecture: aarch64\nDepends: %s\nFilename: %s\nSHA256: %s\nSize: %d\n" % (
                name, version, depends, filename, hashlib.sha256(data).hexdigest(), len(data)))
        # aria2 package is deliberately broken (wrong CPU) under the name "aria2"
        broken = debs["wrongarch"]
        with open(os.path.join(repo, "pool/aria2_x_aarch64.deb"), "wb") as handle:
            handle.write(broken)
        entries.append("Package: aria2\nVersion: 1.37.0\nArchitecture: aarch64\nFilename: pool/aria2_x_aarch64.deb\nSHA256: %s\n" %
                       hashlib.sha256(broken).hexdigest())
        text = "\n".join(entries)
        with open(os.path.join(repo, "dists/stable/main/binary-aarch64/Packages.gz"), "wb") as handle:
            handle.write(gzip.compress(text.encode()))
        handler = lambda *a, **k: Handler(*a, directory=repo, **k)  # noqa: E731
        cls.server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=cls.server.serve_forever, daemon=True).start()
        cls.repo_url = "http://127.0.0.1:%d" % cls.server.server_address[1]

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()

    def run_repack(self, packages):
        out = tempfile.mkdtemp()
        code = tr.main(["--abi", "arm64-v8a", "--out", out, "--packages", packages,
                        "--cache", os.path.join(out, ".cache"), "--repo", self.repo_url])
        return code, out

    def test_depends_parsing(self):
        self.assertEqual(tr.parse_depends("a (>= 1), b | c (<< 2) , "), [["a"], ["b", "c"]])
        self.assertEqual(tr.parse_depends(""), [])

    def test_clean_version(self):
        self.assertEqual(tr.clean_version("2:7.1.1-3"), "7.1.1")
        self.assertEqual(tr.clean_version("3.13.5"), "3.13.5")
        self.assertEqual(tr.clean_version("1:2025"), "2025")

    def test_resolve_skips_excluded_and_takes_first_alternative(self):
        _, index = tr.load_index([self.repo_url], "aarch64")
        names = tr.resolve(index, ["ffmpeg"])
        self.assertIn("libfoo", names)
        self.assertIn("libbar", names)
        self.assertNotIn("termux-tools", names)

    def test_ffmpeg_package(self):
        code, out = self.run_repack("ffmpeg")
        self.assertEqual(code, 0)
        path = os.path.join(out, "ffmpeg-7.1.1-arm64-v8a.zip")
        with zipfile.ZipFile(path) as zf:
            names = set(zf.namelist())
            self.assertIn("bin/ffmpeg", names)
            self.assertIn("bin/ffmpeg.bin", names)
            self.assertIn("bin/ffprobe", names)
            self.assertIn("bin/ffprobe.bin", names)
            self.assertNotIn("bin/extra-tool", names)
            self.assertNotIn("include/ffmpeg.h", names)
            self.assertNotIn("share/doc/ffmpeg/README", names)
            self.assertNotIn("lib/libbar.a", names)
            # symlinks became real files
            self.assertIn("lib/libfoo.so.1", names)
            self.assertIn("lib/libfoo.so", names)
            self.assertEqual(zf.read("lib/libfoo.so"), zf.read("lib/libfoo.so.1.2"))
            launcher = zf.read("bin/ffmpeg").decode()
            self.assertTrue(launcher.startswith("#!/system/bin/sh\n"))
            self.assertIn("LD_LIBRARY_PATH", launcher)
            self.assertIn('exec "$dir/ffmpeg.bin" "$@"', launcher)
            self.assertNotIn("PYTHONHOME", launcher)
        self.assertEqual(os.listdir(out).count(".work-ffmpeg-arm64-v8a"), 0)

    def test_python_package(self):
        code, out = self.run_repack("python3")
        self.assertEqual(code, 0)
        with zipfile.ZipFile(os.path.join(out, "python3-3.13.5-arm64-v8a.zip")) as zf:
            names = set(zf.namelist())
            self.assertIn("bin/python3", names)
            self.assertIn("bin/python3.bin", names)
            self.assertNotIn("bin/python3.13", names)
            self.assertNotIn("lib/python3.13/test/test_x.py", names)
            self.assertNotIn("lib/python3.13/idlelib/x.py", names)
            self.assertIn("lib/python3.13/os.py", names)
            self.assertIn("etc/tls/cert.pem", names)
            self.assertIn("PYTHONHOME", zf.read("bin/python3").decode())

    def test_wrong_cpu_is_rejected_and_other_packages_still_build(self):
        code, out = self.run_repack("aria2c,python3")
        self.assertEqual(code, 1)
        self.assertFalse(any(name.startswith("aria2c") for name in os.listdir(out)))
        self.assertTrue(any(name.startswith("python3") for name in os.listdir(out)))

    def test_make_manifest_understands_the_names(self):
        sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
        import make_manifest as mm
        code, out = self.run_repack("ffmpeg,python3")
        self.assertEqual(code, 0)
        packages = mm.built_packages(out, "me/app", "binaries")
        self.assertEqual({p["id"] for p in packages}, {"ffmpeg", "python3"})
        ffmpeg = next(p for p in packages if p["id"] == "ffmpeg")
        self.assertEqual([x["binary"] for x in ffmpeg["provides"]], ["ffmpeg", "ffprobe"])


if __name__ == "__main__":
    unittest.main()
