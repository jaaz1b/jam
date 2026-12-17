#!/bin/sh
# The rules of the patches on their own, with nothing but a JDK.
set -e
cd "$(dirname "$0")/.."
out=$(mktemp -d)
javac -d "$out" patches/src/main/java/app/jam/patches/applemusic/*.java test/RulesTest.java
java -cp "$out" app.jam.patches.applemusic.RulesTest
