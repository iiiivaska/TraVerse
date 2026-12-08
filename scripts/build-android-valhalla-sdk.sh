#!/usr/bin/env bash
set -euo pipefail

# Reproducible static Android Valhalla 3.9.3 SDK builder (arm64-v8a, NDK r28, c++_static).
# Produces:
#   <output>/lib/libvalhalla.a
#   <output>/lib/libprotobuf-lite.a
#   <output>/lib/liblz4.a
#   <output>/include/{valhalla,google,boost,...}
#   <output>/lib/cmake/Valhalla/ValhallaConfig.cmake
#   <output>/lib/cmake/Valhalla/ValhallaConfigVersion.cmake
#   <output>/SDK_MANIFEST.json

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

VALHALLA_VERSION="3.9.3"
VALHALLA_COMMIT="5c7f918e61306521d79cc4496d40c19c5305fa4b"
PROTOBUF_VERSION="3.21.12"
PROTOBUF_TAG="v21.12"
PROTOBUF_SHA256="4eab9b524aa5913c6fffb20b2a8abf5ef7f95a80bc0701f3a6dbb4c607f73460"
LZ4_VERSION="1.10.0"
LZ4_SHA256="537512904744b35e232912055ccf8ec66d768639ff3abe5788d90d792ec5f48b"
BOOST_VERSION="1.87.0"
BOOST_SHA256="3abd7a51118a5dd74673b25e0a3f0a4ab1752d8d618f4b8cea84a603aeecc680"

ANDROID_NDK_REQUIRED="28.0.13004108"
ANDROID_ABI="arm64-v8a"
ANDROID_PLATFORM="android-28"
ANDROID_STL="c++_static"
SDK_SCHEMA_VERSION="1"

DEFAULT_SDK_SUBDIR="${VALHALLA_VERSION}-ndk28-${ANDROID_ABI}"
OUTPUT_DIR="${TRAVERSE_ANDROID_VALHALLA_SDK_DIR:-${HOME}/.cache/traverse/android-valhalla-sdk/${DEFAULT_SDK_SUBDIR}}"
DOWNLOAD_DIR="${HOME}/.cache/traverse/android-valhalla-sdk/downloads"
WORK_DIR="${TRAVERSE_ANDROID_VALHALLA_WORK_DIR:-${HOME}/.cache/traverse/android-valhalla-sdk/work}"
FORCE_REBUILD=0
VERIFY_ONLY=0
PRINT_CACHE_KEY=0
CLEAN_WORK_DIR=0

usage() {
    cat <<EOF
Usage: $(basename "$0") [options]

Options:
  --output-dir <dir>    Target SDK install prefix (default: ${OUTPUT_DIR})
  --download-dir <dir>  Download cache directory (default: ${DOWNLOAD_DIR})
  --work-dir <dir>      Scratch build directory (default: ${WORK_DIR})
  --force               Force rebuild even if output SDK is already valid
  --clean-work-dir      Remove scratch work directory after verified install
  --verify-only         Verify an existing SDK installation and exit
  --print-cache-key     Print deterministic cache key and exit
  -h, --help            Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        --output-dir) OUTPUT_DIR="$2"; shift 2 ;;
        --download-dir) DOWNLOAD_DIR="$2"; shift 2 ;;
        --work-dir) WORK_DIR="$2"; shift 2 ;;
        --force) FORCE_REBUILD=1; shift ;;
        --clean-work-dir) CLEAN_WORK_DIR=1; shift ;;
        --verify-only) VERIFY_ONLY=1; shift ;;
        --print-cache-key) PRINT_CACHE_KEY=1; shift ;;
        -h|--help) usage; exit 0 ;;
        *) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
    esac
done

sha256_file() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    else
        shasum -a 256 "$1" | awk '{print $1}'
    fi
}

compute_cache_key() {
    local script_hash deps_hash combined
    script_hash="$(sha256_file "${BASH_SOURCE[0]}")"
    deps_hash="$(sha256_file "${REPO_ROOT}/cmake/deps.lock.cmake")"
    combined="$(printf '%s:%s:%s:%s:%s:%s:%s:%s' \
        "${SDK_SCHEMA_VERSION}" "${VALHALLA_VERSION}" "${PROTOBUF_VERSION}" "${LZ4_VERSION}" \
        "${BOOST_VERSION}" "${ANDROID_NDK_REQUIRED}" "${script_hash}" "${deps_hash}" \
        | python3 -c 'import hashlib, sys; print(hashlib.sha256(sys.stdin.read().encode()).hexdigest()[:16])')"
    printf 'android-valhalla-sdk-v%s-%s-ndk28-%s-%s\n' \
        "${SDK_SCHEMA_VERSION}" "${VALHALLA_VERSION}" "${ANDROID_ABI}" "${combined}"
}

if [[ "${PRINT_CACHE_KEY}" -eq 1 ]]; then
    compute_cache_key
    exit 0
