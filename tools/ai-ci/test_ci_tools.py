import hashlib, os, struct, subprocess, sys, tempfile, unittest, zipfile
HERE = os.path.dirname(os.path.abspath(__file__))

def fake_elf(align):
    """Minimal ELF64 LE with one PT_LOAD segment."""
    eh = bytearray(64)
    eh[0:4] = b"\x7fELF"; eh[4] = 2; eh[5] = 1; eh[6] = 1
    struct.pack_into("<Q", eh, 32, 64)            # e_phoff
    struct.pack_into("<HH", eh, 54, 56, 1)        # e_phentsize, e_phnum
    ph = struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 100, 100, align)
    return bytes(eh) + ph + b"\0" * 64

def run(*args):
    return subprocess.run([sys.executable, *args], capture_output=True, text=True)

class T(unittest.TestCase):
    def apk(self, d, libs, stored=True):
        p = os.path.join(d, "t.apk")
        with zipfile.ZipFile(p, "w") as z:
            for n, data in libs.items():
                z.writestr(zipfile.ZipInfo(n), data, compress_type=zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED)
        return p

    def test_elf_16k_passes_4k_fails(self):
        with tempfile.TemporaryDirectory() as d:
            a = os.path.join(d, "a.so"); open(a, "wb").write(fake_elf(16384))
            b = os.path.join(d, "b.so"); open(b, "wb").write(fake_elf(4096))
            self.assertEqual(run(os.path.join(HERE, "check_elf_align.py"), a).returncode, 0)
            self.assertEqual(run(os.path.join(HERE, "check_elf_align.py"), b).returncode, 1)

    def test_apk_compressed_ok_other_abi_fails(self):
        with tempfile.TemporaryDirectory() as d:
            ok = self.apk(d, {"lib/arm64-v8a/liba.so": fake_elf(16384)}, stored=False)
            self.assertEqual(run(os.path.join(HERE, "check_elf_align.py"), "--only-arm64", ok).returncode, 0)
            os.remove(ok)
            bad = self.apk(d, {"lib/arm64-v8a/liba.so": fake_elf(16384), "lib/x86_64/libb.so": fake_elf(4096)}, stored=False)
            self.assertEqual(run(os.path.join(HERE, "check_elf_align.py"), "--only-arm64", bad).returncode, 1)

    def test_model_hash(self):
        data = b"gguf-bytes" * 1000; h = hashlib.sha256(data).hexdigest()
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "m.gguf"); open(p, "wb").write(data)
            self.assertEqual(run(os.path.join(HERE, "verify_model_asset.py"), "--file", p, "--sha256", h).returncode, 0)
            self.assertEqual(run(os.path.join(HERE, "verify_model_asset.py"), "--file", p, "--sha256", "0" * 64).returncode, 1)
            apk = os.path.join(d, "x.apk")
            with zipfile.ZipFile(apk, "w") as z:
                z.writestr(zipfile.ZipInfo("assets/m.gguf"), data, compress_type=zipfile.ZIP_STORED)
            self.assertEqual(run(os.path.join(HERE, "verify_model_asset.py"), "--apk", apk, "--asset", "assets/m.gguf", "--sha256", h).returncode, 0)
            apk2 = os.path.join(d, "y.apk")
            with zipfile.ZipFile(apk2, "w", zipfile.ZIP_DEFLATED) as z: z.writestr("assets/m.gguf", data)
            self.assertEqual(run(os.path.join(HERE, "verify_model_asset.py"), "--apk", apk2, "--asset", "assets/m.gguf", "--sha256", h).returncode, 1)

if __name__ == "__main__":
    unittest.main()
