#!/bin/bash
# Builds the APK. Uses Gradle 8.7 unpacked in ~/.local/share/gradle-dist (the Homebrew
# Gradle 9 can't run Android Gradle Plugin 8.5) and JDK 17.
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
"$G/bin/gradle" assembleDebug --no-daemon -q
cp app/build/outputs/apk/debug/app-debug.apk ./BikePanel.apk
echo "Built: $(pwd)/BikePanel.apk"
if [ "$1" = "install" ]; then "$ANDROID_HOME/platform-tools/adb" install -r BikePanel.apk; fi
