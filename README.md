# Patchline

![Patchline logo](branding/patchline-logo.svg)

[![Android CI](https://github.com/marcelrsoub/patchline/actions/workflows/android.yml/badge.svg)](https://github.com/marcelrsoub/patchline/actions/workflows/android.yml)
[![License](https://img.shields.io/badge/license-Apache--2.0-blue.svg)](LICENSE)

Patchline is a minimal, open-source Android recorder for any audio input Android can expose—USB audio interfaces, class-compliant effects devices, and the phone microphone fallback. Plug in an input, press record, listen, and save.

> Early-stage project. Patchline is designed for general Android audio inputs; the first physical validation target is a Valeton GP-5 connected to a Pixel 8 Pro. Hardware routing and Opus export still need validation across devices.

## Screenshots

Screenshots will be added after the first physical-device test pass. Until then, the Compose UI is represented by the source in `app/src/main/java/dev/patchline/recorder/ui/PatchlineApp.kt` and the build artifact in `artifacts/app-debug.apk`.

## Motivation

Android can expose several kinds of audio input, but recorder apps often assume the phone microphone and may encode too early. Patchline keeps the capture path boring and dependable: the selected Android input is captured as raw 16-bit PCM in a temporary WAV first, then the saved copy can be converted offline to Opus.

## Current features

- Detects USB Audio Class devices while the app is open and when they are already attached at launch.
- Shows manufacturer, product, VID/PID, USB interfaces, Android audio inputs, and reported capabilities.
- Uses the selected Android input—preferred USB routing for interfaces and effects devices, or the phone microphone when chosen—including Android-visible USB inputs that lack a matching `UsbDevice` descriptor.
- Rechecks the Android audio-device inventory as USB and audio routes change, and stops with a preserved partial WAV if a live USB route is lost.
- Negotiates an ordered PCM configuration from runtime-reported capabilities, honoring a known-device preference only when it is compatible; unknown devices can use any rate Android reports and fall back to clearly marked defaults when capabilities are incomplete.
- 16-bit PCM capture, stereo or mono, with 44.1 kHz and 48 kHz prioritized plus additional rates when Android reports and accepts them.
- Temporary WAV capture with a lightweight level meter and recovery after a process interruption.
- Immediate WAV playback and simple review/rename flow.
- Dedicated in-app recordings library with one-tap playback, a compact overflow delete menu, and confirmation before removal.
- Predefined recording-name formats: date and time, sequential recording number, or recording plus date; names remain editable during review.
- Offline Opus export at approximately 128 or 192 kbps through Android `MediaCodec` and Ogg `MediaMuxer`, plus original WAV export.
- 44.1 kHz capture is resampled only during Opus export to the Opus/Ogg 48 kHz clock domain, preserving pitch while leaving the lossless source untouched.
- Saves through `MediaStore` to `Music/Patchline` without broad storage permissions.
- Uses a small in-app navigation stack so toolbar back and Android system back return to the previous Patchline screen.
- Dark and light themes, accessible touch targets, small Settings screen, and copyable diagnostics.
- No account, network access, analytics, telemetry, or uploads.

## Supported workflow

1. Connect a USB interface or USB-capable effects device, or choose the phone microphone.
2. Allow Android USB access if prompted when an external device is connected.
3. Confirm the detected input and recommended configuration.
4. Press Record, then Stop.
5. Listen to the lossless temporary WAV.
6. Save as Compact Opus, High quality Opus, or Original WAV.
7. Open Recordings to play or delete saved files.

Patchline does not claim that a device is safe merely because USB is connected. It checks Android's routed input after `AudioRecord` starts and stops rather than silently recording from the wrong microphone. The compatibility boundary is Android's standard audio APIs; Patchline does not yet include proprietary USB drivers or a custom USB Audio Class transport.

## Architecture

```
Android audio input
(USB interface/effects device or phone microphone)
    ↓
UsbAudioDeviceManager ── DeviceProfileRepository (assets/audio_devices.json)
    ↓
RecordingConfigurationNegotiator ── AudioRecorderEngine
(AudioRecord + preferred USB `AudioDeviceInfo` when available)
    ↓
WavFileWriter → temporary WAV in app files
    ↓
AudioPlaybackController → review
    ↓
RecordingStorage + AndroidRecordingEncoder
    ↓
MediaStore: Music/Patchline/{name}.opus or .wav
    ↘ RecordingLibrary + AudioPlaybackController → Recordings screen (play/delete)
```

The recording and encoding interfaces are separate so a direct USB Audio Class backend can be introduced later if Android's standard routing is insufficient.

### Why lossless first?

The first test path exposed a practical risk: one Android AAC/M4A recorder produced severe artifacts even at a high bitrate while WAV was clean. Patchline therefore captures the raw input as lossless PCM in the recording thread and does not run a lossy encoder while recording. The temporary WAV is reviewed first, then converted to an Ogg/Opus file only when the user saves. If Opus is unavailable or export fails, the temporary WAV remains in place and the user can retry or save the original.

Opus uses a 48 kHz clock domain. GP-5 capture can remain native at 44.1 kHz; the exporter creates a temporary, frame-aligned 48 kHz PCM copy before encoding. This avoids treating 44.1 kHz timestamps as 48 kHz Ogg granule timing, which can change playback pitch. The source WAV is deleted only after the encoded file has been written and MediaStore has published it.

### Device profiles

`app/src/main/assets/audio_devices.json` contains the first runtime-verified profile, `84ef:0184` for the Valeton GP-5, with native 44.1 kHz stereo recommendations. The schema is ready for pull requests keyed by lowercase `vendorId:productId`, for example `1234:00af`, with a name, manufacturer, category, recommended sample rate/channels/capture format/save codec, and notes.

Profiles are optional hints, not a compatibility gate. At runtime Patchline first discovers the Android USB/audio route and its reported capabilities. `RecordingConfigurationNegotiator` then creates a small ordered list of PCM candidates: a compatible profile recommendation first, followed by runtime-reported alternatives. `AudioRecorderEngine` asks `AudioRecord` to initialize each candidate until one is accepted. This keeps unknown class-compliant interfaces usable without inventing VID/PIDs or claiming that an untested device is supported.

## Development setup

- Android Studio Ladybug or newer.
- JDK 17.
- Android SDK platform 35 and build tools installed.
- A USB-host-capable Android phone for real routing tests.

The project uses Kotlin, Jetpack Compose, Material 3, AndroidX, and a Gradle version catalog. It intentionally has no `INTERNET` permission.
Formatting is enforced with ktlint; run `./gradlew ktlintCheck` or `./gradlew ktlintFormat`.
Recording-name defaults and save-quality defaults are kept locally in Android app preferences.

## Build

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. To install on a connected device with USB debugging enabled:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Testing

Run the unit tests for WAV header/size behavior, PCM level calculation, profile key formatting, export size estimates, recording-name generation, and a generated 44.1 kHz stereo resampling fixture. Android instrumentation tests cover activity launch, MediaStore cleanup/deletion behavior, and the actual Android MediaCodec Ogg/Opus export; they require a device or emulator with an Opus encoder. For hardware testing, use a short clean guitar/bass passage and compare the saved WAV and Opus; also confirm the routed input in Diagnostics before recording.

## Contributing

Small, focused pull requests are welcome. Please include the Android model, Android version, device name, USB VID/PID, sample rate/channel capabilities, and whether the route was verified in Diagnostics. Do not include private audio in an issue or pull request.

### Adding a new device profile

1. Obtain the VID/PID from Patchline Diagnostics or a reliable device source.
2. Add a lowercase `vendorId:productId` entry to `audio_devices.json`.
3. Record only settings tested on real hardware.
4. Add notes for sample-rate quirks or Android-specific behavior.
5. Update the README or test notes if the profile reveals a platform limitation.

## F-Droid

Patchline keeps its upstream release metadata in `fastlane/metadata/android/en-US/` and a draft F-Droid build recipe in `packaging/fdroid/dev.patchline.recorder.yml`. The app has no network permission, telemetry, ads, or proprietary runtime dependencies.

Once the first public GitHub release is tagged, the draft recipe can be proposed to [fdroiddata](https://gitlab.com/fdroid/fdroiddata) following the [F-Droid submission guide](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/).

## Roadmap

- Validate the general compatibility path across class-compliant USB interfaces, starting with GP-5 routing and native 44.1 kHz stereo capture on Pixel 8 Pro.
- Add verified device profiles and tested Android/device combinations.
- Improve recovery UX for multiple pending recordings.
- Optional clean trim-at-save without changing the capture source.
- Evaluate a direct USB Audio Class backend only if `AudioRecord` routing cannot meet the hardware acceptance tests.
- Optional 24-bit PCM support where Android and the connected interface expose it.

## License

Apache License 2.0. See [LICENSE](LICENSE).
