# Repository Guidelines

## Project Structure & Module Organization

WatchFiles is a single-module Android/Wear OS project. Application code is in
`app/src/main/java/com/example/watchfiles/`, grouped by responsibility:
`browser/` for directory navigation and selection, `fileops/` for copy/move/delete
workflows, `text/` for safe text reading and writing, and `image/` and
`interaction/` for media and Watch 5-specific input behavior. Resources and the
manifest live under `app/src/main/res/` and `app/src/main/AndroidManifest.xml`.

Local JVM tests mirror production packages in `app/src/test/java/`. Keep design
notes, test constraints, and roadmap material in `docs/`.

## Build, Test, and Development Commands

Run these from the repository root on Windows:

```powershell
.\gradlew.bat :app:assembleDebug       # build the debug APK
.\gradlew.bat :app:testDebugUnitTest   # run JVM unit tests
.\gradlew.bat :app:lintDebug           # run Android lint
git diff --check                       # detect whitespace errors
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
Use Android Studio for signed release APKs; never commit a keystore or signing
password.

## Coding Style & Naming Conventions

Write Kotlin using four-space indentation and the existing Kotlin/Compose style:
small focused functions, trailing commas in multiline declarations, and explicit
UI state models. Use `PascalCase` for classes, composables, and tests;
`camelCase` for functions and properties; and `UPPER_SNAKE_CASE` for constants.
Place new behavior in the relevant feature package rather than expanding
`MainActivity.kt` unnecessarily. Prefer `StateFlow`, coroutines, and IO dispatchers
for asynchronous or filesystem work.

## Testing Guidelines

Tests use JUnit 4 and `kotlinx-coroutines-test`. Name tests after observable
behavior, for example `delete_whenCancelled_keepsSourceUntouched`. Add focused
tests for every file-operation state or failure path you change. Run unit tests,
lint, and `git diff --check` before requesting review. Real device writes are
restricted to `/storage/emulated/0/Download/WatchFilesTest/M1Sandbox`.

## Commit & Pull Request Guidelines

Follow the repository's concise conventional format, such as
`fix: add one-shot crown boundary haptics` or `docs: simplify README status`.
Keep commits scoped and describe user-visible behavior. Pull requests should
summarize the change, list commands run, link any relevant issue, and include
watch screenshots or test evidence for UI or device-specific changes. Call out
changes to storage safety, foreground-service behavior, or recovery semantics.
