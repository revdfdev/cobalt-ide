# Cobalt IDE — Keep, Remove, Replace Tracker
Progress: tests 1/13 · review 0/13 · e2e 13/13 · staging 0/13        Active slice: 8

## Goal
Build a lean, custom-branded polyglot IDE (`Cobalt`, `revdfdev/cobalt-ide`) on IntelliJ IDEA Community: keep core JVM/platform tools and `intellij.webp`, remove unused bundled bloat and Ultimate promos, add native hybrid plugins for Go, Rust, Erlang, full Web (HTML, CSS/SCSS/SASS/LESS, ES6, TS, React, Node.js, Express, Vite, Next.js, NestJS, Vue, Svelte), OCaml, and C/C++, add two-tone Brackets/Sublime-style Cobalt themes, add VS Code-style multi-folder workspaces (`cobalt-workspace`), replace built-in VCS with `cobalt-vcs` (`gitui`), add a pure-Kotlin database workbench (`cobalt-db`: SQLite, PostgreSQL, MySQL, MongoDB, Redis/DragonflyDB, ClickHouse, ScyllaDB/Cassandra, Typesense, Elasticsearch), add a 4-field Run Configuration panel (`cobalt-run`), and add an Open VSX / `.vsix` extension host (`cobalt-vscode-host`).

## Boundary   (approved by the user; changes need a new approval)
Changes: `cobalt-customization/`, `build/cobalt-images/`, `build/src/org/jetbrains/intellij/build/CobaltProperties.kt`, `build/src/CobaltInstallersBuildTarget.kt`, `cobalt_installers.cmd`, `Dockerfile`, `.github/workflows/Cobalt.yml`, `.github/actions/build_ide/action.yml`, `.github/workflows/ide_build_and_upload.yml`, `plugins/cobalt-{go,rust,erlang,web,ocaml,cpp,ai,vcs,db,workspace,run,vscode-host}/`, `.idea/modules.xml`, `README.md`.
Reaches: `CobaltProperties.kt` bundled plugin list (`.removeAll(...)` and `.addAll(...)`), `additionalVmOptions` (AI promo + Ultimate promo hint suppression), `ideaCommunityWindowsCustomizer` overrides (`uninstallFeedbackUrl`).
Stays the same: upstream `platform/`, `community-resources/`, `IdeaCommunityProperties`, `AndroidStudioProperties`, `IntelliJ_IDEA.yml`, `PyCharm.yml`, `intellij.webp`, Java/Kotlin/Maven/Gradle/JUnit, Terminal, JSON, YAML, TOML, Shell, Markdown, HTML tools, EditorConfig, Properties, TextMate, MCP server.

