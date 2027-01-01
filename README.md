# FUTO Keyboard (Modified Personal Fork)

> **Modification Notice:** This is a free, non-commercial modified fork of [FUTO Keyboard](https://github.com/futo-org/android-keyboard/) based on upstream `master` (`0e0389a`), maintained by Ammar Almalki (`Amnar1427`). Original payment functionality and licensing notices are preserved. Licensed under the [FUTO Source First License 1.1-kb](LICENSE.md).

**Download:** Grab the latest APK from the [Releases page](https://github.com/Amnar1427/android-keyboard/releases/latest) (offline-verified, installs side-by-side with official FUTO Keyboard).

## Custom Features Added in This Fork

- **Key Spacing** (`Keyboard → Key Spacing`): Independent horizontal (`Auto` or `0–12 dp`) and vertical (`Auto` or `0–16 dp`) key gap sliders with a live test input field.
- **Bottom Row Builder** (`Keyboard → Bottom Row Builder`): Add up to 6 custom keys freely split left/right of the spacebar (Language switch, Emoji, Smart comma `, / @`, Period `.`, Cursor Touchpad, Incognito Mode, Clipboard, Voice input, Undo, Settings), live proportional preview, smart auto-shrinking (spacebar `>= 22%`), and Spacebar width boost (`0%–40%`).
- **Spacebar Long-Press Shortcut** (`Keyboard → Long-Press Keys & Spacebar`): Choose between Recent emojis popup, Recent clipboard popup, Quick tools popup, Switch to next language (instant), Move cursor, Switch language (IME picker), or Off—all running at standard `1x` `Long-Press duration` with a configurable item count slider (`3–20` emojis; up to `8` clipboard clips).
- **Sliding Key Line Toggle** (`Typing → Show sliding key line`): Disables the legacy AOSP sliding rubber-band line from `?123` / `Shift` by default, with a toggle to restore it.
- **Quick Incognito Mode** (Action Bar / `Edit Actions` / Bottom Row): Highlighted toggle pausing word learning, personal dictionary updates, neural LM training, clipboard capture, and recent-emoji recording (plus Japanese `incognitoMode`).
- **2D Circular Cursor Touchpad** (Action Bar / `Edit Actions` / Bottom Row): Precision drag + outer-edge joystick repeat with `Shift` (Select), `Ctrl` (Word Jump), Select All, Copy, Cut, Paste, and Backspace.

The goal is to make a good modern keyboard that stays offline and doesn't spy on you. This keyboard is a fork of [LatinIME, The Android Open-Source Keyboard](https://android.googlesource.com/platform/packages/inputmethods/LatinIME), with significant changes made to it.

Check out the [FUTO Keyboard website](https://keyboard.futo.tech/) for downloads and more information.

The code is licensed under the [FUTO Source First License 1.1](LICENSE.md).

## Nightly builds

Usually, a build close to the current master is available at [https://dl.keyboard.futo.org/nightly.apk](https://dl.keyboard.futo.org/nightly.apk). Read more about it here: https://docs.keyboard.futo.tech/improvements/nightly

The "Check for updates manually" button in the nightly build will check against the latest nightly, allowing you to get updated this way. It's recommended to check it once immediately after first installation in case an older version got downloaded due to CDN cache.

## Issue tracking and contributing

Please check the GitHub repository to report issues: [https://github.com/futo-org/android-keyboard/](https://github.com/futo-org/android-keyboard/)

The source code is hosted on our [internal GitLab](https://gitlab.futo.org/keyboard/latinime) and mirrored to [GitHub](https://github.com/futo-org/android-keyboard/). As registration is closed on our internal GitLab, we use GitHub instead for issues and pull requests.

If you want to help translate the app, please do so via our Pontoon instance: https://i18n-keyboard.futo.org/

Due to custom license, pull requests to this repository require signing a [CLA](https://cla.futo.org/) which you can do after opening a PR. Contributions to the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts) don't require CLA as they're Apache-2.0

Please do not submit AI-generated pull requests, as these tend to make the codebase more difficult to understand. Pull requests made with clear heavy use of AI may be closed without comment. Please also avoid using AI to write issues, and try to explain it in your own words instead.

## Layouts

If you want to contribute layouts, check out the [layouts repo](https://github.com/futo-org/futo-keyboard-layouts).

## Building

When cloning the repository, you must perform a recursive clone to fetch all dependencies:
```
git clone --recursive https://gitlab.futo.org/keyboard/latinime.git
```

If you forgot to specify recursive clone, use this to fetch submodules:
```
git submodule update --init --recursive
```

You can then open the project in Android Studio and build it that way, or use gradle commands:
```
./gradlew assembleUnstableDebug
./gradlew assembleStableRelease
```

## APK signing

For official FUTO Keyboard versions, you can verify the APK's signing key fingerprint for integrity.

```
Signing key fingerprint for all versions except Google Play:

MD5: 3A:BB:71:C6:BB:E4:92:27:B1:E3:5D:81:01:48:6A:B0
SHA1: 5D:15:B3:6E:C9:6A:96:28:41:09:DD:62:93:0D:9C:39:9F:5F:06:43
SHA-256: 74:3F:AD:58:64:AB:C4:26:50:0B:2D:C2:C4:7C:8A:D3:24:CB:CD:16:03:3F:80:16:99:48:41:35:63:74:F9:95

```

## Maven repository

We have our own maven repository for a few customized dependencies and libraries. The source code for each one is available on our [Forgejo](https://code.futo.org/keyboard/-/packages)