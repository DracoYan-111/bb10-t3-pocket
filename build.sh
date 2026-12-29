#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
sdk="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
tools="$sdk/build-tools/${BUILD_TOOLS:-35.0.0}"
platform="$sdk/platforms/android-18/android.jar"
test -f "$platform" || { echo 'Missing platforms;android-18' >&2; exit 1; }
mkdir -p build/lib dist

fetch() {
  local file="build/lib/$1.jar"
  if ! test -f "$file"; then
    curl -fsSL --retry 2 --proto '=https' "https://repo.maven.apache.org/maven2/$2.jar" -o "$file.part"
    mv "$file.part" "$file"
  fi
  printf '%s  %s\n' "$3" "$file" | shasum -a 256 -c -
}
fetch okhttp com/squareup/okhttp3/okhttp/3.12.13/okhttp-3.12.13 508234e024ef7e270ab1a6d5b356f5b98e786511239ca986d684fd1e2cf7bc82
fetch okio com/squareup/okio/okio/1.15.0/okio-1.15.0 693fa319a7e8843300602b204023b7674f106ebcb577f2dd5807212b66118bd2

work="$(mktemp -d "$PWD/build/app.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/classes" "$work/gen"
"$tools/aapt" package -f -m -M AndroidManifest.xml -I "$platform" -S res -J "$work/gen" -F "$work/app.apk"
javac -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$platform:$tools/core-lambda-stubs.jar" \
  -classpath 'build/lib/okhttp.jar:build/lib/okio.jar' -d "$work/classes" \
  src/top/dracoyan/t3pocket/*.java "$work/gen/top/dracoyan/t3pocket/R.java"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --release --min-api 18 --lib "$platform" --output "$work" \
  "$work/classes.jar" build/lib/{okhttp,okio}.jar
zip -qj "$work/app.apk" "$work/classes.dex"
"$tools/zipalign" -f 4 "$work/app.apk" "$work/aligned.apk"
key="$HOME/.android/debug.keystore"
if ! test -f "$key"; then
  mkdir -p "$HOME/.android"
  keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
out=dist/bb10-t3-pocket-0.1.0.apk
"$tools/apksigner" sign --ks "$key" --ks-key-alias androiddebugkey --ks-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v4-signing-enabled false \
  --out "$out" "$work/aligned.apk"
"$tools/apksigner" verify --verbose --min-sdk-version 18 "$out"
shasum -a 256 "$out"
