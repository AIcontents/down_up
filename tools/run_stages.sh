#!/usr/bin/env bash
# Compiles everything into build/run and runs the test stages one after another.
#   bash tools/run_stages.sh              # both suites: top-down S1-S4, then bottom-up B1-B4
#   bash tools/run_stages.sh topdown      # S1-S4 only
#   bash tools/run_stages.sh bottomup     # B1-B4 only
# Needs JDK 17+ and the jars in ./lib (see tools/setup_libs_ubuntu.sh or `mvn dependency:copy-dependencies -DoutputDirectory=lib`).
set -euo pipefail
cd "$(dirname "$0")/.."

TOPDOWN="Stage1ControllerWithStubServiceTest Stage2ControllerAndServiceTest Stage3FullStackWithDatabaseTest Stage4EndToEndHttpTest"
BOTTOMUP="Bottom1RepositoryWithDatabaseTest Bottom2ServiceWithRepositoryTest Bottom3ControllerWithServiceTest Bottom4HttpEndToEndTest"
case "${1:-all}" in
    topdown)  classes="$TOPDOWN" ;;
    bottomup) classes="$BOTTOMUP" ;;
    all)      classes="$TOPDOWN $BOTTOMUP" ;;
    *) echo "usage: $0 [topdown|bottomup|all]" >&2; exit 2 ;;
esac

rm -rf build/run && mkdir -p build/run/main build/run/test build/run/tools
javac --release 17 -nowarn -Xlint:-path -cp "lib/*" -d build/run/main $(find src/main/java -name '*.java')
javac --release 17 -nowarn -Xlint:-path -cp "lib/*:build/run/main" -d build/run/test $(find src/test/java -name '*.java')
javac --release 17 -nowarn -Xlint:-path -cp "lib/*" -d build/run/tools tools/StageRunner.java

status=0
for stage in $classes; do
    echo "=== ${stage}"
    java -cp "lib/*:build/run/main:build/run/test:build/run/tools" StageRunner "com.example.taskapi.${stage}" || status=1
done
exit $status
