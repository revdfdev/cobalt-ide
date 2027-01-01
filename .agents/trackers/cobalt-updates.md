# Cobalt IDE — Updates From GitHub
Progress: tests 0/9 · review 0/9 · e2e 0/9 · staging 0/9        Active slice: 4

## Goal
"This is too much friction for me and the user per build." Users get new Cobalt builds without a full manual download. The updates come from GitHub only: "without our servers and JetBrains". The mechanism is the update system of the platform: `updates.xml` and patches, hosted on GitHub Releases. First priority after the one-week pause that ends on 2027-01-06. "Keep building for all three, but we send updates through this way, and also deb and AppImage and dmg."

## Boundary   (approved by the user on 2027-01-02; changes need a new approval)
Changes: `cobalt-customization/src/dev/cobalt/customization/CobaltExternalResourceUrls.kt` and its test, `.github/workflows/Cobalt.yml`, the scripts for `updates.xml`, the `.deb` and the AppImage under `.github/`, `README.md`.
Reaches: `UpdateChecker` and `UpdateInstaller` of the platform through `ExternalProductResourceUrls`, the `updater/` module through its `fatJar` task, the GitHub releases `updates`, `apt` and `cobalt/v*`, a GPG key in a GitHub Actions secret.
Stays the same: the update code of `platform/`, the code of `updater/`, the rule "Cobalt sends nothing to JetBrains", the Bazel build, the `.dmg` job.

## Traceability
<!-- One testable AC per row. A stage cell: `command → result`, commit. -->
| ID | Requirement | AC (one testable statement) | Tests | Review | E2E | Staging |
|----|-------------|-----------------------------|-------|--------|-----|---------|
| R1 | Build numbers grow | A tag build writes `CB-271.<run number>` as the build number into `product-info.json` of the `.tar.gz` and the `.exe` | — | — | — | — |
| R2 | Update metadata on GitHub | `CobaltExternalResourceUrls.updateMetadataUrl` returns `https://github.com/revdfdev/cobalt-ide/releases/download/updates/updates.xml` with no query parameters | — | — | — | — |
| R3 | Patch URL on GitHub | `computePatchUrl(CB-271.100, CB-271.105)` returns `…/releases/download/updates/CB-271.100-271.105-patch-unix.jar` on Linux x64, with `-aarch64` on ARM and `win` on Windows | — | — | — | — |
| R4 | No JetBrains host | Every URL that `CobaltExternalResourceUrls` returns has the host `github.com` | — | — | — | — |
| R5 | Patches in CI | A tag build makes a Linux and a Windows patch from the last release to the new build with `updater-full.jar create`, and uploads them to the `updates` release | — | — | — | — |
| R6 | updates.xml in CI | A tag build uploads an `updates.xml` to the `updates` release that `parseUpdateData` reads for the product code `CB`, with the new build, its version and a `<patch>` from the last build | — | — | — | — |
| R7 | Update on Linux | An installed Linux `.tar.gz` of the last release shows the new build in Help > Check for Updates, applies the patch and restarts at the new build number | — | — | — | — |
| R8 | .deb with APT updates | A tag build uploads a signed `.deb` and a flat APT index to the `apt` release, and on Ubuntu `apt upgrade` moves an installed `.deb` to the new build. The `.deb` sets `-Dide.no.platform.update=true` | — | — | — | — |
| R9 | AppImage with zsync | A tag build uploads `Cobalt-<version>-x86_64.AppImage` and its `.zsync` file, and AppImageUpdate moves the last AppImage to the new build | — | — | — | — |

## Slices
1. Stamp a growing build number on tag builds → R1
2. Point `CobaltExternalResourceUrls` to GitHub, with unit tests → R2, R3, R4
3. Build `updater-full.jar` in CI, make the patches, write and upload `updates.xml` → R5, R6
4. Release two tags in a row and update the first install to the second on Linux → R7
5. Make the `.deb`, sign the flat APT index, and prove `apt upgrade` on Ubuntu → R8
6. Make the AppImage with zsync data, and prove AppImageUpdate → R9

## Next step
Slices 1, 2, 3, 5 and 6 are built (`8208ba213419`, `562dcfa23b69`, `d1bace8c034a`, `93e900631aca`, `fd13884155ff`). No tag build has run them yet, so no stage cell is proven.
Blocker for slice 4 and for the proof of R5 to R9: two `cobalt/v*` tags publish two releases. This needs the approval of the user.
Blocker for R8: the user adds the secret `APT_GPG_PRIVATE_KEY`. Until then, the `apt` job fails.
The unit test of slice 2 is not written. CI runs no tests, and no local build is allowed, so no runner can run it.

## Decisions
- Host `updates.xml` and the patches on a fixed GitHub release named `updates`. Why: no own server, no JetBrains host, and releases allow 2 GB files. Rejected: GitHub Pages, because it allows at most 100 MB per file.
- Do not call `UpdateRequestParametersContributor.passUpdateParameters` for the Cobalt URL. Why: it adds machine data to the request. Rejected: the JetBrains `BaseJetBrainsExternalProductResourceUrls`.

- Make the Windows patch from the `.exe` unpacked with `7z`, without the NSIS folders that start with `$`. Why: the `.win.zip` stays out of the build. Rejected: turning the `.zip` back on, because each later patch also needs the `.zip` of the last release.
- `updates.xml` keeps every build, and each build records its release tag in a `tag` attribute. Why: the next tag build downloads the old files from that release, and an IDE can update through a chain of patches. Rejected: a file with only the newest build.
- A macOS IDE gets no patch (`exclusions="mac"`) and downloads the full build. Why: the macOS app is not signed, and a patch would not change that.

## Risks
- The Windows patch needs the unpacked installation of both builds. The `.win.zip` step is skipped since `bdce50166aa3`. Slice 3 either unpacks the `.exe` with `7z` or turns the `.zip` back on as a CI artifact only.
- Earlier releases have the build number `271.SNAPSHOT`, so no patch can start from them. The first update works from the first release after slice 1. Slice 4 handles it with two new tags.
- The IDE follows the GitHub redirect to `objects.githubusercontent.com`. Slice 4 proves the download works through it.

## Defects

## Proposed scope
- Snap through the existing support in `LinuxDistributionBuilder`, with a free Snap Store account.
