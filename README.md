<p align="center">
  <img src="cobalt-customization/resources/cobalt.svg" alt="Cobalt IDE Icon" width="72" />
</p>

<h1 align="center">Cobalt IDE</h1>

<p align="center">
  <strong>The Polyglot IDE for Platform Engineers.</strong><br />
  Built on IntelliJ IDEA Community (Apache 2.0). Open LSP. Open VSX. 9-engine DB workbench. <code>gitui</code>. Zero upsells.
</p>

<p align="center">
  <a href="https://github.com/revdfdev/cobalt-ide/actions/workflows/Cobalt.yml"><img src="https://img.shields.io/github/actions/workflow/status/revdfdev/cobalt-ide/Cobalt.yml?branch=master&label=build&color=22c55e" alt="Build Status" /></a>
  <img src="https://img.shields.io/badge/version-v0.1.0-3b82f6" alt="Version v0.1.0" />
  <img src="https://img.shields.io/badge/license-Apache%202.0-22c55e" alt="License Apache 2.0" />
  <img src="https://img.shields.io/badge/platform-Linux%20%7C%20Windows%20%7C%20macOS-f97316" alt="Platforms" />
  <img src="https://img.shields.io/badge/LSP-semantic%20tokens-2563eb" alt="LSP Semantic Tokens" />
  <img src="https://img.shields.io/badge/extensions-Open%20VSX-f59e0b" alt="Open VSX" />
  <img src="https://img.shields.io/badge/databases-9%20engines-10b981" alt="9 Database Engines" />
</p>

<p align="center">
  <img src="cobalt-customization/resources/cobalt_logo.png" alt="Cobalt IDE Splash Screen" width="760" />
</p>

<p align="center">
  <a href="#why-cobalt">Why Cobalt</a> ·
  <a href="#everything-in-one-window">Features</a> ·
  <a href="#supported-stacks">Stacks</a> ·
  <a href="#cobalt-db--9-engines-zero-drivers">Databases</a> ·
  <a href="#ai--open-vsx-host">AI & Open VSX</a> ·
  <a href="#cobalt-vs-the-usual-pile">Compare</a> ·
  <a href="#roadmap">Roadmap</a>
</p>

---

## Why Cobalt

Platform engineers do not live in one language, one repo, or one database. In a normal day you jump between **Go services, Rust engines, TypeScript/React/Next.js frontends, NestJS/Express APIs, C/C++ tooling, Erlang/OCaml systems, Postgres, MongoDB, Redis/DragonflyDB, ClickHouse, ScyllaDB, Typesense, and Elasticsearch** — plus multiple Git repos at once.

**Cobalt** puts all of it in **one fast, Apache 2.0 desktop IDE** with:
- **Zero "Try Ultimate" nag banners** and zero paid AI popups.
- **No external marketplace lock-in** — uses the open **Open VSX Registry** (`open-vsx.org`).
- **Zero extra database driver downloads** — 9 engines built right in with pure-Kotlin clients.
- **Clean upstream isolation** — lives alongside IntelliJ IDEA Community (same pattern as Android Studio) so upstream updates stay straightforward.

---

## Everything in One Window

