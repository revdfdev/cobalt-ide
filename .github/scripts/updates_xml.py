#!/usr/bin/env python3
"""Reads and changes updates.xml, the update metadata that the IDE reads in Help | Check for Updates.

  updates_xml.py last <file>
      Prints "<build number> <tag>" of the newest build. Prints nothing when the file does not exist.
  updates_xml.py add <file> <build number> <version> <tag> <download url> [<previous build number>]
      Adds a build to the release channel. With a previous build number, the build gets a patch from that build.
      The file keeps the older builds, so an IDE can update through a chain of patches.
"""
import datetime
import sys
import xml.etree.ElementTree as ET

PRODUCT_NAME = "Cobalt"
PRODUCT_CODE = "CB"
CHANNEL_ID = "CB-RELEASE"


def read_channel(path):
    try:
        root = ET.parse(path).getroot()
    except FileNotFoundError:
        return None, None
    for product in root.iter("product"):
        if any(code.text and code.text.strip() == PRODUCT_CODE for code in product.iter("code")):
            for channel in product.iter("channel"):
                if channel.get("id") == CHANNEL_ID:
                    return root, channel
    raise SystemExit(f"{path} has no channel {CHANNEL_ID} for the product code {PRODUCT_CODE}")


def new_channel():
    root = ET.Element("products")
    product = ET.SubElement(root, "product", name=PRODUCT_NAME)
    ET.SubElement(product, "code").text = PRODUCT_CODE
    channel = ET.SubElement(product, "channel", id=CHANNEL_ID, status="release", licensing="release")
    return root, channel


def build_key(build):
    return tuple(int(part) for part in build.get("number").split("."))


def last(path):
    _, channel = read_channel(path)
    if channel is None:
        return
    builds = channel.findall("build")
    if not builds:
        raise SystemExit(f"{path} has no build")
    newest = max(builds, key=build_key)
    tag = newest.get("tag")
    if not tag:
        raise SystemExit(f"{path}: the build {newest.get('number')} has no tag")
    print(newest.get("number"), tag)


def add(path, number, version, tag, download_url, previous=None):
    root, channel = read_channel(path)
    if channel is None:
        if previous is not None:
            raise SystemExit(f"{path} does not exist, so it cannot hold the previous build {previous}")
        root, channel = new_channel()
    if any(build.get("number") == number for build in channel.findall("build")):
        raise SystemExit(f"{path} already has the build {number}")
    release_date = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%d")
    build = ET.SubElement(channel, "build", number=number, version=version, releaseDate=release_date, tag=tag)
    ET.SubElement(build, "message").text = f"{PRODUCT_NAME} {version}"
    ET.SubElement(build, "button", name="Download", url=download_url, download="true")
    if previous is not None:
        # The tag build makes patches for Linux and Windows only. A macOS IDE downloads the full build.
        ET.SubElement(build, "patch", attrib={"from": previous, "exclusions": "mac"})
    ET.indent(root)
    ET.ElementTree(root).write(path, encoding="UTF-8", xml_declaration=True)


def main(args):
    if len(args) == 2 and args[0] == "last":
        last(args[1])
    elif len(args) in (6, 7) and args[0] == "add":
        add(*args[1:])
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
