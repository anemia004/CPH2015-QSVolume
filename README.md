# CPH2015 QS Volume

[![Build QS Volume Xposed APK](https://github.com/anemia004/CPH2015-QSVolume/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/anemia004/CPH2015-QSVolume/actions/workflows/build.yml)

An Xposed module for **Oppo A31 (CPH2015)** running **ColorOS 6 (Android 9 / API 28)** that adds a media volume (`STREAM_MUSIC`) pill slider and mute/unmute toggle directly below the Quick Settings brightness slider.

## Features

- **Native ColorOS 6 Visual Styling:** Clones the system brightness slider's pill drawable and layout metrics so the media volume bar matches the Quick Settings panel.
- **Quick Mute / Unmute Toggle:** Circular right-side button aligned beneath the auto-brightness (`A`) toggle that mutes media volume and restores the previous level on tap.
- **Two-Way Volume Sync:** Updates in real time when dragging the Quick Settings slider or pressing the physical volume buttons.
- **Smooth QS Expansion Handling:** Fades in with the expanded Quick Settings panel without overlapping notifications when collapsed.

## Requirements

- **Device:** Oppo A31 (`CPH2015`) or compatible ColorOS 6 device
- **OS:** Android 9 (Pie) / ColorOS 6
- **Root & Xposed:** Magisk with an Xposed framework (such as Vector, EdXposed, or LSPosed)

## Installation

1. Download the latest `app-release.apk` from the [Releases](https://github.com/anemia004/CPH2015-QSVolume/releases) page.
2. Install the APK on your device (`adb install -r app-release.apk`).
3. Open your Xposed Manager, enable **QS Volume**, and scope it to **System UI** (`com.android.systemui`).
4. Soft-reboot or restart System UI (`adb shell su -c "killall com.android.systemui"`).

## Building

This repository uses GitHub Actions to build signed APKs automatically:

- Pushing to `main` builds and uploads the APK as a workflow artifact.
- Including `: release` in a commit message on `main` automatically creates a GitHub Pre-release tagged with the `versionName` from `app/build.gradle`.

## License

Copyright (C) 2026 anemia004

This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version. See the [LICENSE](LICENSE) file for details.
