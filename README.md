<div align="center">
  <img src="icon.png" width="112" alt="Spigen Pulse icon">
  <h1>Spigen Pulse</h1>
  <p><strong>Native companion app for the Spigen Audio SA-HP P10 (<code>SA2403</code>) wireless ANC headphones</strong><br>
  for <strong>Linux</strong> (GTK4 + Libadwaita + Cairo), <strong>Windows 10/11</strong> (Edge WebView2 + WinRT BLE), and <strong>Android 7.0 – 17</strong> (native Java + BLE GATT).</p>
  <p><em>Developed by <strong>Asmit Upadhyay</strong></em></p>
  <p>
    <img src="https://img.shields.io/badge/version-1.0.1-white?style=flat-square" alt="Version 1.0.1">
    <img src="https://img.shields.io/badge/license-MIT-blue?style=flat-square" alt="MIT License">
    <img src="https://img.shields.io/badge/Linux-GTK4%20%7C%20Libadwaita-orange?style=flat-square" alt="Linux GTK4">
    <img src="https://img.shields.io/badge/Windows-10%20%2F%2011-0078D4?style=flat-square" alt="Windows 10/11">
    <img src="https://img.shields.io/badge/Android-7.0%20--%2017%20(API%2024%2B)-3DDC84?style=flat-square" alt="Android 7.0 - 17">
  </p>
</div>

---

## Download (No Terminal Needed for Windows & Android!)

