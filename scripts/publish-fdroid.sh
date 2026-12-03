#!/usr/bin/env bash
# Build in a fresh directory. Only the pages/ subtree is public.
set -euo pipefail
umask 077
source_root=$(cd "$(dirname "$0")/.." && pwd)
cd "${1:?expected a fresh working directory}"
mkdir repo pages
cp -R "$source_root/packaging/fdroid/." .
cp "$source_root/readme-assets/naviamp-icon.png" icon.png

repo=goosepod/naviamp
app=app.naviamp.android
signer=$(awk '/^AllowedAPKSigningKeys:/ {print $2}' "metadata/$app.yml")
tags=$(gh release list -R "$repo" --exclude-drafts --exclude-pre-releases --limit 3 --json tagName --jq '.[].tagName')
test -n "$tags"
while IFS= read -r tag; do
  [[ "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]
  asset="Naviamp-$tag-android.apk"
  gh release download "$tag" -R "$repo" --pattern "$asset" --dir repo
  apk="repo/$asset"
  echo "Verifying $asset"
  apksigner verify "$apk"
  package=$(aapt dump badging "$apk" | sed -n '1p')
  [[ "$package" == "package: name='$app' versionCode='"*" versionName='$tag' "* ]]
done <<< "$tags"

fingerprint=$(keytool -exportcert -alias repo -keystore "$FDROID_KEYSTORE_PATH" \
  -storepass:env FDROID_PASSWORD | openssl dgst -sha256 | awk '{print toupper($NF)}')
test "$fingerprint" = 4E3F4070EEE242DCD772EB6B3EF7A8EB68B32AFE80579CBDF9C7C682F1C7D4C6
fdroid update --pretty
# An omitted APK or a duplicate version code must fail publication.
jq -e --arg app "$app" --arg tags "$tags" --arg signer "$signer" '
  [.packages[$app].versions[].manifest] as $manifests |
  ([$manifests[].versionName] | sort) == ($tags | split("\n") | sort) and
  all($manifests[]; .signer.sha256 == [$signer])
' repo/index-v2.json
test -s repo/entry.jar
# Phone cameras should offer the same Android app link as the subscription button.
python3 - "$fingerprint" <<'PYTHON'
from pathlib import Path
import json
import sys
import qrcode

repo = Path("repo")
address = json.loads((repo / "index-v2.json").read_text())["repo"]["address"]
link = f"https://fdroid.link/#{address}?fingerprint={sys.argv[1]}"
if f'href="{link}"' not in (repo / "index.html").read_text():
    sys.exit("F-Droid subscription link differs from the expected QR destination")
qrcode.make(link).save(repo / "index.png")
PYTHON
mkdir pages/fdroid
mv repo pages/fdroid/
chmod -R a+rX pages