## Traceability
<!-- One testable AC per row. A stage cell: `command → result`, commit. -->
| ID | Requirement | AC (one testable statement) | Tests | Review | E2E | Staging |
|----|-------------|-----------------------------|-------|--------|-----|---------|
| R1 | CI baseline build | `Cobalt.yml` builds and uploads Linux `.tar.gz`, Windows `.exe`, and macOS `.sit`/`.dmg` from `CobaltInstallersBuildTarget` with no unit tests run | — | — | N/A (not requested) | — |
| R2 | Branding & license cleanup | `uninstallFeedbackUrl` in `CobaltProperties.kt` no longer points to `jetbrains.com`, and `cobalt-customization/` keeps `NOTICE.txt` attribution | — | — | N/A (not requested) | — |
| R3 | Keep core + `intellij.webp` | Cobalt bundles `java`, `kotlin`, `maven`, `gradle`, `junit`, `terminal`, `json`, `yaml`, `toml`, `sh`, `markdown`, `html.tools`, `editorconfig`, `properties`, `textmate`, `mcpserver`, and `intellij.webp` | — | — | N/A (not requested) | — |
| R4 | Remove unused bloat (keep AI agent host) | `CobaltProperties.kt` removes `featuresTrainer`, `performanceTesting`, `copyright`, `keymap.eclipse`, `keymap.visualStudio`, `keymap.netbeans`, `grazie`, `mermaid`, `eclipse`, `testng`, `java.i18n`, `java.coverage`, `java.decompiler`, `javaFX.community`, `groovy.live.templates`, keeps `groovy.scripting` (the Groovy plugin requires it) and `java.byteCodeViewer`, keeps `com.intellij.ml.llm` enabled with `-Dllm.show.ai.promotion.window.on.start=false`, and builds cleanly in CI | — | — | N/A (not requested) | — |
| R5 | Language plugins compile | `plugins/cobalt-{go,rust,erlang,web,ocaml,cpp}` all compile and bundle cleanly inside `Cobalt.yml` with `ExecutionException`, case-insensitive extensions, and per-project missing-binary notification deduplication | — | — | N/A (not requested) | — |
| R6 | Replace built-in VCS | `plugins/cobalt-vcs/` provides `gitui`, `CobaltProperties.kt` keeps the Git plugin (`intellij.vcs.git`) and removes `intellij.vcs.git.commit.modal`, `intellij.vcs.github.plugin`, and `intellij.vcs.gitlab` without breaking startup | — | — | N/A (not requested) | — |
| R7 | Database tool — SQL | `plugins/cobalt-db/` connects to SQLite, PostgreSQL, and MySQL with schema tree, SQL console, results grid, and `PasswordSafe` credentials | — | — | N/A (not requested) | — |
| R8 | Database tool — MongoDB | `plugins/cobalt-db/` lists databases/collections, filters JSON documents, and runs queries/aggregations with `PasswordSafe` credentials | — | — | N/A (not requested) | — |
| R9 | Database tool — Redis / DragonflyDB | `plugins/cobalt-db/` browses Redis and DragonflyDB keys with `SCAN` (never `KEYS *`), views/edits strings/hashes/lists/sets/sorted sets with TTL, and runs commands with optional TLS and `PasswordSafe` credentials | — | — | N/A (not requested) | — |
| R10 | Cobalt two-tone themes | Cobalt ships **Cobalt Two-Tone** (dark gunmetal-slate chrome + light off-white editor, Brackets/Sublime style) and **Cobalt Obsidian** (dark midnight-cobalt chrome + slate editor) | — | — | N/A (not requested) | — |
| R11 | Multi-folder workspaces | `plugins/cobalt-workspace/` provides 1-click `File → Add Folder to Workspace…`, right-click `Remove Folder from Workspace` (unmounts only, never deletes files), `.cobalt-workspace` save/reopen, and remembers the last-used folder without forcing `~/CobaltProjects` | — | — | N/A (not requested) | — |
| R12 | External AI sidebar | `plugins/cobalt-ai/` provides a right-sidebar tool window hosting Claude Code (`claude`) and Antigravity (`agy`) directly in the active project root with zero dependency on JetBrains AI (`com.intellij.ml.llm` is not bundled in `intellij-community`) | — | — | N/A (not requested) | — |
| R13 | DAP debugger | `plugins/cobalt-debug/` debugs Go (`dlv dap`), Rust/C/C++ (`lldb-dap`), C/C++ (GDB 14+) and Node.js (`js-debug`) through the **Cobalt Debug** run configuration: line breakpoints with conditions and log points, stepping, threads, frames, variables, watches, evaluation, set value, run to cursor, and attach to a process | `./tools/bt.cmd //plugins/cobalt-debug/tests:tests_test` → 18 passed (2026-12-30), `806830e4ea0f` | — | Linux package, debug sessions by hand → Go, C, C++, Rust and Node.js stop at a breakpoint, `806830e4ea0f` (2026-12-30). Condition, log point, set value, evaluate, step, stop and attach work. Not checked: run to cursor, Windows, macOS | — |

