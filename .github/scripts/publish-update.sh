#!/usr/bin/env bash
# Publishes a tag build to the update channel: the GitHub release with the tag "updates".
# It makes a Linux and a Windows patch from the last published build, uploads them, and then adds the build to updates.xml.
# The first published build gets no patch.
#
# Usage: publish-update.sh <tag> <build number> <new artifacts directory> <updater jar> <work directory>
# The artifacts directory holds cobalt-<build number>.tar.gz and cobalt-<build number>.exe.
# GH_TOKEN and GH_REPO select the repository.
set -euo pipefail

tag="$1"
build="$2"
artifacts="$(realpath "$3")"
updater="$(realpath "$4")"
work="$5"
scripts="$(dirname "$(realpath "$0")")"
channel=updates
version="${tag#cobalt/v}"
download_url="https://github.com/${GH_REPO}/releases/tag/${tag}"

mkdir -p "$work"
cd "$work"

if ! gh release view "$channel" >/dev/null 2>&1; then
  gh release create "$channel" --latest=false --title "Update channel" \
    --notes "The IDE reads updates.xml and the patches of this release. Download the IDE from a cobalt/v release."
fi

rm -f updates.xml
assets="$(gh release view "$channel" --json assets --jq '.assets[].name')"
if grep -qx updates.xml <<< "$assets"; then
  gh release download "$channel" --pattern updates.xml
fi
newest="$(python3 -I "$scripts/updates_xml.py" last updates.xml)"
read -r previous previous_tag <<< "$newest" || true

# Unpacks the Windows installer into $2. 7-Zip adds the NSIS folders that start with "$". The installed IDE does not have them.
unpack_exe() {
  7z x -y -bd -o"$2" "$1" >/dev/null
  find "$2" -maxdepth 1 -name '$*' -exec rm -rf {} +
}

# Makes the patch $5 from the folder $3 of the build $1 to the folder $4 of the build $2.
create_patch() {
  java -cp "$updater" com.intellij.updater.Runner create "$1" "$2" "$3" "$4" "$5" --cache-dir="$work/cache" --timeout=900
}

if [ -n "${previous:-}" ]; then
  echo "Making the patches from $previous ($previous_tag) to $build"
  mkdir old-release
  gh release download "$previous_tag" --dir old-release --pattern "cobalt-${previous}.tar.gz" --pattern "cobalt-${previous}.exe"

  mkdir old-unix new-unix
  tar -xzf "old-release/cobalt-${previous}.tar.gz" -C old-unix
  tar -xzf "$artifacts/cobalt-${build}.tar.gz" -C new-unix
  create_patch "$previous" "$build" old-unix/cobalt new-unix/cobalt "CB-${previous}-${build}-patch-unix.jar"
  rm -rf old-unix new-unix

  unpack_exe "old-release/cobalt-${previous}.exe" old-win
  unpack_exe "$artifacts/cobalt-${build}.exe" new-win
  create_patch "$previous" "$build" old-win new-win "CB-${previous}-${build}-patch-win.jar"
  rm -rf old-win new-win old-release

  # The patches go up before updates.xml names them.
  gh release upload "$channel" "CB-${previous}-${build}-patch-unix.jar" "CB-${previous}-${build}-patch-win.jar" --clobber
  python3 -I "$scripts/updates_xml.py" add updates.xml "$build" "$version" "$tag" "$download_url" "$previous"
else
  echo "The channel has no build yet. $build gets no patch."
  python3 -I "$scripts/updates_xml.py" add updates.xml "$build" "$version" "$tag" "$download_url"
fi

gh release upload "$channel" updates.xml --clobber
