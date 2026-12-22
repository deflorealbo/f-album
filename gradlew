#!/usr/bin/env sh
set -eu

# Small bootstrapper for Gradle 8.13. It keeps the project usable without
# shipping a binary wrapper JAR in the source archive.
GRADLE_VERSION="8.13"
BASE_DIR="${GRADLE_USER_HOME:-$HOME/.gradle}/f-album-bootstrap"
GRADLE_HOME="$BASE_DIR/gradle-$GRADLE_VERSION"
ZIP_FILE="$BASE_DIR/gradle-$GRADLE_VERSION-bin.zip"

if [ ! -x "$GRADLE_HOME/bin/gradle" ]; then
    mkdir -p "$BASE_DIR"
    echo "Downloading Gradle $GRADLE_VERSION..."
    if command -v curl >/dev/null 2>&1; then
        curl -fL "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip" -o "$ZIP_FILE"
    elif command -v wget >/dev/null 2>&1; then
        wget -O "$ZIP_FILE" "https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
    else
        echo "Install curl or wget to download Gradle." >&2
        exit 1
    fi
    if ! command -v unzip >/dev/null 2>&1; then
        echo "Install unzip to extract Gradle." >&2
        exit 1
    fi
    unzip -q -o "$ZIP_FILE" -d "$BASE_DIR"
    rm -f "$ZIP_FILE"
fi

exec "$GRADLE_HOME/bin/gradle" "$@"
