#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
command -v java >/dev/null || { echo 'Install JDK 17 first.' >&2; exit 1; }
command -v curl >/dev/null && command -v unzip >/dev/null || { echo 'Install curl and unzip first.' >&2; exit 1; }
export JAVA_HOME="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v java)")")")}" 
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
if [[ ! -f "$ANDROID_HOME/platforms/android-36/android.jar" ]]; then
  echo "Android SDK Platform 36 not found in $ANDROID_HOME" >&2
  echo 'Install it with sdkmanager "platforms;android-36" "build-tools;35.0.0" and accept licenses.' >&2
  echo 'Set ANDROID_HOME to your SDK directory if it is elsewhere.' >&2
  exit 1
fi
version=8.11.1
cache="${GRADLE_USER_HOME:-$HOME/.gradle}/glyphboard-bootstrap"
gradle="$cache/gradle-$version/bin/gradle"
if [[ ! -x "$gradle" ]]; then
  mkdir -p "$cache"
  tmp=$(mktemp -d "$cache/download.XXXXXX")
  trap 'rm -rf "$tmp"' EXIT
  url="https://services.gradle.org/distributions/gradle-$version-bin.zip"
  echo "Downloading Gradle $version..."
  curl -fL --retry 3 "$url" -o "$tmp/gradle.zip"
  curl -fL --retry 3 "$url.sha256" -o "$tmp/sha256"
  printf '%s  %s\n' "$(cat "$tmp/sha256")" "$tmp/gradle.zip" | sha256sum -c -
  unzip -q "$tmp/gradle.zip" -d "$tmp"
  mv "$tmp/gradle-$version" "$cache/"
fi
# Generate the official wrapper in a clean project so bootstrap does not depend on Android configuration.
if [[ ! -f gradle/wrapper/gradle-wrapper.jar || ! -x gradlew ]]; then
  tmp=$(mktemp -d "$cache/wrapper.XXXXXX")
  trap 'rm -rf "$tmp"' EXIT
  printf 'rootProject.name = "wrapper-bootstrap"\n' > "$tmp/settings.gradle"
  "$gradle" -p "$tmp" wrapper --gradle-version "$version" --distribution-type bin
  cp "$tmp/gradlew" "$tmp/gradlew.bat" .
  cp "$tmp/gradle/wrapper/gradle-wrapper.jar" gradle/wrapper/
  chmod +x gradlew
fi
./gradlew assembleDebug "$@"
echo "APK: $PWD/app/build/outputs/apk/debug/app-debug.apk"
