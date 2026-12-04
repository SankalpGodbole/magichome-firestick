# MagicHome Sync for Fire TV / Android TV

Makes Magic Home Wi-Fi LED strips follow whatever is on the screen (ambient / bias lighting).
One app, no PC or extra hardware: it captures a small copy of the screen, works out the colour,
and sends it to every Magic Home controller on your Wi-Fi.

## Install on a Fire Stick
1. Install **Downloader** from the Amazon Appstore and allow it to install unknown apps.
2. In Downloader, enter:
   `https://github.com/SankalpGodbole/magichome-firestick/releases/latest/download/MagicHomeSync.apk`
3. Install, open **MagicHome Sync**, press **Find strips**, then **Start** and choose **Start now**.

## Modes
- **Screen - whole / edges**: strips follow the picture.
- **Music**: reacts to the sound the device plays (no microphone). Styles Pulse, Classic, Spectrum,
  Rolling, Volume meter; themes incl. your own 1-4 colours; Subtle-Extreme intensity; drop strobe;
  presets. Needs Android 10+ (Fire OS 8).
- **Static colour** and **Off**: set once, no screen capture needed.

## Notes
- Protected apps (Netflix, Prime Video, most paid sports apps) show black to screen capture.
- In SmartTube, turn off tunneled playback if the lights stay dark.
- Every push to `main` builds a new APK automatically (GitHub Actions) and publishes it as the latest release.
