# Cobalt Run and Debug
Progress: tests 0/8 · review 0/8 · e2e 8/8 · staging 0/8        Active slice: 6

## Goal
"The launch and debugger is VS Code, which is what we are copying, and replacing Cobalt Run with Cobalt's Run and Debug." The view and `launch.json` copy VS Code. IntelliJ's own debugger runs each session (user, 2027-01-01).

## Boundary   (approved by the user; changes need a new approval)
Changes: the Cobalt Run panel becomes a "Run and Debug" view in the left side bar. Cobalt reads and writes `.vscode/launch.json`. The view starts runs and debug sessions.
Reaches: `plugins/cobalt-run`, `plugins/cobalt-debug` (its DAP adapters: Delve, lldb-dap, GDB, js-debug), `.agents/business-rules.md`.
Stays the same: the native run configuration types (Go, Cargo, CMake, Make, rebar3, dune, Node.js, npm Script, Native Executable) and their gutter icons. IntelliJ's Debug window (Variables, Watch, Call Stack, console). Java, Kotlin, Gradle and Android configurations.

## Traceability
| ID | Requirement | AC (one testable statement) | Tests | Review | E2E | Staging |
|----|-------------|-----------------------------|-------|--------|-----|---------|
| R1 | The Run and Debug view replaces the Cobalt Run panel | With no `launch.json`, the left side bar view shows "Open a file which can be debugged or run.", a Run and Debug button and a "create a launch.json file" link, and the bottom Cobalt Run panel is gone | — | — | N/A (not requested) | — |
| R2 | Cobalt reads `launch.json` | A `.vscode/launch.json` with comments and trailing commas lists its configurations in the view, and a broken file shows its error and line | — | — | N/A (not requested) | — |
| R3 | VS Code variables work | `${workspaceFolder}`, `${file}`, `${fileDirname}`, `${fileBasename}` and `${env:NAME}` resolve before the session starts | — | — | N/A (not requested) | — |
| R4 | A `launch.json` configuration debugs natively | The types `go`, `lldb`, `codelldb`, `cppdbg` and `node`/`pwa-node` with `launch` or `attach` start a Cobalt Debug session in IntelliJ's Debug window, and a breakpoint stops | — | — | N/A (not requested) | — |
| R5 | Start without debugging | "Run Without Debugging" (Ctrl+F5) runs the same configuration with no debugger, in a terminal view | — | — | N/A (not requested) | — |
| R6 | The Run and Debug button needs no setup | On an open Go, Rust, C/C++, Node or TypeScript file, the button starts a debug session of that file or its package | — | — | N/A (not requested) | — |
| R7 | Cobalt writes `launch.json` | "create a launch.json file" writes `.vscode/launch.json` with one configuration for each detected target, and VS Code can open it | — | — | N/A (not requested) | — |
| R8 | The view shows breakpoints | The Breakpoints section lists every breakpoint, and a click opens its line | — | — | N/A (not requested) | — |

## Slices
1. The view with its empty state, and the bottom panel removed → R1
2. `launch.json` reading and the variables → R2, R3
3. Debug and run a `launch.json` configuration with Cobalt Debug → R4, R5
4. The Run and Debug button for the open file → R6
5. "create a launch.json file" → R7
6. The Breakpoints section → R8

## Next step
Blocker: the user's test of R1 to R8 in the IDE of build 53173420254 (commit `080f641760e7`). All six slices compile there, and the IDE starts with 0 ERROR lines. The plugin has no unit tests, and auto mode blocks `/code-review`.

## Decisions
- IntelliJ's Debug window shows Variables, Watch and Call Stack. Why: it has them already, and the user chose IntelliJ's debugger. Rejected: copying those sections into the side bar.
- The `launch.json` format is VS Code's, so one file works in both editors. Rejected: a Cobalt format.

## Risks
- `preLaunchTask` needs `.vscode/tasks.json`. It is not in this scope; slice 3 shows a clear message when a configuration has one.

## Defects
- D1, P1, fixed in `080f641760e7` (2027-01-01): build 53172167927 failed, because `BreakpointRenderer.customizeRenderer` declared `value: Any?` and the supertype has `Any`. Build 53173420254 passed.

## Proposed scope
- `.vscode/tasks.json` and `preLaunchTask`.
- Variables, Watch and Call Stack in the side bar.
