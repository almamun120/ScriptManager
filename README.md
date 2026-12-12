# Script Manager

Native Android app (Kotlin, Jetpack Compose, Material 3, Room): script profiles,
binary manager, terminal and process control (PLAY / PUSH / END).

## Build

Requirements: JDK 17, Android SDK (platform 35), internet access for Gradle.

    gradle wrapper --gradle-version 8.9   # once, to generate gradlew + gradle-wrapper.jar
    ./gradlew assembleDebug
    ./gradlew testDebugUnitTest

`gradle-wrapper.jar` is a binary file and is not included; generate it with the command above.

## Key decisions

- `targetSdk = 28`: apps targeting 29+ cannot execve() files in their private data directory.
  Consequence: distributed via GitHub Releases, not Google Play.
- Single `app` module with package layering (core, data, domain, ui). Split into modules later if needed.
- Manual dependency container (`AppContainer`) instead of Hilt.
- Profile categories are a column on `profiles` (no separate groups table).

## Implementation checklist

- [x] Phase 1 architecture (approved)
- [x] Phase 2 foundation: Gradle, Material 3 theme, navigation, Room, repositories, settings
- [x] Phase 3 profile manager: CRUD, duplicate, enable/disable, search/sort/categories, script storage, working directory modes (private / external / SAF), ZIP import/export with preview
- [x] Phase 4 dynamic UI generator: typed variable schema, 22 Compose controls, conditional visibility/enablement, dependency + cycle checks, validation, value persistence, VAR_<name> environment
- [x] Phase 5 binary manager (app side complete; package supply partly open, see below)
- [ ] Phase 6 script execution engine (PLAY / PUSH / END)
- [ ] Phase 7 terminal and history
- [ ] Phase 8 GitHub Actions (debug + signed release)
- [ ] Phase 9 testing and finalization

## Verification status

Phase 2 and Phase 3 sources were written but NOT compiled or run in the authoring environment (no network for Gradle).
Build and run on your machine or CI and report any errors.

## Phase 3 notes

- Script editor: basic monospace editor now; line numbers, find/replace, templates and syntax highlighting are still open (spec section 9).
- Variables are stored as raw JSON and edited as JSON text; typed validation and generated controls arrive in Phase 4.
- PLAY / PUSH / END buttons are not on the profile cards yet: they need the execution engine (Phase 6).
- Imported packages never carry SAF URIs or absolute paths; imported profiles use the app-private working directory.
- Deleting a profile removes its script files but keeps the files in its working directory.

## Phase 4 notes

- Variables: a JSON array in the profile editor ("Insert example with all controls" fills a working demo). Open a profile (tap its card) to see the generated form.
- Control `type` values: text, multiline, password, secret, number, decimal, dropdown, radio, checkbox, switch, slider, range_slider, file_picker, folder_picker, date_picker, time_picker, color_picker, button, read_only, info, multi_select, segmented.
- Conditions: `visible_if` / `enabled_if` with `{"var":..,"op":..,"value":..}`, `all`, `any`, `not`. Ops: eq, ne, gt, gte, lt, lte, in, contains, empty, not_empty, truthy.
- A hidden variable counts as empty for conditions that depend on it; hidden variables are not validated and not exported.
- Script environment: `VAR_<name>` (range sliders also get `VAR_<name>_min` / `_max`, multi-select is comma separated, booleans are "true"/"false").
- Secret values (`password`, `secret`, or `"secret": true`) are never written to the database.
- File/folder pickers store SAF URIs. They are not Linux paths; the execution engine (Phase 6) has to stage them.
- Button actions: `{"set": {"var": "value"}, "reset": true}`.

## Phase 5 notes

- The Binary Manager is manifest driven: see `docs/BINARY_PACKAGES.md` for the schema, package rules and install pipeline.
- Set the manifest URL in Settings, or build with `-PmanifestUrl=https://github.com/<owner>/<repo>/releases/download/binaries/manifest.json`.
- Install = download (resumable) -> SHA-256 check -> unpack -> launcher in `files/bin/current` -> `--version` execution test.
  A binary is only stored as installed after that test passes. A failed update keeps the previous working install.
- Update checks are manual ("Check for updates") or optional every 12 hours via WorkManager (Settings).
- Package supply: FFmpeg/FFprobe via `native/build_ffmpeg.sh` + `.github/workflows/native-binaries.yml` (not run yet),
  yt-dlp from the official release. **aria2c and the Python runtime (needed by yt-dlp) have no package yet**: add your own to `native/extra-packages.json`.
- FFplay is shown as unsupported.
- Downloads run in the app process; Android may stop them when the app is in the background (a foreground service comes with Phase 6).
- Not unit tested: `BinaryManager` itself (needs Room). Its building blocks (manifest parsing, selection, downloader incl. resume,
  checksum, unpacking, launcher, execution test) are tested.
