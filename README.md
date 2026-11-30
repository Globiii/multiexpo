# MultiExpo

<img src="tools/icon-512.png" alt="MultiExpo icon: two overlapping profiles" width="160">

**Multiple exposures on your Sony a6500, in the camera.**

MultiExpo is a camera app (PlayMemories Camera App) that runs on the a6500 itself. Take as many shots as you like on
top of each other, line each one up with a see-through "ghost" of the stack so far, and save the result as a
full-resolution JPEG. Your single shots stay on the card untouched.

> **Status: field testing.** Built and tested on one Sony a6500. It works, but expect rough edges. Use it at your own
> risk: apps installed this way are unofficial (see [Before you install](#before-you-install)).

## What it does

- **Four blend modes**, chosen per layer, all computed in linear light like real light adding up:
  - **Film**: adds the light of every layer, with a soft highlight roll-off like negative film. The classic double
    exposure. The app darkens each layer for you so the stack ends up normally exposed (Settings: Film layers).
  - **Average**: every layer gets an equal share; the brightness stays the same however many layers you add.
  - **Lighten**: keeps the brighter picture where they differ. Lights on dark: fireworks, car trails, stars.
  - **Darken**: keeps the darker picture. Dark shapes on a bright sky: silhouettes.
- **Ghost**: the stack so far over live view, at 25/50/75 %, so the next layer lines up.
- **Undo** layer by layer, try the stack in **another blend mode** before saving, **save** and keep shooting at once: the full-size JPEG (6000×4000, with the first shot's
  EXIF) is made in the background, the camera stays on until it is done.
- **Series**: one press of the shutter takes 3, 5 or 10 layers in a row (Settings: Series); any button stops it.
- **Start from a photo on the card**: Settings, First layer, picks an existing shot as the first layer.
- **Burnt-out warning**: the info line says how much of a Film stack has added up to pure white.
- **Saved stacks**: a grid of everything you saved, newest first, with saves in progress shown as placeholders.
  Trash deletes one (press twice); the single shots stay. C2 in the full-screen view opens a saved stack as the
  stack again (its shots must still be on the card), to blend it in another mode or add layers.
- **Clean view**: only live view, nothing else on screen.
- Stacks survive leaving the app, a crash or a battery pull, and a save that was interrupted goes on where it
  stopped.

## Buttons

| Button | Shooting screen |
|---|---|
| Shutter | take the next layer |
| Left / Right | blend mode for the next layer (with example pictures) |
| Up / Down | ghost opacity |
| Centre (OK) | finish: save, keep shooting or discard; there Up / Down try another blend mode |
| Trash | undo the last layer (again for the one before) |
| C1 | saved stacks |
| C2 | clean view (only live view) |
| Fn | settings |
| MENU | exit (the stack is kept) |

Saved stacks go to `MULTIEXP/FILM`, `AVERAGE`, `LIGHTEN`, `DARKEN` or `MIXED` on the card as `MEXnnnnn.JPG`.

## Before you install

- **Unofficial software.** MultiExpo is installed with [Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE), a
  community tool, not through Sony. This may void your warranty. Bricking is unlikely (apps only use the camera's
  existing settings, and a factory reset removes all apps), but it is your decision.
- **Back up your memory card** before testing. If the camera ever freezes, a battery pull fixes it.
- **Tested camera:** Sony a6500 (ILCE-6500) only. Other PlayMemories cameras may work but are untested.
- MultiExpo is not made by, affiliated with or endorsed by Sony. "Sony", "PlayMemories" and "α6500" are trademarks
  of Sony Group Corporation.

## Install

You do this once; it takes about ten minutes. You need the camera with a charged battery and a memory card, its USB
cable, and a computer with Windows, macOS or Linux.

### 1. Get the installer

Sony closed its PlayMemories app store, so apps go on the camera with
[Sony-PMCA-RE](https://github.com/ma1co/Sony-PMCA-RE), a free community tool by ma1co.

- **Windows:** download `pmca-gui` (the `.exe`) from its [releases page](https://github.com/ma1co/Sony-PMCA-RE/releases).
  It runs as it is, there is nothing to install.
- **macOS:** the same releases page has a macOS build. Quit apps that grab USB devices first (Photos, Image Capture,
  Dropbox, Google Drive), or they take the camera before the installer can.
- **Linux** (or if the ready-made build gives trouble): you need Python 3 and libusb. In a terminal:
  ```bash
  git clone https://github.com/ma1co/Sony-PMCA-RE.git
  cd Sony-PMCA-RE
  pip install -r requirements.txt
  ```

### 2. Download MultiExpo

Download [`MultiExpo.apk`](https://github.com/Globiii/multiexpo/releases/latest/download/MultiExpo.apk). That link
always gets the newest version. Older versions are on the [releases page](https://github.com/Globiii/multiexpo/releases).

### 3. Connect the camera

1. On the camera: **MENU → Setup (toolbox icon) → USB Connection → Mass Storage**.
2. Turn the camera on and connect it to the computer with the USB cable. The camera screen says *USB Mode*.

### 4. Install

- **With the GUI** (Windows, macOS): open `pmca-gui`, go to the **Install app** tab, choose **Select an apk**, pick
  `MultiExpo.apk` and click **Install**.
- **In a terminal**, from the Sony-PMCA-RE folder (on Linux put `sudo` in front if it finds no camera):
  ```bash
  python3 pmca-console.py install -f /full/path/to/MultiExpo.apk
  ```
  Give the full path to the APK; a relative one can fail.

The camera switches its USB mode during the install. Leave it connected until the installer says it is done.

### 5. Start it

Unplug the camera and open **MENU → Application → Application List → MultiExpo**. The buttons are in the table
[above](#buttons). MENU leaves the app; your stack is kept for next time.

### Updating

Install the new `MultiExpo.apk` the same way. It replaces the old version; your saved stacks on the card stay.

### Removing

**MENU → Application → Application Management → Manage and Remove → MultiExpo.** Saved stacks and your single shots
stay on the card. A factory reset of the camera also removes all installed apps.

### If something goes wrong

| What you see | What to do |
|---|---|
| The installer finds no camera | USB Connection must be *Mass Storage*, a card must be in the camera and the camera must show *USB Mode*. Try another cable or USB port. On macOS, quit Photos and similar apps. On Linux, try with `sudo`. |
| Stuck at *Waiting for camera to switch...* | Unplug, turn the camera off and on, connect again and run the install again. |
| `UnicodeDecodeError` after *Waiting for camera to switch...* | The installer cannot read a computer name with accents or other non-English letters. Rename the computer to plain letters and digits, restart and try again. |
| The camera freezes in the app | Take the battery out and put it back. The stack and any unfinished save are kept. |
| Anything else, or a bug | Open an [issue](https://github.com/Globiii/multiexpo/issues) and attach `MULTIEXP/LOG.TXT` (and `LOG1.TXT` if it is there) from the memory card. Connect the camera in Mass Storage mode or use a card reader. |

## Building

No Gradle: `./build.sh` builds `dist/MultiExpo.apk` with the Android SDK build tools for API 10 and Sony API stubs
from [OpenMemories-Framework](https://github.com/ma1co/OpenMemories-Framework). `./tools/test.sh` runs the PC tests.
[LEARNINGS.md](LEARNINGS.md) has the toolchain set-up, how the app works, and what failed on the camera and why.

- [CHANGELOG.md](CHANGELOG.md): what each version added, and what the camera tests found
- [PLAN.md](PLAN.md), [LIGHTEN-DARKEN.md](LIGHTEN-DARKEN.md): the designs

## Credits

Camera plumbing after **TimeLapse** by Jonas Juffinger (MIT). Sony API stubs, installer and developer tools by
**ma1co** (OpenMemories). Camera knowledge from the documentation of Recipe Lab by André Domingues. Example photos
from Wikimedia Commons (CC0). Details and licence texts: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## License

**Source available, not open source.** You may use MultiExpo on your camera and read its code, but not reuse or
redistribute the code. See [LICENSE](LICENSE).
