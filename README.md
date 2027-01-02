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
  <img src="https://img.shields.io/badge/version-v0.0.1-3b82f6" alt="Version v0.0.1" />
  <img src="https://img.shields.io/badge/license-Apache%202.0-22c55e" alt="License Apache 2.0" />
  <img src="https://img.shields.io/badge/tested%20on-Linux-f97316" alt="Tested on Linux" />
  <img src="https://img.shields.io/badge/LSP-semantic%20tokens-2563eb" alt="LSP Semantic Tokens" />
  <img src="https://img.shields.io/badge/extensions-Open%20VSX-f59e0b" alt="Open VSX" />
  <img src="https://img.shields.io/badge/databases-9%20engines-10b981" alt="9 Database Engines" />
</p>

<p align="center">
  <a href="https://www.opensourcealternatives.to"><img src="https://www.opensourcealternatives.to/badge-osa.svg" alt="As seen on Open Source Alternatives" /></a>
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

**Cobalt** puts all of it in **one Apache 2.0 desktop IDE** with:
- **Zero "Try Ultimate" nag banners** and zero paid AI popups.
- **No external marketplace lock-in** — uses the open **Open VSX Registry** (`open-vsx.org`).
- **Zero extra database driver downloads** — 9 engines built right in with pure-Kotlin clients.
- **Clean upstream isolation** — lives alongside IntelliJ IDEA Community (same pattern as Android Studio) so upstream updates stay straightforward.

---

## Current State

Cobalt is early software from one maintainer. Read this before you install it:

