# Business rules

## Privacy and branding

- Cobalt sends nothing to JetBrains and shows no JetBrains assets. (project owner, 2026-12-30; where: error dialog, startup error window, surveys, log upload)

## Features

- Cobalt has its own database plugin and uses the SQLite library of the platform. (project owner, 2026-12-30; where: `plugins/cobalt-db`)
- Without SSL/TLS, the database plugin connects to localhost always, and to another server unless it must send the password as plain text. Then it asks for TLS. (project owner, 2026-12-30; where: `requireCleartextAllowed` in `plugins/cobalt-db/src/dev/cobalt/db/client/TlsSockets.kt`)
- Cobalt bundles gitui. The gitui plugin has no blame and no gutter markers. (project owner, 2026-12-30; where: `plugins/cobalt-vcs`)
- Cobalt bundles the Git plugin (Git4Idea) next to gitui until the VSIX layer is mature. Then users install a Git extension such as GitLens. The commit dialog, GitHub and GitLab plugins stay out. (project owner, 2026-12-30; where: `build/src/org/jetbrains/intellij/build/CobaltProperties.kt`)
- Cobalt debugs Go with Delve, Rust and C/C++ with lldb-dap, C/C++ also with GDB, and Node.js with js-debug, through DAP. (project owner, 2026-12-30; where: `plugins/cobalt-debug`)
- Cobalt starts with its own welcome window, in Cobalt code and Cobalt branding: start a project, open, clone, open a workspace, the recent projects, and star, fork and follow Cobalt on GitHub. No project opens until the user picks one. Cobalt never opens `CobaltHome`. (project owner, 2027-01-01; where: `CobaltWelcomeScreen.kt` in `plugins/cobalt-workspace`)
- VSIX extensions have their own panel, separate from the side bar that shows their pages. (project owner, 2026-12-30; where: `plugins/cobalt-vscode-host`)
- The side bar for the extensions looks and works like the one of VS Code: the extensions are tabs, each with its own title buttons. Its name is "Secondary Side Bar", not "OSS AI Host". (project owner, 2026-12-30; where: `SecondarySideBar.kt` in `plugins/cobalt-vscode-host`)
- Cobalt downloads the extension host of VS Code (VSCodium) one time, when the first extension starts. The installer does not contain it. (project owner, 2026-12-30; where: `HostRuntime.kt` in `plugins/cobalt-vscode-host`)
- Each VSIX extension starts by itself, in one shared extension host per window, as in VS Code: right after its installation and when a project opens. After an update, it stays stopped where the user stopped it. The panel stays closed. An extension that the user stops stays stopped until the user starts it again. (project owner, 2027-01-02; replaces the rule of 2026-12-30 with one process for each extension; where: `plugins/cobalt-vscode-host`)
- Cobalt refuses a `.vsix` file for another system, and the message names both systems. (project owner, 2026-12-30; where: `VsCodeExtensionStore.kt` in `plugins/cobalt-vscode-host`)
- Cobalt keeps the Android modules, because the owner wants Android support. The Android work starts after the one-week pause. (project owner, 2027-01-01; where: `android/`)
- Cobalt gets its own Python support. The PyCharm modules stay in the repository. The Python work starts after the one-week pause. (project owner, 2027-01-01; where: `python/`)
- Cobalt keeps multi-folder workspaces. (project owner, 2027-01-01; where: `plugins/cobalt-workspace`)
- When a project is open, opening a folder asks "This Window / New Window / Add to Workspace", as in GoLand. An added folder is removed from the workspace without a new window. (project owner, 2027-01-01; where: `CobaltFolderAttachProcessor.kt` and `plugin.xml` in `plugins/cobalt-workspace`)
- Cobalt has only the IntelliJ Project view. The VS Code explorer goes. (project owner, 2027-01-02; replaces the rule of 2027-01-01 that kept both; where: `CobaltExplorerPane.kt`, `CobaltLayout.kt` and the welcome window in `plugins/cobalt-workspace`)
- Attaching and removing a folder work exactly as in GoLand and PyCharm: the platform attach processors, and "Remove from Project View". (project owner, 2027-01-02; where: `CobaltFolderAttachProcessor.kt`, `CobaltWorkspaceManager.kt` and `plugin.xml` in `plugins/cobalt-workspace`)
- Cobalt has two ways to run code, in both layouts. IntelliJ run configurations support every Cobalt language, with gutter icons, and Cobalt makes them for the user. Cobalt's "Run and Debug" view replaces the Cobalt Run panel. It copies the launch and debug workflow of VS Code, with `.vscode/launch.json`, and IntelliJ's debugger runs each session. Java, Kotlin, Gradle and Android keep their own IntelliJ run configurations. (project owner, 2027-01-01; where: `plugins/cobalt-run`)
- Cobalt keeps `.idea` in the first folder, as IntelliJ does. Removing folders works exactly as in IntelliJ, so the last module of a project cannot be removed. The `.idea` folder stays on disk. (project owner, 2027-01-02; replaces the rule of 2027-01-01 that allowed an empty workspace; where: `CobaltWorkspaceManager.kt` in `plugins/cobalt-workspace`)
- VSIX becomes the plugin system of Cobalt in the future. A Kotlin layer connects the VSIX extensions to the IDE. The JetBrains Marketplace stays until then. (project owner, 2026-12-30; where: `plugins/cobalt-vscode-host`)

