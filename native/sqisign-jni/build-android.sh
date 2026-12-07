#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
JNI_LIBS_DIR="${PROJECT_ROOT}/app/src/main/jniLibs"
HOST_LIBS_DIR="${PROJECT_ROOT}/native/host-libs"

ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/home/barry/Android/Sdk}}"
NDK_DIR="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
if [[ -z "${NDK_DIR}" ]]; then
    # Prefer NDK 27, fall back to latest installed
    if [[ -d "${ANDROID_SDK}/ndk/27.0.12077973" ]]; then
        NDK_DIR="${ANDROID_SDK}/ndk/27.0.12077973"
    else
        NDK_DIR="$(ls -d "${ANDROID_SDK}"/ndk/* 2>/dev/null | sort -V | tail -n 1)"
    fi
fi

if [[ ! -d "${NDK_DIR}" ]]; then
    echo "ERROR: Android NDK not found under ${ANDROID_SDK}/ndk" >&2
    exit 1
fi

TOOLCHAIN_BIN="${NDK_DIR}/toolchains/llvm/prebuilt/linux-x86_64/bin"
API_LEVEL=26

echo "Using Android NDK: ${NDK_DIR}"
cd "${SCRIPT_DIR}"

build_android_target() {
    local rust_target="$1"
    local abi="$2"
    local clang_prefix="$3"
    local env_target
    env_target="$(echo "${rust_target}" | tr '[:lower:]-' '[:upper:]_')"

    local cc="${TOOLCHAIN_BIN}/${clang_prefix}${API_LEVEL}-clang"
    local ar="${TOOLCHAIN_BIN}/llvm-ar"

    echo "==> Building libscruple_sqisign.so for ${abi} (${rust_target})"
    env \
        "CC_${rust_target//-/_}=${cc}" \
        "AR_${rust_target//-/_}=${ar}" \
        "CARGO_TARGET_${env_target}_LINKER=${cc}" \
        "CARGO_TARGET_${env_target}_AR=${ar}" \
        "RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384" \
        cargo build --release --target "${rust_target}"

    mkdir -p "${JNI_LIBS_DIR}/${abi}"
    cp "target/${rust_target}/release/libscruple_sqisign.so" "${JNI_LIBS_DIR}/${abi}/libscruple_sqisign.so"
}

# Build Android ABIs (arm64-v8a, armeabi-v7a, x86_64)
build_android_target "aarch64-linux-android" "arm64-v8a" "aarch64-linux-android"
build_android_target "armv7-linux-androideabi" "armeabi-v7a" "armv7a-linux-androideabi"
build_android_target "x86_64-linux-android" "x86_64" "x86_64-linux-android"

# Build host Linux x86_64 library for JVM unit tests
echo "==> Building host Linux x86_64 libscruple_sqisign.so for JVM unit tests"
cargo build --release --target x86_64-unknown-linux-gnu
mkdir -p "${HOST_LIBS_DIR}"
cp "target/x86_64-unknown-linux-gnu/release/libscruple_sqisign.so" "${HOST_LIBS_DIR}/libscruple_sqisign.so"

echo "==> Done! Built libraries:"
ls -lh \
    "${JNI_LIBS_DIR}/arm64-v8a/libscruple_sqisign.so" \
    "${JNI_LIBS_DIR}/armeabi-v7a/libscruple_sqisign.so" \
    "${JNI_LIBS_DIR}/x86_64/libscruple_sqisign.so" \
    "${HOST_LIBS_DIR}/libscruple_sqisign.so"
