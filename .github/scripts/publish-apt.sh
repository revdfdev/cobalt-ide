#!/usr/bin/env bash
# Makes a .deb of a tag build and publishes it with a signed flat APT index to the GitHub release with the tag "apt".
# A user adds the source once:
#   deb [signed-by=/usr/share/keyrings/cobalt-archive-keyring.gpg] https://github.com/<owner>/<repo>/releases/download/apt ./
#
# Usage: publish-apt.sh <tag> <build number> <.tar.gz> <work directory>
# GH_TOKEN and GH_REPO select the repository. The GPG keyring must hold one secret key, the key that signs the index.
# APT_GPG_PASSPHRASE is optional.
set -euo pipefail

tag="$1"
build="$2"
archive="$(realpath "$3")"
work="$4"
channel=apt
version="${tag#cobalt/v}"
deb="cobalt-ide_${build}_amd64.deb"
repository_url="https://github.com/${GH_REPO}"

key="$(gpg --batch --list-secret-keys --with-colons | awk -F: '/^fpr/ { print $10; exit }')"
if [ -z "$key" ]; then
  echo "The GPG keyring has no secret key. Add the signing key as the secret APT_GPG_PRIVATE_KEY." >&2
  exit 1
fi
sign=(gpg --batch --yes --local-user "$key")
if [ -n "${APT_GPG_PASSPHRASE:-}" ]; then
  sign+=(--pinentry-mode loopback --passphrase "$APT_GPG_PASSPHRASE")
fi

mkdir -p "$work"
cd "$work"
rm -rf pkg repo
mkdir -p pkg/DEBIAN pkg/opt pkg/usr/bin pkg/usr/share/applications pkg/usr/share/icons/hicolor/scalable/apps repo

tar -xzf "$archive" -C pkg/opt
# APT updates the package, so the IDE turns off its own patch update.
printf '%s\n' '-Dide.no.platform.update=true' >> pkg/opt/cobalt/bin/cobalt64.vmoptions
ln -s /opt/cobalt/bin/cobalt pkg/usr/bin/cobalt
cp pkg/opt/cobalt/bin/cobalt.svg pkg/usr/share/icons/hicolor/scalable/apps/cobalt.svg
cat > pkg/usr/share/applications/cobalt.desktop <<'EOF'
[Desktop Entry]
Type=Application
Name=Cobalt
Comment=Cobalt IDE
Exec=/opt/cobalt/bin/cobalt %F
Icon=cobalt
Categories=Development;IDE;
Terminal=false
StartupWMClass=cobalt
EOF

cat > pkg/DEBIAN/control <<EOF
Package: cobalt-ide
Version: ${version}+${build}
Architecture: amd64
Maintainer: Cobalt <${repository_url}/issues>
Installed-Size: $(du -sk pkg | cut -f1)
Section: devel
Priority: optional
Homepage: ${repository_url}
Description: Cobalt IDE
 A polyglot IDE built on IntelliJ IDEA Community.
EOF

dpkg-deb --root-owner-group -Zgzip --build pkg "repo/$deb"
rm -rf pkg

cd repo
apt-ftparchive packages . > Packages
gzip -k9 Packages
apt-ftparchive \
  -o APT::FTPArchive::Release::Origin=Cobalt \
  -o APT::FTPArchive::Release::Label=Cobalt \
  -o APT::FTPArchive::Release::Suite=stable \
  -o APT::FTPArchive::Release::Architectures=amd64 \
  release . > Release
"${sign[@]}" --armor --detach-sign --output Release.gpg Release
"${sign[@]}" --clearsign --output InRelease Release
gpg --batch --yes --export "$key" > cobalt-archive-keyring.gpg

if ! gh release view "$channel" >/dev/null 2>&1; then
  gh release create "$channel" --latest=false --title "APT repository" \
    --notes "The APT repository of Cobalt. See README.md for the source line and the key."
fi
# The .deb goes up before the index names it.
gh release upload "$channel" "$deb" --clobber
gh release upload "$channel" Packages Packages.gz Release Release.gpg InRelease cobalt-archive-keyring.gpg --clobber
