# Cobalt IDE — Keep, Remove, Replace Tracker
Progress: tests 0/9 · review 0/9 · e2e 9/9 · staging 0/9        Active slice: 1

## Goal
Build a lean, custom-branded polyglot IDE (`Cobalt`, `revdfdev/cobalt-ide`) on IntelliJ IDEA Community: keep core JVM/platform tools and `intellij.webp`, remove unused bundled bloat, add native hybrid plugins for Go, Rust, Erlang, React/TS/JS/Node.js, OCaml, and C/C++, replace built-in VCS with `cobalt-vcs`, and add a native database plugin (`cobalt-db`: SQLite, PostgreSQL, MySQL, MongoDB, Redis).

## Boundary   (approved by the user; changes need a new approval)
Changes: `cobalt-customization/`, `build/cobalt-images/`, `build/src/org/jetbrains/intellij/build/CobaltProperties.kt`, `build/src/CobaltInstallersBuildTarget.kt`, `cobalt_installers.cmd`, `Dockerfile`, `.github/workflows/Cobalt.yml`, `.github/actions/build_ide/action.yml`, `.github/workflows/ide_build_and_upload.yml`, `plugins/cobalt-{go,rust,erlang,web,ocaml,cpp,vcs,db}/`, `.idea/modules.xml`, `README.md`.
Reaches: `CobaltProperties.kt` bundled plugin list (`.removing(...)` and `.addAll(...)`), `ideaCommunityWindowsCustomizer` overrides (`uninstallFeedbackUrl`).
Stays the same: upstream `platform/`, `community-resources/`, `IdeaCommunityProperties`, `AndroidStudioProperties`, `IntelliJ_IDEA.yml`, `PyCharm.yml`, `intellij.webp`, Java/Kotlin/Maven/Gradle/JUnit, Terminal, JSON, YAML, TOML, Shell, Markdown, HTML tools, EditorConfig, Properties, TextMate, MCP server.

## Traceability
<!-- One testable AC per row. A stage cell: `command → result`, commit. -->
| ID | Requirement | AC (one testable statement) | Tests | Review | E2E | Staging |
|----|-------------|-----------------------------|-------|--------|-----|---------|
| R1 | CI baseline build | `Cobalt.yml` builds and uploads Linux `.tar.gz`, Windows `.exe`, and macOS `.sit`/`.dmg` from `CobaltInstallersBuildTarget` with no unit tests run | — | — | N/A (not requested) | — |
| R2 | Branding & license cleanup | `uninstallFeedbackUrl` in `CobaltProperties.kt` no longer points to `jetbrains.com`, and `cobalt-customization/` keeps `NOTICE.txt` attribution | — | — | N/A (not requested) | — |
| R3 | Keep core + `intellij.webp` | Cobalt bundles `java`, `kotlin`, `maven`, `gradle`, `junit`, `terminal`, `json`, `yaml`, `toml`, `sh`, `markdown`, `html.tools`, `editorconfig`, `properties`, `textmate`, `mcpserver`, and `intellij.webp` | — | — | N/A (not requested) | — |
| R4 | Remove unused bundled bloat | `CobaltProperties.kt` removes `featuresTrainer`, `performanceTesting`, `copyright`, `keymap.eclipse`, `keymap.visualStudio`, `keymap.netbeans`, `grazie`, `mermaid`, `eclipse`, `testng`, `java.i18n`, `java.byteCodeViewer`, `java.coverage`, `java.decompiler`, `javaFX.community`, `groovy.scripting`, `groovy.live.templates` and still builds cleanly in CI | — | — | N/A (not requested) | — |
| R5 | Language plugins compile | `plugins/cobalt-{go,rust,erlang,web,ocaml,cpp}` all compile and bundle cleanly inside `Cobalt.yml` with `ExecutionException`, case-insensitive extensions, and per-project missing-binary notification deduplication | — | — | N/A (not requested) | — |
| R6 | Replace built-in VCS | `plugins/cobalt-vcs/` provides the docked VCS replacement and `CobaltProperties.kt` removes `intellij.vcs.git`, `intellij.vcs.git.commit.modal`, `intellij.vcs.github.plugin`, and `intellij.vcs.gitlab` without breaking startup | — | — | N/A (not requested) | — |
| R7 | Database tool — SQL | `plugins/cobalt-db/` connects to SQLite, PostgreSQL, and MySQL with schema tree, SQL console, results grid, and `PasswordSafe` credentials | — | — | N/A (not requested) | — |
| R8 | Database tool — MongoDB | `plugins/cobalt-db/` lists databases/collections, filters JSON documents, and runs queries/aggregations with `PasswordSafe` credentials | — | — | N/A (not requested) | — |
| R9 | Database tool — Redis | `plugins/cobalt-db/` browses keys with `SCAN` (never `KEYS *`), views/edits strings/hashes/lists/sets/sorted sets with TTL, and runs commands with optional TLS and `PasswordSafe` credentials | — | — | N/A (not requested) | — |

