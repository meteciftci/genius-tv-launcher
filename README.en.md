# Genius TV Launcher

[Türkçe](README.md) | **English**

A clean, ad-free home screen for Android TV and Google TV. It also controls the smart devices in your home over your home network, without going through the cloud.

![Home screen](docs/screenshots/en/home.png)

> Tried on:
> - Xiaomi Mi Box S 2nd gen (Google TV, Android 14)
> - Xiaomi Mi Box S 1st gen (Android TV, Android 9)
> - Xiaomi Mi TV Stick 1080p (Android TV, Android 9)
> - Xiaomi Mi TV Stick 4K (Android TV, Android 11)
>
> It should work on other Android TV devices with Android 8.0 or later too, but they haven't been tried.

## Features

- The **showcase** greets you according to the time of day and shows the focused app's name in large type. The background takes its color from the app's icon by default.
- **Apps** get a card automatically. Hold OK on a card to move, hide, lock or recolor it, restore its automatic color, or open **App info** for an installed app. The menu also offers **Clear cache** (Android 14 and later, when supported by the TV), **Force stop** and, for user-installed apps, **Uninstall**; these three options aren't shown on PIN-locked cards. Bring back hidden cards from **Genius settings → Hidden apps**.
- **Files** shows free space and lets you browse, rename and delete files and folders on shared internal storage and mounted USB drives. Play videos and music or view pictures inside the launcher. The video player loads sidecar `.srt`, `.vtt`, `.ass` and `.ssa` subtitle files in the same folder, detects Turkish Windows-1254 encoding automatically, prefers a Turkish subtitle track when available and includes a subtitle menu (with **Off**) in the player controls. Video and music remember where you left off, with **Start over** to play from the beginning. **Open with another app** is available when a compatible app is installed. APKs are installed after you confirm, and opening a backup file offers to restore it. **Receive files** shows a QR code and an address. Open either on a phone or computer on the same network and pick files to send to Downloads, with no app to install. Keep the panel open during the transfer. The Files card can be hidden or locked like an app card.
  - Open **Cleanup** from Files or the broom button in the top bar. Scan **All storage** or pick one drive to find large files (100 MB or more), junk files and empty folders. Review the preselected items and manually select any large files, backup files or installers you want to delete. Choose **Delete selected** and confirm. The panel shows the space freed and reports any items it couldn't delete. Locking Files also protects the broom shortcut.
