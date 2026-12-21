# Run all checks
`./gradlew clean :camera-core:test testDebugUnitTest assembleDebug`

`testDebugUnitTest` runs the app tests. Those use FakeCameraController and check the fake only,
not CameraXController.

# Verification status
Gradle build: NOT VERIFIED. The current environment cannot resolve services.gradle.org to
download the Gradle 8.9 distribution, and no Android SDK is installed here.
Core production sources compiled with kotlinc. Fourteen core tests and two fake-controller
contract tests passed using local lightweight runners/stubs; Gradle test tasks could not be run
in this environment. No physical-device testing has been performed.

## Known issues (from code review)
- Recreating the activity (e.g. theme or font change) stops an active recording.
- Front camera files are not mirrored like the preview.
- A video resolution that is not 16:9 may not match the preview frame.
- Storage is checked only before capture, against fixed minimums (StoragePolicy); the screen warns below 2 GB.

## Phone checklist
- [ ] First launch: allow camera; deny then allow from settings
- [ ] Deny microphone: video records silently
- [ ] Photo and video appear in gallery (Pictures/ProCam, Movies/ProCam)
- [ ] Orientation correct in all four phone positions, both lenses
- [ ] Tap shutter rapidly in both modes
- [ ] Stop immediately after starting a recording
- [ ] Timer matches the saved video length
- [ ] Flip and switch modes 20 times
- [ ] Home during recording; reopen; file plays
- [ ] Incoming call or another camera app; then retry
- [ ] Revoke permission in settings; reopen
- [ ] Change theme or font size while open
- [ ] Nearly full storage

## Run on a phone
1. Phone: Settings > About > tap Build number 7 times, then enable USB debugging.
2. Connect by USB, accept the prompt, pick the phone in Android Studio and press Run.
3. Watch Logcat (filter: package:mine) while working through the checklist.

## Test coverage
Unit tests cover core rules, recording coordination, storage policy, and the controller interface
through a hardware-free fake. The actual CameraXController, MediaStore, permissions and UI still
have no automated tests.

## Automated verification commands
Run from the project root with JDK 17, Android SDK 35, and network/dependency access:

```bash
./gradlew clean
./gradlew :camera-core:test
./gradlew :app:testDebugUnitTest
./gradlew assembleDebug
```

The app-module fake controller is a test double only. It must never be included in production
source sets or treated as evidence that device camera hardware works.
