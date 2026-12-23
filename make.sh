#!/bin/sh
# Builds everything from source: OpenCode, git and ripgrep for Android, then the signed APK.
# Needs: Android SDK with NDK, JDK 11+, Rust with the Android target, Node with npm, and network access.
# Usage: make.sh [arm64|x64]
# Env: ANDROID_HOME, KEYSTORE, KEYSTORE_PASSWORD_FILE
set -eu
OPENCODE=1.19.6 BUN=1.4.4 GIT=2.98.0 RIPGREP=15.1.0 NDK=29.0.14206865 REVISION=1
here=$(cd "$(dirname "$0")" && pwd)
arch=${1:-arm64}
case $arch in
  arm64) abi=arm64-v8a triple=aarch64-linux-android ;;
  x64) abi=x86_64 triple=x86_64-linux-android ;;
esac
llvm=$ANDROID_HOME/ndk/$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
src=$here/build/src bins=$here/build/$arch
mkdir -p "$src" "$bins"
fetch() { [ -d "$src/$1" ] || git clone -q --depth 1 -b "$3" "https://github.com/$2" "$src/$1"; }
fetch opencode anomalyco/opencode "v$OPENCODE"
fetch git git/git "v$GIT"
fetch ripgrep BurntSushi/ripgrep "$RIPGREP"

sh "$here/agent/git.sh" "$src/git" "${triple}28" "$llvm" "$bins/git"

(
  cd "$src/ripgrep"
  linker=CARGO_TARGET_$(echo "$triple" | tr a-z- A-Z_)_LINKER
  env "$linker=$llvm/${triple}28-clang" RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
    CARGO_PROFILE_RELEASE_LTO=fat CARGO_PROFILE_RELEASE_CODEGEN_UNITS=1 \
    CARGO_PROFILE_RELEASE_PANIC=abort CARGO_PROFILE_RELEASE_STRIP=symbols \
    cargo build -q --release --target "$triple"
  cp "target/$triple/release/rg" "$bins/rg"
)

(
  npm install --silent --no-save --prefix "$here/build/bun" "bun@$BUN"
  PATH=$here/build/bun/node_modules/.bin:$PATH
  export OPENCODE_VERSION=$OPENCODE OPENCODE_CHANNEL=latest
  cd "$src/opencode"
  bun install --ignore-scripts
  [ -d packages/app/dist ] || bun run --cwd packages/app build
  git checkout -q packages/core && git apply "$here/agent/search.patch"
  cp "$here/agent/pty.android.ts" packages/core/src/pty/
  cp "$here/agent/build.ts" packages/opencode/script/build-android.ts
  if [ -z "${MODELS_DEV_API_JSON:-}" ]; then
    export MODELS_DEV_API_JSON=$here/build/models.json
    curl -fsS https://models.dev/api.json -o "$MODELS_DEV_API_JSON"
  fi
  cd packages/opencode
  bun run script/build-android.ts "$arch" "$bins/opencode"
)

# 1.19.6 revision 1 becomes version code 1190601.
code=$(echo "$OPENCODE" | awk -F. -v r="$REVISION" '{ printf "%d%02d%02d%02d", $1, $2, $3, r }')
VERSION_NAME=$OPENCODE VERSION_CODE=$code sh "$here/build.sh" "$abi" "$bins" "$here/build/opencode-$OPENCODE-$abi.apk"
