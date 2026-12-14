#!/bin/bash
# Build the APK locally.
#   ./build.sh                       default design
#   ./build.sh my-settings.json      a design downloaded from the studio
#   ./build.sh my-settings.json install   ...and install on a phone connected over USB
# Needs JDK 17 (brew install openjdk@17) and the Android SDK. Downloads Gradle 8.7 on first run.
set -e
cd "$(dirname "$0")"
export JAVA_HOME=${JAVA_HOME:-$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Library/Android/sdk}
G=$HOME/.local/share/gradle-dist/gradle-8.7
if [ ! -d "$G" ]; then
  mkdir -p "$(dirname "$G")"
  curl -sSL -o /tmp/gradle-8.7.zip https://services.gradle.org/distributions/gradle-8.7-bin.zip
  unzip -q /tmp/gradle-8.7.zip -d "$(dirname "$G")"
fi
[ -f local.properties ] || echo "sdk.dir=$ANDROID_HOME" > local.properties
SETTINGS="${1:-}"; [ "$SETTINGS" = "install" ] && SETTINGS=""
python3 tools/generate.py ${SETTINGS:+"$SETTINGS"}
"$G/bin/gradle" assembleRelease --no-daemon -q
cp app/build/outputs/apk/release/app-release.apk ./BikePanel.apk
echo "Built: $(pwd)/BikePanel.apk ($(du -k BikePanel.apk | cut -f1) KB)"
if [ "${!#}" = "install" ]; then "$ANDROID_HOME/platform-tools/adb" install -r BikePanel.apk; fi
