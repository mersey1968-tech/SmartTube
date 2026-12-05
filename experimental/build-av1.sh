#!/usr/bin/env bash
set -euo pipefail
ROOT="$(pwd)"
NDK="$ANDROID_HOME/ndk/27.2.12479018"
TOOL="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
python3 -m pip install --user 'meson==1.5.2' 'ninja==1.11.1.1'
export PATH="$HOME/.local/bin:$PATH"
git clone --depth 1 --branch 1.5.1 https://code.videolan.org/videolan/dav1d.git "$RUNNER_TEMP/dav1d"
cd "$RUNNER_TEMP/dav1d"
cat > android-arm64.ini <<EOF
[binaries]
c = '$TOOL/aarch64-linux-android24-clang'
cpp = '$TOOL/aarch64-linux-android24-clang++'
ar = '$TOOL/llvm-ar'
strip = '$TOOL/llvm-strip'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
[properties]
needs_exe_wrapper = true
EOF
meson setup build --cross-file android-arm64.ini --default-library=static --buildtype=release -Denable_tools=false -Denable_tests=false -Denable_asm=true -Db_staticpic=true
meson compile -C build
lib="$(find build -name libdav1d.a -print -quit)"
test -n "$lib"
out="$ROOT/exoplayer-amzn-2.10.6/extensions/vp9/src/main/libs/arm64-v8a"
mkdir -p "$out"
"$TOOL/aarch64-linux-android24-clang++" -O3 -std=c++17 -shared -fPIC -static-libstdc++ \
 -Iinclude -Ibuild/include "$ROOT/experimental/shieldav1.cpp" "$lib" \
 -lEGL -lGLESv3 -landroid -llog -ldl -lm -o "$out/libshieldav1.so"
"$TOOL/llvm-readelf" -h "$out/libshieldav1.so"
