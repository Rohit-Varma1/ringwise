#!/bin/zsh
# Compares the iPhone app's dates with the Pixel app's own, freshly computed by the Kotlin code.
set -e
cd ${0:h}/../..
export JAVA_HOME=${JAVA_HOME:-"/Applications/Android Studio.app/Contents/jbr/Contents/Home"}
G=/tmp/ringwise-golden.json; rm -f $G
RINGWISE_GOLDEN=$G ./gradlew -q :mobile:testDebugUnitTest --tests '*IosGoldenVectorsTest' --rerun > /tmp/ringwise-golden.log 2>&1 || { tail -30 /tmp/ringwise-golden.log; exit 1 }
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer xcrun swiftc -O ios/Core/*.swift ios/Checks/main.swift -o /tmp/ringwise-ios-checks
W=/tmp/ringwise-ios-written.json; rm -f $W
/tmp/ringwise-ios-checks $G $W
# The Pixel's own code reads what the iPhone writes.
RINGWISE_IOS_WRITTEN=$W ./gradlew -q :mobile:testDebugUnitTest --tests '*IosWrittenRecordsTest' --rerun > /tmp/ringwise-written.log 2>&1 || { grep -vE "^\s+at " /tmp/ringwise-written.log | head -40; exit 1 }
grep -o 'IOSWRITTEN.*' -rh mobile/build/test-results/testDebugUnitTest/*IosWritten*.xml | head -2
