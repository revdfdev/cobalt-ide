:<<"::CMDLITERAL"
@ECHO OFF
GOTO :CMDSCRIPT
::CMDLITERAL

# cobalt_installers.cmd builds Cobalt IDE installers
# THIS SCRIPT WORKS FOR ALL SYSTEMS Linux/Windows/macOS
# See README.md for usage scenarios

# Arguments are passed as JVM options
# and used in org.jetbrains.intellij.build.BuildOptions

# Pass --debug to suspend and wait for debugger at port 5005

set -eu
root="$(cd "$(dirname "$0")"; pwd)"

# Generate JPS-to-Bazel module records when android/ is present (e.g. in CI),
# so Bazel recognizes cobalt-customization and plugins/cobalt-go.
if [ -d "$root/android" ]; then
  "$root/build/jpsModelToBazelCommunityOnly.cmd"
fi

exec "$root/build/run_build_target.sh" "$root" //build:cobalt_installers "$@"

:CMDSCRIPT

set "ROOT=%~dp0"
set "ROOT=%ROOT:~0,-1%"

"%SystemRoot%\system32\WindowsPowerShell\v1.0\powershell.exe" ^
  -NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass ^
  -File "%~dp0build\run_build_target.ps1" ^
  "%ROOT%" ^
  "@community//build:cobalt_installers" ^
  %*