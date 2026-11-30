# shieldOS AirPlay receiver

Screen mirroring from an iPhone, iPad or Mac to the Shield, built in the way Google Cast is:
a service that is always running, with no app icon and no app opening. When the sender starts
mirroring, its screen appears over whatever is on the TV at the first frame; when it stops, the
picture goes at once and you are back where you were. Music sent with AirPlay plays with nothing
on screen.

It is a separate app next to the launcher, not part of it: the launcher has no network access and
a 576 KB size limit, and the receiver needs both the network and about 9 MB of native code.

## Install

```bash
shieldos/airplay/install.sh
```

The script fetches the native sources (`fetch-deps.sh`), builds the APK, installs it, grants the
overlay with `appops set ... SYSTEM_ALERT_WINDOW allow`, and starts the receiver. It starts by
itself after every reboot. `TV_HOST` comes from `local/shield.env`, as for `shieldos/apply.sh`.

- `NAME="Living room"` sets the name senders show. By default it is the TV's own device name.
- If another AirPlay receiver is installed, the script stops: two receivers fight over port 7000.
  `REPLACE_OTHER_RECEIVER=1` disables the other one (it stays installed; `pm enable` brings it back).
- Build needs JDK 17 and the Android SDK with NDK `27.0.12077973` and CMake `3.22.1`.

## Use

- **Start:** on the iPhone, Control Centre > Screen Mirroring > the Shield. On a Mac, the Control
  Centre's Screen Mirroring menu. The TV wakes from the screen saver or from sleep.
- **Back** on the remote hides the picture until the next mirroring session; the sender keeps
  mirroring until you stop it there. The D-pad does nothing while the picture is up, so the app
  underneath does not move.
- **Volume:** the sender's slider, or the remote as usual.

Not offered: AirPlay video (the "play this URL on the TV" mode some apps use). Those apps fall
back to mirroring. PIN pairing and settings screens are left out too.

## Control over adb

```bash
adb shell am broadcast -f 0x20 -n io.github.bencorb.shieldos.airplay/.ControlReceiver \
  -a io.github.bencorb.shieldos.airplay.START --es name "Living room" --ei port 7000
adb shell am broadcast -n io.github.bencorb.shieldos.airplay/.ControlReceiver \
  -a io.github.bencorb.shieldos.airplay.STOP
adb logcat -s ShieldAirPlay MirrorOverlay
```

Only the adb shell can send these (the receiver requires the `DUMP` permission).

Each mirroring session logs where its start-up time went, for example
`picture after 420 ms: mirroring +100 ms, first data +50 ms, first frame +250 ms, on screen +20 ms`.
Between sessions the receiver gives back the decoder and the GPU context, so it holds little memory while idle.

## How it is built

| Part | From |
|---|---|
| AirPlay protocol, FairPlay, mirroring and audio streams | [UxPlay](https://github.com/FDH2/UxPlay), fetched by `fetch-deps.sh` at a pinned commit |
| JNI bridge, audio engine, UxPlay patches (`app/src/main/cpp/`) | [jqssun/android-airplay-server](https://github.com/jqssun/android-airplay-server), unchanged |
| Video decoding and GL pipeline, mDNS (`kotlin/io/github/jqssun/airplay/`) | the same project; the pipeline gains one `onFrame` hook |
| Service, overlay, boot and adb control (`kotlin/io/github/bencorb/shieldos/airplay/`) | written for shieldOS |

`MirrorSession` decides when the picture shows; its rules are covered by
`app/src/test/.../MirrorSessionTest.kt` (`./gradlew testReleaseUnitTest`).

## Licence

GPL-3.0 (see [LICENSE](LICENSE)), as UxPlay and the project it builds on. This folder is a
separate program; the rest of shieldOS stays under the repository's MIT licence.
