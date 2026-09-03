# Contributing to Patchline

Thanks for helping make USB audio recording on Android less frustrating.

## Before you start

Please search existing issues and pull requests first. For a device-compatibility report, include:

- phone model and Android version;
- USB interface or effects device model;
- USB VID/PID from Patchline Diagnostics, when available;
- sample rate, channel count, and whether Android routed the input correctly;
- a copy of the diagnostics text, with private information removed.

Do not attach private recordings to issues or pull requests.

## Local development

Install JDK 17 and Android SDK platform 35, then run:

```bash
./gradlew ktlintCheck testDebugUnitTest lintDebug assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Adding a device profile

Add a tested entry to `app/src/main/assets/audio_devices.json` using a lowercase `vendorId:productId` key. Do not guess a VID/PID. Record only settings verified on real hardware, and keep runtime-only Android audio IDs out of the profile.

## Pull requests

Keep changes small and explain the user-facing behavior. Audio changes should include a generated or fixture-based test where practical. Hardware-dependent claims should identify the exact phone, Android version, and interface used.

The default branch is protected by review and CI. Please make sure the Android CI checks pass before requesting review.