## Slices
1. Wait for CI run `52507003157` baseline result → R1, R3, R5 (Go/Rust/Erlang)
2. Strip unused bloat (keeping `intellij.webp`), set `eap="false"`, keep `com.intellij.ml.llm` (promo popup off), override `uninstallFeedbackUrl`, and verify all 6 language plugins in CI → R2, R3, R4, R5, R12
3. Ship Cobalt Two-Tone & Cobalt Obsidian themes → R10
4. Build `plugins/cobalt-workspace/` (multi-folder `.cobalt-workspace`) → R11
5. Build `plugins/cobalt-vcs/` and remove built-in Git/GitHub/GitLab plugins → R6
6. Build `plugins/cobalt-db/` (SQLite, PostgreSQL, MySQL) → R7
7. Add MongoDB support to `plugins/cobalt-db/` → R8
8. Add Redis / DragonflyDB support to `plugins/cobalt-db/` → R9

## Next step
Fix the complaints of the review of 2026-12-31, in `~/agent-config/workspaces/cobalt-ide/.agents/trackers/cobalt-review-fixes.md`. Slice 1 starts after the user's go.

## Decisions
- Product name `Cobalt` with separate `cobalt-customization/` module and `CobaltProperties.kt` (mirrors `AndroidStudioProperties`) — keeps upstream merges clean; rejected editing `community-resources/` directly.
- Hybrid native plugins (`Lexer`/`Parser`/`PSI`/highlighting/braces/commenter + official LSP backend via `platform/lsp`) — native editor UX with compiler-accurate semantics; rejected pure TextMate/LSP-only wrappers and pure from-scratch type checkers.
- Language stack: Go, Rust, Erlang, React/TS/JS/Node.js, OCaml, C/C++, Java/Kotlin — dropped Gleam and Elixir because the user uses Erlang.
- Installer CI (`Cobalt.yml`) runs no unit tests (`includingTestsInModules = emptyList()`) — user decision to keep full CI builds fast and off-machine.
- Keep `intellij.webp`, skip bundling Spring Boot/Ktor plugins (standard Maven/Gradle already works), defer Android (`android/` checkout pinned in CI only for `jpsModelToBazel`).
- Keep upstream `intellij_idea` and `pycharm` stages in `Dockerfile` — avoids merge conflicts with upstream.
- Replace built-in VCS with `plugins/cobalt-vcs/` embedding `gitui` (Rust Git TUI) via `pty4j` — instant even on huge repos like `intellij-community` and zero IntelliJ Git lag; rejected `lazygit` and building a separate custom Git GUI from scratch.
- Add `cobalt-db` (SQL, MongoDB, Redis/DragonflyDB), two-tone Brackets/Sublime-style themes, and VS Code-style `cobalt-workspace` as bundled plugins inside Cobalt — rejected relying only on external standalone apps or IntelliJ's `Project Structure → Modules` dialog.
- Build `plugins/cobalt-ai/` as a dedicated right-sidebar AI tool window hosting `claude` and `agy` directly in the project root — `com.intellij.ml.llm` is not bundled in `intellij-community`, so relying on JetBrains AI -> Settings -> Agents does not work out of the box.
- Upstream sync cadence: merge from `JetBrains/intellij-community` **monthly** or on each **IntelliJ Community release**; after each merge, update `android_ref` in `.github/workflows/Cobalt.yml`, re-check `cobaltRemovedPlugins` in `CobaltProperties.kt`, and run `Cobalt.yml` green before adding features.
- `cobalt-debug` is one DAP client on the platform library `lsp4j.debug` and the XDebugger UI, with Delve, `lldb-dap`, GDB and `js-debug` found on the PATH or in Settings. Microsoft's C++ adapter is not used because its license limits it to VS Code. MSVC builds show STL containers as raw fields because LLDB reads no `.natvis` files.
- After `cobalt-debug`, no new feature starts for one week. Only fixes go in.
- The themes, languages and snippets of VS Code extensions come later (user, 2026-12-30). The debugger came first.
- Release versioning: public tag **`cobalt/v0.0.1`** (moving to `v1.0.0` after signing + Apache 2.0 `LICENSE.txt` swap); internal `CobaltApplicationInfo.xml` keeps `2027.1` / `CB-271` to track the IntelliJ base.

