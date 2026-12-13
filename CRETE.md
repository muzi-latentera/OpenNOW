# OpenNOW for CreteOS (Windows), branch `crete-desktop`

This is OpenNOW's Qt desktop app with a **CreteOS mode**, so GeForce NOW feels built into CreteOS on Windows. It works the same way as the CreteOS build of moonlight-qt (`muzi-latentera/moonlight-qt`, branch `crete`). Android's GeForce NOW engine is the separate `crete` branch.

Without `--crete-ipc` nothing below runs, and the app behaves exactly like upstream.

## How CreteOS starts it

```
OpenNOW.exe --console --fullscreen --quit-after-session
            --launch-app-id=<cmsId> --launch-title=<game>
            --crete-ipc <pipe> --crete-title <game> --crete-icon <creteos.exe>
```

- `OPENNOW_DATA_DIR` points to CreteOS's own folder.
- CreteOS creates the named pipe (current user only) and checks that the client is its exact child process.
- The protocol is in `opennow-qt/src/crete/CreteIpc.h`. It uses the same envelope as moonlight-qt's, plus:
  - `stage.queuePosition`;
  - `attention` (sign-in, onboarding, a queue ad).

## What CreteOS mode changes

- **`src/crete/CreteIpc.*`** (the channel):
  - The window is DWM-cloaked until the first frame. Composition keeps running, so the stream starts behind CreteOS's cover.
  - The window takes the game's title and CreteOS's icon.
- **`src/app/ApplicationStartup.cpp`:**
  - No single-instance hand-off and no `opennow://` registration.
  - The window starts hidden, then is cloaked.
  - The application property `creteMode` is set.
- **`qml/crete/CreteBridge.qml`** reads ShellStore's state on a timer, so `ShellStore.qml` stays upstream's. It handles:
  - stage, queue position and first frame;
  - uncloaking for sign-in, onboarding and queue ads;
  - a session conflict, which it ends so ours starts (as on Android);
  - session end;
  - `cancel`;
  - `disconnect`:
    - `quitHost:true` is Close game: `stopStreamingSession` releases the rig;
    - `quitHost:false` is Leave it running: it stops only the streamer;
  - `set` stats and mute.
- **`qml/Main.qml`:**
  - hidden at start;
  - closing never asks to confirm;
  - the bridge is added.
- **`qml/state/ShellStore.qml`:**
  - The automatic updater is off, so it can't replace this build.
  - Sessions are requested as OpenNOW for Android requests them: `accountLinked: true` and the controller-friendly launch mode. Without `accountLinked`, GeForce NOW stopped on Steam's library page for Onimusha: Way of the Sword (13 Dec).
- **`src/input/ControllerInput.cpp`:** Guide and Back+Start don't open OpenNOW's overlay; CreteOS's game menu replaces it.

## Build

`.github/workflows/crete-windows.yml` builds on every push to `crete-desktop`. It runs upstream's Windows x64 steps (Qt 6.8.3, MSVC, Rust, SDL3) on `windows-2025` and uploads the portable ZIP. CreteOS installs it to `%LOCALAPPDATA%\CreteOS\clients\opennow\`.

## Updating from upstream

Merge `upstream/main` into `crete-desktop`. The CreteOS hooks are small and kept outside `ShellStore.qml`, apart from the one updater line.