fi

verify_sdk_dir() {
    local sdk_dir="$1"
    local expected_cache_key
    expected_cache_key="$(compute_cache_key)"
    python3 - "${sdk_dir}" "${VALHALLA_VERSION}" "${ANDROID_NDK_REQUIRED}" "${ANDROID_ABI}" "${ANDROID_STL}" "${expected_cache_key}" <<'PY'
import hashlib
import json
import sys
from pathlib import Path

sdk_dir = Path(sys.argv[1])
exp_valhalla, exp_ndk, exp_abi, exp_stl, exp_cache_key = sys.argv[2:7]
manifest_path = sdk_dir / "SDK_MANIFEST.json"
if not manifest_path.is_file():
    sys.exit(f"Missing SDK_MANIFEST.json in {sdk_dir}")

data = json.loads(manifest_path.read_text(encoding="utf-8"))
for key, expected in (
    ("cache_key", exp_cache_key),
    ("valhalla_version", exp_valhalla),
    ("android_ndk_version", exp_ndk),
    ("android_abi", exp_abi),
    ("android_stl", exp_stl),
):
    if data.get(key) != expected:
        sys.exit(f"SDK_MANIFEST mismatch for {key}: got {data.get(key)!r}, expected {expected!r}")

required_files = [
    "lib/libvalhalla.a",
    "lib/libprotobuf-lite.a",
    "lib/liblz4.a",
    "lib/cmake/Valhalla/ValhallaConfig.cmake",
    "lib/cmake/Valhalla/ValhallaConfigVersion.cmake",
    "include/valhalla/tyr/actor.h",
    "include/valhalla/valhalla.h",
    "include/valhalla/exceptions.h",
    "include/valhalla/midgard/logging.h",
    "include/boost/property_tree/json_parser.hpp",
]
for rel in required_files:
    if not (sdk_dir / rel).is_file():
        sys.exit(f"Missing required SDK artifact: {sdk_dir / rel}")

archives = data.get("archives", {})
for rel in ("lib/libvalhalla.a", "lib/libprotobuf-lite.a", "lib/liblz4.a"):
    expected_sha = archives.get(rel, {}).get("sha256")
    if not expected_sha:
        sys.exit(f"Missing SHA-256 for {rel} in SDK_MANIFEST.json")
    actual_sha = hashlib.sha256((sdk_dir / rel).read_bytes()).hexdigest()
    if actual_sha != expected_sha:
        sys.exit(f"SHA-256 mismatch for {rel}: got {actual_sha}, expected {expected_sha}")

print(f"Android Valhalla SDK verified: {sdk_dir} (Valhalla {exp_valhalla}, NDK {exp_ndk}, {exp_abi}, {exp_stl})")
PY
}

if [[ "${VERIFY_ONLY}" -eq 1 ]]; then
    verify_sdk_dir "${OUTPUT_DIR}"
    exit 0
fi

if [[ "${FORCE_REBUILD}" -eq 0 ]] && [[ -f "${OUTPUT_DIR}/SDK_MANIFEST.json" ]]; then
    if verify_sdk_dir "${OUTPUT_DIR}" 2>/dev/null; then
        echo "Reusing verified Android Valhalla SDK at ${OUTPUT_DIR}"
        exit 0
    fi
fi

resolve_ndk() {
    local candidates=()
    if [[ -n "${ANDROID_NDK_HOME:-}" ]]; then candidates+=("${ANDROID_NDK_HOME}"); fi
    if [[ -n "${ANDROID_HOME:-}" ]]; then candidates+=("${ANDROID_HOME}/ndk/${ANDROID_NDK_REQUIRED}"); fi
    if [[ -n "${ANDROID_SDK_ROOT:-}" ]]; then candidates+=("${ANDROID_SDK_ROOT}/ndk/${ANDROID_NDK_REQUIRED}"); fi
    candidates+=("${HOME}/Library/Android/sdk/ndk/${ANDROID_NDK_REQUIRED}")
    candidates+=("/usr/local/lib/android/sdk/ndk/${ANDROID_NDK_REQUIRED}")
    for c in "${candidates[@]}"; do
        if [[ -f "${c}/source.properties" ]] && grep -q "Pkg.Revision = ${ANDROID_NDK_REQUIRED}" "${c}/source.properties"; then
            printf '%s\n' "${c}"
            return 0
        fi
    done
    echo "ERROR: Android NDK ${ANDROID_NDK_REQUIRED} not found. Set ANDROID_NDK_HOME or ANDROID_HOME." >&2
    exit 1
}