- **App lock** uses a 4-digit PIN entered with the remote's arrow keys. Set, change or turn it off in **Genius settings → App lock**, or set it the first time you choose **Lock** on a card. The PIN also protects Genius settings and the phone remote panel. Only a salted hash is stored on the TV. Five wrong attempts pause further tries for 30 seconds.
- **Kids mode** (**Genius settings → Kids mode**) shows only the apps you allow on the home screen. Turning it on requires a 4-digit PIN (creating one if none is set), and exiting or opening **Genius settings** asks for the PIN. While it is on, top-bar shortcuts (Wi-Fi, Bluetooth, Display & sound, Cleanup, TV settings, Phone remote, Power, RAM and Home), the smart home widget, Files, card long-press menus and the screensaver shortcut are hidden. Remote buttons and the phone remote respect Kids mode as well, blocking disallowed apps, links, smart home controls and cameras.
- With **Remote buttons**, a supported shortcut key can open an app or the **Home screen**, put the box to sleep with **Sleep now**, or in the full edition toggle a smart home device (Tuya plugs/relays or Dyson air purifiers) or open an Eufy camera full screen, even while another app is open. Choose **Genius settings → Remote buttons → Assign a button**, then press a shortcut such as Netflix, YouTube or Apps and pick its target. Select an existing assignment to change it or use **Restore the button**. Navigation, OK, Back, Home, volume and power buttons are reserved. In Kids mode, only **Home screen**, **Sleep now** and allowed apps work.
- **Phone remote** is off by default. Use the phone icon in the top bar and choose **Turn on**, then scan the QR code on the same network. The browser page has arrows, OK, Back, Home, play/pause, volume, mute, delete and Enter. **Type** pastes text, including Turkish letters. For apps with their own keyboard, such as YouTube, **Keys** sends letters, digits and spaces as keystrokes, with Turkish letters converted to their plain equivalents. From the same page you can send `http://`/`https://` links with **Send to TV** (YouTube links open in the YouTube app), launch visible home-screen **Apps** (PIN-locked apps are blocked) and, in the full edition, switch Tuya plugs and relays under **Smart home**. In Kids mode, only allowed apps can be opened and smart home controls are hidden. **Reset pairing** invalidates the old link. Scan again if the TV's address changes.
- The **weather** card below the clock shows current conditions and the next four hours when data is available. Press OK for the hourly and 7-day forecast, precipitation chances, feels-like temperature, humidity, wind, sunrise and sunset. Search for a city with **Change city** in the panel or **Genius settings → Weather city**. Weather data comes from [Open-Meteo](https://open-meteo.com).
- The **smart home** widget shows Tuya plugs and relays, Dyson air purifiers and Eufy cameras at the top right. Hold OK to reorder or rename a card or restore its original name. Choose a limit of 3–6 cards under **Genius settings → Home widget**. When there are more devices, **Other** takes one slot and opens **All devices**.
- Press an Eufy **camera** card for a full-screen live RTSP view. Sound starts muted and OK toggles it. Use the arrow keys to turn a supported Pan & Tilt camera.
- The **setup wizard** has four illustrated screens for the TV's ADB permission, the Home button, removing unwanted apps and finishing setup. The wizard records Home button changes and app removals so you can undo them.
- The **top bar** shows the time and date in the TV's format, plus Wi-Fi and Bluetooth status. It has shortcuts for **Wi-Fi** and **Bluetooth accessories**. **Display & sound** opens the TV's sound settings. The gear opens TV settings, and the sliders open **Genius settings**. The **Power** icon opens a power menu with **Sleep now**, **Sleep timer** (15, 30, 45, 60 or 90 min, with a live countdown in the top bar and **Cancel timer**; it fires even while another app is open), and **Restart** after confirmation. The system shortcuts fall back to TV settings if their page can't open.
- The **RAM** meter in the top bar shows memory use. Press **⚡ Free up** to close background processes and see how much RAM was freed. If the TV asks for USB debugging permission, first tick **Always allow from this computer**.
- **Backup & restore** (**Genius settings → Backup & restore**) saves launcher settings and remote button assignments to the **Download** folder or a mounted USB drive. **Restore** lists backups found in Download and on mounted USB drives, and opening a backup file from Files also offers to restore it. In the full edition, **Include smart home** is optional and encrypts the backup with a password of at least 8 characters (Lite skips the smart home section when restoring). Kids mode always restores turned off.
- **Updates** come from GitHub Releases. While the launcher is running, it checks shortly after startup and every eight hours. **Update** on the home-screen card opens the release notes, and **Ignore** hides the card for that version. In Genius settings, use **About → Check for updates** or open **Update available** when it replaces **About**. Confirm with **Update** to verify the downloaded APK against GitHub's SHA-256 digest, check that it is this app and a newer version, and install it through the TV's ADB. Updates to the same package with the same signing key keep your settings and devices.
- **Screensaver**: As on Google TV, pressing Back twice on the home screen starts it.
- English and Turkish; follows the system language.

![Weather](docs/screenshots/en/weather.png)

![Smart home](docs/screenshots/en/smart-home.png)

![Files](docs/screenshots/en/files.png)

![Cleanup](docs/screenshots/en/cleanup.png)

## Smart home

In the full edition, open **Home → Add device** from the top bar. If there are no devices yet, **Home** goes straight to the device picker. Select a device in the **Smart home** panel to rename, reconnect or remove it from the TV.

![Add device](docs/screenshots/en/add-device.png)

- For **Tuya · Smart Life**, enter the user code and scan the TV's QR code with the Smart Life app, then pick the devices to add. The TV finds them on your home network and looks again if their addresses change. Press OK on a relay card to switch it on or off. If a device is set up again, use **Reconnect** and select it again to renew its key.
- Add a **Dyson** purifier with a MyDyson account (email, the code Dyson sends and your password), or with the Wi-Fi name and password on the device's sticker. The TV finds it on your home network with mDNS. Depending on the model, the card shows temperature, humidity and air quality, and the controls include power, auto mode, fan speed, heating and target temperature.
- **Eufy camera**: First, in the Eufy app, open **Camera settings → General → Storage → NAS (RTSP)**, turn it on and set a username and password. Then type them on the TV; it finds the camera on your home network and asks for its IP address only if it can't. Turning the camera needs no account.

## Security

- Devices are controlled **over your home network**. Tuya and MyDyson account sign-ins are used when adding or reconnecting a device through its account.
- Account passwords and cloud tokens are used during sign-in only. The device credentials needed for local control (Tuya `local_key`, Dyson MQTT password, Eufy RTSP password) stay in the app's private storage on the TV, encrypted with an Android Keystore key (AES-256-GCM). Existing records are migrated automatically on the first launch after the update, so devices don't need to be re-added; if the Keystore key is lost, the app asks you to add the devices again.
- **The launcher's ADB connection stays inside the TV** (`127.0.0.1:5555`). Actions share a single connection, so ticking **Always allow** once keeps the TV from prompting repeatedly. In **Developer options** you can revoke USB debugging authorizations, including after uninstalling the launcher.
- **Remote buttons** uses an accessibility service for key events. It doesn't read screen content. The browser remote and file receiver use links with a pairing token on your local network and verify the host and origin of requests.
- **Backups**: Backups that include smart home are encrypted with a password of at least 8 characters (PBKDF2 + AES-256-GCM). Backups without smart home are saved as unencrypted JSON, but can still contain your PIN hash and phone remote token, so keep them private.
- Camera video doesn't go to the cloud; it comes over your home network with RTSP.
- Keep device keys, account details and your TV address out of Git. `secrets/`, `devices.json`, `*.secrets.json`, `local.properties` and `tools/.tv` are in `.gitignore`.

## Requirements

- Android TV or Google TV, Android 8.0 or later
- **USB debugging** on the TV for Home button changes, removing apps, clearing cache and force-stopping apps, freeing RAM, file and backup storage access, APK and in-app update installation, remote button assignments, phone remote commands, the screensaver shortcut, sleeping (including the sleep timer) and restart. The setup wizard shows how to enable and authorize it.

> **Using the old Genius Launcher (`dev.evim.tv`)?** The new signing key and package name (`com.meteciftci.geniustvlauncher`) mean the two apps install side by side. Install the new APK and open it from the apps list. If you tried **Update** in the old app and it reported an error, check whether the new app is already in the list. To restore any apps or sleep settings changed by the old wizard, first use **Genius settings → Undo the setup wizard's changes** in the old app. In the new app, confirm **Remove** when prompted to remove the old version. With ADB permission, Genius TV Launcher takes over Home if the old app held it, then removes the old app for the TV's main user. Set up your preferences and add your smart home devices again.

## Installation

### Prebuilt release

1. Download the edition you want from [Releases](https://github.com/meteciftci/genius-tv-launcher/releases). Choose from these **2026.12.0** APKs.
   - `genius-tv-launcher-2026.12.0.apk` for **Genius TV Launcher**, with smart home support
   - `genius-tv-launcher-lite-2026.12.0.apk` for **Genius TV Launcher Lite**, with the same launcher, Files, Cleanup, weather and update features

   Smart home is exclusive to the full edition. Both editions use the same package name. With the same signing key, you can install one over the other and keep your settings. In-app updates download the installed edition.
2. With Android SDK Platform-Tools on your computer and USB debugging enabled on the TV, use the TV's IP address in place of `192.168.1.50` and the filename of the APK you downloaded.
   ```bash
   adb connect 192.168.1.50:5555
   adb -s 192.168.1.50:5555 install -r genius-tv-launcher-2026.12.0.apk
   ```
   If the TV asks whether to authorize your computer, approve before running the install command.
3. Open **Genius TV Launcher** or **Genius TV Launcher Lite** from the apps list. The setup wizard appears on first launch.

### Building from source

You need JDK 17 and the Android SDK (platform 35, build-tools 34.0.0). On macOS, use Homebrew to install the tools.

```bash
brew install openjdk@17
brew install --cask android-commandlinetools android-platform-tools
export JAVA_HOME="$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home"
sdkmanager "platforms;android-35" "build-tools;34.0.0"
git clone https://github.com/meteciftci/genius-tv-launcher.git
cd genius-tv-launcher
```

Put your SDK path in `local.properties`. The example below is for Homebrew on an Apple Silicon Mac.

```
sdk.dir=/opt/homebrew/share/android-commandlinetools
```

To enable Tuya QR sign-in in the full edition, put the client ID and schema in the same file. For example, use the public values from [Home Assistant's Tuya integration](https://github.com/home-assistant/core/blob/dev/homeassistant/components/tuya/const.py).

```
tuya.clientId=HA_3y9q4ak7g4ephrvke
tuya.schema=haauthorize
```

Put your TV's ADB address in `tools/.tv`, or set the `DEV` environment variable to override it.

```bash
echo 192.168.1.50:5555 > tools/.tv
```

Build and install the full release, or pass `lite` for the Lite edition. The script installs the APK, asks Android to compile the app ahead of time and opens it.

```bash
zsh tools/install.sh
zsh tools/install.sh lite
```

Gradle writes `tv-full-release.apk` and `tv-lite-release.apk` under `tv/build/outputs/apk/full/release/` and `tv/build/outputs/apk/lite/release/`, respectively. If the release key is absent, Gradle uses the debug key. Android requires the installed APK and its replacement to have matching signatures.

Use `zsh tools/perf.sh` with Python 3 to measure frame times while moving between cards. An optional number sets how many times it moves in each direction (12 by default). The [Mi Box helpers](tools/mibox/) report device status (`durum.sh`), remove listed apps for user 0 (`kaldir.sh`) and restore them (`geri_yukle.sh`).

#### Sample data

Demo mode shows Istanbul and sample cards for Netflix, Disney+, HBO Max and Prime Video with letter icons, alongside selected apps already installed on the TV. The sample cards and city selection last until the launcher process ends.

```bash
adb shell am start -n com.meteciftci.geniustvlauncher/dev.evim.tv.MainActivity --ez demo true
```

On Android 13 and later, run `adb shell cmd locale set-app-locales com.meteciftci.geniustvlauncher --locales en-US` before opening demo mode if you want English screenshots.

## Usage

| Remote | Action |
| --- | --- |
| OK | Open a card, folder or file, or toggle a relay |
| Hold OK | Open the menu for the focused app card, device card, file or folder |
| Move mode | Left/right for apps, up/down for device cards. OK or Back finishes. |
| Home | Return to the home screen and close panels such as Files and Genius settings when Genius is your home screen |
| Back | Close the panel; in Files, go up a folder |
| Back twice on the home screen | Start the screensaver |
| Arrow keys on a camera | Turn a Pan & Tilt camera |
| OK on a camera | Sound on/off |
| OK / left-right on music | Pause / skip 10 seconds |
| Left-right on a picture | Previous/next picture in the folder |

![Genius settings](docs/screenshots/en/settings.png)

### First-run setup wizard

![Setup wizard](docs/screenshots/en/wizard.png)

A four-screen wizard appears the first time the launcher opens. To run it again, open **Genius settings → Setup wizard**.

1. **Allow the launcher to manage the TV** shows how to turn on USB debugging. When the TV asks for permission, first tick **Always allow from this computer**, then press **Allow**. The wizard detects the permission. Skipping without an ADB connection goes straight to **All set**.
2. Use **Home button → Make it the home screen** to give Home to Genius TV Launcher, or choose **Skip**.
3. **Remove apps you don't need** lists installed apps from the common list and, on Xiaomi devices, the Xiaomi list. Examples include Mi Wallpaper, analytics and ad services, Netflix and Play Movies. Recommended items are preselected unless they saved the current Wi-Fi network, in which case they're protected. **Remove … apps** removes the selection for the TV's main user and can be undone. The list leaves out Google TTS (`com.google.android.tts`) and the Miracast helper (`com.xiaomi.wfdsinkhelperservice`). You can also skip this step.
4. Choose **Done** on **All set** to close the wizard.

When the wizard has recorded changes, **Genius settings → Undo the setup wizard's changes** brings back removed apps, restores Home if the wizard changed it and restores any older sleep settings it recorded. **Genius settings → Uninstall and restore** returns Home to the system launcher and removes Genius and its data. If the wizard recorded other changes, you can choose to undo them as well.

### Home screen (Home button)

Use the wizard or **Genius settings → Home button** to switch between Genius TV Launcher and the system home screen. Switching to Genius disables the installed system setup app first, then the Google TV or older Android TV home screen, while leaving the screensaver available. The in-app check blocks the switch if this would erase your current Wi-Fi network, and warns if other saved networks would be lost. You can also switch from a computer using the configured TV address.

```bash
zsh tools/mibox/ana_ekran.sh genius   # Genius TV Launcher
zsh tools/mibox/ana_ekran.sh google   # back to the system home screen
```

If the launcher crashes 3 times in 5 minutes, it tries to restore the system home screen over ADB.

## Known limitations

- **Tuya**: Versions 3.3 and 3.4 of the local protocol are supported, 3.5 isn't yet. Full control only for tried types (plugs/relays); unknown devices get on/off or status only. Pet feeders aren't supported: the Xenon X8605 we tried ignores the feed command on the home network and only feeds from the Tuya app, through the cloud.
- **Dyson**: Tried with a heated purifier (527K); some values may be missing on other models.
- **Eufy** support requires an RTSP stream. The Indoor Cam Pan & Tilt (T8410) was used to test turning the camera and provides a 1080p RTSP stream.
- **App lock and Kids mode**: They only protect access inside Genius; a locked or disallowed app can still be opened by voice, from another app or from the TV's settings. They're meant to keep children from opening apps at random with the remote. If you forget the PIN, clear Genius's data from a computer with `adb shell pm clear com.meteciftci.geniustvlauncher`; settings and smart home devices go along with the PIN.
- **Files** playback depends on the formats the launcher and TV can decode. Installing an APK that replaces the running launcher closes it. Open it again from the apps list.

## Credits

- The approach to replacing the home screen on Google TV was inspired by [Free My TV](https://github.com/simbasjungles/free-my-tv) (MIT).
- The Tuya QR sign-in is a Kotlin port of [tuya-device-sharing-sdk](https://github.com/tuya/tuya-device-sharing-sdk) (MIT), and the Dyson cloud sign-in of [libdyson-neon](https://github.com/libdyson-wg/libdyson-neon) (Apache-2.0).
- Eufy P2P local discovery and the turn command come from [eufy-security-client](https://github.com/bropat/eufy-security-client) (MIT).
- Libraries: [dadb](https://github.com/mobile-dev-inc/dadb), [ZXing](https://github.com/zxing/zxing), [Media3](https://github.com/androidx/media) (all Apache-2.0).

## License

[MIT](LICENSE)
