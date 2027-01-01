#!/bin/sh
# Prints the build number of this workflow run.
# A tag build gets <base>.<run number>, so each release has a higher build number than the release before it.
# Every other build keeps the snapshot build number of build.txt.
set -eu
snapshot="$(tr -d '[:space:]' < "$(dirname "$0")/../../build.txt")"
case "${GITHUB_REF:-}" in
  refs/tags/cobalt/v*) echo "${snapshot%.SNAPSHOT}.${GITHUB_RUN_NUMBER:?}" ;;
  *) echo "$snapshot" ;;
esac
