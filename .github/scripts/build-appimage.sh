#!/usr/bin/env bash
# Makes Cobalt-<version>-x86_64.AppImage and its .zsync file from the Linux .tar.gz.
# The AppImage holds the update information of the latest GitHub release, so AppImageUpdate downloads only the changed blocks.
#
# Usage: build-appimage.sh <.tar.gz> <version> <work directory> <output directory>
# GH_REPO selects the repository.
set -euo pipefail

archive="$(realpath "$1")"
version="$2"
work="$3"
output="$(realpath "$4")"
repo_owner="${GH_REPO%%/*}"
repo_name="${GH_REPO#*/}"
tool_url="https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage"
tool_sha256="ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0"

mkdir -p "$work"
cd "$work"
curl -fsSL -o appimagetool "$tool_url"
echo "$tool_sha256  appimagetool" | sha256sum -c -
chmod +x appimagetool

rm -rf AppDir
mkdir AppDir
tar -xzf "$archive" -C AppDir
# The AppImage is read-only, so the IDE cannot patch itself. AppImageUpdate replaces the whole file.
printf '%s\n' '-Dide.no.platform.update=true' >> AppDir/cobalt/bin/cobalt64.vmoptions

cat > AppDir/AppRun <<'EOF'
#!/bin/sh
here="$(dirname "$(readlink -f "$0")")"
exec "$here/cobalt/bin/cobalt" "$@"
EOF
chmod +x AppDir/AppRun

cat > AppDir/cobalt.desktop <<'EOF'
[Desktop Entry]
Type=Application
Name=Cobalt
Comment=Cobalt IDE
Exec=cobalt %F
Icon=cobalt
Categories=Development;IDE;
Terminal=false
StartupWMClass=cobalt
EOF
cp AppDir/cobalt/bin/cobalt.svg AppDir/cobalt.svg
ln -s cobalt.svg AppDir/.DirIcon

# The runner has no FUSE, so the tool unpacks itself and runs from the unpacked folder.
APPIMAGE_EXTRACT_AND_RUN=1 ARCH=x86_64 ./appimagetool --no-appstream \
  -u "gh-releases-zsync|${repo_owner}|${repo_name}|latest|Cobalt-*-x86_64.AppImage.zsync" \
  AppDir "Cobalt-${version}-x86_64.AppImage"

mv "Cobalt-${version}-x86_64.AppImage" "Cobalt-${version}-x86_64.AppImage.zsync" "$output/"
rm -rf AppDir
