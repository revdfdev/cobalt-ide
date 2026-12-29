<p align="center">
  <img src="cobalt-customization/resources/cobalt_logo.png" alt="Cobalt IDE Splash" width="640" />
</p>

<h1 align="center">Cobalt IDE</h1>

<p align="center">
  <strong>One open, lean polyglot IDE built on IntelliJ IDEA Community (Apache 2.0)</strong><br />
  No Ultimate upsells. No proprietary AI lock-in. Open LSP, Open VSX, 9-engine DB workbench, <code>gitui</code>, and a 4-field runner in one desktop app.
</p>

<p align="center">
  <a href="https://github.com/revdfdev/cobalt-ide/actions/workflows/Cobalt.yml">Build Status</a> ·
  <a href="https://github.com/revdfdev/cobalt-ide/releases">Releases</a> ·
  <a href=".agents/trackers/cobalt-ide.md">Tracker</a>
</p>

---

## Why Cobalt

Cobalt keeps IntelliJ IDEA Community's editor, indexing, JVM tooling, and `intellij.webp`, strips unused bundled bloat and JetBrains Ultimate promo pages, and adds focused open-source plugins in isolated directories so upstream merges stay clean:

- **One IDE across stacks:** Java, Kotlin, Go, Rust, Erlang, OCaml, C/C++, and full Web/Node (**HTML, CSS/SCSS/SASS/LESS, ES6+, TypeScript, React, Node.js, Express, Vite, Next.js, NestJS, Vue, Svelte**).
- **LSP semantic tokens enabled everywhere:** every Cobalt language plugin sends explicit `languageId` values and requests `textDocument/semanticTokens/full` from its language server.
- **No paid AI lock-in:** right-sidebar **`Cobalt AI`** panel for **Claude Code** (`claude`), **Antigravity** (`agy`), and **Codex** (`codex`) with real interactive terminal TUIs, plus **`OSS AI Host`** powered by **Open VSX** (`open-vsx.org`) and local `.vsix` packages.
- **Built-in developer tools:** multi-folder `.cobalt-workspace` projects, **`gitui`** replacing bundled Git/GitHub/GitLab, a pure-Kotlin **9-engine database workbench** (`cobalt-db`), and a **4-field Run panel** (`cobalt-run`).
- **Two custom themes:** **Cobalt Two-Tone** (dark gunmetal-slate chrome + light off-white editor, Brackets/Sublime style) and **Cobalt Obsidian** (midnight-cobalt dark variant), with faceted cobalt prism icons across Linux, Windows, and macOS.

---

## Included Plugins

### Languages (Native plugin + LSP)

| Stack | Plugin | Extensions | LSP Backend |
|---|---|---|---|
| **Java / Kotlin** | Upstream IntelliJ Community | `.java`, `.kt`, `.kts` | Built-in (Maven, Gradle, JUnit) |
| **Go** | [`plugins/cobalt-go/`](plugins/cobalt-go) | `.go` | `gopls` |
| **Rust** | [`plugins/cobalt-rust/`](plugins/cobalt-rust) | `.rs` | `rust-analyzer` |
| **Erlang** | [`plugins/cobalt-erlang/`](plugins/cobalt-erlang) | `.erl`, `.hrl`, `.escript` | `elp` or `erlang_ls` |
| **Web / Node** | [`plugins/cobalt-web/`](plugins/cobalt-web) | `.js`, `.mjs`, `.cjs`, `.ts`, `.mts`, `.cts`, `.jsx`, `.tsx`, `.vue`, `.svelte`, `.css`, `.scss`, `.sass`, `.less`, `.html`, `.htm` | `typescript-language-server`, `vue-language-server`, `svelteserver`, `vscode-css-language-server`, `vscode-html-language-server` |
| **OCaml** | [`plugins/cobalt-ocaml/`](plugins/cobalt-ocaml) | `.ml`, `.mli` | `ocamllsp` |
| **C / C++** | [`plugins/cobalt-cpp/`](plugins/cobalt-cpp) | `.c`, `.h`, `.cc`, `.cpp`, `.cxx`, `.hh`, `.hpp`, `.hxx`, `.ipp`, `.tpp` | `clangd` |

