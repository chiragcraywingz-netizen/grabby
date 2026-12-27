#!/usr/bin/env bash
# Build the phone versions of Grabby into release/.
# Usage: bash release.sh            build the version in gradle.properties
#        bash release.sh 1.0.1      set a new version first (the update number goes up by one)
set -e
cd "$(dirname "$0")"; . ./env.sh
if [ -n "$1" ]; then
  code=$(( $(sed -n 's/^grabby.versionCode=//p' gradle.properties | tr -d '\r') + 1 ))
  sed -i "s/^grabby.versionCode=.*/grabby.versionCode=$code/; s/^grabby.versionName=.*/grabby.versionName=$1/" gradle.properties
fi
v=$(sed -n 's/^grabby.versionName=//p' gradle.properties | tr -d '\r')
gradle --console=plain -q :app:assembleRelease
mkdir -p release
for abi in arm64-v8a armeabi-v7a; do cp "app/build/outputs/apk/release/app-$abi-release.apk" "release/grabby-$v-$abi.apk"; done
ls -la release
