#!/bin/bash
# packaging/package.sh [VERSION] - builds the JEmu downloads for this system into target/dist
#
#   macOS:   JEmu-macOS.dmg        (app with its own Java runtime)
#   Windows: JEmu-Windows.zip      (folder with JEmu.exe and its own Java runtime)
#   Linux:   JEmu-Linux.tar.gz     (folder with bin/JEmu and its own Java runtime)
#   always:  jemu.jar              (for any system with Java 26: java -jar jemu.jar)
#
# VERSION like 1.0.0 (default: <revision> in pom.xml without -SNAPSHOT). The
# GitHub workflow .github/workflows/release.yml runs this on all three systems
# when a tag v1.2.3 is pushed. Needs a JDK 26 (with jpackage) and Maven.
# ROMs are never packaged: the release profile leaves them out, and the jar is
# checked once more below.

set -euo pipefail
cd "$(dirname "$0")/.."

VERSION="${1:-}"
if [ -z "$VERSION" ]; then
    VERSION="$(sed -n 's:.*<revision>\(.*\)</revision>.*:\1:p' pom.xml | head -1)"
    VERSION="${VERSION%-SNAPSHOT}"
fi
# jpackage wants 1 to 3 numbers; on macOS the first one must not be 0
if ! [[ "$VERSION" =~ ^[1-9][0-9]*(\.[0-9]+){0,2}$ ]]; then
    echo "Version '$VERSION' does not work for jpackage: use something like 1.0.0" >&2
    exit 2
fi
echo "==> JEmu $VERSION for $(uname -s)"

mvn -B -q -Prelease -DskipTests "-Drevision=$VERSION" clean package
JAR="$(ls target/jemu-*.jar | head -1)"

# no ROMs in the download, whatever is in src/main/resources
if jar tf "$JAR" | grep -E '\.rom$|^kim1/|^c64/|^vectrex/|6530-00[23]|901226|901227|901225'; then
    echo "The jar contains ROM files - stopping." >&2
    exit 1
fi

rm -rf target/jpackage-input target/jpackage target/dist
mkdir -p target/jpackage-input target/dist
cp "$JAR" target/jpackage-input/jemu.jar
cp "$JAR" target/dist/jemu.jar

COMMON=(
    --name JEmu
    --app-version "$VERSION"
    --vendor "Peter Werno"
    --description "Emulator for retro hardware: Seiko UC-2000, Busicom 141-PF, ZX81, KIM-1, Commodore 64"
    --copyright "Peter Werno, LGPL 2.1"
    --input target/jpackage-input
    --main-jar jemu.jar
    --main-class org.jemu.JEmu
    --add-modules java.base,java.desktop,java.logging,java.prefs
    --jlink-options "--strip-debug --no-man-pages --no-header-files --strip-native-commands"
    --dest target/jpackage
)

case "$(uname -s)" in
    Darwin)
        jpackage "${COMMON[@]}" --type dmg --icon packaging/JEmu.icns \
            --mac-package-identifier org.jemu.JEmu --mac-package-name JEmu
        mv target/jpackage/JEmu-*.dmg target/dist/JEmu-macOS.dmg
        ;;
    Linux)
        jpackage "${COMMON[@]}" --type app-image --icon packaging/JEmu.png
        tar czf target/dist/JEmu-Linux.tar.gz -C target/jpackage JEmu
        ;;
    MINGW*|MSYS*|CYGWIN*)
        jpackage "${COMMON[@]}" --type app-image --icon packaging/JEmu.ico
        (cd target/jpackage && 7z a -tzip -bso0 ../dist/JEmu-Windows.zip JEmu)
        ;;
    *)
        echo "Unknown system $(uname -s): only jemu.jar was built" >&2
        ;;
esac

ls -l target/dist
