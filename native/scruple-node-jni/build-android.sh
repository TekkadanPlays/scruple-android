#!/usr/bin/env bash
set -euo pipefail

# Builds libscruple_node.so (embedded Scruple Rust full node) for Android ABIs
# (arm64-v8a, x86_64, armeabi-v7a) and host Linux x86_64.
#
# By default, Cargo fetches the `scruple` crate directly from GitHub
# (https://github.com/TekkadanPlays/scruple.git, branch `custom/visualizer-and-miner-opt`), so this repo
# builds standalone without requiring a sibling checkout.
#
# For local node development, override with a local checkout:
#   SCRUPLE_LOCAL_PATH=/path/to/scruple ./native/scruple-node-jni/build-android.sh

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"
JNI_LIBS_DIR="${PROJECT_ROOT}/app/src/main/jniLibs"
HOST_LIBS_DIR="${PROJECT_ROOT}/native/host-libs"

ANDROID_SDK="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-/home/barry/Android/Sdk}}"
NDK_DIR="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
if [[ -z "${NDK_DIR}" ]]; then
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

CARGO_EXTRA_ARGS=()
if [[ -n "${SCRUPLE_LOCAL_PATH:-}" ]]; then
    ABS_LOCAL_PATH="$(cd "${SCRUPLE_LOCAL_PATH}" && pwd)"
    echo "Overriding scruple git dependency with local path: ${ABS_LOCAL_PATH}"
    CARGO_EXTRA_ARGS+=(--config "patch.\"https://github.com/TekkadanPlays/scruple.git\".scruple.path=\"${ABS_LOCAL_PATH}\"")
fi

# Use git CLI for Cargo git fetches so public HTTPS and local git credential helpers both work.
export CARGO_NET_GIT_FETCH_WITH_CLI="${CARGO_NET_GIT_FETCH_WITH_CLI:-true}"

echo "Using Android NDK: ${NDK_DIR}"
cd "${SCRIPT_DIR}"

build_android_target() {
    local rust_target="$1"
    local abi="$2"
    local clang_prefix="$3"
    local env_target
    env_target="$(echo "${rust_target}" | tr '[:lower:]-' '[:upper:]_')"

    local cc="${TOOLCHAIN_BIN}/${clang_prefix}${API_LEVEL}-clang"
    local cxx="${TOOLCHAIN_BIN}/${clang_prefix}${API_LEVEL}-clang++"
    local ar="${TOOLCHAIN_BIN}/llvm-ar"

    echo "==> Building libscruple_node.so for ${abi} (${rust_target})"
    env \
        "ANDROID_NDK_HOME=${NDK_DIR}" \
        "CC_${rust_target//-/_}=${cc}" \
        "CXX_${rust_target//-/_}=${cxx}" \
        "AR_${rust_target//-/_}=${ar}" \
        "CARGO_TARGET_${env_target}_LINKER=${cc}" \
        "CARGO_TARGET_${env_target}_AR=${ar}" \
        "RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384" \
        cargo build --release --target "${rust_target}" "${CARGO_EXTRA_ARGS[@]}"

    mkdir -p "${JNI_LIBS_DIR}/${abi}"
    cp "target/${rust_target}/release/libscruple_node.so" "${JNI_LIBS_DIR}/${abi}/libscruple_node.so"
}

# Build Android ABIs (arm64-v8a, x86_64, armeabi-v7a)
build_android_target "aarch64-linux-android" "arm64-v8a" "aarch64-linux-android"
build_android_target "x86_64-linux-android" "x86_64" "x86_64-linux-android"
build_android_target "armv7-linux-androideabi" "armeabi-v7a" "armv7a-linux-androideabi"

# Build host Linux x86_64 library for JVM unit tests
echo "==> Building host Linux x86_64 libscruple_node.so for JVM unit tests"
cargo build --release --target x86_64-unknown-linux-gnu "${CARGO_EXTRA_ARGS[@]}"
mkdir -p "${HOST_LIBS_DIR}"
cp "target/x86_64-unknown-linux-gnu/release/libscruple_node.so" "${HOST_LIBS_DIR}/libscruple_node.so"

echo "==> Done! Built libscruple_node.so libraries:"
ls -lh \
    "${JNI_LIBS_DIR}/arm64-v8a/libscruple_node.so" \
    "${JNI_LIBS_DIR}/x86_64/libscruple_node.so" \
    "${JNI_LIBS_DIR}/armeabi-v7a/libscruple_node.so" \
    "${HOST_LIBS_DIR}/libscruple_node.so"
