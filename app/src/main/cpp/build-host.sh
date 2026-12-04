#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "${SCRIPT_DIR}/../../../.." && pwd)"
BUILD_DIR="${PROJECT_ROOT}/native/build-randomx-host"
HOST_LIBS_DIR="${PROJECT_ROOT}/native/host-libs"

export JAVA_HOME="${JAVA_HOME:-/home/barry/development/jdk-17}"

echo "==> Configuring & building host Linux x86_64 libscruple_randomx.so (JAVA_HOME=${JAVA_HOME})"
cmake -S "${SCRIPT_DIR}" -B "${BUILD_DIR}" -DCMAKE_BUILD_TYPE=Release
cmake --build "${BUILD_DIR}" --target scruple_randomx --parallel "$(nproc)"

mkdir -p "${HOST_LIBS_DIR}"
cp "${BUILD_DIR}/libscruple_randomx.so" "${HOST_LIBS_DIR}/libscruple_randomx.so"

echo "==> Done! Built host RandomX library:"
ls -lh "${HOST_LIBS_DIR}/libscruple_randomx.so"