## Slices
1. Wait for CI run `52507003157` baseline result → R1, R3, R5 (Go/Rust/Erlang)
2. Strip unused bloat (keeping `intellij.webp`), override `uninstallFeedbackUrl`, and verify all 6 language plugins in CI → R2, R3, R4, R5
3. Build `plugins/cobalt-vcs/` and remove built-in Git/GitHub/GitLab plugins → R6
4. Build `plugins/cobalt-db/` (SQLite, PostgreSQL, MySQL) → R7
5. Add MongoDB support to `plugins/cobalt-db/` → R8
6. Add Redis support to `plugins/cobalt-db/` → R9

## Next step
Wait for GitHub Actions run `52507003157` to finish, then confirm the `cobalt-vcs` approach (`lazygit`/`gitui` embedded via `pty4j` vs native GUI) before starting slice 2 and slice 3.

## Decisions
- Product name `Cobalt` with separate `cobalt-customization/` module and `CobaltProperties.kt` (mirrors `AndroidStudioProperties`) — keeps upstream merges clean; rejected editing `community-resources/` directly.
- Hybrid native plugins (`Lexer`/`Parser`/`PSI`/highlighting/braces/commenter + official LSP backend via `platform/lsp`) — native editor UX with compiler-accurate semantics; rejected pure TextMate/LSP-only wrappers and pure from-scratch type checkers.
- Language stack: Go, Rust, Erlang, React/TS/JS/Node.js, OCaml, C/C++, Java/Kotlin — dropped Gleam and Elixir because the user uses Erlang.
- Installer CI (`Cobalt.yml`) runs no unit tests (`includingTestsInModules = emptyList()`) — user decision to keep full CI builds fast and off-machine.
- Keep `intellij.webp`, skip bundling Spring Boot/Ktor plugins (standard Maven/Gradle already works), defer Android (`android/` checkout pinned in CI only for `jpsModelToBazel`).
- Keep upstream `intellij_idea` and `pycharm` stages in `Dockerfile` — avoids merge conflicts with upstream.
- Replace built-in VCS and add `cobalt-db` (SQL, MongoDB, Redis) as bundled plugins inside Cobalt — rejected relying only on external standalone apps.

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
- D7, P3, parked by user: `Dockerfile` uses unpinned `ubuntu:22.04` for public GitHub runner compatibility.

## Proposed scope
- `StructureView`, `FoldingBuilder`, and build/run configurations (`go run`/`go build`, Cargo, `rebar3`, Node/npm/Vite, `dune`, CMake/Make) for each of the 6 language plugins.
- Bundling Android Studio modules (`intellij.android.*`) if the user later chooses to ship Android built-in.
- Release signing and publishing for Linux `.tar.gz`, Windows `.exe`, and macOS `.dmg`.
