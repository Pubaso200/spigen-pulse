## Spigen Pulse __TAG__
*Developed by **Asmit Upadhyay***

Native companion app for **Spigen Audio SA-HP P10 (`SA2403`)** wireless ANC headphones across **Windows 10/11**, **Android 7.0 – 17**, and **Linux**.

### Downloads
- **Windows 10/11:** `SpigenPulse.exe` — standalone executable, download & double-click (no Python or terminal required).
- **Android 7.0 – 17 (API 24+):** `SpigenPulse-__TAG__.apk` — signed APK (v2/v3, plus legacy v1), download on your phone & tap to install.
- **Arch / CachyOS / Manjaro / EndeavourOS:** `spigen-pulse-__VERSION__-1-any.pkg.tar.zst` — install with `sudo pacman -U spigen-pulse-__VERSION__-1-any.pkg.tar.zst`.
- **All Other Linux Distros:** `spigen-pulse-__TAG__-linux.tar.gz` — extract & run `./install.sh --install-deps`.
- **Verification:** `SHA256SUMS.txt`

### What's new in v1.0.2
- **Desktop revamp (Linux + Windows):** responsive hero-left layout for wide/fullscreen windows; controls/settings move to the right panel and the UI reflows as window size changes.
- **EQ fix:** hardware EQ sliders no longer snap back while adjusting; presets apply immediately.
- **Linux install:** installer now includes the full web UI/host files required by the desktop package.
- **Android:** motion/overscroll polish and wide-layout refinements.

### Notes
- The SA-HP P10 allows one active BLE GATT control connection at a time (`SA-HP P10-APP`). Close the phone app before connecting from Linux/Windows (or vice versa).
- `SpigenPulse.exe` is unsigned; Windows SmartScreen may warn — click **More info → Run anyway**.
- The APK is self-signed; allow installing from unknown sources when prompted.
