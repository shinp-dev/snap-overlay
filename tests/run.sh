#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
d=$(mktemp -d); trap 'rm -rf "$d"' EXIT
javac -d "$d" app/src/main/java/com/shinpstudio/snapoverlay/Geometry.java tests/GeometryTest.java
java -cp "$d" GeometryTest
javac -d "$d" app/src/main/java/com/shinpstudio/snapoverlay/NumberedLayout.java tests/NumberedLayoutTest.java
java -ea -cp "$d" NumberedLayoutTest
