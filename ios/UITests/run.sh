#!/bin/zsh
# UITests/run.sh <simulator id> <out folder> [test]...
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
cd ${0:h}/..; xcodegen generate -q
S=$1; OUT=$2; shift 2
only=(); for t in $@; do only+=(-only-testing:RingwiseUITests/T/$t); done
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"; export PATH=$JAVA_HOME/bin:$PATH
# Its own port and folder: 8088 may be another project's emulator.
P=8098; lsof -ti tcp:$P -sTCP:LISTEN >/dev/null && { echo "port $P is in use"; exit 1 }
mkdir -p /tmp/ringwise-emu; cp ../firebase/firestore.rules /tmp/ringwise-emu/
echo '{"firestore":{"rules":"firestore.rules"},"emulators":{"firestore":{"host":"127.0.0.1","port":8098},"hub":{"port":4498},"logging":{"port":4598},"ui":{"enabled":false}}}' > /tmp/ringwise-emu/firebase.json
(cd /tmp/ringwise-emu && npx --yes firebase-tools emulators:start --only firestore --project example-firebase-project > /tmp/ringwise-emulator.log 2>&1) & E=$!
for i in {1..90}; do curl -s http://127.0.0.1:$P >/dev/null && break; sleep 1; done
python3 UITests/fake.py & F=$!
trap 'kill $F; lsof -ti tcp:8098 -sTCP:LISTEN | xargs kill 2>/dev/null; kill $E 2>/dev/null' EXIT; sleep 3
rm -rf $OUT.xcresult $OUT; mkdir -p $OUT
xcodebuild -project Ringwise.xcodeproj -scheme Ringwise -destination id=$S -derivedDataPath /tmp/ringwise-ios-dd -resultBundlePath $OUT.xcresult $only test > $OUT/run.log 2>&1
grep -E "error:|Test Case.*(passed|failed)|^COVER|^NOTE|^LOG|^CANCEL" $OUT/run.log | grep -v simctl
xcrun xcresulttool export attachments --path $OUT.xcresult --output-path $OUT/raw >/dev/null 2>&1
python3 - $OUT <<'P'
import json,sys,shutil
o=sys.argv[1]
for t in json.load(open(o+'/raw/manifest.json')):
  for a in t['attachments']:
    n=a.get('suggestedHumanReadableName','')
    if n.endswith('.png'): shutil.copy(f"{o}/raw/{a['exportedFileName']}", f"{o}/{t['testIdentifier'].split('/')[-1].strip('()')}-{n.split('_')[0]}.png")
P