resolve_ninja() {
    if command -v ninja >/dev/null 2>&1; then
        command -v ninja
        return 0
    fi
    local sdk_roots=("${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "${HOME}/Library/Android/sdk" "/usr/local/lib/android/sdk")
    for root in "${sdk_roots[@]}"; do
        [[ -n "${root}" && -d "${root}/cmake" ]] || continue
        local found
        found="$(find "${root}/cmake" -maxdepth 3 -name ninja -type f 2>/dev/null | sort -r | head -1 || true)"
        if [[ -n "${found}" && -x "${found}" ]]; then
            printf '%s\n' "${found}"
            return 0
        fi
    done
    return 1
}

download_verified() {
    local url="$1"
    local dest="$2"
    local expected_sha="$3"
    mkdir -p "$(dirname "${dest}")"
    if [[ -f "${dest}" ]]; then
        local cur_sha
        cur_sha="$(sha256_file "${dest}")"
        if [[ "${cur_sha}" == "${expected_sha}" ]]; then
            return 0
        fi
        rm -f "${dest}"
    fi
    echo "Downloading $(basename "${dest}")..."
    curl -fsSL --retry 3 --retry-delay 2 -o "${dest}.tmp" "${url}"
    local actual_sha
    actual_sha="$(sha256_file "${dest}.tmp")"
    if [[ "${actual_sha}" != "${expected_sha}" ]]; then
        rm -f "${dest}.tmp"
        echo "ERROR: SHA-256 mismatch for ${url}: got ${actual_sha}, expected ${expected_sha}" >&2
        exit 1
    fi
    mv "${dest}.tmp" "${dest}"
}

ANDROID_NDK_HOME="$(resolve_ndk)"
ANDROID_TOOLCHAIN="${ANDROID_NDK_HOME}/build/cmake/android.toolchain.cmake"
JOBS="$(nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo 4)"

CMAKE_GENERATOR_ARGS=()
if NINJA_BIN="$(resolve_ninja 2>/dev/null)"; then
    CMAKE_GENERATOR_ARGS=(-G Ninja "-DCMAKE_MAKE_PROGRAM=${NINJA_BIN}")
    echo "Using Ninja: ${NINJA_BIN} (jobs=${JOBS})"
else
    echo "Using default CMake generator (jobs=${JOBS})"
fi

echo "Building Android Static Valhalla ${VALHALLA_VERSION} SDK"
echo "  NDK:    ${ANDROID_NDK_HOME} (${ANDROID_NDK_REQUIRED})"
echo "  ABI:    ${ANDROID_ABI} (${ANDROID_PLATFORM}, ${ANDROID_STL})"
echo "  Output: ${OUTPUT_DIR}"

mkdir -p "${DOWNLOAD_DIR}" "${WORK_DIR}"
PROTOBUF_TAR="${DOWNLOAD_DIR}/protobuf-cpp-${PROTOBUF_VERSION}.tar.gz"
LZ4_TAR="${DOWNLOAD_DIR}/lz4-${LZ4_VERSION}.tar.gz"
BOOST_TAR="${DOWNLOAD_DIR}/boost-${BOOST_VERSION}-b2-nodocs.tar.xz"

download_verified "https://github.com/protocolbuffers/protobuf/releases/download/${PROTOBUF_TAG}/protobuf-cpp-${PROTOBUF_VERSION}.tar.gz" \
    "${PROTOBUF_TAR}" "${PROTOBUF_SHA256}"
download_verified "https://github.com/lz4/lz4/archive/refs/tags/v${LZ4_VERSION}.tar.gz" \
    "${LZ4_TAR}" "${LZ4_SHA256}"
download_verified "https://github.com/boostorg/boost/releases/download/boost-${BOOST_VERSION}/boost-${BOOST_VERSION}-b2-nodocs.tar.xz" \
    "${BOOST_TAR}" "${BOOST_SHA256}"

SRC_DIR="${WORK_DIR}/src"
BUILD_DIR="${WORK_DIR}/build"
STAGE_DIR="${WORK_DIR}/stage"
DEPS_DIR="${WORK_DIR}/deps"
SHIM_DIR="${WORK_DIR}/shims"
rm -rf "${BUILD_DIR}" "${STAGE_DIR}" "${DEPS_DIR}" "${SHIM_DIR}"
mkdir -p "${SRC_DIR}" "${BUILD_DIR}" "${STAGE_DIR}" "${DEPS_DIR}" "${SHIM_DIR}"

if [[ ! -d "${SRC_DIR}/protobuf-${PROTOBUF_VERSION}" ]]; then
    tar -xzf "${PROTOBUF_TAR}" -C "${SRC_DIR}"
fi
if [[ ! -d "${SRC_DIR}/lz4-${LZ4_VERSION}" ]]; then
    tar -xzf "${LZ4_TAR}" -C "${SRC_DIR}"
fi
if [[ ! -d "${SRC_DIR}/boost-${BOOST_VERSION}/boost" ]]; then
    tar -xJf "${BOOST_TAR}" -C "${SRC_DIR}" "boost-${BOOST_VERSION}/boost"
fi

VALHALLA_SRC="${SRC_DIR}/valhalla-${VALHALLA_VERSION}"
if [[ ! -f "${VALHALLA_SRC}/.traverse-checkout-ok" ]]; then
    rm -rf "${VALHALLA_SRC}"
    git clone --depth 1 --branch "${VALHALLA_VERSION}" https://github.com/valhalla/valhalla.git "${VALHALLA_SRC}"
    ACTUAL_COMMIT="$(git -C "${VALHALLA_SRC}" rev-parse HEAD)"
    if [[ "${ACTUAL_COMMIT}" != "${VALHALLA_COMMIT}" ]]; then
        echo "ERROR: Valhalla ${VALHALLA_VERSION} commit mismatch: got ${ACTUAL_COMMIT}, expected ${VALHALLA_COMMIT}" >&2
        exit 1
    fi
    git -C "${VALHALLA_SRC}" submodule update --init --depth 1 \
        third_party/rapidjson \
        third_party/date \
        third_party/tz \
        third_party/unordered_dense \
        third_party/cpp-statsd-client \
        third_party/flatbush \
        third_party/protozero \
        third_party/vtzero \
        third_party/libosmium \
        third_party/microtar \
        third_party/cxxopts
    touch "${VALHALLA_SRC}/.traverse-checkout-ok"
fi

# 1. Build host protoc (matching exact Protobuf 3.21.12 runtime version)
echo "==> [1/4] Building host protoc ${PROTOBUF_VERSION}..."
HOST_PROTOC_BUILD="${BUILD_DIR}/protobuf-host"
cmake -S "${SRC_DIR}/protobuf-${PROTOBUF_VERSION}" -B "${HOST_PROTOC_BUILD}" \
    "${CMAKE_GENERATOR_ARGS[@]}" \
    -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_CXX_STANDARD=17 \
    -Dprotobuf_BUILD_TESTS=OFF \
    -Dprotobuf_BUILD_EXAMPLES=OFF \
    -Dprotobuf_BUILD_CONFORMANCE=OFF \
    -Dprotobuf_BUILD_SHARED_LIBS=OFF \
    -Dprotobuf_WITH_ZLIB=OFF
cmake --build "${HOST_PROTOC_BUILD}" --target protoc -j "${JOBS}"
HOST_PROTOC="${HOST_PROTOC_BUILD}/protoc"
if [[ ! -x "${HOST_PROTOC}" ]]; then
    HOST_PROTOC="$(find "${HOST_PROTOC_BUILD}" -maxdepth 2 -name 'protoc' -type f | head -1)"
fi
test -x "${HOST_PROTOC}"

# INVARIANT: Match ADR-005 §3.1 unified toolchain flags (NDK r28, c++_static, hidden visibility, 16 KB ELF, zero host path leaks).
PREFIX_MAP_FLAGS="-ffile-prefix-map=${WORK_DIR}=/valhalla-work -ffile-prefix-map=${OUTPUT_DIR}=/valhalla-sdk"
COMMON_C_FLAGS="-O2 -g0 -fPIC -fvisibility=hidden -ffunction-sections -fdata-sections ${PREFIX_MAP_FLAGS}"
COMMON_CXX_FLAGS="-O2 -g0 -fPIC -fvisibility=hidden -fvisibility-inlines-hidden -ffunction-sections -fdata-sections -fexceptions -frtti -Wno-deprecated-builtins ${PREFIX_MAP_FLAGS}"

ANDROID_CMAKE_BASE=(
    "${CMAKE_GENERATOR_ARGS[@]}"
    "-DCMAKE_TOOLCHAIN_FILE=${ANDROID_TOOLCHAIN}"
    "-DANDROID_ABI=${ANDROID_ABI}"
    "-DANDROID_PLATFORM=${ANDROID_PLATFORM}"
    "-DANDROID_STL=${ANDROID_STL}"
    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
    "-DCMAKE_BUILD_TYPE=Release"
    "-DCMAKE_POLICY_VERSION_MINIMUM=3.5"
    "-DCMAKE_POSITION_INDEPENDENT_CODE=ON"
    "-DCMAKE_C_VISIBILITY_PRESET=hidden"
    "-DCMAKE_CXX_VISIBILITY_PRESET=hidden"
    "-DCMAKE_VISIBILITY_INLINES_HIDDEN=ON"
    "-DCMAKE_C_FLAGS=${COMMON_C_FLAGS}"
    "-DCMAKE_CXX_FLAGS=${COMMON_CXX_FLAGS}"
)

# 2. Build Android arm64-v8a libprotobuf-lite.a
echo "==> [2/4] Building Android ${ANDROID_ABI} libprotobuf-lite.a (${PROTOBUF_VERSION})..."
cmake -S "${SRC_DIR}/protobuf-${PROTOBUF_VERSION}" -B "${BUILD_DIR}/protobuf-android" \
    "${ANDROID_CMAKE_BASE[@]}" \
    -DCMAKE_CXX_STANDARD=17 \
    -DCMAKE_INSTALL_PREFIX="${DEPS_DIR}/protobuf" \
    -Dprotobuf_BUILD_TESTS=OFF \
    -Dprotobuf_BUILD_EXAMPLES=OFF \
    -Dprotobuf_BUILD_CONFORMANCE=OFF \
    -Dprotobuf_BUILD_PROTOC_BINARIES=OFF \
    -Dprotobuf_BUILD_LIBPROTOC=OFF \
    -Dprotobuf_BUILD_SHARED_LIBS=OFF \
    -Dprotobuf_WITH_ZLIB=OFF
cmake --build "${BUILD_DIR}/protobuf-android" --target libprotobuf-lite -j "${JOBS}"
mkdir -p "${DEPS_DIR}/protobuf/lib" "${DEPS_DIR}/protobuf/include"
cp "${BUILD_DIR}/protobuf-android/libprotobuf-lite.a" "${DEPS_DIR}/protobuf/lib/libprotobuf-lite.a"
(cd "${SRC_DIR}/protobuf-${PROTOBUF_VERSION}/src" && find google -name '*.h' -o -name '*.inc' | while IFS= read -r f; do
    mkdir -p "${DEPS_DIR}/protobuf/include/$(dirname "${f}")"
    cp "${f}" "${DEPS_DIR}/protobuf/include/${f}"
done)

# 3. Build Android arm64-v8a liblz4.a
echo "==> [3/4] Building Android ${ANDROID_ABI} liblz4.a (${LZ4_VERSION})..."
cmake -S "${SRC_DIR}/lz4-${LZ4_VERSION}/build/cmake" -B "${BUILD_DIR}/lz4-android" \
    "${ANDROID_CMAKE_BASE[@]}" \
    -DCMAKE_INSTALL_PREFIX="${DEPS_DIR}/lz4" \
    -DBUILD_SHARED_LIBS=OFF \
    -DBUILD_STATIC_LIBS=ON \
    -DLZ4_BUILD_CLI=OFF \
    -DLZ4_BUILD_LEGACY_LZ4C=OFF
cmake --build "${BUILD_DIR}/lz4-android" -j "${JOBS}"
cmake --install "${BUILD_DIR}/lz4-android"

# Create isolated cross-compile shims (pkg-config, Boost, Protobuf) to prevent host pollution.
mkdir -p "${SHIM_DIR}/bin" "${SHIM_DIR}/cmake/Boost" "${SHIM_DIR}/cmake/Protobuf"

cat > "${SHIM_DIR}/bin/pkg-config" <<EOF
#!/usr/bin/env bash
set -euo pipefail
mode=""
pkg=""
for arg in "\$@"; do
    case "\$arg" in
        --version) echo "0.29.2"; exit 0 ;;
        --exists) mode="exists" ;;
        --modversion) mode="modversion" ;;
        --cflags|--cflags-only-I) mode="cflags" ;;
        --libs|--libs-only-l|--libs-only-L|--libs-only-other) mode="libs" ;;
        --variable=*) mode="\${arg}" ;;
        --*) ;;
        *) pkg="\${arg}" ;;
    esac
