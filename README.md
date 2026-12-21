# ProCam foundation

## Stack
Kotlin 2.0.21, Jetpack Compose, CameraX 1.4.1, MediaStore, AGP 8.7.3, Gradle 8.9. minSdk 29.

## Build
Install JDK 17 and Android SDK 35, open the folder in Android Studio, or run
`./gradlew :camera-core:test assembleDebug` (Windows: `gradlew.bat`).

## Architecture
    CameraScreen -> CameraViewModel -> CameraController (interface) <- CameraXController
    CameraXController -> CapabilityRepository, PhotoCapture, VideoRecorder -> CameraX / MediaStore

- `camera-core` (pure Kotlin): state, recording transitions, configuration.
- `app`: CameraX code, UI, theme, injection (ViewModel factory).

Photo, video, UI, media and design-system modules are deferred: they would add build setup
without a second consumer yet. Hilt is deferred for the same reason (one dependency to inject).
Camera2 work can go behind CameraController or use CameraX Camera2 interop.

## Lifecycle
CameraX opens and closes the camera with the activity. Attaching the same preview twice is ignored.
Mode, lens and quality changes are blocked while capturing or recording. Each rebind unbinds first.
READY follows the camera reporting OPEN; errors show a Retry button.
Recording: IDLE, PREPARING, RECORDING (after the Start event), STOPPING, IDLE (after Finalize).
Backgrounding stops recording and turns the torch off.

## Works (not yet verified on hardware)
Preview, lens switching, photo, video, MediaStore, flash/torch, exposure, focus, zoom, modes.

## Limitations
No saved settings, thermal or low-storage pre-checks, photo resolution choice, or UI,
permission, media or controller tests. Recording does not continue in the background.

## Roadmap
Device testing, controller tests with fakes, saved settings, frame rate and stabilization,
then Camera2 manual controls.

## Recording and storage (Phase 3.1)
`RecordingCoordinator` serializes stop/finalize with explicit rebind and release operations.
A late Start event after a stop request and duplicate Finalize events are ignored. A pending
rebind/release runs only after finalization. CameraX still closes the camera itself when the app
stops; the file is then finalized from what was captured. `StoragePolicy` owns the configurable
minimum-space and warning thresholds.

Photo capture also handles synchronous CameraX request failures so the UI receives a completion
callback rather than remaining stuck in its capturing state. Reattaching to a replacement
lifecycle owner removes the previous camera-state observer first.

The app module has hardware-free `FakeCameraController` contract tests. These verify that UI-level
commands can be exercised without opening a physical camera; they do not replace tests of the
CameraX implementation or physical-device verification.
