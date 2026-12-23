#!/usr/bin/env bash
# Builds the files of a release in build/dist: the APK of both editions, the list of their parts (SBOM) and their checksums. Publishes nothing.
# The bundle for Google Play ends up in app/build/outputs/bundle/play. Google only takes it with a key of your own, see docs/google-play.md.
set -euo pipefail
cd "$(dirname "$0")/.."
./gradlew testDebugUnitTest lintDebug assembleRelease assemblePlay bundlePlay :app:cyclonedxDirectBom
rm -rf build/dist && mkdir -p build/dist
cp app/build/outputs/apk/release/app-release.apk build/dist/Ambience-for-Spotify.apk
cp app/build/outputs/apk/play/app-play.apk build/dist/Ambience-TV.apk
cp app/build/reports/sbom.cdx.json build/dist/
python3 - <<'PY'
# A shared APK must not hold anything from local.properties, and no library with a known hole.
import json, pathlib, sys, urllib.request, zipfile
files = ["build/dist/Ambience-for-Spotify.apk", "build/dist/Ambience-TV.apk", "app/build/outputs/bundle/play/app-play.aab"]
contents = {f: b"".join(z.read(name) for name in z.namelist()) for f in files for z in [zipfile.ZipFile(f)]}
own = pathlib.Path("local.properties")
for line in own.read_text().splitlines() if own.exists() else []:
    key, _, value = line.partition("=")
    value = value.strip().split(":5555")[0]
    for file, content in contents.items():
        if len(value) > 6 and not key.startswith(("#", "signing.alias")) and (value.encode() in content or value.encode("utf-16-le") in content):
            sys.exit(f"release: {file} holds your {key}")
parts = json.load(open("build/dist/sbom.cdx.json"))["components"]
ask = {"queries": [{"package": {"purl": p["purl"].split("?")[0]}} for p in parts]}
request = urllib.request.Request("https://api.osv.dev/v1/querybatch", json.dumps(ask).encode())
answers = json.load(urllib.request.urlopen(request, timeout=60))["results"]
holes = [f"{p['purl']}: {v['id']}" for p, a in zip(parts, answers) for v in a.get("vulns", [])]
if holes: sys.exit("release: known holes\n" + "\n".join(holes))
print(f"{len(parts)} libraries, no known holes")
PY
(cd build/dist && sha256sum -- * > SHA256SUMS && cat SHA256SUMS)
