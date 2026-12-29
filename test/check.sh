#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
mkdir -p build/test
test -f build/lib/okhttp.jar || ./build.sh
json=build/test/json.jar
if ! test -s "$json"; then
  curl -fsSL --retry 2 -o "$json" https://repo.maven.apache.org/maven2/org/json/json/20180813/json-20180813.jar
fi
printf '%s  %s\n' 8566b2b0391d9d4479ea225645c6ed47ef17fe41 "$json" | shasum -c -
cp="build/lib/*:$json"
platform="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}/platforms/android-18/android.jar"
javac -encoding UTF-8 -classpath "$cp:$platform" -d build/test test/Checks.java src/top/dracoyan/t3pocket/{I18n,Markdown,Wire,Inbox,Feed,Connection,FrameReader,Tls12}.java
java -ea -classpath "$cp:build/test" top.dracoyan.t3pocket.Checks
