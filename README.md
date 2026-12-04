# UPnP Player

A lightweight Android player for videos shared by media-dler on the same local network. It appears in the Google TV launcher and in the standard Android app launcher. Use the TV remote to browse servers and folders, play and seek videos, resume saved progress, and continue through videos in the same folder.

The home screen offers Continue Watching and playback history. Progress stays on the device and is identified by the server UUID and video ObjectID, so rediscovered server addresses can change without losing progress. Moving or renaming a shared file creates a new identity.

Playback history shows the most recently played video from each folder. It starts with five folders, and More loads ten at a time. Select an entry to resume it, or hold Select to open its folder and see each video's progress.

## Playback

Open UPnP Player and start sharing in media-dler. The home screen searches until it finds a media server. Continue Watching and playback history search until they find the original server. Press Back or select Cancel to stop a history search. Both devices must be on a network that permits SSDP multicast and HTTP traffic between devices.

Use the remote direction keys and Select to navigate. Back returns to the previous folder or exits playback. In the playback controls, press rewind or fast-forward to jump 15 seconds. Hold the key to seek repeatedly with larger jumps, then release it to stop seeking. Previous and Next play adjacent videos in the folder's natural filename order. Playback stops after the last video.

## Build and install

Use JDK 17 or newer and the Android SDK with platform 36 installed. The app requires Android 6.0 (API 23) or newer.

```
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

If more than one device is connected, run `adb devices -l` and pass the TV's serial with `adb -s SERIAL install -r ...`.

Run `./gradlew lintDebug assembleRelease` to check and build the release.

The optimized release APK is unsigned at `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with your own Android signing key before installing a release build.
