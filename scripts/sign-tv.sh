#!/usr/bin/env bash
set -euo pipefail
set +x

[[ $# == 2 && ! -e $2 ]] || { echo 'Usage: sign-tv.sh unsigned.apk new-signed.apk' >&2;exit 2; }
: "${ANDROID_HOME:?}"
: "${OWNER_KEYSTORE_PATH:?}"
: "${OWNER_KEYSTORE_PASSWORD:?}"
: "${OWNER_KEY_ALIAS:?}"
: "${OWNER_KEY_PASSWORD:?}"

apktools="$ANDROID_HOME/build-tools/37.0.0"
expected=5c2e57db99715e0fc65befdcf8febd1a00222a104a24d635f27f97d949abc107
scratch=$(mktemp -d)
trap 'rm -rf -- "$scratch"' EXIT
"$apktools/zipalign" -f -P 16 4 "$1" "$scratch/aligned.apk"
"$apktools/apksigner" sign --ks "$OWNER_KEYSTORE_PATH" --ks-key-alias "$OWNER_KEY_ALIAS" \
  --ks-pass env:OWNER_KEYSTORE_PASSWORD --key-pass env:OWNER_KEY_PASSWORD \
  --out "$scratch/signed.apk" "$scratch/aligned.apk"
"$apktools/zipalign" -c -P 16 4 "$scratch/signed.apk"
"$apktools/apksigner" verify --verbose --print-certs "$scratch/signed.apk" > "$scratch/certificates"
signer=$(sed -nE 's/^.*[Ss]igner.*certificate SHA-256 digest: ([[:xdigit:]]{64})[[:space:]]*$/\1/p' \
  "$scratch/certificates" | tr '[:upper:]' '[:lower:]' | sort -u)
[[ $signer == "$expected" ]] || { echo 'Owner certificate mismatch.' >&2;exit 2; }
"$apktools/aapt2" dump badging "$scratch/signed.apk" | grep -E "^package: name='ua\.olex\.tv'|^minSdkVersion:'37'|^native-code: 'arm64-v8a'$" > "$scratch/package"
[[ $(wc -l < "$scratch/package") == 3 ]] || { echo 'Unexpected APK package, SDK or ABI.' >&2;exit 2; }
cp "$scratch/signed.apk" "$2"
sha256sum "$2"
