#!/bin/bash
set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

VERSION_NAME=$(grep -m1 'versionName\s*=' app/build.gradle.kts | sed -E 's/.*"([^"]+)".*/\1/')
APK_PATH="app/build/outputs/apk/release/guturgu-v${VERSION_NAME}.apk"

echo "🔨 Building Gutur Gu Signed Release APK (v${VERSION_NAME})..."
JAVA_HOME="${JAVA_HOME:-/home/abhi-buddy/tools/jdk17}" ./gradlew --no-daemon --max-workers=2 \
  -Pkotlin.compiler.execution.strategy=in-process \
  -Dorg.gradle.jvmargs='-Xmx1536m -XX:MaxMetaspaceSize=384m' \
  assembleRelease

if [ ! -f "$APK_PATH" ]; then
  echo "❌ Expected APK not found at $APK_PATH"
  exit 1
fi

TARGET_DIR="/sdcard/Android/data/com.homehub.app/files/"
DEVICES=$(adb devices | awk 'NR>1 && $2=="device" {print $1}')
if [ -n "$DEVICES" ]; then
  for d in $DEVICES; do
    echo "📲 Installing signed release APK on $d via ADB..."
    adb -s "$d" install -r "$APK_PATH" || true
    echo "📦 Pushing APK to $d storage for serving..."
    adb -s "$d" shell mkdir -p "$TARGET_DIR"
    adb -s "$d" push "$APK_PATH" "${TARGET_DIR}HomeHub.apk"
  done
else
  echo "⚠️  No ADB device connected; skipping phone install."
fi

DESKTOP_APKS="/home/abhi-buddy/Downloads/App Building/guturgu-desktop/storage/APKs"
if [ -d "$DESKTOP_APKS" ]; then
  cp "$APK_PATH" "$DESKTOP_APKS/HomeHub.apk"
  cp "$APK_PATH" "$DESKTOP_APKS/guturgu-v${VERSION_NAME}.apk"
  echo "🖥️ Also updated desktop server APK at $DESKTOP_APKS/guturgu-v${VERSION_NAME}.apk"
fi

BLOGGER_DIR="/home/abhi-buddy/Downloads/App Building/app-landing-website"
if [ -f "$BLOGGER_DIR/publish_blogger.py" ] && [ -x "$BLOGGER_DIR/.venv/bin/python" ]; then
  echo "🌐 Uploading APK & version.json to GitHub + updating Blogger website..."
  "$BLOGGER_DIR/.venv/bin/python" "$BLOGGER_DIR/publish_blogger.py" --apk "$APK_PATH"
fi

echo "✅ Deployment Complete! Signed Release v${VERSION_NAME} is live."
