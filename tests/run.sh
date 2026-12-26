#!/usr/bin/env bash
# Tests everything that does not need a device. Real books are only read, never changed.
set -euo pipefail
cd "$(dirname "$(realpath "$0")")/.."
J=${JAVA_HOME:-$HOME/.local/opt/jdk21}/bin
W=build/test; rm -rf $W; mkdir -p $W/classes $W/pages
S=src/site/kdash/reader
"$J/javac" -nowarn -source 17 -target 17 -Xlint:-options -encoding UTF-8 -d $W/classes \
  $S/Xml.java $S/Html.java $S/Epub.java $S/Lua.java $S/KoReader.java $S/Opds.java $S/Style.java tests/CoreTest.java
"$J/java" -cp $W/classes site.kdash.reader.CoreTest
[[ -f tests/local.env ]] && source tests/local.env  # BOOKS=/folder/with/epubs
LIB=${BOOKS:?Set BOOKS to a folder with EPUBs, for example in tests/local.env}
"$J/java" -Xmx1g -cp $W/classes site.kdash.reader.CoreTest library "$LIB" "${SAMPLE:-150}"
"$J/java" -Xmx1g -cp $W/classes site.kdash.reader.CoreTest page "$LIB" $W/pages
${BROWSER_PYTHON:-python3} tests/pages.py $W/pages