done
pkg="\${pkg%%[>=<]*}"
case "\$pkg" in
    zlib)
        case "\$mode" in
            exists) exit 0 ;;
            modversion) echo "1.3.1" ;;
            cflags) echo "" ;;
            libs) echo "-lz" ;;
            *) echo "" ;;
        esac
        ;;
    liblz4)
        case "\$mode" in
            exists) exit 0 ;;
            modversion) echo "${LZ4_VERSION}" ;;
            cflags) echo "-I${DEPS_DIR}/lz4/include" ;;
            libs) echo "${DEPS_DIR}/lz4/lib/liblz4.a" ;;
            *) echo "" ;;
        esac
        ;;
    *)
        exit 1
        ;;
esac
EOF
chmod +x "${SHIM_DIR}/bin/pkg-config"

cat > "${SHIM_DIR}/cmake/Boost/BoostConfigVersion.cmake" <<EOF
set(PACKAGE_VERSION "${BOOST_VERSION}")
set(PACKAGE_VERSION_COMPATIBLE TRUE)
set(PACKAGE_VERSION_EXACT TRUE)
EOF

cat > "${SHIM_DIR}/cmake/Boost/BoostConfig.cmake" <<EOF
set(Boost_FOUND TRUE)
set(Boost_VERSION "${BOOST_VERSION}")
set(Boost_INCLUDE_DIRS "${SRC_DIR}/boost-${BOOST_VERSION}")
if(NOT TARGET Boost::boost)
    add_library(Boost::boost INTERFACE IMPORTED)
    set_target_properties(Boost::boost PROPERTIES
        INTERFACE_INCLUDE_DIRECTORIES "${SRC_DIR}/boost-${BOOST_VERSION}"
    )