## Languages and plugins

- Cobalt refuses a VSIX extension for a language that a native Cobalt plugin supports, with a "not compatible" message. (project owner, 2027-01-02; where: `VsCodeExtensionStore.kt` in `plugins/cobalt-vscode-host`)
- Cobalt refuses a VSIX extension that starts a language server, with a "not compatible" message. (project owner, 2027-01-02; where: `VsCodeExtensionStore.kt` in `plugins/cobalt-vscode-host`)
- Cobalt keeps its own DAP client for debugging and updates it with open-source work as the reference. (project owner, 2027-01-02; where: `plugins/cobalt-debug`)
- The Kotlin layer connects the VS Code tree views, source control and status bar entries to the IDE. (project owner, 2027-01-02; where: `plugins/cobalt-vscode-host/src/dev/cobalt/vscode/exthost`)
- VSIX extensions are full citizens of the IDE through the Kotlin layer, with low RAM use. (project owner, 2027-01-02; where: `plugins/cobalt-vscode-host`)
- Cobalt does not support extensions whose licence allows only Microsoft VS Code. (project owner, 2027-01-02; where: `plugins/cobalt-vscode-host`)
- Cobalt supports the AI extensions Claude, Antigravity, Codex (OpenAI) and OpenCode (Anomaly). The installer asks which of them to install. Each AI extension sits in the Secondary Side Bar. (project owner, 2027-01-02; where: `SecondarySideBar.kt` in `plugins/cobalt-vscode-host`)
- Cobalt keeps its compatibility layer for third-party IntelliJ plugins: the platform APIs and the IDEA Community modules that plugins depend on stay. (project owner, 2027-01-02; where: `CobaltProperties.kt`, `CobaltApplicationInfo.xml`)
- Cobalt keeps the upstream sync from `JetBrains/intellij-community`. Cobalt does not close upstream. (project owner, 2027-01-02; where: README.md, "Build, Versioning & Upstream Sync")
- Cobalt gets its own native Go plugin, written from the beginning for the current platform and modern Go, with no shortcut. Go comes first. (project owner, 2027-01-02; where: `plugins/cobalt-go`)
- Go and Rust support is an emergency, with no compromise. (project owner, 2027-01-02; where: `plugins/cobalt-go`, `plugins/cobalt-rust`)
- Python is for the public, not for the project owner. Its work starts after the one-week pause. (project owner, 2027-01-02; where: `python/`)

## Release

- Cobalt uses no paid signing certificates. (project owner, 2026-12-30; where: `.github/workflows/Cobalt.yml`)
- The build compiles all modules. We do not remove modules from the compile, because a wrong module list breaks the build. (project owner, 2027-01-01; where: `cobalt_installers` in `build/BUILD.bazel`)
- CI keeps only the Cobalt IDE workflow. A tag builds Linux, Windows and macOS. (project owner, 2027-01-01; where: `.github/workflows/Cobalt.yml`)

## How the team works

- Language support reaches maturity before any other feature starts. (project owner, 2027-01-01; where: `plugins/cobalt-{go,rust,web,cpp,erlang,ocaml}`)
- The debugger must reach the standard of VS Code, GoLand or Android Studio. This is not negotiable. (project owner, 2027-01-01; where: `plugins/cobalt-debug`)
- After cobalt-debug, no new feature starts for one week. Breakages get fixed first. Exception: the trial of the VS Code extension host with a Kotlin layer. (project owner, 2026-12-30; where: `plugins/cobalt-vscode-host/src/dev/cobalt/vscode/exthost`)
- The Run and Debug view with `launch.json` counts as debugger work, so it may start during the one-week pause. (project owner, 2027-01-01; where: `.agents/trackers/cobalt-run-and-debug.md`)
- The updates channel (GitHub updates, `.deb` with APT, AppImage with zsync) may start during the one-week pause. (project owner, 2027-01-02; where: `.agents/trackers/cobalt-updates.md`)