`plugins/cobalt-web/` also includes starter templates under **New → Cobalt Web File** (TypeScript, React `.tsx`, Vue `.vue`, Svelte `.svelte`, Next.js `page.tsx`, NestJS `.controller.ts`, CSS) and suppresses JetBrains Ultimate banners on web files.

### AI & Open Extensions

| Tool window | Plugin | What it does |
|---|---|---|
| **Cobalt AI** (right sidebar) | [`plugins/cobalt-ai/`](plugins/cobalt-ai) | Tabs for **Claude Code** (`claude`), **Antigravity** (`agy`), and **Codex** (`codex`). Launches live interactive terminal TUIs in the active project root or runs quick prompts (`Ctrl+Enter`). |
| **OSS AI Host** (right sidebar) | [`plugins/cobalt-vscode-host/`](plugins/cobalt-vscode-host) | Searches and installs extensions from the **Open VSX Registry** (`https://open-vsx.org/api`) or local `.vsix` files with Zip Slip protection. Runs extension entrypoints on **Bun** (with **Node** fallback) over stdio JSON-RPC and mounts webviews in JCEF with a tokenized `127.0.0.1` asset server. |

### Core Tools

| Tool / Menu | Plugin | What it does |
|---|---|---|
| **Cobalt Workspace** (`File` menu) | [`plugins/cobalt-workspace/`](plugins/cobalt-workspace) | VS Code-style multi-folder workspaces: **Add Folder to Workspace…**, **Open Workspace…**, **Save Workspace As…** (`.cobalt-workspace`), and right-click **Remove Folder from Workspace** (never deletes files on disk). Stores wrapper `.iml` files inside the active project's `.idea/cobalt-workspace/`. |
| **Cobalt Git** (left sidebar / `Tools`) | [`plugins/cobalt-vcs/`](plugins/cobalt-vcs) | Launches **`gitui`** inside the embedded terminal for any workspace repo. Replaces bundled `intellij.vcs.git`, `intellij.vcs.git.commit.modal`, `intellij.vcs.github.plugin`, and `intellij.vcs.gitlab`. |
| **Cobalt DB** (right sidebar) | [`plugins/cobalt-db/`](plugins/cobalt-db) | Pure-Kotlin client with zero extra driver downloads for **SQLite**, **PostgreSQL**, **MySQL**, **MongoDB**, **Redis / DragonflyDB**, **ClickHouse**, **ScyllaDB / Cassandra**, **Typesense**, and **Elasticsearch**. OS keychain passwords (`PasswordSafe`), URI paste, MongoDB `SCRAM-SHA-256`/`SCRAM-SHA-1`/`authSource`, `SCAN`-only Redis browsing, multi-tab query workbench, syntax highlighting, history, bookmarks, pagination, and CSV/JSON export. |
| **Cobalt Run** (bottom bar) | [`plugins/cobalt-run/`](plugins/cobalt-run) | 4-field Run Configuration panel (**Action**, live **Command preview**, **Directory**, collapsible **Args / Env**). Auto-detects `go.mod`, `Cargo.toml`, `rebar.config`, `package.json` (npm/pnpm/yarn/bun for Node, Express, NestJS, Next.js, Vite, React, Vue, Svelte), `dune-project`, `CMakeLists.txt`, and `Makefile`. |

---

## Where to Find Everything in the UI

- **Right sidebar:** `Cobalt AI` · `OSS AI Host` · `Cobalt DB`
- **Left sidebar:** `Project` · `Cobalt Git`
- **Bottom bar:** `Cobalt Run`
- **Menus:** `File → Add Folder to Workspace…` · `Open Workspace…` · `Save Workspace As…` · `Tools → Open gitui` · `New → Cobalt Web File`
- **Themes:** `Settings → Appearance → Theme` → **Cobalt Two-Tone** / **Cobalt Obsidian**

---

## Optional Local Tools

Cobalt connects to standard open binaries on `PATH` (each can be overridden with a JVM property):