endif()
EOF

cat > "${SHIM_DIR}/cmake/Protobuf/ProtobufConfigVersion.cmake" <<EOF
set(PACKAGE_VERSION "${PROTOBUF_VERSION}")
set(PACKAGE_VERSION_COMPATIBLE TRUE)
set(PACKAGE_VERSION_EXACT TRUE)
EOF

cat > "${SHIM_DIR}/cmake/Protobuf/ProtobufConfig.cmake" <<EOF
set(Protobuf_FOUND TRUE)
set(PROTOBUF_FOUND TRUE)
set(Protobuf_VERSION "${PROTOBUF_VERSION}")
set(Protobuf_INCLUDE_DIRS "${DEPS_DIR}/protobuf/include")
set(PROTOBUF_INCLUDE_DIRS "${DEPS_DIR}/protobuf/include")
set(Protobuf_LIBRARIES "${DEPS_DIR}/protobuf/lib/libprotobuf-lite.a")
set(PROTOBUF_LIBRARIES "${DEPS_DIR}/protobuf/lib/libprotobuf-lite.a")
set(Protobuf_PROTOC_EXECUTABLE "${HOST_PROTOC}")
set(PROTOBUF_PROTOC_EXECUTABLE "${HOST_PROTOC}")

if(NOT TARGET protobuf::protoc)
    add_executable(protobuf::protoc IMPORTED)
    set_target_properties(protobuf::protoc PROPERTIES IMPORTED_LOCATION "${HOST_PROTOC}")
