#!/usr/bin/env bash
set -euo pipefail

jpackage=$1
app_image=$2
app_name=$3
app_version=$4
resources=$5
destination=$6

staging="$(mktemp -d "${TMPDIR:-/tmp}/vrcm-dmg.XXXXXXXX")"
trap 'rm -rf "$staging"' EXIT
# jpackage 自带预编译启动器。新版启动器直接打包，保留原签名。
build_info="$(xcrun vtool -show-build "$app_image/Contents/MacOS/$app_name")"
minimum_macos="$(awk '$1 == "minos" { print $2; exit }' <<< "$build_info")"
launcher_sdk="$(awk '$1 == "sdk" { print $2; exit }' <<< "$build_info")"
if [[ -z "$minimum_macos" || -z "$launcher_sdk" ]]; then
    echo "Unable to determine launcher deployment target and SDK" >&2
    exit 1
fi

if (( ${launcher_sdk%%.*} < 26 )); then
    sdk="$(xcrun --sdk macosx --show-sdk-version)"
    if (( ${sdk%%.*} < 26 )); then
        echo "Building the native launcher requires macOS SDK 26 or later (found $sdk)" >&2
        exit 1
    fi
    staged_app="$staging/$app_name.app"
    ditto "$app_image" "$staged_app"
    runtime="Contents/runtime/Contents/Home/lib"
    xcrun --sdk macosx clang -Os -mmacosx-version-min="$minimum_macos" \
        "$(dirname "$0")/macos-launcher.m" -framework Foundation \
        -L"$staged_app/$runtime" -ljli -Wl,-rpath,"@executable_path/../../$runtime" \
        -o "$staged_app/Contents/MacOS/$app_name"
    codesign --force --sign - "$staged_app"
    app_image="$staged_app"
fi

"$jpackage" --type dmg --name "$app_name" --app-version "$app_version" \
    --app-image "$app_image" --resource-dir "$resources" --dest "$staging"
mkdir -p "$destination"
mv "$staging/$app_name-$app_version.dmg" "$destination/"
