#!/usr/bin/env bash
# Ubuntu / Debian / WSL: installs JDK + libraries from the distribution packages and copies the jars
# needed to compile and run the tests into ./lib  (no Maven, no internet access to Maven Central needed).
set -euo pipefail
cd "$(dirname "$0")/.."

SUDO=""
if [ "$(id -u)" -ne 0 ]; then SUDO="sudo"; fi
$SUDO apt-get install -y openjdk-21-jdk-headless junit5 libh2-java \
    libjackson2-databind-java libjackson2-core-java libjackson2-annotations-java \
    libopentest4j-java libapiguardian-java

mkdir -p lib
for jar in junit-jupiter-api junit-jupiter-engine junit-jupiter-params \
           junit-platform-commons junit-platform-engine junit-platform-launcher \
           opentest4j apiguardian-api h2 jackson-core jackson-databind jackson-annotations; do
    cp -L "/usr/share/java/${jar}.jar" lib/
done
echo "lib/ is ready: $(ls lib | wc -l) jars"
