# Patchline build report

## Status

Debug APK build: **PASS**

- Unit tests: `./gradlew testDebugUnitTest` — **PASS**
- Android lint: `./gradlew lintDebug` — **PASS** with warnings only; no lint errors
- Kotlin formatting: `./gradlew ktlintCheck` — **PASS**
- Debug APK: `./gradlew assembleDebug` — **PASS**
- Android test sources: `./gradlew compileDebugAndroidTestKotlin` — **PASS**. The instrumentation suite includes actual Opus decode/pitch, MediaStore-list, cleanup, and deletion checks, but was not executable here because the build environment has no connected Android device or emulator (`No connected devices!`).

## APK

- Package: `dev.patchline.recorder`
- Version: `0.1.0` (`versionCode 1`)
- Minimum SDK: 29 (Android 10)
- Target SDK: 35 (Android 15 API level)
- Generated path: `app/build/outputs/apk/debug/app-debug.apk`
- Copy for sideloading: `artifacts/app-debug.apk`
- SHA-256: 3915cc908b7326db91f8480f6ee38c6a98dcf00ddebab42cfd5b59e8613fe1d6

Install on a USB-debuggable device with:

```bash
adb install -r artifacts/app-debug.apk
```

## Implemented features

- Minimal Ready, Recording, Review, Recordings, Settings, and Diagnostics screens using Jetpack Compose and Material 3.
- In-app navigation stack with matching toolbar and Android system back behavior; back from a section returns to its previous Patchline screen.
- Light and dark themes, original Patchline branding, launcher/adaptive icon, and monochrome icon asset.
- USB Audio Class discovery through `UsbManager`, including attach/detach refresh, runtime permission requests, manufacturer/product, VID/PID, interface summaries, and Android input-device capability reporting.
- Capability-first configuration with a local profile repository at `app/src/main/assets/audio_devices.json`; runtime-reported rates and channels take precedence over contradictory profile recommendations.
- Ordered `AudioRecord` candidate negotiation for unknown devices, including runtime-only USB audio inputs and fallback across reported sample rates/channel layouts.
- USB and Android audio-route callbacks refresh device state while the app is open; a live USB recording stops with a device-specific interruption message and preserves its partial WAV when the route is lost.
- `AudioRecord` capture using 16-bit PCM, stereo/mono, 44.1/48 kHz, preferred Android USB input routing, and post-start routed-device verification.
- Temporary WAV capture, level meter, USB-disconnect partial-file preservation, and startup recovery of an unsaved WAV.
- Immediate WAV playback, scrubber, rename, save presets, and original-WAV option.
- Dedicated saved-recordings library screen in `Music/Patchline` with one-tap playback, a three-dot delete menu with confirmation, persistent indexing, and MediaStore-backed refresh.
- Predefined recording-name defaults: date/time, sequential recording number, or recording plus date; names remain editable during review.
- Offline Opus export through Android `MediaCodec` and Ogg `MediaMuxer`, with approximately 128 kbps and 192 kbps presets.
- 44.1 kHz PCM is resampled to the Opus/Ogg 48 kHz clock domain only during export; stereo PCM input buffers are frame-aligned before encoding.
- MediaStore export to `Music/Patchline`, with pending-file publication and source-WAV deletion only after successful export/publication. Failed conversion/publication preserves the source WAV.
- Copyable diagnostics and no network, account, analytics, telemetry, or audio upload path.

## Known limitations

- The Valeton GP-5 profile is now present as `84ef:0184`, based on the runtime diagnostics supplied during testing. The Android audio device ID remains runtime-only because it is not a stable profile identifier.
- Physical Pixel 8 Pro + GP-5 routing, permission prompts, native 44.1 kHz stereo behavior, disconnect behavior, and audio quality were not verified in this workspace because no Android hardware was connected.
- Android does not always expose complete USB sample-rate/channel capability lists. When lists are complete, unknown devices use the reported values; when they are incomplete, the app tries conservative 48 kHz/44.1 kHz and stereo/mono candidates, relies on `AudioRecord` initialization as the final acceptance check, and marks assumptions in the UI.
- Android's standard `AudioRecord` route may still vary by phone/vendor. Patchline checks `routedDevice` after starting, listens for route changes, and tries the configurations Android reports as usable; a direct USB Audio Class backend remains a future fallback if hardware testing shows Android routing is insufficient.
- Opus availability, pitch, and Ogg/Opus playback should be verified on the target Pixel. If export fails, the source WAV is preserved and the user can retry or choose Original.
- Optional non-destructive trim is roadmap work and is not included in this focused V1.
- The included instrumentation smoke test could not run without a device/emulator.

## Pixel 8 Pro + GP-5 test checklist

1. Install `artifacts/app-debug.apk` and grant microphone permission.
2. Connect the GP-5 over USB-C and confirm Patchline reports an external USB audio device.
3. Open Diagnostics and record the manufacturer, product, VID/PID, Android audio ID, rates, channels, and current route.
4. Confirm the selected configuration is 44.1 kHz, stereo, 16-bit PCM for the GP-5 path.
5. Record clean bass/guitar audio, stop, and listen to the temporary WAV before saving.
6. Save Compact Opus and High quality Opus; compare both against the WAV in a modern player for pitch/key, fuzz, distortion, channel order, duration, and level.
7. Confirm the saved file appears in `Music/Patchline` outside the app and in the dedicated Recordings screen; play it from that list.
8. Open the recording’s three-dot menu, confirm deletion, and verify it disappears from the app and shared storage.
9. Confirm the temporary WAV is removed only after successful save, and remains after a deliberately failed export or USB interruption.
10. Repeat with the GP-5 disconnected during recording to verify that the named device is identified as disconnected and the partial WAV/recovery messaging are usable.

## Hardware-dependent items not verified

This build proves the Android project compiles, the JVM business-logic tests pass, lint is clean of errors, and the debug APK is packaged. It does not establish the GP-5 acceptance test without physical hardware. In particular, the following remain empirical: whether Android 17 on the Pixel 8 Pro exposes the GP-5 as an `AudioDeviceInfo` input, whether the preferred-device route is honored by `AudioRecord`, whether 44.1 kHz stereo initializes without resampling or fallback, and whether Android's Opus encoder produces a file accepted by the target players.
