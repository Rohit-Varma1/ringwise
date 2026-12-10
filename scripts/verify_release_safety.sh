#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 ]]; then
  echo "Usage: $0 PHONE_APK WATCH_APK" >&2
  exit 2
fi

phone_apk=$1
watch_apk=$2

if [[ ! -f "$phone_apk" || ! -f "$watch_apk" ]]; then
  echo "Both phone and watch APKs must exist." >&2
  exit 2
fi

if [[ -n "${ANDROID_HOME:-}" ]]; then
  aapt=$(find "$ANDROID_HOME/build-tools" -type f -name aapt -perm -111 | sort -V | tail -n 1)
else
  aapt=""
fi
if [[ -z "$aapt" || ! -x "$aapt" ]]; then
  echo "Unable to find aapt. Set ANDROID_HOME to the Android SDK." >&2
  exit 2
fi
apksigner="$(dirname "$aapt")/apksigner"
if [[ ! -x "$apksigner" ]]; then
  echo "Unable to find apksigner beside aapt." >&2
  exit 2
fi

phone_badging=$($aapt dump badging "$phone_apk")
watch_badging=$($aapt dump badging "$watch_apk")
phone_manifest=$($aapt dump xmltree "$phone_apk" AndroidManifest.xml)
watch_manifest=$($aapt dump xmltree "$watch_apk" AndroidManifest.xml)
phone_cert=$($apksigner verify --print-certs "$phone_apk" | \
  sed -n 's/^.* certificate SHA-256 digest: //p' | sort -u)
watch_cert=$($apksigner verify --print-certs "$watch_apk" | \
  sed -n 's/^.* certificate SHA-256 digest: //p' | sort -u)

field() {
  local input=$1
  local name=$2
  grep -o "${name}='[^']*'" <<<"$input" | head -n 1 | cut -d "'" -f 2
}

fail() {
  echo "RELEASE SAFETY CHECK FAILED: $1" >&2
  exit 1
}

has_protected_alarm_handler() {
  awk '
    function finish_alias() {
      if (in_alias && has_permission && has_action) found = 1
    }
    {
      match($0, /^ */)
      indent = RLENGTH
      if ($0 ~ /E: activity-alias /) {
        finish_alias()
        in_alias = 1
        alias_indent = indent
        has_permission = 0
        has_action = 0
        next
      }
      if (in_alias && $0 ~ /E: / && indent == alias_indent) {
        finish_alias()
        in_alias = 0
      }
      if (in_alias && $0 ~ /android:permission.*com.android.alarm.permission.SET_ALARM/) {
        has_permission = 1
      }
      if (in_alias && $0 ~ /android:name.*android.intent.action.SET_ALARM/) {
        has_action = 1
      }
    }
    END {
      finish_alias()
      exit(found ? 0 : 1)
    }
  ' <<<"$1"
}

phone_package=$(field "$phone_badging" name)
watch_package=$(field "$watch_badging" name)
phone_code=$(field "$phone_badging" versionCode)
watch_code=$(field "$watch_badging" versionCode)
phone_name=$(field "$phone_badging" versionName)
watch_name=$(field "$watch_badging" versionName)

[[ -n "$phone_package" && "$phone_package" == "$watch_package" ]] || \
  fail "phone and watch package names do not match"
[[ -n "$phone_name" && -n "$watch_name" ]] || \
  fail "phone and watch must both declare version names"
[[ -n "$phone_cert" && "$phone_cert" == "$watch_cert" ]] || \
  fail "phone and watch signing certificates do not match"
[[ "$phone_code" =~ ^[0-9]+$ && "$watch_code" =~ ^[0-9]+$ ]] || \
  fail "version codes are not numeric"
(( phone_code > watch_code )) || \
  fail "phone version code must be higher than the watch version code"
(( phone_code >= 100000 && watch_code < 100000 )) || \
  fail "artifacts are outside the protected phone/watch version bands"

grep -q "android.hardware.type.watch" <<<"$watch_badging" || \
  fail "watch APK does not declare the Wear OS hardware feature"
grep -q "android:hasFragileUserData" <<<"$phone_manifest" || \
  fail "phone APK does not request data retention on uninstall"
grep -q "android:dataExtractionRules" <<<"$phone_manifest" || \
  fail "phone APK does not package data extraction rules"
grep -q "android:fullBackupContent" <<<"$phone_manifest" || \
  fail "phone APK does not package legacy cloud backup rules"
has_protected_alarm_handler "$phone_manifest" || \
  fail "phone APK does not protect its standard alarm intent handler"
grep -q "android:hasFragileUserData" <<<"$watch_manifest" || \
  fail "watch APK does not request data retention on uninstall"
has_protected_alarm_handler "$watch_manifest" || \
  fail "watch APK does not protect its standard alarm intent handler"

# The in-app update check must read the canonical website manifest, without the cleartext
# allowance that only a local banner test build (-PringwiseUpdateManifestUrl) enables.
update_manifest_url="https://updates.example.com/ringwise-latest.json"
unzip -p "$phone_apk" 'classes*.dex' | LC_ALL=C grep -aF "$update_manifest_url" >/dev/null || \
  fail "phone APK does not check the canonical update manifest ($update_manifest_url)"
if grep -q "android:usesCleartextTraffic.*0xffffffff" <<<"$phone_manifest"; then
  fail "phone APK allows cleartext traffic; it looks like a local update-banner test build"
fi

echo "Release safety verified"
echo "  package: $phone_package"
echo "  phone version: $phone_name"
echo "  watch version: $watch_name"
echo "  phone versionCode: $phone_code"
echo "  watch versionCode: $watch_code"