endif()

if(NOT TARGET protobuf::libprotobuf-lite)
    add_library(protobuf::libprotobuf-lite STATIC IMPORTED)
    set_target_properties(protobuf::libprotobuf-lite PROPERTIES
        IMPORTED_LOCATION "${DEPS_DIR}/protobuf/lib/libprotobuf-lite.a"
        INTERFACE_INCLUDE_DIRECTORIES "${DEPS_DIR}/protobuf/include"
    )
endif()

function(protobuf_generate_cpp SRCS HDRS)
    set(\${SRCS})
    set(\${HDRS})
    foreach(FIL \${ARGN})
        get_filename_component(ABS_FIL \${FIL} ABSOLUTE)
        get_filename_component(FIL_WE \${FIL} NAME_WE)
        get_filename_component(FIL_DIR \${ABS_FIL} DIRECTORY)
        set(_pb_cc "\${CMAKE_CURRENT_BINARY_DIR}/\${FIL_WE}.pb.cc")
        set(_pb_h "\${CMAKE_CURRENT_BINARY_DIR}/\${FIL_WE}.pb.h")
        list(APPEND \${SRCS} "\${_pb_cc}")
        list(APPEND \${HDRS} "\${_pb_h}")
        add_custom_command(
            OUTPUT "\${_pb_cc}" "\${_pb_h}"
            COMMAND "${HOST_PROTOC}"
                --cpp_out "\${CMAKE_CURRENT_BINARY_DIR}"
                -I "\${FIL_DIR}"
                "\${ABS_FIL}"
            DEPENDS "\${ABS_FIL}" "${HOST_PROTOC}"
            COMMENT "Running protoc on \${FIL}"
            VERBATIM
        )
    endforeach()
    set_source_files_properties(\${\${SRCS}} \${\${HDRS}} PROPERTIES GENERATED TRUE)
    set(\${SRCS} \${\${SRCS}} PARENT_SCOPE)
    set(\${HDRS} \${\${HDRS}} PARENT_SCOPE)
endfunction()
EOF

# 4. Build Android arm64-v8a libvalhalla.a (embedded tz_alt.cpp, zero external tzdata.tar)
echo "==> [4/4] Building Android ${ANDROID_ABI} libvalhalla.a (${VALHALLA_VERSION})..."
cmake -S "${VALHALLA_SRC}" -B "${BUILD_DIR}/valhalla-android" \
    "${ANDROID_CMAKE_BASE[@]}" \
    -DCMAKE_CXX_STANDARD=20 \
    -DCMAKE_INSTALL_PREFIX="${STAGE_DIR}" \
    -DBUILD_SHARED_LIBS=OFF \
    -DENABLE_TOOLS=OFF \
    -DENABLE_DATA_TOOLS=OFF \
    -DENABLE_PYTHON_BINDINGS=OFF \
    -DENABLE_NODE_BINDINGS=OFF \
    -DENABLE_HTTP=OFF \
    -DENABLE_SERVICES=OFF \
    -DENABLE_TESTS=OFF \
    -DENABLE_BENCHMARKS=OFF \
    -DENABLE_GEOTIFF=OFF \
    -DENABLE_LZ4=ON \
    -DENABLE_SINGLE_FILES_WERROR=OFF \
    -DENABLE_COMPILER_WARNINGS=OFF \
    -DENABLE_CCACHE=OFF \
    -DPKG_CONFIG_EXECUTABLE="${SHIM_DIR}/bin/pkg-config" \
    -DBoost_DIR="${SHIM_DIR}/cmake/Boost" \
    -DProtobuf_DIR="${SHIM_DIR}/cmake/Protobuf"