Grab the latest ready-to-run installers from **[Releases (v1.0.1)](https://github.com/Pubaso200/spigen-pulse/releases/latest)**:

| Platform | File | How to Install |
| --- | --- | --- |
| **Windows 10 / 11** | [`SpigenPulse.exe`](https://github.com/Pubaso200/spigen-pulse/releases/download/v1.0.1/SpigenPulse.exe) *(14 MB)* | Download & double-click — no Python, no terminal needed |
| **Android 7.0 – 17** | [`SpigenPulse-v1.0.1.apk`](https://github.com/Pubaso200/spigen-pulse/releases/download/v1.0.1/SpigenPulse-v1.0.1.apk) *(345 KB)* | Download on phone & tap to install |
| **Arch / CachyOS / Manjaro / EndeavourOS** | [`spigen-pulse-1.0.1-1-any.pkg.tar.zst`](https://github.com/Pubaso200/spigen-pulse/releases/download/v1.0.1/spigen-pulse-1.0.1-1-any.pkg.tar.zst) *(411 KB)* | `sudo pacman -U spigen-pulse-1.0.1-1-any.pkg.tar.zst` |
| **All Other Linux Distros** | [`spigen-pulse-v1.0.1-linux.tar.gz`](https://github.com/Pubaso200/spigen-pulse/releases/download/v1.0.1/spigen-pulse-v1.0.1-linux.tar.gz) *(405 KB)* | Extract & run `./install.sh --install-deps` |
| **Checksums** | [`SHA256SUMS.txt`](https://github.com/Pubaso200/spigen-pulse/releases/download/v1.0.1/SHA256SUMS.txt) | Verify download integrity |

---

## Screenshots

### Linux — Native GTK4 + Libadwaita + Cairo
<p align="center">
  <img src="docs/screenshots/linux-desktop.png" width="760" alt="Spigen Pulse on Linux GTK4">
</p>

### Windows 10/11 — Edge WebView2 + Canvas (Frosted Glass & Obsidian)
<p align="center">
  <img src="docs/screenshots/windows-frosted.png" width="49%" alt="Spigen Pulse Windows UI - Frosted Glass">
  <img src="docs/screenshots/windows-obsidian.png" width="49%" alt="Spigen Pulse Windows UI - Obsidian">
</p>

### Android — Native App (Tested on Nothing Phone (3a), Android 17 / API 37)
<p align="center">
  <img src="docs/screenshots/android-home.png" width="18%" alt="Android Home">
  <img src="docs/screenshots/android-eq.png" width="18%" alt="Android EQ">
  <img src="docs/screenshots/android-buttons.png" width="18%" alt="Android Buttons">
  <img src="docs/screenshots/android-settings.png" width="18%" alt="Android Settings">
  <img src="docs/screenshots/android-simple.png" width="18%" alt="Android Simple Mode">
</p>

<details>
<summary><strong>Android Frosted Glass Theme preview</strong></summary>
<p align="center">
  <img src="docs/screenshots/android-frosted.png" width="240" alt="Android Frosted Glass Theme">
</p>
</details>

---

## Complete Feature Overview

### Shared Hardware Features (Linux · Windows · Android)
- **Active Noise Control (ANC)** — all 7 hardware modes over direct JieLi RCSP BLE GATT without disturbing A2DP audio:
  - `Adaptive`, `Deep`, `Commuting`, `Indoor`, `Anti-Wind`
  - `Gentle` / `Balanced` / `Max` cancellation strength levels (for `Deep`, `Commuting`, `Indoor`)
  - `Transparency` (Ambient pass-through) and `Off`
- **10-Band Onboard DSP Equalizer** (`±8 dB`, `60–16000 Hz`, saved directly in headset memory):
  - Smooth cubic Bézier live curve with gradient fill
  - Optional dashed **Harman Target Curve** reference overlay
  - 8 built-in presets: `Flat`, `Harman`, `Bass`, `Pop`, `Rock`, `Classical`, `Vocal`, `Gaming`
- **Low-Latency Gaming Mode** — hardware flag stored on the SA-HP P10
- **Hardware Button Remapping** — MFB single/double/triple click + Volume +/− single click & long press (`Play/Pause`, `Next`, `Previous`, `Vol Up`, `Vol Down`, `Voice Assistant`, `Gaming Mode`, `ANC Switch`, `Disabled`)
- **Auto Power-Off Sleep Timer** — `Off`, `15m`, `30m`, `60m`, `90m`, `120m`
- **Live Battery + Charging Status**, **Firmware Readout** (`JL00`), **TX/RX RCSP Packet Inspector**, and **Copy JSON** diagnostics
- **Auto-Discovery** — finds your SA-HP P10 automatically on any adapter (no hardcoded MAC required)
- **9 Live Hot-Swappable Themes**:
  - **`System`** — automatically follows your PC/phone accent color & light/dark mode live (`gtk-4.0/gtk.css`, XDG Portal, Libadwaita on Linux; Registry `DWM\AccentColor` & `AppsUseLightTheme` on Windows; **Material You** `system_accent1` on Android 12+)
  - **`Frosted`** — translucent frosted glass theme (native CSS `backdrop-filter: blur()` on Windows; translucent specular layers on Linux & Android)
  - `Obsidian`, `Graphite`, `Midnight`, `Emerald`, `Crimson`, `Amber`, `Paper` (light mode)
- **Simple Mode** — one-tap big plain-English button view (`Block Noise`, `Hear Around`, `Normal`, big volume/mute/media controls)
- **Legacy Compatibility Mode** — disables animations, tick loops, and CSS/view transitions for older hardware

### Platform-Specific Highlights

| Capability | Linux | Windows 10/11 | Android 7.0 – 17 |
| --- | --- | --- | --- |
| **UI Engine** | Native GTK4 + Libadwaita + Cairo | Edge WebView2 (`pywebview`) + HTML5 Canvas | Pure Native Android Views + Canvas |
| **BLE Transport** | BlueZ D-Bus GATT (`ble_ctrl.py`) | WinRT BLE via `bleak` (`ble_winrt.py`) | Native `BluetoothGatt` (`BleController.java`) |
| **System Audio** | PipeWire / PulseAudio (`pactl`): Volume, Balance, Mute, Default Output | WASAPI (`pycaw`): Volume & Mute | `AudioManager`: Media Volume & Mute |
| **Codec Switching** | `AAC`, `SBC-XQ`, `SBC`, `Handsfree (HFP)` + live bitrate decoder | Managed by Windows Bluetooth | Managed by Android Bluetooth |
| **Media Controls** | MPRIS / AVRCP (`playerctl`) + live Now Playing | Global media keys (`keybd_event`) | `dispatchMediaKeyEvent` |
| **Animations** | VSync `add_tick_callback` (Auto Hz / 60 / 120 FPS) | `requestAnimationFrame` (Auto / 60 / 120 FPS) | Rubber-band `OvershootInterpolator` sliding pills & `postInvalidateOnAnimation` |
| **System Accent Sync** | `gtk-4.0/gtk.css` + XDG Portal + Libadwaita | `winreg` (`DWM\AccentColor` + `AppsUseLightTheme`) | Material You dynamic colors (API 31+) |
| **Diagnostics** | Live System tab + `spigen-pulse --check` | System tab + `win_app.py --check` | Collapsible *Advanced Diagnostics* in Settings |

---

## Install — Linux (All Major Distros)

```bash
git clone https://github.com/Pubaso200/spigen-pulse.git
cd spigen-pulse
chmod +x install.sh uninstall.sh spigen-pulse
./install.sh --install-deps
```

Check dependencies without installing:

```bash
./install.sh --check
# or after installing:
spigen-pulse --check
```

Options: `--install-deps`, `--dev` (symlink from source), `--prefix PATH` (default `~/.local`), `--check`.  
Uninstall: `./uninstall.sh` (`--purge` also removes `~/.config/spigen-pulse`).

| Distro | Command |
| --- | --- |
| **Arch / Manjaro / EndeavourOS / CachyOS / Artix** | `sudo pacman -S --needed python python-gobject python-cairo python-dbus gtk4 libadwaita bluez bluez-utils libpulse playerctl` |
| **Debian / Ubuntu / Linux Mint / Pop!\_OS** | `sudo apt install python3 python3-gi python3-gi-cairo python3-cairo python3-dbus gir1.2-gtk-4.0 gir1.2-adw-1 bluez pulseaudio-utils playerctl` |
| **Fedora / Nobara / Bazzite / RHEL / Rocky** | `sudo dnf install python3 python3-gobject python3-cairo python3-dbus gtk4 libadwaita bluez pulseaudio-utils playerctl` |
| **openSUSE Tumbleweed / Leap** | `sudo zypper install python3 python3-gobject python3-gobject-cairo python3-cairo python3-dbus-python gtk4 typelib-1_0-Gtk-4_0 libadwaita typelib-1_0-Adw-1 bluez pulseaudio-utils playerctl` |
| **Void Linux** | `sudo xbps-install -S python3 python3-gobject python3-cairo python3-dbus gtk4 libadwaita bluez pulseaudio-utils playerctl` |
| **Alpine Linux** | `sudo apk add python3 py3-gobject3 py3-cairo py3-dbus gtk4.0 libadwaita bluez pulseaudio-utils playerctl` |
| **Gentoo** | `sudo emerge --ask dev-python/pygobject dev-python/pycairo dev-python/dbus-python gui-libs/gtk gui-libs/libadwaita net-wireless/bluez media-libs/libpulse media-sound/playerctl` |
| **NixOS** | `nix-shell -p python3Packages.pygobject3 python3Packages.pycairo python3Packages.dbus-python gtk4 libadwaita bluez pulseaudio playerctl gobject-introspection` |

Works on **Wayland** and **X11**, **PipeWire** (`pipewire-pulse`) or **PulseAudio**, with or without **systemd**. Non-English locales are supported (`pactl` runs with `LC_ALL=C`).

### CLI Flags (Linux & Windows)

```bash
spigen-pulse --check                   # check dependencies & print install command
spigen-pulse --mac XX:XX:XX:XX:XX:XX   # override Bluetooth MAC auto-discovery
spigen-pulse --simple                  # launch in Simple Mode
spigen-pulse --legacy                  # launch in Legacy Compatibility Mode
```

---

## Install — Windows 10 / 11

1. Install **Python 3.10+** from https://www.python.org/downloads/ (check *Add Python to PATH*).
2. Run in PowerShell inside the cloned folder:

```powershell
.\install-windows.ps1
```

3. Launch **`Spigen Pulse`** from the Start Menu or run `.\run-windows.bat`.

### Build Standalone `SpigenPulse.exe`

```powershell
pip install -r requirements-windows.txt pyinstaller
pyinstaller --noconfirm packaging/spigen-pulse.pyinstaller.spec
```

GitHub Actions ([.github/workflows/ci-build.yml](.github/workflows/ci-build.yml)) runs tests and lint on **Ubuntu & Windows**, builds the Windows EXE, Android APK, Linux tarball and Arch package on every push, and publishes all release assets with checksums when a `v*` tag is pushed.

---

## Build & Install — Android (7.0 – 17)

Pure native Android project under [android/](android/) (`minSdk 24` → `targetSdk 35`, live-tested on **Nothing Phone (3a), Android 17 / API 37**):
- No Gradle daemon required — builds & signs a **~345 KB** APK in ~2 seconds with `aapt2`, `javac --release 11`, `d8`, `zipalign`, and `apksigner` (APK Signature Scheme v2/v3, plus legacy v1 JAR signature)
- Properly handles runtime permissions across **Android 7–11** (`ACCESS_FINE_LOCATION`) and **Android 12–17** (`BLUETOOTH_SCAN` `neverForLocation` + `BLUETOOTH_CONNECT`)
- Elastic rubber-band sliding pill navigation & ANC dock (`ElasticPillDock.java`)

```bash
./android/build.sh
adb install -r android/SpigenPulse.apk
```

---

## Packaging Recipes

- **Arch / AUR:** [packaging/PKGBUILD](packaging/PKGBUILD)
- **Fedora / openSUSE RPM:** [packaging/spigen-pulse.spec](packaging/spigen-pulse.spec)
- **Flatpak:** [packaging/dev.ryoku.spigenpulse.yml](packaging/dev.ryoku.spigenpulse.yml)
- **Windows PyInstaller:** [packaging/spigen-pulse.pyinstaller.spec](packaging/spigen-pulse.pyinstaller.spec) + [windows_version_info.txt](packaging/windows_version_info.txt)

---

## Architecture & Protocol

- **Classic BR/EDR Audio:** A2DP (`AAC` / `SBC-XQ` / `SBC` / `Handsfree`), separate from BLE control
- **BLE GATT Control Service:** JieLi RCSP unauthenticated frames (`FE DC BA [flags] [opcode] [len_hi] [len_lo] [sn] [payload...] EF`) over write `00000001`/`ae01` and notify `00000002`/`ae02`
- **Shared Core:**
  - [rcsp.py](rcsp.py) — pure-Python RCSP codec, stream reassembler & state models (shared by Linux & Windows)
  - [RcspCodec.java](android/src/dev/ryoku/spigenpulse/RcspCodec.java) — matching pure-Java RCSP core for Android
  - [themes.py](themes.py) & [ThemePalette.java](android/src/dev/ryoku/spigenpulse/ThemePalette.java) — synchronized 9-theme system

## Changelog

See [CHANGELOG.md](CHANGELOG.md) for version history. **v1.0.1** fixes the Windows app launch bug, tightens BLE disconnect/reconnect handling, and adds full release automation.

## Known Issues & Limitations

- **Single BLE Control Connection at a Time:** The Spigen SA-HP P10 (`SA-HP P10-APP`) only allows **one** active BLE GATT control connection at a time. If your phone (Spigen Pulse Android or the official Spigen app) holds BLE, Linux and Windows will show *"BLE not advertising (close phone app & retry)"* until you close/disconnect it on the phone. Classic A2DP audio stays unaffected.
- **BLE Reconnect / Stale Cache:** If the headset goes to sleep or switches devices, Android/Linux/Windows may briefly show *"Connecting GATT…"* or *"P10 not advertising (retrying…)"*. Tapping **Refresh** cancels any hung attempt and runs a fresh low-latency scan automatically (Android has a 5.5 s / 8 s connect timeout; Linux recovers after 12 s).
- **Windows SmartScreen Warning:** `SpigenPulse.exe` is unsigned (no paid EV code-signing certificate). Windows may show *"Windows protected your PC"* — click **More info → Run anyway**.
- **Windows Hardware Testing:** The Windows app is unit-tested under Wine + Windows Python 3.12 and built on GitHub Actions `windows-latest`, but live WinRT BLE (`bleak`) and `pycaw` WASAPI volume have not yet been verified on a physical Windows 10/11 PC with an SA-HP P10. Please open an issue if you hit anything on Windows!
- **Android Sideloading:** The APK is self-signed (not on Google Play), so Android will ask you to allow *Install unknown apps* once. Tested live on Android 17 (API 37); older Android 7–11 devices require Location permission for BLE scanning.
- **Linux `Frosted` Theme Blur:** GTK4 CSS does not support `backdrop-filter`. Translucent glass works everywhere, and real background blur requires compositor blur enabled (e.g., Hyprland, KWin, etc.).
- **Optional Linux Tools:** If `pactl` (`pipewire-pulse` / `pulseaudio-utils`) or `playerctl` are not installed, volume/codec switching or media controls degrade gracefully instead of crashing. Run `spigen-pulse --check` to see the exact install command for your distro.

## Troubleshooting

- **Linux/Windows stuck on `"BLE not advertising (close phone app & retry)"`:** the SA-HP P10 exposes a single BLE GATT control link (`SA-HP P10-APP`). If your phone's Spigen app (or Android Spigen Pulse) is actively connected to it, close/disconnect it on the phone first and tap **Refresh** on desktop.
- **Bluetooth service not running on Linux:** `sudo systemctl enable --now bluetooth` (OpenRC: `rc-service bluetooth start`; Void: `ln -s /etc/sv/bluetoothd /var/service/`).
- **Audio controls disabled:** install `pipewire-pulse` / `pulseaudio-utils` (Linux) or `pycaw` (Windows).
- **Running tests:**
  ```bash
  python3 -m unittest discover -s tests -v
  ```

---

## License & Author

**Developed by Asmit Upadhyay**  
Released under the [MIT License](LICENSE) — Copyright © 2026 Asmit Upadhyay.
