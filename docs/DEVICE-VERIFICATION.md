# Pixel 10 Pro acceptance

Use a Pixel 10 Pro on Android 17 with the exact signed candidate to be released. Attach the device via wireless debugging for power trials. Keep it unplugged and record the build fingerprint, APK SHA-256, brightness, ambient temperature, start battery level and sample-file hashes. Use owner-owned clips. Keep private paths and device logs outside the public repository.

## Startup and baseline profile

1. Prepare enough local titles to make Home scroll. Check this on the benchmark variant before collecting the profile.
2. Run `./gradlew :apps:tv:generateReleaseBaselineProfile -PdeviceChecks=true`. Inspect the generated profile and confirm startup and scrolling produce actual entries. Keep the generated rules so the regular release build packages them.
3. Run the connected benchmark variant with the generated profile. Inspect benchmark JSON for cold startup, including time to initial display and time until the library reports fully drawn. Report both and the number of runs. Require the cold library startup target of 400 ms or less.
4. Check the candidate APK contains the generated profile, in addition to library-provided rules.

## Power, rendering and heat

For each clip, capture before and after snapshots with `scripts/inspect-pixel.sh SCENARIO DIRECTORY`. Compare the Android battery charge counter and elapsed time with the package's battery attribution. Report the interval and charge change before estimating the drain rate in percent per hour. Report skin sensor temperature from thermal service, with sensor name and time. Treat cell temperature from `dumpsys battery` as a separate measure.

| Scenario | Input | Readouts |
| --- | --- | --- |
| 1080p playback | 1080p HEVC file, screen on, controls hidden | Battery drain, skin temperature, decoder counters, UI jank |
| 4K playback | 4K AV1 file, screen on, controls hidden | Battery drain, skin temperature, decoder counters, UI jank |
| Display cadence | 23.976 or 24 fps clip, controls hidden | Active mode and actual refresh readings from display and compositor |
| Idle | Exit and leave the app idle | Service, scheduled job and wake-lock snapshots |

UI jank from `dumpsys gfxinfo` and dropped video frames are separate measurements. Read decoder statistics from `dumpsys media.metrics` when exported by the device. Retain the underlying snapshots and verify the actual panel cadence, which may differ from the surface's requested rate.

## Device scenarios

- Import a folder, restart TV, resume a video and reopen a Torrent content URI. Revoke the folder grant and confirm a useful offline message.
- Test real SMB and WebDAV shares. If Jellyfin is used, test a direct-play item with its own API key.
- Play one H.264, HEVC, VP9 and AV1 example. Verify a rejected codec, HDR output, alternate audio, in-container ASS styles and fonts, and local ASS sidecars. Compare styled subtitles enabled and disabled on the same clip.
- Exercise seek gestures, chapter actions, next-episode cancellation, track memory, pause versus screen lock, PiP, predictive back and large text.
- Verify Cast load, pause, seek and return to phone on a supported receiver. Verify a USB-C external display and unplug it during playback.
- Compare the same SDR clip at fixed brightness in Original, Anime and Clarity. Record frame drops, battery drain and thermal status for each run. Verify that HDR and Dolby Vision stay in Original.
- Switch between profiles while paused and playing. Verify position, speed, selected audio and subtitles across the transition. Use Before and After, then check that Battery Saver and picture in picture restore Original.
- Cancel Cast selection and verify local picture controls. Check lock, hold for 2×, pinch, drag cancellation and volume limits on the device.
- Add and use the launcher widget and Quick Settings tile. Check the idle trace after ending playback.
- Review generated light and dark screens and check TalkBack on the handset. Do not infer playback, profiling or actual hardware rendering from the Robolectric gallery.

## Promote a verified candidate

The GitHub Actions build checks tests, lint and optimized unsigned assembly. Prepare the same optimized candidate with the existing owner key using `scripts/sign-tv.sh`, then verify the signed file against the device evidence. No signing key or password belongs in the repository, logs or device evidence.

For stable delivery, the checked commit, signed APK, on-device install and completed evidence must describe the same candidate. Use the APK's versionCode in both tag and title, `tv-v<versionCode>`. Use a unique `tv-<versionCode>-arm64-v8a.apk` asset and SHA-256 file. Verify the downloaded asset and certificate again. Obtainium tracks `https://github.com/DKurocl/tv` with release title prefix `tv-`.

Status at project setup: device and signing evidence are pending.
