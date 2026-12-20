# NCAA NEXT Texture Downloader (Android)

A simple, standalone Android app that downloads the **official NCAA NEXT 27
texture pack** into the data folder used by the NCAA NEXT Android (ARMSX2)
wrapper. It is a separate app: launching games, emulator settings and saves are
never touched.

## What it does

1. Choose the same shared-storage data folder you selected inside the emulator.
2. Pick a release from [ncaanext/ncaa-next-27](https://github.com/ncaanext/ncaa-next-27/releases)
   — the app reads the live release listing, so new releases keep working
   without app updates.
3. *Check official textures* compares the release's GitHub tree with the
   installed `textures/SLUS-21214/replacements` folder and reports missing,
   different and already-current counts, plus required download size.
4. Download **missing only** or **replace different files** (originals are kept
   in a backup folder under `.ncaa-next-textures`).
5. *Recover* finishes or rolls back an interrupted install before anything
   resumes.

## Safety and integrity

- File list, sizes and per-file hashes always come from GitHub's live Git data
  for the chosen release tag; the app does not ship or pin a file-size snapshot.
- Every texture is verified with its Git blob ID (`SHA-1("blob <size>\0" + bytes)`)
  after download, before it replaces anything.
- `user-customs`, hidden directories and non-image files are never touched.
- Downloaded ZIP entries come only from the official
  `ncaa-next-27` Source ZIP, and are validated against the same manifest.
- The app does not bundle or download emulators, ISOs, BIOS or saves.

## Requirements

- Android 8+ (direct shared-storage access, as used by the emulator wrapper).
- NCAA NEXT Android (ARMSX2) with its data folder already set up.
- Enough free space for the missing textures plus a 512 MiB safety margin.

## Build

```text
gradlew.bat :app:assembleRelease
```

Android Gradle plugin 9.2.1, Kotlin 2.4, JDK 21. CI publishes signed-release
APK artifacts on every push and a GitHub release on `v*` tags.

GPL-3.0-or-later, matching the ARMSX2/NCAA NEXT projects this supports.
