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
staged_app="$staging/$app_name.app"
ditto "$app_image" "$staged_app"
launcher="$staged_app/Contents/MacOS/$app_name"

# AppKit uses the launcher's linked SDK to select the window controls.
# Keep the original minimum OS version so older Macs retain their native controls.
minimum_macos="$(xcrun vtool -show-build "$launcher" | awk '$1 == "minos" { print $2; exit }')"
if [[ -z "$minimum_macos" ]]; then
    echo "Could not read the macOS deployment target from $launcher" >&2
    exit 1
fi
xcrun vtool -set-build-version macos "$minimum_macos" 26.0 -replace \
    -output "$staging/launcher" "$launcher"
chmod +x "$staging/launcher"
mv "$staging/launcher" "$launcher"
codesign --force --sign - "$staged_app"

"$jpackage" --type dmg --name "$app_name" --app-version "$app_version" \
    --app-image "$staged_app" --resource-dir "$resources" --dest "$staging"
mkdir -p "$destination"
mv "$staging/$app_name-$app_version.dmg" "$destination/"
