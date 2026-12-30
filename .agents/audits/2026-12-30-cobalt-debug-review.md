# Review: cobalt-debug, the plugin list changes and the security review of the Cobalt commits

Scope: `c4d5564360e6..990cd68288ca` (5 local commits, not pushed). Mode: scan-changes with a security pass.
Verdict: INCOMPLETE. Nothing was compiled or run (no local builds by the owner's rule).

## Findings

| ID | P | Type | Component | Evidence | Root cause | Fix | Status |
|----|---|------|-----------|----------|------------|-----|--------|
| CD-1 | P2 | design concern | js-debug transport | `DapLaunchSpec.kt:72-74`, `DapConnection.kt:112` | The js-debug server listens on a loopback TCP port for the whole session and accepts every local connection. On a shared machine another user can connect and send `launch`, which runs a program as the Cobalt user. | Start the server on a socket path in a private folder (mode 0700), if `dapDebugServer.js` accepts a path (not verified). Otherwise document the limit. | FIXED (`481e6d402329`) |
| CD-2 | P2 | design concern | variables | `DapDebugProcess.kt:408`, `DapDebugProcess.kt:163` | `variables` has no `start`/`count` and the client does not offer paging. Opening a very large array or map loads every child in one response. | Set `supportsVariablePaging`, request pages of 100 for `indexedVariables`, and use `XCompositeNode.tooManyChildren` for the next page. | FIXED (`1be73ada3d32`) |
| CD-3 | P3 | design concern | adapter port | `DapLaunchSpec.kt:206` | `freePort()` closes its socket before the adapter binds the port. Another process can take the port in between, and Cobalt then talks DAP to that process. | Let dlv connect back with `--client-addr` to a socket that Cobalt holds open; for js-debug see CD-1. | FIXED (`481e6d402329`) |
| CD-4 | P3 | defect | stack frames | `DapDebugProcess.kt:67`, `DapFrames.kt` (`addStackFrames(..., true)`) | The stack trace asks for 256 frames and reports the list as complete. Deeper frames never show. | Use `totalFrames` and load the next page when `firstFrameIndex` passes the loaded frames. | FIXED (`1be73ada3d32`) |
| CD-5 | P3 | defect | js-debug child tab | `DapDebugProcess.kt:525` | lsp4j can deliver `configuration["name"]` as a JSON element, not a `String`. The child tab then gets the parent name. | Read the value with `toString()` after a JSON primitive check. | FIXED (`1be73ada3d32`) |
| CD-6 | P3 | improvement | LLDB start | `DapLaunchSpec.kt:134` | Every LLDB session runs `rustc --print sysroot` first, also for C and C++, with a 10 s limit. | Run it only when the program is a Rust build (for example a `Cargo.toml` in the working directory), or cache the result. | FIXED (`1be73ada3d32`) |
| CD-7 | P3 | defect | code style | `DapConnection.kt:106` | A `catch (e: Throwable)` does not call `rethrowControlFlowException(e)` first, which AGENTS.md code style requires. | Add the call before `destroyForcibly()`. | FIXED (`481e6d402329`) |
| CD-8 | P3 | hypothesis | loopback address | `DapConnection.kt:138` | Cobalt connects to `InetAddress.getLoopbackAddress()`, but the adapters bind `127.0.0.1`. With `-Djava.net.preferIPv6Addresses=true` that address is `::1`, and the connection times out. | Connect to `127.0.0.1` explicitly. | FIXED (`481e6d402329`) |
| CD-9 | P3 | defect | thread state | `DapDebugProcess.kt:551` | A `continued` event with `allThreadsContinued=false` marks the whole session as resumed while other threads stay stopped. | Call `sessionResumed()` only when `allThreadsContinued` is not `false` or the continued thread is the active one. | FIXED (`1be73ada3d32`) |

## Security review of the Cobalt commits

Scope: the 70 Cobalt commits from `e08bc2fe920e` to `990cd68288ca`. The upstream JetBrains commits are out of scope.

| ID | P | Type | Component | Evidence | Root cause | Fix | Status |
|----|---|------|-----------|----------|------------|-----|--------|
| S-1 | P2 | defect | vscode-host webview | `VsCodeHostToolWindowFactory.kt:61-63`, `VsCodeHostRunner.kt` `sendWebviewMessage` | The runner put the raw webview payload into the JSON line as text. A page could add `type` and `args` keys and run any extension command. | Parse the payload as one JSON value and build the line with `JsonObject`. | FIXED (`21002fe570fa`) |
| S-2 | P3 | design concern | vscode-host webview server | `VsCodeWebviewServer.kt:42` | The token in the URL could go to a remote resource in the Referer header. | Send `Referrer-Policy: no-referrer` and `nosniff`. | FIXED (`21002fe570fa`) |
| S-3 | P3 | design concern | Open VSX download | `OpenVsxClient.kt` `downloadVsix` | No hash check of the package. | Accept only HTTPS and check the published SHA-256. | FIXED (`21002fe570fa`) |
| S-4 | P3 | design concern | DB authentication | `PostgresWireClient.kt`, `ScyllaCqlClient.kt`, `RedisRespClient.kt`, HTTP clients | A password went as plain text to a remote server without TLS. | `requireCleartextAllowed`: plain text only over TLS or to loopback. Business rule added. | FIXED (`29208444fa94`) |
| S-5 | P3 | defect | DB size limits | HTTP clients, `ScyllaCqlClient.kt` `readTypeCode`, `parseRows` | Unbounded HTTP bodies, unbounded CQL type depth and column count. The first report named the CQL cell lengths; those were already bounded. | 64 MB body cap, depth 64, 32768 columns. | FIXED (`ba04d4332b36`) |
| S-6 | P3 | design concern | CI build input | `.github/actions/build_ide/action.yml` | `system_properties` went into the shell as expression text. | Pass it through `env` with glob expansion off. | FIXED (`ce0395362ea9`) |
| S-7 | P3 | design concern | CI token | `.github/workflows/Cobalt.yml` | `contents: write` for the whole workflow. | Only the release job writes. | FIXED (`ce0395362ea9`) |
| S-8 | P3 | design concern | CI actions | `.github` | Actions pinned by tag. | Pin to commit SHAs. | FIXED (`ce0395362ea9`) |
| S-9 | P3 | design concern | workspace | `CobaltWorkspaceManager.kt` `workspaceDir` | Fallback modules in the shared temp folder. | IDE system folder, one subfolder for each project. | FIXED (`13c371a0afe7`) |

## Hypotheses to check on a real run

- H-1: GDB in DAP mode sends the program output as `output` events. If the program writes to the GDB standard output instead, the DAP stream breaks.
- H-2: The code compiles. Each platform and lsp4j signature was read from source, but no compiler ran.
- H-3: `cobalt-dap-proxy.js` works with a real named pipe on Windows. It was tested only on Linux with a Unix socket.
- H-4: The frame and variable pages work with dlv, lldb-dap, gdb and js-debug.

## Commands

- `git log --oneline c4d5564360e6..HEAD` → 5 commits.
- Compile, tests, format check: not run. The owner allows no local builds; the plugin has no tests (D6 parked by the owner).
- `node cobalt-dap-proxy.js` with a fake server on Linux → the right token connects and forwards data, a wrong token is closed, a second connection works, and the proxy stops the server when its input closes.
- `curl` of the Open VSX API → the `.sha256` file is a plain hex SHA-256 behind a redirect.
- YAML parse of the changed workflow files → all parse.

## Closing report

Counts: 18 findings. FIXED 18, VERIFIED 0, OPEN 0.
No finding is VERIFIED, because no compiler, test or real debug session ran. A finding moves to VERIFIED after a CI build passes and a real session checks it.
