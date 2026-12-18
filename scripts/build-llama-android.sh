#!/usr/bin/env bash
# Cross-compile llama.cpp (with mtmd) and a static OpenCL ICD loader for arm64-v8a.
# Hexagon is left off unless HEXAGON_SDK_ROOT is set and GGML_HEXAGON can be configured.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$ROOT/native"
exec 9>"$ROOT/native/build.lock"
flock 9

LLAMA_REV="5dc06f60e3f02e04ff3a571343f91a11529229d3"
HEADERS_REV="7bb4d0f409b4f8087e1a978f67f508d6fe9f2e7f"
LOADER_REV="4b6bc7b2b787d5f706287d19f081346a63205c55"

if [[ -n "${ANDROID_NDK_HOME:-}" && -d "${ANDROID_NDK_HOME}" ]]; then
  NDK="${ANDROID_NDK_HOME}"
elif [[ -n "${ANDROID_HOME:-}" && -d "${ANDROID_HOME}/ndk/27.2.12479018" ]]; then
  NDK="${ANDROID_HOME}/ndk/27.2.12479018"
elif [[ -d "${HOME}/android-sdk/ndk/27.2.12479018" ]]; then
  NDK="${HOME}/android-sdk/ndk/27.2.12479018"
elif [[ -d "/home/ubuntu/android-sdk/ndk/27.2.12479018" ]]; then
  NDK="/home/ubuntu/android-sdk/ndk/27.2.12479018"
else
  echo "NDK 27.2.12479018 was not found." >&2
  exit 1
fi

CLANG="${NDK}/toolchains/llvm/prebuilt/linux-x86_64/bin/clang"
TOOLCHAIN="${NDK}/build/cmake/android.toolchain.cmake"
PREFIX="${ROOT}/native/llama-android"
OCL_PREFIX="${ROOT}/native/opencl-android"
LLAMA_SRC="${ROOT}/third_party/llama.cpp"
HEADERS_SRC="${ROOT}/third_party/OpenCL-Headers"
LOADER_SRC="${ROOT}/third_party/OpenCL-ICD-Loader"
LLAMA_BUILD="${ROOT}/native/llama-build"
OCL_BUILD="${ROOT}/native/opencl-build"

ensure_repo() {
  local dir="$1" url="$2" rev="$3"
  if [[ ! -d "${dir}/.git" ]]; then
    git clone --filter=blob:none "${url}" "${dir}"
  fi
  local head
  head="$(git -C "${dir}" rev-parse HEAD)"
  if [[ "${head}" != "${rev}" ]]; then
    git -C "${dir}" fetch --depth 1 origin "${rev}"
    git -C "${dir}" checkout --detach "${rev}"
  fi
}

ensure_repo "${LLAMA_SRC}" "https://github.com/ggml-org/llama.cpp.git" "${LLAMA_REV}"
ensure_repo "${HEADERS_SRC}" "https://github.com/KhronosGroup/OpenCL-Headers.git" "${HEADERS_REV}"
ensure_repo "${LOADER_SRC}" "https://github.com/KhronosGroup/OpenCL-ICD-Loader.git" "${LOADER_REV}"

pick_arch() {
  echo 'int main(void){return 0;}' | "${CLANG}" --target=aarch64-linux-android31 -march="$1" -x c - -c -o /tmp/vox-march.o >/dev/null 2>&1
}

ARCH=""
if pick_arch "armv9.2-a+dotprod+i8mm"; then
  ARCH="armv9.2-a+dotprod+i8mm"
elif pick_arch "armv8.7-a+dotprod+i8mm"; then
  ARCH="armv8.7-a+dotprod+i8mm"
else
  echo "The NDK clang rejected armv9.2-a and armv8.7-a with dotprod and i8mm." >&2
  exit 1
fi

HEXAGON=0
if [[ -n "${HEXAGON_SDK_ROOT:-}" && -d "${HEXAGON_SDK_ROOT}" ]]; then
  HEXAGON=1
fi

STAMP="${PREFIX}/BUILD_INFO"
if [[ -f "${STAMP}" && -f "${PREFIX}/lib/libllama.a" && -f "${PREFIX}/lib/libmtmd.a" && -f "${PREFIX}/lib/libggml-opencl.a" && -f "${PREFIX}/lib/libOpenCL.a" && -f "${PREFIX}/lib/libvendor-wuffs.a" && -f "${PREFIX}/lib/libvendor-hash.a" ]]; then
  if grep -q "commit=${LLAMA_REV}" "${STAMP}" && grep -q "arch=${ARCH}" "${STAMP}" && grep -q "hexagon=${HEXAGON}" "${STAMP}"; then
    echo "llama.cpp Android libraries are already built (${ARCH})."
    exit 0
  fi
fi

command -v cmake >/dev/null
command -v ninja >/dev/null

