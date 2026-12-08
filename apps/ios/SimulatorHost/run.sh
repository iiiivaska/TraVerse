#!/usr/bin/env bash
set -euo pipefail

host=$(cd "$(dirname "$0")" && pwd)
pack=${1:?Pass the local ru-mow-moscow-center pack directory}
device=${2:-D40A9045-E052-46AD-B2E9-33DAA26BB2D0}
screen=${3:-Map/Home/Default}
cache=${TRAVERSE_SIM_BUILD:-"${TMPDIR:-/tmp}/traverse-atlas-simulator"}
mkdir -p "$cache"
if [[ ! -f "$cache/valhalla-wrapper.xcframework/Info.plist" ]]; then
    curl -fsSL --retry 3 https://github.com/Rallista/valhalla-mobile/releases/download/0.6.6/valhalla-wrapper.xcframework.zip -o "$cache/valhalla.zip"
    (cd "$cache" && echo 'b28e73f6d314fa7fea9f27f1ce8683867f3afec920411d35dddeb8419bbc5518  valhalla.zip' | shasum -a 256 -c - && ditto -x -k valhalla.zip .)
fi
if [[ ! -f "$cache/tzdata.tar" ]]; then
    curl -fsSL --retry 3 https://raw.githubusercontent.com/Rallista/valhalla-mobile/0.6.6/apple/Sources/Valhalla/SupportData/tzdata.tar -o "$cache/tzdata.tar"
fi
(cd "$cache" && echo '0d28b24fbbe940be9e0522086358ba74a438e4d81d2da4a2d290db929b7a8649  tzdata.tar' | shasum -a 256 -c -)
boost=${BOOST_HEADERS:-"$(brew --prefix boost)/include"}
cmake -S "$host/Native" -B "$cache/native" -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=iphonesimulator \
    -DCMAKE_OSX_ARCHITECTURES=arm64 -DCMAKE_OSX_DEPLOYMENT_TARGET=16.4 -DBOOST_HEADERS="$boost" \
    -DVALHALLA_SLICE="$cache/valhalla-wrapper.xcframework/ios-arm64_x86_64-simulator"
cmake --build "$cache/native" --target traverse_native_core -j8
(cd "$host/../../.." && "${GRADLE:-gradle}" :packages:storage:linkDebugFrameworkIosSimulatorArm64 --no-configuration-cache)
xcodegen generate --spec "$host/project.yml"
xcrun simctl bootstatus "$device" -b
xcodebuild -project "$host/AtlasSimulator.xcodeproj" -scheme AtlasSimulator -destination "id=$device" \
    -derivedDataPath "$cache/DerivedData" TRAVERSE_SIM_NATIVE_CORE="$cache/native/traverse/apps/native-core/libtraverse_native_core.dylib" build
bundle=org.traverse.AtlasSimulator
xcrun simctl install "$device" "$cache/DerivedData/Build/Products/Debug-iphonesimulator/AtlasSimulator.app"
container=$(xcrun simctl get_app_container "$device" "$bundle" data)
mkdir -p "$container/Library/tzdata"
tar xf "$cache/tzdata.tar" -C "$container/Library/tzdata"
ditto "$pack" "$container/Documents/ru-mow-moscow-center"
xcrun simctl launch --terminate-running-process "$device" "$bundle" "$screen"