cmake --build "${BUILD_DIR}/valhalla-android" --target valhalla -j "${JOBS}"
cmake --install "${BUILD_DIR}/valhalla-android" --component development

# Assemble clean, self-contained SDK tree in STAGE_DIR
mkdir -p "${STAGE_DIR}/lib" "${STAGE_DIR}/include" "${STAGE_DIR}/lib/cmake/Valhalla"
cp "${DEPS_DIR}/protobuf/lib/libprotobuf-lite.a" "${STAGE_DIR}/lib/libprotobuf-lite.a"
cp "${DEPS_DIR}/lz4/lib/liblz4.a" "${STAGE_DIR}/lib/liblz4.a"
cp -R "${DEPS_DIR}/protobuf/include/google" "${STAGE_DIR}/include/"
cp -R "${VALHALLA_SRC}/third_party/date/include/date" "${STAGE_DIR}/include/"
cp -R "${VALHALLA_SRC}/third_party/rapidjson/include/rapidjson" "${STAGE_DIR}/include/"
cp -R "${VALHALLA_SRC}/third_party/unordered_dense/include/ankerl" "${STAGE_DIR}/include/"
test -f "${STAGE_DIR}/include/valhalla/proto/api.pb.h"

# Copy minimal transitive Boost headers reachable by TraVerse consumer headers (+ boost/config/*).
echo "==> Pruning minimal transitive Boost headers for SDK..."
HOST_TAG="$(uname -s | tr '[:upper:]' '[:lower:]')"
case "${HOST_TAG}" in
    darwin) NDK_HOST_PREBUILT="darwin-x86_64" ;;
    linux) NDK_HOST_PREBUILT="linux-x86_64" ;;
    *) echo "Unsupported host OS: ${HOST_TAG}" >&2; exit 1 ;;
esac
NDK_CLANGXX="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${NDK_HOST_PREBUILT}/bin/aarch64-linux-android28-clang++"
test -x "${NDK_CLANGXX}"

PROBE_CPP="${WORK_DIR}/boost_probe.cpp"
cat > "${PROBE_CPP}" <<'EOF'
#include <boost/property_tree/json_parser.hpp>
#include <boost/property_tree/ptree.hpp>
#include <valhalla/exceptions.h>
#include <valhalla/midgard/logging.h>
#include <valhalla/tyr/actor.h>
#include <valhalla/valhalla.h>
EOF

"${NDK_CLANGXX}" -std=c++20 -M -E "${PROBE_CPP}" \
    -I"${STAGE_DIR}/include" \
    -I"${STAGE_DIR}/include/valhalla" \
    -I"${SRC_DIR}/boost-${BOOST_VERSION}" \
    > "${WORK_DIR}/boost_deps.d"

python3 - "${WORK_DIR}/boost_deps.d" "${SRC_DIR}/boost-${BOOST_VERSION}" "${STAGE_DIR}/include" <<'PY'
import shutil
import sys
from pathlib import Path

dep_file = Path(sys.argv[1]).read_text(encoding="utf-8")
boost_root = Path(sys.argv[2]).resolve()
dst_include = Path(sys.argv[3]).resolve()

tokens = dep_file.replace("\\\n", " ").split()
copied = 0
for tok in tokens:
    if tok.endswith(":"):
        continue
    p = Path(tok)
    try:
        rel = p.resolve().relative_to(boost_root)
    except Exception:
        continue
    if rel.parts and rel.parts[0] == "boost":
        out = dst_include / rel
        if not out.exists():
            out.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(p, out)
            copied += 1

# Always retain full boost/config tree for cross-compiler portability.
cfg_src = boost_root / "boost" / "config"
for p in cfg_src.rglob("*"):
    if p.is_file():
        rel = p.relative_to(boost_root)
        out = dst_include / rel
        if not out.exists():
            out.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(p, out)
            copied += 1

print(f"Copied {copied} minimal Boost headers into SDK")
PY

cat > "${STAGE_DIR}/lib/cmake/Valhalla/ValhallaConfigVersion.cmake" <<EOF
set(PACKAGE_VERSION "${VALHALLA_VERSION}")
if("\${PACKAGE_FIND_VERSION_MAJOR}" STREQUAL "3")
    set(PACKAGE_VERSION_COMPATIBLE TRUE)
    if("\${PACKAGE_FIND_VERSION}" STREQUAL "${VALHALLA_VERSION}")
        set(PACKAGE_VERSION_EXACT TRUE)
    endif()
else()
    set(PACKAGE_VERSION_COMPATIBLE FALSE)
endif()
EOF