| Capability | Status | What you get |
|---|---|---|
| **Polyglot Languages + LSP** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Native lexer/parser/highlighting + LSP **semantic tokens** for Go, Rust, Erlang, OCaml, C/C++, and full Web/Node, plus upstream Java/Kotlin. |
| **Cobalt AI Sidebar** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Right-sidebar tabs for **Claude Code** (`claude`), **Antigravity** (`agy`), and **Codex** (`codex`) with real interactive terminal TUIs and quick prompt runner. |
| **OSS AI Host (Open VSX)** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Search and install Open VSX / local `.vsix` extensions. Runs on **Bun** (Node fallback) over JSON-RPC with JCEF webviews and a tokenized `127.0.0.1` asset server. |
| **Cobalt DB (9 Engines)** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Multi-tab query workbench, syntax highlighting, history, bookmarks, pagination, Grid/JSON view, CSV/JSON export, URI paste, and OS keychain passwords. |
| **Cobalt Workspace** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | VS Code-style multi-folder `.cobalt-workspace` projects. Add/remove folders from anywhere without deleting files or polluting attached repos. |
| **Cobalt Git (`gitui`)** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Opens `gitui` in the embedded terminal for every workspace repo. The bundled Git plugin stays for users who prefer a UI. The GitHub and GitLab plugins are not bundled. |
| **Cobalt Run (4-field UI)** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Auto-detects `go.mod`, `Cargo.toml`, `rebar.config`, `package.json`, `dune-project`, `CMakeLists.txt`, and `Makefile`. Action picker, live preview, directory, collapsed Args/Env. |
| **Cobalt Themes & Icons** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | **Cobalt Two-Tone** (dark slate chrome + light off-white editor) & **Cobalt Obsidian** (midnight-cobalt dark), plus faceted prism icons on Linux, Windows, and macOS. |
| **DAP Debugger (`cobalt-debug`)** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | The **Cobalt Debug** run configuration debugs Go (`dlv dap`), Rust/C/C++ (`lldb-dap`), C/C++ (GDB 14+), and Node.js (`js-debug`) in the IDE debugger. Breakpoints, conditions, log points, stepping, threads, variables, watches, and attach to a process. Rust values show through the rustup LLDB formatters. |

---

## Supported Stacks

| Stack | Plugin | Extensions | LSP Backend |
|---|---|---|---|
| **Java / Kotlin** | Upstream IntelliJ Community | `.java`, `.kt`, `.kts` | Built-in (Maven, Gradle, JUnit) |
| **Go** | [`plugins/cobalt-go/`](plugins/cobalt-go) | `.go` | `gopls` |
| **Rust** | [`plugins/cobalt-rust/`](plugins/cobalt-rust) | `.rs` | `rust-analyzer` |
| **Erlang** | [`plugins/cobalt-erlang/`](plugins/cobalt-erlang) | `.erl`, `.hrl`, `.escript` | `elp` or `erlang_ls` |
| **Web / Node** | [`plugins/cobalt-web/`](plugins/cobalt-web) | `.js`, `.mjs`, `.cjs`, `.ts`, `.mts`, `.cts`, `.jsx`, `.tsx`, `.vue`, `.svelte`, `.css`, `.scss`, `.sass`, `.less`, `.html`, `.htm` | `typescript-language-server`, `vue-language-server`, `svelteserver`, `vscode-css-language-server`, `vscode-html-language-server` |
| **OCaml** | [`plugins/cobalt-ocaml/`](plugins/cobalt-ocaml) | `.ml`, `.mli` | `ocamllsp` |
| **C / C++** | [`plugins/cobalt-cpp/`](plugins/cobalt-cpp) | `.c`, `.h`, `.cc`, `.cpp`, `.cxx`, `.hh`, `.hpp`, `.hxx`, `.ipp`, `.tpp` | `clangd` |

> **Full Web & Backend JS/TS:** ES6+, TypeScript, React, Node.js, Express, Vite, Next.js, NestJS, Vue, Svelte, HTML, CSS/SCSS/SASS/LESS — with starter templates under **New → Cobalt Web File**.

---

## Cobalt DB — 9 Engines, Zero Drivers

Every engine runs in pure Kotlin (plus bundled SQLite JDBC), stores passwords exclusively in the OS keychain (`PasswordSafe`), enforces socket timeouts and a 500-row cap, and supports **Paste URI → Apply URI** (clearing the URI immediately after parsing).

| Engine | Protocol | Auth & Highlights |
|---|---|---|
| **SQLite** | Bundled JDBC | Local file browser, SQL console, table listing |
| **PostgreSQL** | Wire v3 (TCP/TLS) | `SSLRequest`, cleartext, MD5, `SCRAM-SHA-256` |
| **MySQL** | Protocol v10 (TCP/TLS) | `CLIENT_SSL` upgrade, `mysql_native_password`, `caching_sha2_password` |
| **MongoDB** | `OP_MSG` + BSON | `DEFAULT`, `SCRAM-SHA-256`, `SCRAM-SHA-1`, `NONE`, `authSource`, `Decimal128`, `Regex` |
| **Redis / DragonflyDB** | RESP2 (TCP/TLS) | Password-only (`requirepass`) & ACL auth, **strictly `SCAN`-based** (`KEYS` blocked) |
| **ClickHouse** | HTTP / HTTPS | `X-ClickHouse-User` / `X-ClickHouse-Key`, auto `FORMAT TSVWithNames` |
| **ScyllaDB / Cassandra** | CQL Binary v4 (TCP/TLS) | `PLAIN` SASL auth, `system_schema.tables` browser, typed `ROWS` decoding |
| **Typesense** | REST HTTP / HTTPS | `X-TYPESENSE-API-KEY`, depth-aware collection list, JSON runner |
| **Elasticsearch** | REST HTTP / HTTPS | Basic Auth & `ApiKey`, `/_cat/indices` browser, JSON runner |

