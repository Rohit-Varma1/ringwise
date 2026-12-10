#!/usr/bin/env bash
# Quick-launch the Wear snooze screen with a fake ringing state (debug testing).
# Usage:
#   ./wear-test-snooze.sh [watch-serial]           seed a fake ringing state and open it
#   ./wear-test-snooze.sh --clear [watch-serial]   remove the test state (restore real alarms)
set -euo pipefail
ADB="$HOME/Library/Android/sdk/platform-tools/adb"
PKG="com.rohitvarma.ringwise"
MODE="seed"
if [ "${1:-}" = "--clear" ]; then MODE="clear"; shift; fi
W="${1:-$("$ADB" devices | awk '$2=="device"&&$1!="List"{print $1}' | grep ':' | head -1)}"
[ -n "$W" ] || { echo "No wireless watch device found. Run: $ADB connect <ip>:<port>"; exit 1; }
if [ "$MODE" = "clear" ]; then
    "$ADB" -s "$W" shell am force-stop "$PKG"
    "$ADB" -s "$W" shell "run-as $PKG rm -f /data/data/$PKG/shared_prefs/wear_ringing_state.xml"
    echo "Cleared test ringing state on $W. Real alarms will show again."
    exit 0
fi
NOW_MS=$(( $(date +%s) * 1000 ))
EFF=$(( NOW_MS + 300000 ))
# IMPORTANT: use a real "now" changed_at (not a far-future value) so any later
# real alarm from the phone supersedes this test record instead of being blocked.
CHANGED=$NOW_MS
TMP="$(mktemp)"
cat > "$TMP" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="active" value="true" />
    <string name="occurrence_id">test-occ-1</string>
    <string name="backup_id">test-occ-1</string>
    <string name="alarm_id">test-alarm</string>
    <long name="alarm_revision" value="0" />
    <long name="scheduled_at" value="0" />
    <long name="expected_updated_at" value="0" />
    <long name="effective_at" value="$EFF" />
    <string name="title">Test alarm</string>
    <string name="snooze_choices">5,10,15,20,30,45,60</string>
    <int name="snooze_count" value="0" />
    <boolean name="snooze_allowed" value="true" />
    <boolean name="offline_backup" value="false" />
    <long name="changed_at" value="$CHANGED" />
</map>
XML
"$ADB" -s "$W" shell am force-stop "$PKG"
"$ADB" -s "$W" push "$TMP" /data/local/tmp/seed.xml >/dev/null
"$ADB" -s "$W" shell "run-as $PKG sh -c 'mkdir -p /data/data/$PKG/shared_prefs && cp /data/local/tmp/seed.xml /data/data/$PKG/shared_prefs/wear_ringing_state.xml'"
"$ADB" -s "$W" shell am start -n "$PKG/.wear.MainActivity" >/dev/null
rm -f "$TMP"
echo "Launched ringing screen on $W. Tap 'Snooze…', then swipe the durations or turn the crown. Tap the selected duration or Snooze to confirm."
