# Handoff (2027-01-02)

Read `.agents/business-rules.md` first. The rules file outranks this page.

## State

- `master` is at `e507da93c3ae`. All work is pushed.
- The last CI build, 53229695716 (Linux), passed. It contains the workspace revert `0183cc392e56`.
- The test IDE from that build runs from the scratchpad. The owner has not tested it yet.

## Done in this session

- Updates channel, slices 1, 2, 3, 5 and 6 (see `.agents/trackers/cobalt-updates.md`).
  - A tag build gets the number `271.<run number>`.
  - The IDE reads `updates.xml` from the `updates` GitHub release.
  - CI publishes patches, `updates.xml`, an AppImage with zsync data, and a `.deb` with a signed APT index.
- Workspace revert (`0183cc392e56`). Attach and remove work as in GoLand and PyCharm.
  - The platform `ImportNewProjectAttachProcessor` attaches a folder. The folder gets `.idea`.
  - Delete on an attached folder is "Remove from Project View". The files stay on disk.
  - The VS Code explorer and the layout choice are gone. Cobalt has only the Project view.
- Business rules for languages, plugins, the VSIX layer and the AI extensions.

## Waiting for the owner

1. Test attach and remove in the new IDE: attach a folder, press Delete on it, check the files on disk.
2. Rule 23 still names "Add to Workspace" and the deleted `CobaltFolderAttachProcessor.kt`. The platform dialog shows "Attach". Update the rule only with the owner's yes.
3. Updates slice 4: push two release tags to test an update. This needs the owner's yes.
4. The `APT_GPG_PRIVATE_KEY` secret for the `apt` job. Without it, the job fails.
5. The Run and Debug test from the earlier session.
6. Remove Google usage reporting from the Android, Dart and Flutter plugins?
7. What happens to gopls and rust-analyzer until the native plugins are ready?
8. How to work on Go: the owner writes, the work is split, or the agent writes.

## Next work, in the owner's order

1. The `cobalt <folder>` command on `PATH`. The launcher accepts a folder already. The platform action only shows instructions, with a JetBrains help URL.
2. The easy languages first, then the hard ones.
3. Hard languages: the native Go plugin first, then Rust. The Go register does not exist yet. It needs the owner's "go" before any code.
4. The VSIX layer, by the new rules:
   - one shared extension host for each window;
   - tree views, source control and status bar entries through the Kotlin layer;
   - refuse a VSIX for a language with a native plugin, and a VSIX that starts a language server;
   - the installer asks which AI extensions to install: Claude, Antigravity, Codex (OpenAI) and OpenCode (Anomaly).
   - Codex and OpenCode are not checked yet against the API areas that the layer supports.

## Known problem

- At start, the UI froze for 23 seconds. The platform LSP document sync waited for the write lock on the UI thread (Rust language server). The workspace code is not in that stack.

## How to work here

- Builds run only on GitHub Actions. Start one with `gh workflow run Cobalt.yml --ref master -f linux=true -f windows=false -f macos=false -f bazel_cache=true`.
- To download an artifact, get the redirect address with `curl -w '%{redirect_url}'`. `gh api` follows the redirect and pulls the whole zip through the pipe.
- Edit `.iml` and `BUILD.bazel` files by hand, in canonical form. Keep the same dependency order in the `.iml`, `BUILD.bazel` and `plugin.xml`.
- Never force-push. Commit subjects use `setup <area>: …` or `docs cobalt: …`, at most 72 characters.
- Give the owner facts and options. The owner decides the order and the scope.
