#!/usr/bin/env bash
# Writes ringwise-latest.json in the canonical RohitDownloads checkout for an accepted phone release.
# The phone app's in-app update check reads https://updates.example.com/ringwise-latest.json.
#
# Usage: scripts/write_update_manifest.sh PHONE_APK DOWNLOAD_URL
#   PHONE_APK     the exact phone APK that was verified and uploaded
#   DOWNLOAD_URL  its immutable R2 URL:
#                 https://<r2 host>/releases/ringwise/v<ver>.<hash>/Ringwise-v<ver>.<hash>-PHONE.apk
# Needs ANDROID_HOME (for aapt). ROHIT_DOWNLOADS_DIR overrides the site checkout location.
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "Usage: $0 PHONE_APK DOWNLOAD_URL" >&2
  exit 2
fi

phone_apk=$1
download_url=$2
repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
site_dir="${ROHIT_DOWNLOADS_DIR:-$HOME/AndroidStudioProjects/RohitDownloads}"
manifest="$site_dir/ringwise-latest.json"

fail() {
  echo "UPDATE MANIFEST NOT WRITTEN: $1" >&2
  exit 1
}

[[ -f "$phone_apk" ]] || fail "phone APK not found: $phone_apk"

if [[ -n "${ANDROID_HOME:-}" ]]; then
  aapt=$(find "$ANDROID_HOME/build-tools" -type f -name aapt -perm -111 | sort -V | tail -n 1)
else
  aapt=""
fi
[[ -n "$aapt" && -x "$aapt" ]] || fail "unable to find aapt; set ANDROID_HOME to the Android SDK"

badging=$($aapt dump badging "$phone_apk")
field() { grep -o "$1='[^']*'" <<<"$badging" | head -n 1 | cut -d "'" -f 2; }
package=$(field name)
version_code=$(field versionCode)
version_name=$(field versionName)

[[ "$package" == "com.rohitvarma.ringwise" ]] || fail "not an Ringwise APK (package $package)"
[[ "$version_code" =~ ^[0-9]+$ ]] && (( version_code >= 100000 )) || \
  fail "versionCode $version_code is not in the phone band (>= 100000); never publish a Watch build here"

version_pattern=${version_name//./\\.}
url_pattern="^https://[^/]+/releases/ringwise/v${version_pattern}\.([0-9a-f]{7})/Ringwise-v${version_pattern}\.([0-9a-f]{7})-PHONE\.apk$"
[[ "$download_url" =~ $url_pattern ]] || \
  fail "download URL must be the immutable R2 phone APK for $version_name (.../releases/ringwise/v<ver>.<hash>/Ringwise-v<ver>.<hash>-PHONE.apk)"
commit=${BASH_REMATCH[1]}
[[ "${BASH_REMATCH[2]}" == "$commit" ]] || fail "folder and file name name different commits"
git -C "$repo_root" cat-file -e "${commit}^{commit}" 2>/dev/null || \
  fail "commit $commit is not in this Ringwise repository"

sha256=$(shasum -a 256 "$phone_apk" | cut -d ' ' -f 1)
remote_sha256=$(curl -fsSL "$download_url" | shasum -a 256 | cut -d ' ' -f 1) || \
  fail "could not download $download_url"
[[ "$remote_sha256" == "$sha256" ]] || \
  fail "the uploaded APK ($remote_sha256) differs from $phone_apk ($sha256)"

[[ -d "$site_dir/.git" ]] || fail "RohitDownloads checkout not found at $site_dir"
[[ "$(git -C "$site_dir" branch --show-current)" == "main" ]] || \
  fail "RohitDownloads must be on main"
if [[ -f "$manifest" ]]; then
  previous_code=$(sed -nE 's/.*"versionCode": *([0-9]+).*/\1/p' "$manifest" | head -n 1)
  [[ -z "$previous_code" ]] || (( version_code >= previous_code )) || \
    fail "the site already offers versionCode $previous_code; refusing to publish older $version_code"
fi

cat >"$manifest" <<JSON
{
  "versionCode": $version_code,
  "versionName": "$version_name",
  "commit": "$commit",
  "downloadUrl": "$download_url",
  "sha256": "$sha256"
}
JSON

echo "Wrote $manifest"
cat "$manifest"
