# Screen Recorder for Android · V0.1

A Kotlin Android app for recording the default display as an H.264 MP4, with optional AAC microphone audio. The minimum Android version is 10 (API 29). The project compiles and targets Android 16 (API 36).

## Build and install

### Download the debug APK from GitHub

Open the [Build Android APK workflow](https://github.com/Rumi314-mur/sc-open-sreenshort-/actions/workflows/build-android.yml) and select a successful run. Download `screen-recorder-debug.apk` under **Artifacts**. To build on demand, select **Run workflow**, choose a branch, and start the run. Changes to the Android build on `main` also trigger the workflow. The debug APK is for testing and is retained for 30 days, subject to repository policy.

### Windows PowerShell

Install JDK 17 and the [Android SDK command-line tools](https://developer.android.com/studio#command-tools). Extract the command-line tools so that `sdkmanager.bat` is under `cmdline-tools/latest/bin` in your SDK folder. Set `JAVA_HOME` and `ANDROID_HOME` to the directories on your machine.

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-17'
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:JAVA_HOME\bin;$env:ANDROID_HOME\platform-tools;$env:Path"
$sdkManager = Join-Path $env:ANDROID_HOME 'cmdline-tools\latest\bin\sdkmanager.bat'
& $sdkManager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

Review the SDK license prompt during installation. Open PowerShell in the project root and run the Gradle wrapper. The first build downloads Gradle 8.13 and the project dependencies.

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug
```

On macOS or Linux, use `sh ./gradlew :app:assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Connect a device with USB debugging enabled, authorize the computer on the device, then install the APK.

```powershell
adb devices
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Android Studio

Open this folder in an Android Studio version that supports Android Gradle Plugin 8.13. Select JDK 17 as the Gradle JDK, install the same SDK packages in SDK Manager, then sync the project and select **Run**.

## Record and manage videos

- Choose **Silent** or **Microphone** and select a resolution. Tap **Start recording** and approve Android's screen sharing prompt. Each recording requires fresh consent.
- Stop from the Record screen, the recording notification, or Android's screen sharing controls where available. Finished clips appear under **Recordings** and in shared storage under `Movies/Screen Recorder`.
- Tap **Play** to view a clip, **Share** to open Android's share sheet, or **More** to rename or delete it. Tap the date sort control to toggle between newest and oldest first.

The ViewModel presents recording state and manages the MediaStore library. A dedicated foreground service owns MediaProjection and MediaRecorder on a worker thread. Each MP4 remains pending in MediaStore until the recorder stops and the file descriptor closes. A failed or extremely short recording with no usable frames is discarded.

## Manual acceptance checklist

Use a physical device for encoder behavior, real microphone audio, lock-screen behavior, and background stability. An emulator can supplement launch, layout, permission flow, and basic UI checks. Include API 29–31 and API 34–36 when possible.

| # | Test | Expected result |
| --- | --- | --- |
| 1 | Install the debug APK and open both tabs in light and dark mode. | The app launches, the home controls are usable, and the empty library renders. |
| 2 | Record for five minutes with Microphone selected. Speak at the beginning and end. | The timer advances. The saved file plays through the end with audible microphone audio. |
| 3 | Record in Silent mode. | The saved MP4 has a video track and no audio track. |
| 4 | Start recording, open another app, swipe Screen Recorder out of Recents, then reopen it. | The service continues recording and the timer reflects the elapsed time. |
| 5 | Grant notification permission and stop from the notification. Repeat with Android's projection controls. | The notification clears and each session yields one playable video. |
| 6 | Play recordings in the app and in a separate player. Seek through the files. | Video decodes from beginning to end. Inspect track information for AVC, AAC when enabled, and the expected dimensions. |
| 7 | Make ten consecutive recordings without restarting. Tap Start and Stop rapidly during some attempts. | Each successful session asks for fresh consent and produces one file. A very short attempt produces a playable file or a clear error. The app can start again. |
| 8 | Decline capture and microphone permissions separately. Then deny notifications on API 33+. | Capture denial returns to the app. Mic denial offers silent recording on retry. Notification denial leaves the in-app Stop control available. |
| 9 | Share a clip to a local app, rename it, reverse the date sort, then delete it. | The receiver can read the MP4. The new name persists. Sorting reverses and deletion removes the clip from the library and shared storage. |
| 10 | Record one portrait clip and one landscape clip. Rotate during a third clip. | Both starting orientations play. Mid-session rotation follows the version-specific behavior below. |
| 11 | Lock the screen after several seconds of capture. | Recording ends, the notification clears, and the file plays to the end. |
| 12 | Try both quality settings on a device with limited encoder support and attempt capture with low free storage. | The app selects supported dimensions or shows an error. An unusable output never appears in the library. |

## Known limitations

- The 720p and 1080p choices set the maximum short edge. Device dimensions and AVC alignment can produce slightly smaller, aspect-matched output. The active recording screen shows the actual dimensions. MediaRecorder requests 30 FPS, and delivered frame cadence depends on the device and captured content.
- A single MP4 uses the orientation and dimensions chosen at the start. Android 12L and later can fit rotated content into the original frame with bars. On Android 10 through 12, a portrait-to-landscape change or its reverse finalizes the clip so the user can start a new one.
- Android controls protected content and notification visibility. If notifications are denied or its channel is disabled, use in-app Stop or the Android projection control where available.
- A force-stop, system process kill, or power loss can interrupt MP4 finalization. Android expires uncommitted MediaStore items.
- The library shows clips owned by the current installation in the recording folder. After reinstalling, older shared videos may still be accessible through the device's gallery or file manager.
- This MVP captures the microphone or silent video.

References [Android media projection](https://developer.android.com/media/grow/media-projection) and [AGP 8.13 compatibility](https://developer.android.com/build/releases/agp-8-13-0-release-notes).
