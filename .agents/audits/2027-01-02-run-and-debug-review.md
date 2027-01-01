# Review: Run and Debug view and the debugger gaps R1 to R14

Scope: `ed937d410e06..4d9d54eaaadc`, `plugins/cobalt-run` and `plugins/cobalt-debug`. Mode: scan-changes.
Verdict: CHANGES REQUIRED. CI compiled the range (build 53196529865 → success). No unit test and no debug session ran.

## Findings

| ID | P | Type | Component | Evidence | Root cause | Fix | Status |
|----|---|------|-----------|----------|------------|-----|--------|
| RD-1 | P1 | defect | debug console | `DapDebugProcess.kt:134`, `DapConsole.kt:37`; `XDebugSessionImpl.kt:461` casts `process.createConsole() as ConsoleView`. `DapMode.isDap()` is always false outside Analyzer. | `DapConsole` implements `ExecutionConsole` only. Every Cobalt Debug session throws `ClassCastException` in `XDebugSessionImpl.init`, so no debug session starts. | Make `DapConsole` a `ConsoleView` by delegation (`ConsoleView by console`). Override `getComponent`, `getPreferredFocusableComponent` and `dispose`. Remove `Disposer.register(this, console)`, because `dispose` then disposes the console. | FIXED (`796d61b00e1f`) |
| RD-2 | P2 | design concern | Cargo build | `LaunchBuild.kt:32`, `LaunchTemplates.kt:69`, `LaunchTemplates.kt:91` | `cargoExecutable` takes the last `compiler-artifact` executable. `cargo test --no-run` builds the library tests, each integration test and the binaries. `cargo build` with no `--bin` builds every binary. The debug session then starts an arbitrary one of them. CodeLLDB reports an error when more than one executable matches. | Fail with the list of executables when more than one matches, as CodeLLDB does. In the templates, add `--lib` or `--bin=<name>` so that one executable matches. | FIXED (`796d61b00e1f`) |
| RD-3 | P2 | hypothesis | exception breakpoints | `DapDebugProcess.kt:332`, `DapDebugProcess.kt:301` | `addBreakpoint` adds the breakpoint enabled. The session handlers send the filter at once. The next statement disables a filter whose default is off, and the handlers send again. In between, a running program can stop on a caught exception. This occurs only when the breakpoint of a filter is first made. | Send the filters from `invokeLater` in `exceptionBreakpointChanged`, so the send reads the state after the EDT task that adds and disables the breakpoint. | FIXED (`796d61b00e1f`) |
| RD-4 | P3 | design concern | inline values | `DapFrames.kt:165`, `DapFrames.kt:136` | A method in an indented block (a Rust `impl`, a JavaScript `class`) has no column-0 line with "(" above it. The search goes up to 100 lines into the methods above, and a variable of the same name shows the current value at their lines. | Also stop at a line whose indent is smaller than the indent of the stop line and that ends with `{` after a `(`. Or keep the limit and accept it, as VS Code does without a symbol provider. | FIXED (`796d61b00e1f`) |
| RD-5 | P3 | design concern | TypeScript templates | `LaunchTemplates.kt:33`, `LaunchTemplates.kt:72` | A `.ts` file gets `"type": "node"` with the file as `program`. Node before 22.18 cannot run TypeScript without a flag. The Run side picks tsx or bun for the same file. | Add `runtimeExecutable` `tsx` when it is on the PATH, and read `runtimeExecutable` in `LaunchStarter.fill`. js-debug cannot debug Bun, so Bun is not used. | FIXED (`796d61b00e1f`) |

## Commands

- `gh run view 53196529865 --json conclusion` → `success` (compile only; `Cobalt.yml` runs no unit tests).
- Local format, lint and tests: not run. The owner's rule allows builds on GitHub only.

## Review of the earlier commits of 2027-01-01

Scope: `300c3f54f3dd^..ed937d410e06`: the CI workflow, the build target, `plugins/cobalt-workspace` and the run configurations of `plugins/cobalt-run`. The Run and Debug view of that range was replaced later and is reviewed above.

| ID | P | Type | Component | Evidence | Root cause | Fix | Status |
|----|---|------|-----------|----------|------------|-----|--------|
| RD-6 | P3 | defect | open workspace | `CobaltWorkspaceActions.kt:177` | `attachFolders` does not catch the `IOException` of `addFolder`. One folder that fails stops the loop, skips the next folders and the summary, and shows an IDE error. `chooseAndAddFolder` catches it. | Catch `IOException` for each folder, count it as failed, and show one notification with the failed folders. | FIXED (`15e3ffefa8de`) |
| RD-7 | P3 | defect | workspace file | `CobaltWorkspaceManager.kt:162` | `parseWorkspace` finds each folder with the regex `\{[^{}]*}`. A path or name with `{` or `}` breaks the match, and the folder is dropped with no message. | Parse the file with a JSON parser, such as the one of the platform, and report a folder entry that it cannot read. | FIXED (`15e3ffefa8de`, with the missing core library in `b0e04e78c9d1`) |
| RD-8 | P3 | design concern | Rust test gutter | `CobaltGutterTargets.kt:57` | The gutter icon of a test runs `cargo test <name>`. Cargo takes the name as a substring filter, so the icon of `add` also runs `add_two`. | Pass the module path and `-- --exact`, as RustRover does, or accept the wider run. | FIXED (`15e3ffefa8de`) |

CI workflow, build target, welcome window, Explorer, layout and folder attach: no findings.