**Full Query Workbench:** multiple closeable query tabs (`+ Tab`), theme-aware syntax highlighting (SQL, JSON, CQL, Redis), persisted query history (50/connection), named saved queries with delete, configurable page size (`50 / 100 / 250 / 500`) + Prev/Next pagination, Grid + JSON/Text tabs, and Copy/Export CSV & JSON.

---

## AI & Open VSX Host

- **`Cobalt AI` (right sidebar):** native tabs for **Claude Code** (`claude`), **Antigravity** (`agy`), and **Codex** (`codex`). Click **Open Interactive Terminal** for full-color interactive TUIs in the active project root, or use the quick prompt runner (`Ctrl+Enter`).
- **`OSS AI Host` (right sidebar):** searches and installs extensions directly from **[Open VSX Registry](https://open-vsx.org)** (or local `.vsix` files with Zip Slip protection and a 256 MB cap). Runs entrypoints on **Bun** (with **Node** fallback) over JSON-RPC and mounts webviews in JCEF with a tokenized loopback asset server.

---

## Cobalt vs the Usual Pile

| Need | Separate Paid / Heavy Setup | Cobalt IDE |
|---|---|---|
| Go, Rust, Web, C/C++, Java, Kotlin, Erlang, OCaml | Multiple IDEs or paid All Products Pack | **One Apache 2.0 IDE** |
| Ultimate / AI upsell banners | Everywhere | **Stripped (`eap="false"`)** |
| Multi-folder workspaces | Buried in `Project Structure → Modules` | **1-click `Add Folder to Workspace…`** |
| Git on huge repos | Slow built-in VCS | **`gitui` in embedded terminal** |
| 9 databases (SQL, NoSQL, Search, Cache) | Compass + DBeaver + Redis Insight + curl | **Built-in `cobalt-db` workbench** |
| Running services/scripts | 15-field Edit Configurations | **4-field `Cobalt Run` panel** |
| Claude Code / Antigravity / Codex | Paid AI subscription or external terminals | **Right-sidebar TUIs + `OSS AI Host`** |
| WebP support | Often removed in custom builds | **`intellij.webp` kept** |

---

## Where to Find Everything in the UI

- **Right sidebar:** `Cobalt AI` · `OSS AI Host` · `Cobalt DB`
- **Left sidebar:** `Project` · `Cobalt Git`
- **Bottom bar:** `Cobalt Run`
- **Debugging:** `Run → Edit Configurations… → + → Cobalt Debug` · `Settings → Tools → Cobalt Debuggers`
- **Menus:** `File → Add Folder to Workspace…` · `Open Workspace…` · `Save Workspace As…` · `Tools → Open gitui` · `New → Cobalt Web File`
- **Themes:** `Settings → Appearance → Theme` → **Cobalt Two-Tone** / **Cobalt Obsidian**

---

## Optional Local Tools

Cobalt connects to open binaries on `PATH` (each overridable via JVM system property):

| Tool | Purpose | Override |
|---|---|---|
| `gopls` | Go LSP | `-Dcobalt.go.gopls.path` |
| `rust-analyzer` | Rust LSP | `-Dcobalt.rust.analyzer.path` |
| `elp` / `erlang_ls` | Erlang LSP | `-Dcobalt.erlang.lsp.path` |
| `typescript-language-server` | JS / TS / React / Node / Express / Next / Nest LSP | `-Dcobalt.web.tsserver.path` |
| `vue-language-server` | Vue LSP | `-Dcobalt.web.vue.path` |
| `svelteserver` | Svelte LSP | `-Dcobalt.web.svelte.path` |
| `vscode-css-language-server` | CSS / SCSS / SASS / LESS LSP | `-Dcobalt.web.css.path` |
| `vscode-html-language-server` | HTML LSP | `-Dcobalt.web.html.path` |
| `ocamllsp` | OCaml LSP | `-Dcobalt.ocaml.lsp.path` |
| `clangd` | C / C++ LSP | `-Dcobalt.cpp.clangd.path` |
| `gitui` | Git TUI (`Cobalt Git`) | `-Dcobalt.vcs.gitui.path` |
| `claude` / `agy` / `codex` | Interactive AI CLIs (`Cobalt AI`) | `-Dcobalt.ai.{claude,agy,codex}.path` |
| `bun` or `node` | Extension host runtime (`OSS AI Host`) | `-Dcobalt.vscode.runtime.path` |
| `dlv` | Go debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |
| `lldb-dap` (LLVM 18+) | Rust / C / C++ debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |
| `gdb` (14+) | C / C++ debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |
| `js-debug-dap` + `node` | Node.js debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |

---

## Build, Versioning & Upstream Sync

Trigger the **Cobalt IDE** workflow ([`Cobalt.yml`](.github/workflows/Cobalt.yml)) via `workflow_dispatch` or push a tag matching `cobalt/v*`.

- **Release versioning:** tag public releases as **`cobalt/v0.1.0`** (then `v0.2.0`, `v1.0.0`, etc.).
- **Internal build version:** `CobaltApplicationInfo.xml` keeps `2027.1` / `CB-271` to track the underlying IntelliJ Community snapshot.
- **Upstream sync cadence:** sync from `JetBrains/intellij-community` **once a month** or on each **IntelliJ Community release**:
  1. Merge upstream into `master` (Cobalt's code is isolated in `cobalt-customization/`, `build/cobalt-images/`, `CobaltProperties.kt`, and `plugins/cobalt-*/`).
  2. Update `android_ref` in [`.github/workflows/Cobalt.yml`](.github/workflows/Cobalt.yml) to match the upstream snapshot.
  3. Check `cobaltRemovedPlugins` in [`CobaltProperties.kt`](build/src/org/jetbrains/intellij/build/CobaltProperties.kt) in case a kept plugin starts depending on a removed one.
  4. Verify **`Cobalt.yml`** is green before building new features.

Artifacts are produced for:
- **Linux** (`.tar.gz`)
- **Windows** (`.exe` / `.zip`)
- **macOS** (`.sit` / `.dmg`)

---

## Roadmap

- **`plugins/cobalt-devops/`:** DevOps & Observability panel — **Docker / Compose** (containers, logs, exec), **Kubernetes / Helm** (contexts, pods, services, logs, `port-forward`, `helm_ls` / `yaml-language-server`), **Terraform** (`terraform-ls`), and **Grafana / Prometheus / Loki** query tab (PromQL, LogQL, dashboard links).
- **`OSS AI Host` extensions:** VS Code `contributes.themes` → Cobalt `.xml` color scheme converter, `.tmLanguage.json` grammar loading via bundled `textmate` for unbundled languages (Zig, Elixir, PHP), and live `.vsix` API iteration (`cobalt://` OAuth callbacks).
- **VSIX plugin system:** a Kotlin layer connects the `vscode.*` API to the IntelliJ features. VSIX extensions replace the JetBrains Marketplace later.
- **Language polish:** New File templates, code folding, `StructureView`, and external formatters (`gofmt`, `rustfmt`, `prettier`, `clang-format`, `ocamlformat`, `rebar3 fmt`) across Go, Rust, Erlang, OCaml, and C/C++.
- **Release hardening:** signed installers.

---

## License & Attribution

Cobalt builds on [IntelliJ IDEA Community Edition](https://github.com/JetBrains/intellij-community) under the **Apache 2.0 License**. Original copyright headers and `NOTICE.txt` attributions are preserved. Cobalt is an independent project. JetBrains does not make, sponsor or support it. JetBrains and IntelliJ IDEA are trademarks of JetBrains s.r.o. Extensions installed via Open VSX remain under their respective licenses.

Cobalt sends no reports or usage data to JetBrains. It contacts JetBrains servers to list and download plugins and JDKs.
