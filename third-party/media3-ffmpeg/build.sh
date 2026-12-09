#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 2 ]]; then
    echo "Usage: $0 ANDROID_NDK_DIRECTORY FFMPEG_SOURCE_DIRECTORY" >&2
    exit 2
fi

here=$(cd "$(dirname "$0")" && pwd)
ndk=$(cd "$1" && pwd)
source_dir=$(cd "$2" && pwd)
project=$(cd "$here/../.." && pwd)
case "$(uname -s)" in
    Darwin) host=darwin-x86_64 ;;
    Linux) host=linux-x86_64 ;;
    *) echo "Build on macOS or Linux with Android NDK r28c." >&2; exit 2 ;;
esac

toolchain="$ndk/toolchains/llvm/prebuilt/$host/bin"
build_root=$(mktemp -d)
trap 'rm -rf "$build_root"' EXIT
output="$project/app/src/main/jniLibs"
decoders="aac,mp3,mp2,mp1,ac3,eac3,truehd,mlp,dca,vorbis,opus,amrnb,amrwb,flac,alac,pcm_mulaw,pcm_alaw"

build_abi() (
    abi=$1
    arch=$2
    target=$3
    mkdir "$build_root/$abi"
    cd "$build_root/$abi"
    "$source_dir/configure" \
        --prefix="$PWD/install" --arch="$arch" --target-os=android --enable-cross-compile \
        --cc="$toolchain/${target}26-clang" --cxx="$toolchain/${target}26-clang++" \
        --ar="$toolchain/llvm-ar" --nm="$toolchain/llvm-nm" \
        --ranlib="$toolchain/llvm-ranlib" --strip="$toolchain/llvm-strip" \
        --enable-static --disable-shared --enable-pic \
        --disable-autodetect --disable-network --disable-asm \
        --disable-gpl --disable-nonfree --disable-doc --disable-programs --disable-everything \
        --disable-avdevice --disable-avformat --disable-avfilter --disable-swscale \
        --disable-symver --enable-swresample --enable-decoder="$decoders"
    make -j"${FFMPEG_BUILD_JOBS:-2}" libavcodec/libavcodec.a libswresample/libswresample.a libavutil/libavutil.a install-headers
    "$toolchain/${target}26-clang++" -std=c++11 -O2 -fPIC -shared -static-libstdc++ \
        -Wl,--no-undefined,--exclude-libs,ALL,-z,max-page-size=16384 \
        -I"$PWD/install/include" \
        "$here/ffmpeg_jni.cc" libswresample/libswresample.a libavcodec/libavcodec.a \
        libavutil/libavutil.a -landroid -llog -lm -o libffmpegJNI.so
    "$toolchain/llvm-strip" --strip-unneeded libffmpegJNI.so
)

build_abi arm64-v8a aarch64 aarch64-linux-android >"$build_root/arm64-v8a.log" 2>&1 &
arm64=$!
build_abi armeabi-v7a arm armv7a-linux-androideabi >"$build_root/armeabi-v7a.log" 2>&1 &
arm=$!
build_abi x86_64 x86_64 x86_64-linux-android >"$build_root/x86_64.log" 2>&1 &
x64=$!
build_abi x86 x86 i686-linux-android >"$build_root/x86.log" 2>&1 &
x86=$!
failed=0
for pid in "$arm64" "$arm" "$x64" "$x86"; do
    wait "$pid" || failed=1
done
if [[ $failed -ne 0 ]]; then
    for log in "$build_root"/*.log; do tail -n 25 "$log" >&2; done
    exit 1
fi
for abi in arm64-v8a armeabi-v7a x86_64 x86; do
    mkdir -p "$output/$abi"
    cp "$build_root/$abi/libffmpegJNI.so" "$output/$abi/"
done
