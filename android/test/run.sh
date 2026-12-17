#!/bin/bash
# Jam's Android code with nothing but a JDK: the theme and duration rules, then Discord and Last.fm against stand-ins of
# their services. Needs org.json (apt: libandroid-json-java) and Python 3.
set -euo pipefail
cd "$(dirname "$0")/.."
json=${JSON_JAR:-/usr/share/java/com.android.json.jar}
code=extensions/extension/src/main/java/app/jam/music
out=$(mktemp -d)
javac -d "$out" $code/look/*.java patches/src/main/java/app/jam/patches/applemusic/*.java test/RulesTest.java
java -cp "$out" app.jam.music.look.RulesTest

javac -cp "$json" -d "$out" $(find test/jvm -name '*.java') $code/{Store,Http,Song,WebSocket,Gateway,DiscordLink,Discord,Scrobbler,Covers}.java
port=$((20000 + RANDOM % 20000))
python3 test/services.py $port "$out/asked.jsonl" & services=$!
trap 'kill $services' EXIT
for _ in $(seq 50); do (exec 3<>/dev/tcp/127.0.0.1/$port) 2>/dev/null && break; sleep 0.1; done
mkdir "$out/data"
java ${JAM_JAVA:-} -cp "$out:$json" app.jam.music.FeaturesTest $port "$out/asked.jsonl" "$out/data" || { tail -${LINES_SHOWN:-20} "$out/asked.jsonl"; exit 1; }
