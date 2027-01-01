# Cobalt Run and Debug
Progress: tests 0/14 · review 0/14 · e2e 14/14 · staging 0/14        Active slice: 7

## Goal
"The launch and debugger is VS Code, which is what we are copying, and replacing Cobalt Run with Cobalt's Run and Debug." The view and `launch.json` copy VS Code. IntelliJ's own debugger runs each session (user, 2027-01-01).

## Boundary   (approved by the user; changes need a new approval)
Changes: the Cobalt Run panel becomes a "Run and Debug" view in the left side bar. Cobalt reads and writes `.vscode/launch.json`. The view starts runs and debug sessions.
Reaches: `plugins/cobalt-run`, `plugins/cobalt-debug` (its DAP adapters: Delve, lldb-dap, GDB, js-debug), `.vscode/tasks.json`, `.agents/business-rules.md`. R9 to R14 added with the approval of the user on 2027-01-02.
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
| R9 | Exception breakpoints | The Breakpoints section lists the exception filters of the adapter with check boxes, the session sends the checked filters, and a stop on an exception shows its type and message | — | — | N/A (not requested) | — |
| R10 | Hit count and function breakpoints | A line breakpoint with a hit count stops only at that hit, and a function breakpoint added by name stops in that function | — | — | N/A (not requested) | — |
| R11 | Debug console | An expression typed in the console of a stopped session shows the value from the current frame, and the console completes names | — | — | N/A (not requested) | — |
| R12 | Restart | The Rerun button of the Debug window starts the session again, and the build step and the `preLaunchTask` run again first | — | — | N/A (not requested) | — |
| R13 | Inline values | While the program is stopped, the editor shows the values of the frame variables at the end of their lines | — | — | N/A (not requested) | — |
| R14 | `preLaunchTask` | A `preLaunchTask` from `.vscode/tasks.json` of type shell or process runs before the session, and a failed task stops the start | — | — | N/A (not requested) | — |

## Slices
1. The view with its empty state, and the bottom panel removed → R1
2. `launch.json` reading and the variables → R2, R3
3. Debug and run a `launch.json` configuration with Cobalt Debug → R4, R5
4. The Run and Debug button for the open file → R6
5. "create a launch.json file" → R7
6. The Breakpoints section → R8
7. Exception breakpoints → R9
8. Hit count and function breakpoints → R10
9. The debug console → R11
10. Restart → R12
11. Inline values → R13
12. `tasks.json` and `preLaunchTask` → R14

## Next step
Blocker: the user's test of R1 to R8 in the IDE of build 53173420254 (commit `080f641760e7`). All six slices compile there, and the IDE starts with 0 ERROR lines. The plugin has no unit tests, and auto mode blocks `/code-review`.

## Decisions
- IntelliJ's Debug window shows Variables, Watch and Call Stack. Why: it has them already, and the user chose IntelliJ's debugger. Rejected: copying those sections into the side bar.
- Variables, Watch and Call Stack stay in IntelliJ's Debug window, not in the side bar (user, 2027-01-02). Rejected: R15, a copy in the side bar.
- Rerun makes a new start with the before-run task of IntelliJ, so the build and the `preLaunchTask` run again. Why: the DAP `restart` request does not rebuild the program. Rejected: the `restart` request (2027-01-02).
- The `launch.json` format is VS Code's, so one file works in both editors. Rejected: a Cobalt format.

## Risks

## Defects
- D2, P1, fixed in `796d61b00e1f`, not verified (2027-01-02): every Cobalt Debug session fails, because `DapConsole` is not a `ConsoleView` and `XDebugSessionImpl.kt:461` casts to it. See RD-1 in `.agents/audits/2027-01-02-run-and-debug-review.md`.
- D1, P1, fixed in `080f641760e7` (2027-01-01): build 53172167927 failed, because `BreakpointRenderer.customizeRenderer` declared `value: Any?` and the supertype has `Any`. Build 53173420254 passed.

## Proposed scope
- Not proposed: disassembly, memory view, data breakpoints, step back.
