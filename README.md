<p align="center">
  <img src="cobalt-customization/resources/cobalt_logo.png" alt="Cobalt IDE Splash" width="640" />
</p>

# Cobalt IDE

**Cobalt** (element `27 · Co`) is a personal, custom-branded polyglot IDE built on top of [IntelliJ IDEA Community](https://github.com/JetBrains/intellij-community).

It follows the same customization architecture as Android Studio: upstream platform code stays untouched, Cobalt branding lives in its own module (`cobalt-customization/`), and each language lives in its own bundled plugin (`plugins/cobalt-<lang>/`).

- **Repository:** `git@github.com:revdfdev/cobalt-ide.git`
- **Build prefix:** `CB`
- **Launcher script:** `cobalt`
- **Core languages:** Go, Rust, Erlang, React, TypeScript, JavaScript, Node.js/npm (Vite), OCaml, and Java/Kotlin (retained from IntelliJ Community)

---

## Architecture

### Branding & product isolation
Cobalt mirrors `AndroidStudioProperties` so upstream merges remain clean:

- [`cobalt-customization/`](cobalt-customization) — application info (`CobaltApplicationInfo.xml`), plugin descriptor (`CobaltPlugin.xml`), SVG icons (`cobalt.svg`, `cobalt_16.svg`, `cobalt_16@2x.svg` + EAP variants), and splash PNGs (`cobalt_logo.png`, `cobalt_logo@2x.png`).
- [`build/cobalt-images/`](build/cobalt-images) — platform installer and launcher assets for Linux (`product_128.png`), Windows (`product.ico`, `install.ico`, `uninstall.ico`, `logo.bmp`, `headerlogo.bmp`), and macOS (`product.icns`, `dmg_background.tiff`).
- [`build/src/org/jetbrains/intellij/build/CobaltProperties.kt`](build/src/org/jetbrains/intellij/build/CobaltProperties.kt) — product properties extending `IdeaCommunityProperties` (keeps Java/Kotlin/Maven/Gradle and bundles Cobalt plugins).
- [`build/src/CobaltInstallersBuildTarget.kt`](build/src/CobaltInstallersBuildTarget.kt) — installer distribution entry point.

### Hybrid native language plugins
In IntelliJ, **plugins are the native way** — Java, Kotlin, Git, Maven, Gradle, and Shell are all bundled plugins. Each Cobalt language plugin pairs:

1. **Native IntelliJ plugin layer** (`Language`, `FileType`, real `Lexer`, `Parser`, PSI tree, `SyntaxHighlighter`, `ColorSettingsPage`, `BraceMatcher`, `Commenter`, `FoldingBuilder`, `StructureView`, SDK/toolchain detection, and `RunConfiguration`s).
2. **Official compiler / LSP backend** via `platform/lsp` (`gopls`, `rust-analyzer`, `elp`/`erlang_ls`, `typescript-language-server`, `ocamllsp`) so type-checking, macro expansion, borrow checking, completion, go-to-definition, and rename stay compiler-accurate.

---

## Language Stack

| Language / Stack | Plugin module | Native layer | Compiler / LSP backend | Build / Run tools | Status |
|---|---|---|---|---|---|
| **Java / Kotlin** | Upstream IntelliJ Community | Full native | Built-in | Maven, Gradle | Bundled |
| **Go** | [`plugins/cobalt-go/`](plugins/cobalt-go) | Lexer, parser, PSI, highlighting, braces, commenter | `gopls` | `go` SDK, `go run`/`build`/`test`, `gofmt` | Initial plugin written (unverified by Bazel) |
| **Rust** | [`plugins/cobalt-rust/`](plugins/cobalt-rust) | Lexer, parser, PSI, highlighting, braces, commenter | `rust-analyzer` | `rustup` / Cargo (`run`, `test`, `clippy`, `rustfmt`) | Initial plugin written (building in CI) |
| **Erlang** | [`plugins/cobalt-erlang/`](plugins/cobalt-erlang) | Lexer, parser, PSI, highlighting, braces, commenter | `elp` (or `erlang_ls`) | OTP SDK, `rebar3` (`compile`, `eunit`, `ct`) | Initial plugin written |
| **React + TS + JS + Node.js/npm** | [`plugins/cobalt-web/`](plugins/cobalt-web) | Lexer, parser, PSI, highlighting, braces, commenter | `typescript-language-server` | Node, npm/pnpm/bun, `package.json` scripts, Vite dev/build | Initial plugin written |
| **OCaml** | [`plugins/cobalt-ocaml/`](plugins/cobalt-ocaml) | Lexer, parser, PSI, highlighting, braces, commenter | `ocamllsp` | `dune` (`build`, `test`, `exec`) | Initial plugin written |
| **C / C++** | [`plugins/cobalt-cpp/`](plugins/cobalt-cpp) | Lexer, parser, PSI, highlighting, braces, commenter | `clangd` | CMake / Make / Ninja | Initial plugin written |
| **Android** *(optional)* | External `android/` repo | Via `./getPlugins.sh` | Built-in | Gradle / Android SDK | Not cloned yet |

---

## Roadmap

### Phase 0 — Foundation & Branding
- [x] Create `cobalt-customization/` module, `CobaltApplicationInfo.xml`, and `CobaltPlugin.xml`
- [x] Generate metallic Cobalt SVG icons (`cobalt*.svg`) and splash screen artwork (`cobalt_logo.png`, `cobalt_logo@2x.png`)
- [x] Generate OS installer assets in `build/cobalt-images/` (Linux, Windows, macOS)
- [x] Add `CobaltProperties.kt` and `CobaltInstallersBuildTarget.kt`
- [x] Register `intellij.cobalt.customization.iml` in `.idea/modules.xml` and add `cobalt-customization/BUILD.bazel`
- [ ] Verify build in GitHub Actions (`Cobalt.yml`)

### Phase 1 — Go (`plugins/cobalt-go/`)
- [x] `GoLanguage`, `GoFileType`, `GoBundle`, `plugin.xml`, `CobaltGoBundle.properties`
- [x] Hand-written `GoLexer`, `GoTokenTypes`, `GoParser`, `GoParserDefinition`, `GoFile`, typed PSI elements
- [x] `GoSyntaxHighlighter`, `GoColorSettingsPage`, `GoBraceMatcher`, `GoCommenter`
- [x] `gopls` LSP integration via `platform.lsp.integrationProvider` with missing-binary warning notification
- [x] Register `intellij.cobalt.go.iml`, write `BUILD.bazel`, and wire into `CobaltProperties.kt`
- [ ] Verify compile in GitHub Actions (`Cobalt.yml`)
- [ ] Add `StructureView`, `FoldingBuilder`, and `go run` / `go test` / `go build` run configurations

### Phase 2 — Rust (`plugins/cobalt-rust/`)
- [x] Native lexer, parser, PSI tree, highlighting, color settings, brace matcher, commenter
- [x] `rust-analyzer` LSP integration (`cobalt.rust.analyzer.path` override)
- [ ] Structure view, folding, `Cargo.toml` awareness, and Cargo run/build configurations
- [x] Register module, add `BUILD.bazel`, and wire into `CobaltProperties.kt`

### Phase 3 — Erlang (`plugins/cobalt-erlang/`)
- [x] Native lexer, parser, PSI tree (attributes, forms, tuples), highlighting, color settings, brace matcher, commenter
- [x] `elp` / `erlang_ls` LSP integration (`cobalt.erlang.lsp.path` override)
- [ ] OTP SDK detection, structure view, folding, and `rebar3` compile/release configurations
- [x] Register module, add `BUILD.bazel`, and wire into `CobaltProperties.kt`

### Phase 4 — React, TypeScript, JavaScript, Node.js/npm & Vite (`plugins/cobalt-web/`)
- [x] Native lexer, parser, PSI tree for modern JS/TS/JSX/TSX (`.js`, `.mjs`, `.cjs`, `.ts`, `.mts`, `.cts`, `.jsx`, `.tsx`)
- [x] `typescript-language-server --stdio` LSP integration (`cobalt.web.tsserver.path` override)
- [ ] JSX/TSX tag matching, component structure view, folding
- [ ] Node.js & npm/pnpm/bun toolchain detection + `package.json` script runner
- [ ] Vite dev / build / preview run configurations
- [x] Register module, add `BUILD.bazel`, and wire into `CobaltProperties.kt`

### Phase 5 — OCaml (`plugins/cobalt-ocaml/`)
- [x] Native lexer, parser, PSI tree (`.ml`, `.mli`), highlighting, color settings, brace matcher, commenter
- [x] `ocamllsp` LSP integration (`cobalt.ocaml.lsp.path` override)
- [ ] Structure view, folding, and `dune` build/exec run configurations
- [x] Register module, add `BUILD.bazel`, and wire into `CobaltProperties.kt`

### Phase 5b — C / C++ (`plugins/cobalt-cpp/`)
- [x] Native lexer (preprocessor, raw strings `R"(...)"`, C++23 keywords/types), parser, PSI tree, highlighting, color settings, brace matcher, commenter
- [x] `clangd` LSP integration (`cobalt.cpp.clangd.path` override)
- [ ] Structure view, folding, and CMake/Make build/run configurations
- [x] Register module, add `BUILD.bazel`, and wire into `CobaltProperties.kt`

### Phase 6 — Packaging & Releases
- [ ] Add a Bazel run/dist target for Cobalt dev launch
- [ ] Build Linux `.tar.gz` artifact from `CobaltInstallersBuildTarget`
- [ ] Build Windows `.zip` artifact (and `.exe` installer if NSIS/`makensis` is installed)
- [ ] Verify bundled plugins, launcher scripts, icons, and splash screen on both OSes

### Phase 7 — Optional Android Support
- [ ] Clone Android modules with `./getPlugins.sh --shallow` (matching branch/tag)
- [ ] Verify `jpsModelToBazelCommunityOnly.cmd` resolves `intellij.android.common`
- [ ] Enable Android plugin modules in `CobaltProperties.kt` (following `AndroidStudioProperties`)

---

## Repository Layout (Cobalt files)

```text
cobalt-customization/
  BUILD.bazel
  intellij.cobalt.customization.iml
  resources/
    META-INF/CobaltPlugin.xml
    idea/CobaltApplicationInfo.xml
    cobalt.svg  cobalt_16.svg  cobalt_16@2x.svg
    cobalt-eap.svg  cobalt-eap_16.svg  cobalt-eap_16@2x.svg
    cobalt_logo.png  cobalt_logo@2x.png

build/
  cobalt-images/
    linux/   (product_128.png, product_128_EAP.png)
    win/     (product.ico, product_EAP.ico, install.ico, uninstall.ico, logo.bmp, headerlogo.bmp)
    mac/     (product.icns, product_EAP.icns, dmg_background.tiff)
  src/
    CobaltInstallersBuildTarget.kt
    org/jetbrains/intellij/build/CobaltProperties.kt

plugins/
  cobalt-go/
    BUILD.bazel
    intellij.cobalt.go.iml
    resources/
      META-INF/plugin.xml
      messages/CobaltGoBundle.properties
    src/dev/cobalt/go/
      GoLanguage.kt  GoFileType.kt  GoBundle.kt
      lexer/         (GoTokenTypes.kt, GoLexer.kt)
      parser/        (GoElementTypes.kt, GoParser.kt, GoParserDefinition.kt)
      psi/           (GoFile.kt, GoPsiElements.kt)
      highlighting/  (GoSyntaxHighlighter.kt, GoColorSettingsPage.kt)
      editor/        (GoBraceMatcher.kt, GoCommenter.kt)
      lsp/           (GoLspIntegrationProvider.kt)
```

---

## Getting the Source

```shell
git clone git@github.com:revdfdev/cobalt-ide.git
cd cobalt-ide
```

To pull updates from upstream IntelliJ Community:

```shell
git remote add upstream https://github.com/JetBrains/intellij-community.git
git fetch upstream
git merge upstream/master
```

### Windows Git settings

```shell
git config --global core.longpaths true
git config --global core.autocrlf input
```

### Optional: Android modules

```shell
# Linux / macOS
./getPlugins.sh --shallow

# Windows
getPlugins.bat
```

---

## Building with GitHub Actions

Cobalt reuses the repo's Docker + GitHub Actions packaging pipeline so you do not need to build installers locally.

- **Workflow:** [`.github/workflows/Cobalt.yml`](.github/workflows/Cobalt.yml)
- **Triggers:**
  - Manual: **Actions → Cobalt IDE → Run workflow** (`workflow_dispatch`)
  - Release tag: push a tag matching `cobalt/v*`
- **Artifacts produced:** Linux `.tar.gz`, Windows `.exe`, and macOS `.sit` / `.dmg` with `.sha256` checksums (uploaded from `out/cobalt/artifacts`).
- **Optional inputs:**
  - `system_properties` — e.g. `-Dintellij.build.target.os=linux` to limit targets
  - `android_ref` — git ref for `JetBrains/android` (defaults to `master`)

You can also run the exact same Docker build yourself:

```shell
docker build . --target cobalt --tag cobalt_env
docker run --rm --user "$(id -u)" --volume "${PWD}:/community" cobalt_env
```

---

## Building Locally

> **Note:** Running `./build/jpsModelToBazelCommunityOnly.cmd` currently requires the `android/` checkout because `intellij.compose.ide.plugin.shared.tests` references `intellij.android.common`. Until `android/` is cloned, `BUILD.bazel` files for Cobalt modules are maintained directly using the standard `jps_module` / `ij_plugin` rules.

### Compile Cobalt modules

```shell
# Compile branding module and Go plugin
./bazel.cmd build //cobalt-customization:customization //plugins/cobalt-go:cobalt.go

# Package the Go plugin zip/descriptor
./bazel.cmd build //plugins/cobalt-go:cobalt.go_plugin

# Compile via the repo's bt.cmd wrapper
./tools/bt.cmd build //cobalt-customization:customization //plugins/cobalt-go:cobalt.go
```

### Run unit tests

```shell
# Run a specific test class or method
./tools/bt.cmd <ClassName|FQN>
./tools/bt.cmd '<ClassName>#<method>'

# Run all tests in a module or package
./tools/bt.cmd --module <module>
./tools/bt.cmd --module <module> --filter <package>

# Run via CommunityRunTestsBuildTarget (CI-style)
./tests.cmd -Dintellij.build.test.patterns=com.intellij.util.ArrayUtilTest
```

> **Note:** `plugins/cobalt-go/` does not have unit tests yet. Once added, run them with `./tools/bt.cmd --module intellij.cobalt.go`.

### Check Bazel file formatting

```shell
./bazel.cmd run //:format.check
```

### Build upstream IntelliJ Community / run from source

```shell
./bazel.cmd run //build:idea_community
```

### Build Cobalt installers (Linux / Windows)

```shell
# Builds Cobalt distributions using build/src/CobaltInstallersBuildTarget.kt
# Options live in platform/build-scripts/src/org/jetbrains/intellij/build/BuildOptions.kt
./cobalt_installers.cmd -Dintellij.build.target.os=current
```

For Windows `.exe` installers built on Linux, install NSIS (`makensis`). Windows `.zip` and Linux `.tar.gz` work without NSIS.

### Disk & time estimates

| Step | Extra disk | First run | Incremental |
|---|---|---|---|
| Bazel setup + `jps-to-bazel` | ~2–6 GB | ~3–10 min | seconds |
| Full Cobalt build + Linux & Windows packaging | ~20–30 GB peak | ~20–50 min | ~5–10 min |
| Single Cobalt plugin rebuild | a few MB | — | ~10–60 sec |
| Optional Android (`./getPlugins.sh --shallow`) | ~1–2 GB src (+ ~10–20 GB built) | ~15–30 min | — |

---

## Language Server Prerequisites

Cobalt's language plugins look for these binaries on `PATH` (each can be overridden via JVM system properties):

| Language | Binary | Install | Override property |
|---|---|---|---|
| Go | `gopls` | `go install golang.org/x/tools/gopls@latest` | `-Dcobalt.go.gopls.path=...` |
| Rust | `rust-analyzer` | `rustup component add rust-analyzer` | *(Phase 2)* |
| Erlang | `elp` / `erlang_ls` | Install Meta ELP or `erlang_ls` | *(Phase 3)* |
| React / TS / JS | `typescript-language-server` | `npm i -g typescript-language-server typescript` | *(Phase 4)* |
| OCaml | `ocamllsp` | `opam install ocaml-lsp-server` | *(Phase 5)* |
| C / C++ | `clangd` | Install `clangd` (LLVM) | `-Dcobalt.cpp.clangd.path=...` |

---

## License & Upstream

Cobalt is built on IntelliJ IDEA Community under the Apache 2.0 license. See [LICENSE.txt](LICENSE.txt), [NOTICE.txt](NOTICE.txt), and [CONTRIBUTING.md](CONTRIBUTING.md).