| Tool | Purpose | Override property |
|---|---|---|
| `gopls` | Go LSP | `-Dcobalt.go.gopls.path` |
| `rust-analyzer` | Rust LSP | `-Dcobalt.rust.analyzer.path` |
| `elp` / `erlang_ls` | Erlang LSP | `-Dcobalt.erlang.lsp.path` |
| `typescript-language-server` | JS / TS / React / Node / Next / Nest LSP | `-Dcobalt.web.tsserver.path` |
| `vue-language-server` | Vue LSP | `-Dcobalt.web.vue.path` |
| `svelteserver` | Svelte LSP | `-Dcobalt.web.svelte.path` |
| `vscode-css-language-server` | CSS / SCSS / SASS / LESS LSP | `-Dcobalt.web.css.path` |
| `vscode-html-language-server` | HTML LSP | `-Dcobalt.web.html.path` |
| `ocamllsp` | OCaml LSP | `-Dcobalt.ocaml.lsp.path` |
| `clangd` | C / C++ LSP | `-Dcobalt.cpp.clangd.path` |
| `gitui` | Git TUI (`Cobalt Git`) | `-Dcobalt.vcs.gitui.path` |
| `claude` / `agy` / `codex` | Interactive AI CLIs (`Cobalt AI`) | `-Dcobalt.ai.{claude,agy,codex}.path` |
| `bun` or `node` | Extension host runtime (`OSS AI Host`) | `-Dcobalt.vscode.runtime.path` |

---

## Build & Architecture

Cobalt follows the same isolation pattern as `AndroidStudioProperties` so upstream `intellij-community` merges stay clean:

- [`cobalt-customization/`](cobalt-customization) — `CobaltApplicationInfo.xml` (`CB` prefix, `eap="false"`), `CobaltPlugin.xml`, faceted prism SVG icons, splash images, and Cobalt themes.
- [`build/cobalt-images/`](build/cobalt-images) — Linux, Windows, and macOS installer/launcher assets.
- [`build/src/org/jetbrains/intellij/build/CobaltProperties.kt`](build/src/org/jetbrains/intellij/build/CobaltProperties.kt) — strips 21 unused/replaced bundled plugins (keeps `intellij.webp`), bundles all Cobalt plugins, clears `uninstallFeedbackUrl`, and sets `-Dllm.show.ai.promotion.window.on.start=false` and `-Didea.ultimate.features.hints.enabled=false`.
- [`build/src/CobaltInstallersBuildTarget.kt`](build/src/CobaltInstallersBuildTarget.kt) — distribution entry point used by [`.github/workflows/Cobalt.yml`](.github/workflows/Cobalt.yml).

### Trigger a CI build
Run the **Cobalt IDE** workflow (`Cobalt.yml`) via GitHub Actions `workflow_dispatch` (or push a `cobalt/v*` tag). Artifacts are uploaded for Linux (`.tar.gz`), Windows (`.exe`/`.zip`), and macOS (`.sit`/`.dmg`).

---

## Roadmap

- **`plugins/cobalt-debug/`:** single Debug Adapter Protocol (DAP) plugin plugged into IntelliJ's built-in XDebugger UI for **Go** (`dlv dap`), **Rust / C / C++** (`lldb-dap`), and **Node.js / JS / TS / React** (`js-debug`), alongside the bundled JVM debugger for Java and Kotlin.
- **`OSS AI Host` extensions:** convert VS Code `contributes.themes` JSON into Cobalt editor `.xml` schemes, wire `.tmLanguage.json` grammars into the bundled `textmate` plugin for unbundled languages (Zig, Elixir, PHP), and iterate against live `.vsix` packages (extra `vscode.*` APIs, `cobalt://` OAuth callbacks).
- **Language polish:** New File templates, code folding, `StructureView`, and external formatters (`gofmt`, `rustfmt`, `prettier`, `clang-format`, `ocamlformat`, `rebar3 fmt`) across Go, Rust, Erlang, OCaml, and C/C++.
- **Distribution prep:** signed installers and swapping root `LICENSE.txt` to Apache 2.0 (retaining `NOTICE.txt`).

---

## License & Attribution

Cobalt builds on [IntelliJ IDEA Community Edition](https://github.com/JetBrains/intellij-community) (Apache 2.0 License). Original copyright headers and `NOTICE.txt` attributions are preserved. Extensions installed via Open VSX remain under their respective licenses.
