#!/bin/zsh
# Builds the IPA for LiveContainer: Release, no signing (LiveContainer signs it), ad-hoc sealed.
export DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer
set -e
cd ${0:h}; xcodegen generate -q
rm -rf /tmp/ast-dd/Build/Products/Release-iphoneos # never package an older build
xcodebuild -project RingwiseTest.xcodeproj -scheme RingwiseTest -configuration Release -sdk iphoneos -derivedDataPath /tmp/ast-dd CODE_SIGNING_ALLOWED=NO build > /tmp/ast-build.log 2>&1 || { grep -E "error:|BUILD" /tmp/ast-build.log; exit 1 }
rm -rf /tmp/ast-ipa; mkdir -p /tmp/ast-ipa/Payload
cp -R /tmp/ast-dd/Build/Products/Release-iphoneos/RingwiseTest.app /tmp/ast-ipa/Payload/
codesign -f -s - /tmp/ast-ipa/Payload/RingwiseTest.app
cd /tmp/ast-ipa && zip -qry RingwiseTest.ipa Payload && ls -la RingwiseTest.ipa && shasum -a 256 RingwiseTest.ipa