cmake -S "${LOADER_SRC}" -B "${OCL_BUILD}" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="${TOOLCHAIN}" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-31 \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DOPENCL_ICD_LOADER_BUILD_SHARED_LIBS=OFF \
  -DOPENCL_ICD_LOADER_HEADERS_DIR="${HEADERS_SRC}" \
  -DCMAKE_INSTALL_PREFIX="${OCL_PREFIX}"

cmake --build "${OCL_BUILD}" --parallel 2
cmake --install "${OCL_BUILD}"

OCL_LIB="$(find "${OCL_PREFIX}" -name 'libOpenCL.a' -print -quit)"
if [[ -z "${OCL_LIB}" ]]; then
  echo "Static OpenCL ICD loader was not installed." >&2
  exit 1
fi

cmake -S "${LLAMA_SRC}" -B "${LLAMA_BUILD}" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="${TOOLCHAIN}" \
  -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-31 \
  -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DBUILD_SHARED_LIBS=OFF \
  -DGGML_NATIVE=OFF \
  -DGGML_CPU_ARM_ARCH="${ARCH}" \
  -DGGML_OPENMP=OFF \
  -DGGML_OPENCL=ON \
  -DGGML_OPENCL_EMBED_KERNELS=ON \
  -DGGML_OPENCL_USE_ADRENO_KERNELS=ON \
  -DGGML_OPENCL_USE_ADRENO_BIN_KERNELS=ON \
  -DGGML_OPENCL_ADRENO_BIN_KERNELS_FETCH=ON \
  -DGGML_HEXAGON=$([ "${HEXAGON}" = 1 ] && echo ON || echo OFF) \
  -DGGML_HEXAGON_STUB=OFF \
  -DGGML_BACKEND_DL=OFF \
  -DLLAMA_BUILD_COMMON=OFF \
  -DLLAMA_OPENSSL=OFF \
  -DLLAMA_BUILD_TESTS=OFF \
  -DLLAMA_BUILD_TOOLS=OFF \
  -DLLAMA_BUILD_EXAMPLES=OFF \
  -DLLAMA_BUILD_SERVER=OFF \
  -DLLAMA_BUILD_APP=OFF \
  -DLLAMA_BUILD_MTMD=ON \
  -DLLAMA_SUBPROCESS=OFF \
  -DOpenCL_INCLUDE_DIR="${HEADERS_SRC}" \
  -DOpenCL_LIBRARY="${OCL_LIB}"

cmake --build "${LLAMA_BUILD}" --target llama mtmd --parallel 2

mkdir -p "${PREFIX}/lib" "${PREFIX}/include/mtmd"
rm -f "${PREFIX}/lib/"*.a
cp -f "${OCL_LIB}" "${PREFIX}/lib/libOpenCL.a"

copy_named() {
  local name="$1"
  local found
  found="$(find "${LLAMA_BUILD}" -path '*/CMakeFiles/*' -prune -o -name "${name}" -print | head -n 1)"
  if [[ -z "${found}" ]]; then
    echo "Missing ${name} under ${LLAMA_BUILD}" >&2
    find "${LLAMA_BUILD}" -name '*.a' -print >&2 || true
    exit 1
  fi
  cp -f "${found}" "${PREFIX}/lib/${name}"
}

copy_named libllama.a
copy_named libmtmd.a
copy_named libggml.a
copy_named libggml-base.a
copy_named libggml-cpu.a
copy_named libggml-opencl.a
copy_named libvendor-wuffs.a
copy_named libvendor-hash.a

rm -rf "${PREFIX}/include"
mkdir -p "${PREFIX}/include/mtmd"
cp -a "${LLAMA_SRC}/include/." "${PREFIX}/include/"
cp -a "${LLAMA_SRC}/ggml/include/." "${PREFIX}/include/"
cp -f "${LLAMA_SRC}/tools/mtmd/mtmd.h" "${PREFIX}/include/mtmd/mtmd.h"
cp -f "${LLAMA_SRC}/tools/mtmd/mtmd-helper.h" "${PREFIX}/include/mtmd/mtmd-helper.h"

ADRENO="$(find "${LLAMA_BUILD}" -name 'libadreno-opencl-kernels.so' -print -quit || true)"
ADRENO_FLAG=0
if [[ -n "${ADRENO}" ]]; then
  mkdir -p "${ROOT}/app/src/main/jniLibs/arm64-v8a"
  cp -f "${ADRENO}" "${ROOT}/app/src/main/jniLibs/arm64-v8a/libadreno-opencl-kernels.so"
  ADRENO_FLAG=1
fi

cat > "${STAMP}" <<EOF
commit=${LLAMA_REV}
arch=${ARCH}
opencl=1
hexagon=${HEXAGON}
adreno_kernels=${ADRENO_FLAG}
ndk=27.2.12479018
EOF

echo "Built llama.cpp ${LLAMA_REV} for ${ARCH}. OpenCL=1 Hexagon=${HEXAGON} AdrenoKernels=${ADRENO_FLAG}"