- **Tested on Linux only.** The Windows and macOS packages build, but nobody has tested them.
- **Few automated tests.** 2 of the 13 Cobalt plugins have tests (`cobalt-debug` and `cobalt-vscode-host`). The release build runs no tests. `cobalt-db` changes and drops data and has no tests yet.
- **The public `cobalt/v0.0.1` is old.** It does not have the fix for downloads that stop, or the debugger fixes. A new release comes later.
- **Language support needs the language servers.** Without `gopls`, `rust-analyzer`, `clangd` and the others on your `PATH`, you get colours, but no completion, navigation or errors.
- **VS Code extensions work in part.** See [VS Code Extensions](#vs-code-extensions) for the list.
- **Big download.** The Linux package is about 870 MB, and 2.5 GB unpacked. It still contains the Java, Kotlin, Gradle and Maven tools.
- **Unsigned installers.** Windows and macOS show a warning when you install.
- **Known problems:** database table tabs and extension pages in editor tabs do not reopen after a restart. PostgreSQL rows can move in the grid after a save.

---

## Install and Update

Each release on the [Releases](https://github.com/revdfdev/cobalt-ide/releases) page has these files. All updates come from GitHub. The update check asks no other server.

| Package | Install | Update |
|---|---|---|
| Linux `.tar.gz` | Unpack it, then start `cobalt/bin/cobalt`. | Help > Check for Updates downloads a patch from GitHub. The folder must be writable. |
| Linux `.deb` | Add the APT source below, then run `sudo apt install cobalt-ide`. | `sudo apt update && sudo apt upgrade` |
| Linux AppImage | Make `Cobalt-<version>-x86_64.AppImage` executable and start it. | AppImageUpdate downloads only the changed parts. |
| Windows `.exe` | Start the installer. | Help > Check for Updates downloads a patch from GitHub. |
| macOS `.dmg` | Drag Cobalt to Applications. | Help > Check for Updates shows the new release. Download the full `.dmg`. |

The APT source:

```sh
sudo curl -fsSLo /usr/share/keyrings/cobalt-archive-keyring.gpg \
  https://github.com/revdfdev/cobalt-ide/releases/download/apt/cobalt-archive-keyring.gpg
echo "deb [signed-by=/usr/share/keyrings/cobalt-archive-keyring.gpg] https://github.com/revdfdev/cobalt-ide/releases/download/apt ./" \
  | sudo tee /etc/apt/sources.list.d/cobalt.list
```

The updates start with the first release after `cobalt/v0.0.2`. The releases up to `cobalt/v0.0.2` cannot update themselves, so install the next release once by hand.

---

## Everything in One Window

| Capability | Status | What you get |
|---|---|---|
| **Polyglot Languages + LSP** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | A small Cobalt lexer and parser give highlighting, brace matching and comments for Go, Rust, Erlang, OCaml, C/C++, and Web/Node. Completion, navigation, errors and **semantic tokens** come from the language server that you install. Java and Kotlin come from IntelliJ Community. |
| **AI Accounts per Window** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Each window can use its own **Claude** and **Antigravity** account in the side bar. The status bar shows and switches the accounts. An added Claude account signs in through a terminal. |
| **VS Code Extensions (Open VSX)** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Search and install Open VSX / local `.vsix` extensions. They run in the open source extension host of VS Code, and a Kotlin layer connects them to the IDE. The **Secondary Side Bar** shows them as tabs, as in VS Code. |
| **Cobalt DB (9 Engines)** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Explorer tree, data tabs and query consoles in the editor, MongoDB document editing, SQL table editing, create and drop, built-in database shells, history, saved queries, CSV/JSON export, and OS keychain passwords. No automated tests yet. |
| **Cobalt Workspace** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Multi-folder `.cobalt-workspace` projects on the attach of GoLand and PyCharm. An attached folder gets its own `.idea`. **Remove from Project View** (or Delete on the folder) detaches it and keeps its files. **New Window** opens a welcome page with the recent projects next to the open windows. |
| **Cobalt Git (`gitui`)** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | Opens `gitui` in the embedded terminal for every workspace repo. The bundled Git plugin stays for users who prefer a UI. The GitHub and GitLab plugins are not bundled. |
| **Cobalt Run** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | Auto-detects `go.mod`, `Cargo.toml`, `rebar.config`, `package.json`, `dune-project`, `CMakeLists.txt`, and `Makefile`. Adds the detected commands as run configurations, so the toolbar **Run** button works at first open. Output goes to the standard Run window. |
| **Cobalt Themes & Icons** | ![Ready](https://img.shields.io/badge/status-ready-22c55e) | **Cobalt Two-Tone** (dark slate chrome + light off-white editor) & **Cobalt Obsidian** (midnight-cobalt dark), plus faceted prism icons on Linux, Windows, and macOS. |
| **DAP Debugger (`cobalt-debug`)** | ![Beta](https://img.shields.io/badge/status-beta-f97316) | The **Cobalt Debug** run configuration debugs Go (`dlv dap`), Rust/C/C++ (`lldb-dap`), C/C++ (GDB 14+), and Node.js (`js-debug`) in the IDE debugger. Breakpoints, conditions, log points, stepping, threads, variables, watches, and attach to a process. Rust values show through the rustup LLDB formatters. Tested on Linux. You make the run configuration by hand. Run to cursor is not tested. |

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

Every engine runs in pure Kotlin (plus bundled SQLite JDBC). The clients have no automated tests yet. Each query opens its own connection. Every engine stores passwords exclusively in the OS keychain (`PasswordSafe`), enforces socket timeouts and a 500-row cap, and supports **Paste URI → Apply URI** (clearing the URI immediately after parsing).

| Engine | Protocol | Auth & Highlights |
|---|---|---|
| **SQLite** | Bundled JDBC | Local file browser, SQL console, table listing |
| **PostgreSQL** | Wire v3 (TCP/TLS) | `SSLRequest`, cleartext, MD5, `SCRAM-SHA-256` |
| **MySQL** | Protocol v10 (TCP/TLS) | `CLIENT_SSL` upgrade, `mysql_native_password`, `caching_sha2_password` |
| **MongoDB** | `OP_MSG` + BSON | `DEFAULT`, `SCRAM-SHA-256`, `SCRAM-SHA-1`, `NONE`, `authSource`, `mongodb+srv` addresses, `Decimal128`, `Regex` |
| **Redis / DragonflyDB** | RESP2 (TCP/TLS) | Password-only (`requirepass`) & ACL auth, **strictly `SCAN`-based** (`KEYS` blocked) |
| **ClickHouse** | HTTP / HTTPS | `X-ClickHouse-User` / `X-ClickHouse-Key`, auto `FORMAT TSVWithNames` |
| **ScyllaDB / Cassandra** | CQL Binary v4 (TCP/TLS) | `PLAIN` SASL auth, `system_schema.tables` browser, typed `ROWS` decoding |
| **Typesense** | REST HTTP / HTTPS | `X-TYPESENSE-API-KEY`, depth-aware collection list, JSON runner |
| **Elasticsearch** | REST HTTP / HTTPS | Basic Auth & `ApiKey`, `/_cat/indices` browser, JSON runner |

**Explorer:** a tree of connections, databases, tables and columns in the side panel, with a filter and a context menu. A double-click opens the data in an editor tab. The menu also creates and drops databases, tables and collections. Each drop asks first and names the server.

**MongoDB collection page:** Documents (filter, projection, sort, and list, JSON or table view), Aggregations, Schema and Indexes. Filters accept shell syntax such as `ObjectId()`, `ISODate()` and `/regex/`. You can insert, edit, clone and delete documents. An edit writes only the changed fields, and only if nobody changed them in the meantime.

**SQL table page:** `WHERE` and `ORDER BY` fields above the data, with pages of `50 / 100 / 250 / 500` rows. In SQLite, PostgreSQL and MySQL you can edit cells, and add or delete rows. **Submit** saves all changes or none, and refuses a row that someone else changed. **Revert** drops the changes. A view, or a table without a primary key, is read-only.

**Query console:** syntax highlighting, query history (50 per connection), saved queries, Grid and JSON/Text views, and Copy/Export as CSV or JSON.

**Shell:** the command line client of the product opens below the data or in its own tab, connected to the same database: `mongosh`, `psql`, `mysql`, `sqlite3`, `redis-cli`, `clickhouse-client` or `cqlsh`. The client must be on your `PATH`. `cqlsh` asks for the password. `clickhouse-client` uses the native port `9000`, or `9440` with TLS.

---

## VS Code Extensions

- **`VSIX Extensions` (right sidebar):** searches and installs extensions from **[Open VSX Registry](https://open-vsx.org)** or from local `.vsix` files. It shows the progress, continues a download that stops, and has Zip Slip protection and a 2 GB unpack cap. It refuses a `.vsix` file for another system.
- **`Secondary Side Bar` (right sidebar):** shows each extension that runs as a tab, with its own title buttons. You can maximize and close the side bar. Each extension starts in its own process after its installation and when you open a trusted project. An extension that you stop stays stopped in that project until you start it again.
- **Extension host:** Cobalt downloads the extension host of [VSCodium](https://github.com/VSCodium/vscodium) (MIT, about 80 MB) one time, when the first extension starts, and checks its SHA-256. It includes its own Node. You do not install Bun or Node.
- **Works today:** pages in the side bar and in editor tabs, commands, messages, pick lists, settings, stored data, passwords, files, edits, terminals and progress.
- **Does not work yet:** code completion and errors from extensions, diff and custom editors, source control, debuggers, tree views (for example the "Sessions" list of Claude Code), comments and status bar entries. Pages in editor tabs do not reopen after a restart.
- **Resources:** each extension runs in its own Node process, in each window. While an extension runs, Cobalt looks for changed files in the project every 2 seconds.

**One AI account per window:** the status bar shows the Claude and Antigravity accounts of the window. Click it to switch, add or remove an account. When you open a project next to another window for the first time, Cobalt asks if it uses the same accounts or a different account. Each project remembers its choice.

- **Claude:** the account applies to the Claude Code extension and new terminals. The accounts share chats, settings and skills. On Windows, this needs the permission to create links.
- **Antigravity:** the account applies to the Antigravity extension. Each account has its own chats and settings. The extension runs with the account folder as its home folder, with links to your other home files. An `agy` command in a terminal uses the default login.
- **Storage:** an added account has its own folder in `~/.cobalt/accounts`. You sign in once per account: Claude in a terminal, Antigravity on the page of the extension.

---

## Cobalt vs the Usual Pile

| Need | Separate Paid / Heavy Setup | Cobalt IDE |
|---|---|---|
| Go, Rust, Web, C/C++, Java, Kotlin, Erlang, OCaml | Multiple IDEs or paid All Products Pack | **One Apache 2.0 IDE** (you install the language servers) |
| Ultimate / AI upsell banners | Everywhere | **Stripped (`eap="false"`)** |
| Multi-folder workspaces | Buried in `Project Structure → Modules` | **1-click `Add Folder to Workspace…`** |
| Git on huge repos | Slow built-in VCS | **`gitui` in embedded terminal** |
| 9 databases (SQL, NoSQL, Search, Cache) | Compass + DBeaver + Redis Insight + curl | **Built-in `cobalt-db` workbench** |
| Running services/scripts | Run configurations that you make by hand | **Run configurations made from the detected project files** |
| Claude Code / Antigravity | A separate editor or a terminal | **`Secondary Side Bar`, one account per window** |
| WebP support | Often removed in custom builds | **`intellij.webp` kept** |

---

## Where to Find Everything in the UI

- **Right sidebar:** `VSIX Extensions` · `Secondary Side Bar` · `Cobalt DB`
- **Left sidebar:** `Project` · `Cobalt Git`
- **Bottom bar:** `Cobalt Run`
- **Debugging:** `Run → Edit Configurations… → + → Cobalt Debug` · `Settings → Tools → Cobalt Debuggers`
- **Status bar:** the AI accounts of the window
- **Menus:** `File → New Window` · `Add Folder to Workspace…` · `Open Workspace…` · `Save Workspace As…` · `Tools → Open gitui` · `New → Cobalt Web File`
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
| `claude` | Sign-in of an added Claude account | `-Dcobalt.ai.claude.path` |
| `dlv` | Go debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |
| `lldb-dap` (LLVM 18+) | Rust / C / C++ debugger (`Cobalt Debug`). Use it for Rust and C++, because it shows lists, texts and maps. | `Settings → Tools → Cobalt Debuggers` |
| `gdb` (14+) | C / C++ debugger (`Cobalt Debug`). Some versions of the GCC printers show an error for `std::map`. | `Settings → Tools → Cobalt Debuggers` |
| `js-debug-dap` + `node` | Node.js debugger (`Cobalt Debug`) | `Settings → Tools → Cobalt Debuggers` |

---

## Build, Versioning & Upstream Sync

Trigger the **Cobalt IDE** workflow ([`Cobalt.yml`](.github/workflows/Cobalt.yml)) via `workflow_dispatch` or push a tag matching `cobalt/v*`.

- **Release versioning:** tag public releases as **`cobalt/v0.0.1`** (then `v0.1.0`, `v1.0.0`, etc.).
- **Internal build version:** `CobaltApplicationInfo.xml` keeps `2027.1` / `CB-271` to track the underlying IntelliJ Community snapshot.
- **Upstream sync cadence:** sync from `JetBrains/intellij-community` **once a month** or on each **IntelliJ Community release**:
  1. Merge upstream into `master` (Cobalt's code is isolated in `cobalt-customization/`, `build/cobalt-images/`, `CobaltProperties.kt`, and `plugins/cobalt-*/`).
  2. Update `android_ref` in [`.github/workflows/Cobalt.yml`](.github/workflows/Cobalt.yml) to match the upstream snapshot.
  3. Check `cobaltRemovedPlugins` in [`CobaltProperties.kt`](build/src/org/jetbrains/intellij/build/CobaltProperties.kt) in case a kept plugin starts depending on a removed one.
  4. Verify **`Cobalt.yml`** is green before building new features.

Artifacts are produced for:
- **Linux** (`.tar.gz`, AppImage, and `.deb` in the `apt` release)
- **Windows** (`.exe`)
- **macOS** (`.dmg`, or the `.sit` when GitHub has no free macOS runner)

A tag build also uploads `updates.xml` and the Linux and Windows patches to the `updates` release. The `apt` job needs the GPG key of the APT index in the secret `APT_GPG_PRIVATE_KEY`, and its passphrase, if any, in `APT_GPG_PASSPHRASE`.

Only the Linux package is tested. CI runs no tests before it uploads the packages.

---

## Roadmap

- **`plugins/cobalt-devops/`:** DevOps & Observability panel — **Docker / Compose** (containers, logs, exec), **Kubernetes / Helm** (contexts, pods, services, logs, `port-forward`, `helm_ls` / `yaml-language-server`), **Terraform** (`terraform-ls`), and **Grafana / Prometheus / Loki** query tab (PromQL, LogQL, dashboard links).
- **Themes, languages and snippets of VS Code extensions (later):** a Kotlin converter puts the color themes of an extension into the theme list of the IDE. The bundled `textmate` plugin reads the grammars and snippets, for example for Zig, Elixir and PHP. File icon themes come after that.
- **VSIX plugin system:** the Kotlin layer gets completion, errors, diff editors, source control, debuggers and tree views. VSIX extensions replace the JetBrains Marketplace later.
- **Language polish:** New File templates, code folding, `StructureView`, and external formatters (`gofmt`, `rustfmt`, `prettier`, `clang-format`, `ocamlformat`, `rebar3 fmt`) across Go, Rust, Erlang, OCaml, and C/C++.
- **Release hardening:** signed installers.

---

## License & Attribution

Cobalt builds on [IntelliJ IDEA Community Edition](https://github.com/JetBrains/intellij-community) under the **Apache 2.0 License**. Original copyright headers and `NOTICE.txt` attributions are preserved. Cobalt is an independent project. JetBrains does not make, sponsor or support it. JetBrains and IntelliJ IDEA are trademarks of JetBrains s.r.o. Extensions installed via Open VSX remain under their respective licenses.

Cobalt sends no reports or usage data to JetBrains. It contacts JetBrains servers to list and download plugins and JDKs.
