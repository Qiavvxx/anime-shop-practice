#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$PROJECT_DIR"

JDBC_VERSION="3.55.0.0"
JDBC_JAR=".deps/sqlite-jdbc-$JDBC_VERSION.jar"
mkdir -p .deps build/classes

if [[ ! -s "$JDBC_JAR" ]]; then
    echo "Загружается драйвер SQLite JDBC $JDBC_VERSION..."
    curl --fail --location --retry 3 \
        "https://repo.maven.apache.org/maven2/org/xerial/sqlite-jdbc/$JDBC_VERSION/sqlite-jdbc-$JDBC_VERSION.jar" \
        --output "$JDBC_JAR.tmp"
    mv "$JDBC_JAR.tmp" "$JDBC_JAR"
fi

find src/main/java -name '*.java' -print0 | xargs -0 javac --release 17 -cp "$JDBC_JAR" -d build/classes
if [[ -d src/main/resources ]]; then
    cp -R src/main/resources/. build/classes/
fi

if [[ $# -gt 0 && "$1" == "--test" ]]; then
    find src/test/java -name '*.java' -print0 | xargs -0 javac --release 17 \
        -cp "build/classes:$JDBC_JAR" -d build/classes
    java -ea -cp "build/classes:$JDBC_JAR" ru.mirea.animeshop.data.ShopDatabaseTest
else
    java -cp "build/classes:$JDBC_JAR" ru.mirea.animeshop.Main "$@"
fi
