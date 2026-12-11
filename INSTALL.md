# Installing and updating CineXDR

Every file is on the [latest release](https://github.com/codex-ironman/cinexdr/releases/latest).
Once CineXDR is installed, it tells you when a new version is out and updates itself on Android, Android TV, Mac, Windows and Linux.

| Your device | File |
|---|---|
| Android phone or tablet | `streamlah-android-arm64-v8a-…apk` |
| Android TV, TV box, or an older phone | `streamlah-android-armeabi-v7a-…apk` (32-bit: works on every TV) |
| Mac (Apple chip: M1 or newer) | `streamlah-macos-arm64-…dmg` |
| Windows 10 or 11 (64-bit) | `streamlah-windows-x64-…zip` |
| Linux (most PCs and laptops) | `streamlah-linux-x64-…AppImage` |
| Linux on an ARM computer | `streamlah-linux-arm64-…AppImage` |
| Linux, as a Flatpak | `streamlah-linux-x64-…flatpak` (`arm64` for ARM) |
| iPhone or iPad | `streamlah-ios-unsigned-…ipa` (sideload) |

Short links that always lead to the newest file: `streamlah-assistant.airroom.workers.dev/android`, `/tv`, `/mac`, `/windows`, `/linux`, `/iphone`.

---

## Android phone or tablet

**Install**
1. Download the arm64 `.apk` on the phone (or open the short link `…/android`).
2. Open it. If Android says installing from this app isn't allowed, tap **Settings**, turn on **Allow from this source**, go back, and tap **Install**.
3. Open CineXDR.

**Update**
CineXDR offers new versions by itself. Tap **Update now**, then **Update** when Android asks.
The first time, Android asks you to allow installs from CineXDR: turn on **Allow from this source**, go back, and tap **Update now** once more (Settings → Version).
After updating, Android shows "CineXDR updated. Tap to open".

## Android TV or TV box

**Install** (pick one way)
- **Downloader app** (free on the Play Store): open it, type `streamlah-assistant.airroom.workers.dev/tv`, and install when it has downloaded.
- **From your phone**: send the 32-bit `.apk` with an app such as *Send Files to TV* or *LocalSend*, then open it on the TV.
- **USB stick**: copy the `.apk` onto it and open it with the TV's file manager.

Android TV asks once to allow installs from the app you used (Downloader, a file manager…): allow it and install.
Use the 32-bit file (`armeabi-v7a`): it works on every TV. The 64-bit one only installs on 64-bit boxes.

**Update**
Same as a phone: CineXDR offers it, you press **Update now** and then **Update**. The first time, allow installs from CineXDR when the TV asks, then press **Update now** again in Settings → Version.

## Mac

**Install**
1. Open the `.dmg` and drag **CineXDR** onto **Applications**.
2. The first time, macOS says it can't check the app (it isn't from the App Store). Open **System Settings → Privacy & Security**, scroll down, and press **Open Anyway**. Or, in Terminal: `xattr -cr /Applications/CineXDR.app`
3. Open CineXDR.

**Update**
CineXDR offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in place and opens again.
Keep CineXDR in **Applications** (not inside the `.dmg`) so it can update.

## Windows

**Install**
1. Unzip the `.zip` into a folder of your own, for example **Documents\CineXDR**. Not Program Files: CineXDR can't update itself there.
2. Open **CineXDR.exe**. If Windows shows "Windows protected your PC", press **More info → Run anyway**.
3. For a shortcut, right-click CineXDR.exe → **Show more options → Pin to Start** (or **Send to → Desktop**).

**Update**
CineXDR offers new versions by itself. Press **Update now**: it downloads, closes, puts the new version in its folder and opens again.

## Linux

Works on Ubuntu 22.04 or newer, Linux Mint 21 or newer, Debian 12, Fedora, Arch, and most other distributions from 2022 on. Nothing else to install: the player comes inside.

**Install**
1. Download the `.AppImage`: `x64` for almost every PC and laptop, `arm64` only for ARM computers. Keep it in a folder of your own, for example `~/Applications`.
2. Allow it to run: right-click it → **Properties → Permissions → Allow executing file as program**. Or in a terminal: `chmod +x streamlah-linux-*.AppImage`
3. Open it. CineXDR adds itself to your apps menu, so you can start it from there next time.

If it doesn't open, your system may lack FUSE, which AppImages use: `sudo apt install fuse3` (Ubuntu, Mint, Debian) or `sudo dnf install fuse3` (Fedora).

**Update**
CineXDR offers new versions by itself. Press **Update now**: it downloads, puts the new version in place of the old file and opens again.

**Or as a Flatpak**
If you prefer Flatpak (Fedora, Linux Mint and many others have it already; on Ubuntu: `sudo apt install flatpak`):
1. Download the `.flatpak`: `x64` for almost every PC, `arm64` for ARM computers.
2. Install it with your software centre (open the file), or in a terminal: `flatpak install --user streamlah-linux-*.flatpak`. The first time, Flatpak also brings the Freedesktop runtime CineXDR runs on.
3. Open CineXDR from your apps menu, or `flatpak run com.cinexdr.app`.

To update, install the new `.flatpak` the same way: your library, settings and extensions stay. CineXDR tells you when there is one; it can't replace itself inside Flatpak's sandbox. It may save downloads only to your Downloads folder.

**Not yet on Linux**: signing in to AniList and MyAnimeList, and the few sources that need a web page opened (for example a site's "I'm not a robot" check). Trakt and Simkl work.

## iPhone or iPad

An iPhone only installs apps from the App Store, unless you sideload them yourself:

**Install**
1. On a Mac or PC, install **Sideloadly** (or **AltStore**).
2. Connect the iPhone, drag the `.ipa` into Sideloadly, enter your Apple ID and press **Start**.
3. On the iPhone: **Settings → General → VPN & Device Management**, tap your Apple ID and **Trust**.
4. With a free Apple ID, apps stop opening after 7 days: open Sideloadly again with the iPhone connected to refresh it (AltStore does this by itself).

**Update**
An iPhone can't update CineXDR by itself. When CineXDR says a new version is out, press **Open the download page**, download the new `.ipa`, and install it the same way. Your profiles, list and history stay.

---

**Help**: the CineXDR group on Telegram, [t.me/streamlah](https://t.me/streamlah) (send `/install` to the CineXDR Assistant there), or [Discord](https://discord.gg/8nm4Y8nuhu).
