"""Verify a signed Connectify preview and exact parity of its six sprites with old assets."""
import argparse
import hashlib
import pathlib
import re
import subprocess
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=pathlib.Path)
parser.add_argument("--build-tools", type=pathlib.Path, required=True)
parser.add_argument("--package", default="com.connectify.android", choices=("com.connectify.android", "com.connectify.android.preview"))
args = parser.parse_args()

def run(name, *params):
    result = subprocess.run(
        [str(args.build_tools / name), *map(str, params)],
        check=True, capture_output=True, text=True)
    return result.stdout

def require(check, message):
    if not check:
        raise SystemExit(message)

root = pathlib.Path(__file__).resolve().parent.parent
apk = args.apk
info = run("aapt", "dump", "badging", apk)
require(f"package: name='{args.package}'" in info, "Unexpected package ID")
require("sdkVersion:'24'" in info, "Unexpected minSdk")
require("targetSdkVersion:'36'" in info, "Unexpected targetSdk")
require("launchable-activity: name='id.connectify.android.MainActivity'" in info, "Launcher missing")
permissions = re.findall(r"uses-permission: name='([^']+)'", info)
require(not permissions, f"Unexpected permissions: {permissions}")
run("zipalign", "-c", "-P", "16", "4", apk)
signature = run("apksigner", "verify", "--verbose", "--print-certs", apk)
with zipfile.ZipFile(apk) as z:
    require(z.testzip() is None, "APK has a corrupt ZIP member")
    names = z.namelist()
    require("classes.dex" in names, "Native app bytecode missing")
    require(not any(n.endswith(("/index.html", "/capacitor.config.json")) or n.startswith("lib/") for n in names),
            "Unexpected web or JNI payload in Kotlin preview")
    originals = {p.read_bytes() for p in (root / "public/art/premium/fruit").glob("*.webp")}
    sprites = [z.read(f"assets/tile/{i}.webp") for i in range(6)]
    require(len(set(sprites)) == 6 and set(sprites) <= originals, "Sprites not six distinct original images")
    for n in names:
        if n.startswith("assets/") and n.endswith(".wav"):
            require(z.getinfo(n).compress_type == zipfile.ZIP_STORED, f"SoundPool cannot open compressed asset: {n}")
print(info.splitlines()[0])
print(signature)
print(f"SHA256 {hashlib.sha256(apk.read_bytes()).hexdigest()}  {apk.name}")
