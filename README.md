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
- [x] Phase 6 script execution engine (PLAY / PUSH / END): built and Linux-tested; NOT yet verified on a real Android device
- [x] Phase 7 terminal and history (written, NOT compiled or run yet)
- [x] Phase 8 GitHub Actions: `.github/workflows/android-ci.yml` (written, NOT run on GitHub yet)
- [ ] Phase 9 testing and finalization

## CI (Phase 8)

Workflow `android-ci.yml` runs on push to `main`, on `v*` tags, on pull requests and manually.

- `test`: unit tests (+ lint report, not blocking). `debug`: debug APK artifact. Both also run for pull requests.
- `release`: signed release APK; skipped for pull requests (secrets are not available to forks). Needs these repository secrets:
  `KEYSTORE_BASE64` (`base64 -w0 release.jks`), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
  Missing secrets fail the job with a clear message; the debug job is unaffected. The built APK is checked with `apksigner verify`.
- A tag `vX.Y.Z` sets `versionName` to `X.Y.Z` and attaches the signed APK and a SHA-256 file to a GitHub Release.
- `versionCode` is the workflow run number. Gradle 8.9 comes from `setup-gradle`, so no wrapper jar is needed in CI.
- Signing values reach Gradle only through environment variables; nothing secret is in the repository.

## Phase 7 notes

- Terminal: one tab per profile with a live or last run, plus "Previous runs" (finished runs read from `files/logs/run-<id>.log`).
  Timestamps follow the Settings switch. stdout/stderr/system filters, text search with highlighting, "Errors only"
  (stderr alone is not an error: ffmpeg/yt-dlp print progress there), auto-scroll (pauses when you scroll away), copy, export, clear.
- Copy takes the visible lines (max 300 000 characters, newest kept). Export streams the complete log file with the current filter.
  The screen keeps the newest 2000 lines of a live run; saved logs show the newest 20 000 lines.
- Clear empties the screen only; the log file is kept.
- Progress bars that redraw with carriage returns show only their last state.
- History: tap "View log" to open a run in the Terminal; "Delete" and "Clear finished" remove runs and their log files (active runs are never deleted).

## Script editor notes (spec section 9)

- Line numbers, shell syntax highlighting, find / replace (next, replace, replace all, match case), 6 templates,
  import / export of script files (never run automatically), live checks.
- The live checks are heuristics (unclosed quotes, if/fi, loops/done, case/esac, bash-only syntax warnings). They are not a shell parser.
  A real `sh -n` check on the device is not implemented.
- Lines do not wrap (horizontal scroll) so the line numbers stay aligned. The editor grows with the script and scrolls with the page.
- Variables are still edited as JSON text.

## Verification status

Phase 7, Phase 8 and the script editor were written without a Kotlin compiler or Gradle in the authoring environment
(no network). Their unit tests (`TerminalFilterTest`, `LogReaderTest`, `ShellScriptToolsTest`) were checked by reading, not executed.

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

## Phase 6 notes

- **PLAY** starts a new process (one per profile, duplicates are refused). **PUSH** pauses/resumes with SIGSTOP/SIGCONT on the whole
  process tree and the state only changes after /proc confirmed it (a failed pause is rolled back and reported).
  **END** sends SIGCONT+SIGTERM, then SIGKILL after 3 s, to the whole tree; a stopped run cannot be resumed, PLAY starts a new one.
- The process tree is rebuilt from /proc parent ids because Android gives apps no process-group API. A daemonized grandchild that was
  re-parented to init is not part of the tree.
- Shell: BusyBox ash if the `busybox` package is installed, otherwise `/system/bin/sh`. Bash is never assumed. No BusyBox package is built by CI yet.
- Environment: PATH = `files/bin/current:/system/bin:/system/xbin` (profile PATH is ignored), HOME = per-profile folder, TMPDIR = per-run folder,
  `VAR_<name>` for visible variables, `SM_PROFILE_ID`, `SM_RUN_DIR`. Scripts get no stdin.
- SAF: scripts run in app-private folders. A SAF working directory is a staging folder whose new/changed files are copied to the chosen folder after the run.
  `file_picker` values are copied in; `folder_picker` values are staged (`"direction"`: `out` default, `in`, `both`; limits 2000 files / 512 MB).
- Logs: `files/logs/run-<historyId>.log`, one entry per line `epoch<TAB>O|E|S<TAB>text` (O = stdout, E = stderr, S = app messages). Secrets are masked before they are written.
- History: a row is written for every started run. Runs still marked active after the app process died are marked FAILED at startup.
- A foreground service (+ partial wake lock) runs while at least one script is active.
- Secrets typed in the profile screen are kept in memory only; PLAY from the profiles list uses saved values plus secrets entered earlier in this app session.
- Android 12+ may kill child processes of an app (phantom process limit). If scripts die with SIGKILL for no reason, check that setting.
