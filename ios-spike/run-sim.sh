#!/bin/zsh
# run-sim.sh <simulator id> <out folder> <test>...   (screens land in the out folder)
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
S=$1; OUT=$2; shift 2
only=(); for t in $@; do only+=(-only-testing:RingwiseTestUITests/T/$t); done
rm -rf $OUT.xcresult $OUT; mkdir -p $OUT
xcodebuild -project RingwiseTest.xcodeproj -scheme RingwiseTest -destination id=$S -derivedDataPath /tmp/ast-dd -resultBundlePath $OUT.xcresult $only test > $OUT/run.log 2>&1
grep -E "error:|Test Case.*(passed|failed)|COUNTMSG|SWITCHES|SNOOZEBUTTON|RANGAGAIN|SECOND|RINGTREE" $OUT/run.log
xcrun xcresulttool export attachments --path $OUT.xcresult --output-path $OUT/raw >/dev/null
python3 - $OUT <<'P'
import json,sys,os,shutil
o=sys.argv[1]
for t in json.load(open(o+'/raw/manifest.json')):
  for a in t['attachments']:
    n=a.get('suggestedHumanReadableName','')
    if n.endswith('.png'): shutil.copy(f"{o}/raw/{a['exportedFileName']}", f"{o}/{t['testIdentifier'].split('/')[-1].strip('()')}-{n.split('_')[0]}.png")
P
ls $OUT | grep png
