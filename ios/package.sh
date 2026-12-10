#!/bin/zsh
# The IPA for LiveContainer: Release, ad-hoc sealed (LiveContainer signs it). Never an older build.
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
set -e
cd ${0:h}; xcodegen generate -q
rm -rf /tmp/ringwise-ios-dd/Build/Products/Release-iphoneos /tmp/ringwise-ipa
xcodebuild -project Ringwise.xcodeproj -scheme Ringwise -configuration Release -sdk iphoneos -derivedDataPath /tmp/ringwise-ios-dd CODE_SIGNING_ALLOWED=NO build > /tmp/ringwise-ios-build.log 2>&1 || { grep -E "error:|BUILD" /tmp/ringwise-ios-build.log; exit 1 }
mkdir -p /tmp/ringwise-ipa/Payload; cp -R /tmp/ringwise-ios-dd/Build/Products/Release-iphoneos/Ringwise.app /tmp/ringwise-ipa/Payload/
codesign -f -s - /tmp/ringwise-ipa/Payload/Ringwise.app 2>/dev/null
cd /tmp/ringwise-ipa && zip -qry Ringwise.ipa Payload && ls -la Ringwise.ipa && shasum -a 256 Ringwise.ipa