cat > "${STAGE_DIR}/lib/cmake/Valhalla/ValhallaConfig.cmake" <<'EOF'
if(NOT DEFINED ANDROID_ABI OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR
        "TraVerse Android Static Valhalla SDK supports only ANDROID_ABI=arm64-v8a "
        "(got '${ANDROID_ABI}').")
endif()

get_filename_component(_TV_VALHALLA_SDK_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../.." ABSOLUTE)
set(VALHALLA_SDK_ROOT "${_TV_VALHALLA_SDK_ROOT}")

if(NOT TARGET Valhalla::protobuf_lite)
    add_library(Valhalla::protobuf_lite STATIC IMPORTED GLOBAL)
    set_target_properties(Valhalla::protobuf_lite PROPERTIES
        IMPORTED_LOCATION "${_TV_VALHALLA_SDK_ROOT}/lib/libprotobuf-lite.a"
        INTERFACE_INCLUDE_DIRECTORIES "${_TV_VALHALLA_SDK_ROOT}/include"
    )
endif()

if(NOT TARGET Valhalla::lz4)
    add_library(Valhalla::lz4 STATIC IMPORTED GLOBAL)
    set_target_properties(Valhalla::lz4 PROPERTIES
        IMPORTED_LOCATION "${_TV_VALHALLA_SDK_ROOT}/lib/liblz4.a"
    )
endif()

if(NOT TARGET Valhalla::valhalla)
    add_library(Valhalla::valhalla STATIC IMPORTED GLOBAL)
    set_target_properties(Valhalla::valhalla PROPERTIES
        IMPORTED_LOCATION "${_TV_VALHALLA_SDK_ROOT}/lib/libvalhalla.a"
        INTERFACE_INCLUDE_DIRECTORIES "${_TV_VALHALLA_SDK_ROOT}/include;${_TV_VALHALLA_SDK_ROOT}/include/valhalla"
        INTERFACE_COMPILE_DEFINITIONS "HAS_REMOTE_API=0;AUTO_DOWNLOAD=0"
        INTERFACE_COMPILE_OPTIONS "-ffile-prefix-map=${_TV_VALHALLA_SDK_ROOT}=/valhalla-sdk"
        INTERFACE_LINK_LIBRARIES "Valhalla::protobuf_lite;Valhalla::lz4;z;log"
    )
endif()

set(VALHALLA_THIRD_PARTY_STATIC_ARCHIVES
    "libvalhalla.a"
    "libprotobuf-lite.a"
    "liblz4.a"
)
set(Valhalla_FOUND TRUE)
EOF

CACHE_KEY="$(compute_cache_key)"
python3 - "${STAGE_DIR}" "${VALHALLA_VERSION}" "${VALHALLA_COMMIT}" "${PROTOBUF_VERSION}" "${LZ4_VERSION}" "${BOOST_VERSION}" \
    "${ANDROID_NDK_REQUIRED}" "${ANDROID_ABI}" "${ANDROID_PLATFORM}" "${ANDROID_STL}" "${CACHE_KEY}" <<'PY'
import hashlib
import json
import sys
from pathlib import Path

stage = Path(sys.argv[1])
(
    valhalla_ver,
    valhalla_commit,
    protobuf_ver,
    lz4_ver,
    boost_ver,
    ndk_ver,
    abi,
    platform,
    stl,
    cache_key,
) = sys.argv[2:12]

archives = {}
for rel in ("lib/libvalhalla.a", "lib/libprotobuf-lite.a", "lib/liblz4.a"):
    p = stage / rel
    raw = p.read_bytes()
    archives[rel] = {
        "bytes": len(raw),
        "sha256": hashlib.sha256(raw).hexdigest(),
    }

manifest = {
    "schema_version": 1,
    "cache_key": cache_key,
    "valhalla_version": valhalla_ver,
    "valhalla_commit": valhalla_commit,
    "protobuf_version": protobuf_ver,
    "lz4_version": lz4_ver,
    "boost_version": boost_ver,
    "android_ndk_version": ndk_ver,
    "android_abi": abi,
    "android_platform": platform,
    "android_stl": stl,
    "visibility": "hidden",
    "embedded_tzdb": True,
    "archives": archives,
}
(stage / "SDK_MANIFEST.json").write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8")
PY

mkdir -p "$(dirname "${OUTPUT_DIR}")"
TMP_OUT="${OUTPUT_DIR}.tmp.$$"
rm -rf "${TMP_OUT}"
mv "${STAGE_DIR}" "${TMP_OUT}"
rm -rf "${OUTPUT_DIR}"
mv "${TMP_OUT}" "${OUTPUT_DIR}"

verify_sdk_dir "${OUTPUT_DIR}"
if [[ "${CLEAN_WORK_DIR}" -eq 1 ]]; then
    rm -rf "${WORK_DIR}"
fi
du -sh "${OUTPUT_DIR}" "${OUTPUT_DIR}/lib/"*.a