## Risks
- Removing a bundled plugin that a kept plugin depends on can fail plugin verification or startup → handled in slice 2 by CI verification of `Cobalt.yml`.
- `JetBrains/android` `master` moving ahead of our snapshot breaks `jpsModelToBazel` / Bazel loading → handled by pinning `android_ref` to `83c9f01c7a01d6d78da135bd5f76db43db83d75a` in `Cobalt.yml`.
- Distributing installers requires keeping `NOTICE.txt`, Apache 2.0 license, and stripping JetBrains branding/URLs (`uninstallFeedbackUrl`) → handled in slice 2 (R2).

## Defects
- D1, P1, fixed (commit `0e2ef7e5ff77`): all 5 LSP providers threw `IllegalStateException` instead of `ExecutionException` on missing binary.
- D2, P1, fixed (commit `0e2ef7e5ff77`): `ErlangLspIntegrationProvider` checked `endsWith("elp")`, missing `elp.exe`/`elp.cmd` on Windows.
- D3, P2, fixed (commit `0e2ef7e5ff77`): case-sensitive file extension checks in LSP providers.
- D4, P2, fixed (commit `0e2ef7e5ff77`): repeated missing-binary balloon notifications without per-project deduplication.
- D5, P2, fixed (commit `9184ca99942b`): `WebLexer.lexTemplateString()` did not track `${...}` nesting depth.
- D6, P2, parked by user: no unit tests written for Cobalt plugins (installer CI stays test-free by request).
- D8, P1, fixed (2026-12-30): Open VSX stops in the middle of a large package. The download now continues from the same byte and waits up to 5 minutes for new data.
- D9, P2, fixed (2026-12-30): with Volta, the js-debug server stayed after the end of a Node.js session, also after the IDE closed.
- D10, P2, fixed (2026-12-30): a stop in the tab of the Node.js program ended only the tab. The program continued.
- D11, P3, fixed (2026-12-30): Rust values showed only addresses when the `rustc` of the Linux distribution came first on the PATH.
- D7, P3, parked by user: `Dockerfile` uses unpinned `ubuntu:22.04` for public GitHub runner compatibility.

## Proposed scope
- `plugins/cobalt-devops/`: DevOps & Observability panel — **Docker / Compose** (containers, start/stop/restart, logs, exec), **Kubernetes / Helm** (contexts, namespaces, pods/deployments/services, logs, `port-forward`, exec, `yaml-language-server` / `helm_ls`), **Terraform** (`terraform-ls`), and **Grafana / Prometheus / Loki** HTTP query tab (PromQL, LogQL, dashboard links).
- Later: themes, languages and snippets of VS Code extensions.
  - A converter in `plugins/cobalt-vscode-host` turns `contributes.themes` into a theme of the IDE. The themes are in the normal theme list. After the installation, a list lets the user choose one, as in VS Code.
  - The bundled `textmate` plugin reads the folder of the extension (`TextMateUserBundlesSettings`). It loads grammars and snippets. Go, Rust and the other languages of Cobalt keep their own support.
  - The removal of the extension removes its themes and languages. If its theme is active, the IDE goes back to the default theme.
  - File icon themes come after that.
- Order after the themes: errors and completion, tree views and status bar, debuggers, source control.
- `cobalt-debug` ideas, not approved: download js-debug automatically, and let the user choose the exceptions that stop the program.
- VSIX as the plugin system: a Kotlin layer connects the `vscode.*` API to the IntelliJ features (editor events, input dialogs, language features, DAP). It replaces the JetBrains Marketplace later. The Marketplace stays until then. The extension host of VSCodium (MIT) runs the extensions, and `exthost/` answers its calls in Kotlin. Claude Code and Antigravity run on it. References: RSCode (`docs/extension-host.md`, Apache 2.0) for the bridge.
- Native language polish layer for Go, Rust, Erlang, OCaml, and C/C++: New File actions + templates (Web already done), `FoldingBuilder`, `StructureView`, `QuoteHandler` / Enter handlers, Live Templates, and external formatters (`gofmt`, `rustfmt`, `prettier`, `clang-format`, `ocamlformat`, `rebar3 fmt`).
- Bundling Android Studio modules (`intellij.android.*`) if the user later chooses to ship Android built-in.
- Release signing and replacing `LICENSE.txt` with Apache 2.0 + own terms before any public distribution.
