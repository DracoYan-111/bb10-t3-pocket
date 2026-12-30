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
# The SDK's android.jar only contains stubs. Exercise the API 18 JsonReader on the JVM.
runtime=build/test/android-runtime.jar
if ! test -s "$runtime"; then
  curl -fsSL --retry 2 -o "$runtime.part" https://repo.maven.apache.org/maven2/org/robolectric/android-all/4.3_r2-robolectric-0/android-all-4.3_r2-robolectric-0.jar
  mv "$runtime.part" "$runtime"
fi
printf '%s  %s\n' d7cd7b444f04d186dbb5d43a02bd2981a9f01ddd122e338ba999e046688030f5 "$runtime" | shasum -a 256 -c -
java -ea -classpath "$cp:build/test:$runtime" top.dracoyan.t3pocket.Checks

# Isolate the virtual looper and recording transport from the real Connection checks.
session=build/test/session
mkdir -p "$session"
javac -encoding UTF-8 -classpath "$cp:build/test:$platform" -d "$session" \
  test/session/*.java src/top/dracoyan/t3pocket/Session.java
java -ea -classpath "$session:$cp:build/test:$runtime" top.dracoyan.t3pocket.SessionChecks
