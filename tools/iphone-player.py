"""The iPhone's player: mpv and what it is made of, from MPVKit (LGPL-3.0), checked against its own list. Keeps only the iPhone's parts."""
import hashlib, pathlib, re, shutil, subprocess, sys, tempfile, urllib.request
VERSION = "1.0.0"
WANT = "Libmpv Libavcodec Libavdevice Libavformat Libavfilter Libavutil Libswresample Libswscale Libcrypto Libssl gmp nettle hogweed gnutls Libunibreak Libfreetype Libfribidi Libharfbuzz Libass Libbluray Libuavs3d Libdovi MoltenVK Libshaderc_combined lcms2 Libplacebo Libdav1d Libuchardet".split()
out = pathlib.Path(__file__).resolve().parent.parent / "iosApp/native/mpv"
def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "curl/8"})) as r: return r.read()
text = get(f"https://raw.githubusercontent.com/mpvkit/MPVKit/{VERSION}/Package.swift").decode()
for name in WANT:
    if (out / f"{name}.xcframework").exists(): continue
    m = re.search(r'name: "%s",\s*url: "(https://github\.com/mpvkit/[^"]+)",\s*checksum: "([0-9a-f]{64})"' % re.escape(name), text)
    data = get(m[1])
    if hashlib.sha256(data).hexdigest() != m[2]: sys.exit(f"{name}: not what was expected")
    with tempfile.TemporaryDirectory() as t:
        z = pathlib.Path(t) / "a.zip"; z.write_bytes(data); subprocess.run(["unzip", "-q", z, "-d", t + "/x"], check=True)
        src = next(pathlib.Path(t, "x").rglob(f"{name}.xcframework"))
        for part in src.iterdir():
            if part.is_dir() and part.name.startswith("ios-") and "maccatalyst" not in part.name: shutil.copytree(part, out / f"{name}.xcframework" / part.name, symlinks=True)
    print(name, len(data) // 1_000_000, "MB", sorted(p.name for p in (out / f"{name}.xcframework").iterdir()), flush=True)
