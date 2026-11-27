#!/usr/bin/env sh
set -eu
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd -P)
GRADLE_VERSION=8.13
CACHE_ROOT="${XDG_CACHE_HOME:-$HOME/.cache}/stealth-island"
DIST_DIR="$CACHE_ROOT/gradle-$GRADLE_VERSION"
GRADLE_BIN="$DIST_DIR/gradle-$GRADLE_VERSION/bin/gradle"

SYSTEM_GRADLE=$(command -v gradle || true)
if [ -n "$SYSTEM_GRADLE" ]; then
  SYSTEM_VERSION=$("$SYSTEM_GRADLE" --version | sed -n 's/^Gradle //p' | head -n 1)
  if [ "$SYSTEM_VERSION" = "$GRADLE_VERSION" ]; then
    GRADLE_BIN="$SYSTEM_GRADLE"
  fi
fi

if [ ! -x "$GRADLE_BIN" ]; then
  if ! command -v curl >/dev/null 2>&1; then
    echo "Missing dependency: curl. Install it, then run ./gradlew assembleDebug again." >&2
    exit 1
  fi
  if ! command -v unzip >/dev/null 2>&1; then
    echo "Missing dependency: unzip. Install it, then run ./gradlew assembleDebug again." >&2
    exit 1
  fi
  mkdir -p "$CACHE_ROOT"
  ARCHIVE="$CACHE_ROOT/gradle-$GRADLE_VERSION-bin.zip"
  echo "Downloading the official Gradle $GRADLE_VERSION distribution..."
  curl --fail --location --retry 2 "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" --output "$ARCHIVE"
  mkdir -p "$DIST_DIR"
  unzip -q "$ARCHIVE" -d "$DIST_DIR"
  rm -f "$ARCHIVE"
fi

if [ ! -x "$GRADLE_BIN" ]; then
  echo "Gradle bootstrap failed: expected executable at $GRADLE_BIN" >&2
  exit 1
fi

# Generate the standard wrapper JAR/scripts for Android Studio and later builds.
"$GRADLE_BIN" -p "$APP_HOME" wrapper --gradle-version "$GRADLE_VERSION" --distribution-type bin
# Build with the matching Gradle now, without downloading the distribution a second time.
"$GRADLE_BIN" -p "$APP_HOME" "$@"
