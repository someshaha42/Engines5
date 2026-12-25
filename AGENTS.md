# FrameScope Permanent Android Project Rules (`AGENTS.md`)

PRIORITY: CRITICAL
PURPOSE: Preserve the original UI of FrameScope (`com.example.framescope`) across project imports, AI-assisted edits, updates, Android SDK migrations, refactoring, and builds, while prioritizing official Native Android Platform APIs.

## 1. Source of Truth
- The original, verified UI source code and its approved Git baseline commit (`protection/ui-baseline.commit`) are authoritative.
- Screenshots are supplementary only and must never replace source-level protection.

## 2. Android 16 / 17 & Native Android API Priority
- Target platform range: Android 16 (`minSdk = 36`) and Android 17 (`compileSdk = 37`).
- Raise `targetSdk` to `37` only after completing Android 17 behavior-change review and device/emulator compatibility testing.
- Use Jetpack Compose exclusively for app UI (no XML layout files for app screens; XML `RemoteViews` layouts are permitted only where Android platform APIs such as custom foreground notifications strictly require them).
- Prefer official Android SDK Platform APIs (`MediaCodec`, `MediaMuxer`, `MediaProjection`, `VirtualDisplay`, `AudioRecord`, `ImageDecoder`, `MediaExtractor`, `MediaMetadataRetriever`, `MediaStore`, `FileProvider`) and Android System Services.
- Never use hidden APIs, private framework APIs, or unsupported system interfaces. Verify with `StrictMode.VmPolicy.Builder().detectNonSdkApiUsage()` in debug builds.
- Request only least-privilege permissions strictly required by implemented features.

## 3. Protected UI Files & Integrity Metadata
The authoritative protected file list is `protection/protected-ui-files.txt`, which covers:
- `app/src/main/java/com/example/framescope/MainActivity.kt`
- All Compose screens, components, navigation, theme, and crop UI files under `app/src/main/java/com/example/framescope/ui/`
- All UI drawables, fonts, notification layouts, launcher mipmaps, colors, strings, and themes under `app/src/main/res/`
- Protection metadata and CI/build validation files (`AGENTS.md`, `protection/*`, `scripts/validate-ui.sh`, `.github/workflows/ui-protection.yml`)

## 4. Non-Negotiable AI Modification Rules
Unless the user explicitly authorizes a specific UI change:
1. Do NOT edit, rewrite, regenerate, replace, rename, move, delete, or reformat any protected UI file.
2. Do NOT change layout hierarchy, component structure, position, dimensions, spacing, alignment, colors, typography, icons, images, borders, shadows, backgrounds, or visual effects.
3. Do NOT change touch targets, click handlers, ripple/indication, gestures, scrolling, animation timing, easing, transitions, or navigation behavior.
4. Do NOT replace existing UI components with default Material components or alternative implementations.
5. Modify only the specific backend, encoding/crop processing, Android system integration, or build/configuration files required by the user's request.
6. If a requested backend change requires editing a protected UI file, STOP and explain the dependency. Do not silently proceed.

## 5. Git Baseline & SHA-256 Integrity Rules
- `protection/ui-baseline.commit` must store the full 40-character Git commit hash of the approved original UI baseline.
- Never reset, amend, overwrite, discard, or auto-advance the baseline commit to make validation pass.
- `protection/ui-baseline.sha256` stores SHA-256 checksums for every protected UI file and protection manifest/script at the approved baseline.
- Never regenerate or accept new SHA-256 hashes automatically when validation fails.

## 6. Import, Build & Validation Rules
- At every import or before making edits, run `./scripts/validate-ui.sh`.
- Local Gradle builds (`assemble*`, `bundle*`, release tasks) automatically run `:app:validateUiProtection`, which executes `scripts/validate-ui.sh`.
- GitHub Actions runs `.github/workflows/ui-protection.yml` on pushes and pull requests.
- Never bypass or disable `validateUiProtection` or `scripts/validate-ui.sh` to make a build pass.
- Do not claim UI protection is active/passing unless `.git`, `protection/ui-baseline.commit`, `protection/ui-baseline.sha256`, and `./scripts/validate-ui.sh` all pass with exit code 0.

## 7. Authorized UI Change Process
Only after explicit user approval of a defined UI change:
1. Identify the exact approved files and scope.
2. Show or record the proposed diff.
3. Apply only the approved modification.
4. Run relevant tests and UI checks.
5. Obtain user confirmation before updating `protection/ui-baseline.commit` or `protection/ui-baseline.sha256`.
6. Record the approved baseline update in Git history.
