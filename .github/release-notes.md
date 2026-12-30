## Spigen Pulse __TAG__
*Developed by **Asmit Upadhyay***

Native companion app for **Spigen Audio SA-HP P10 (`SA2403`)** wireless ANC headphones across **Windows 10/11**, **Android 7.0 – 17**, and **Linux**.

### Downloads
- **Windows 10/11:** `SpigenPulse.exe` — standalone executable, download & double-click (no Python or terminal required).
- **Android 7.0 – 17 (API 24+):** `SpigenPulse-__TAG__.apk` — signed APK (v2/v3, plus legacy v1), download on your phone & tap to install.
- **Arch / CachyOS / Manjaro / EndeavourOS:** `spigen-pulse-__VERSION__-1-any.pkg.tar.zst` — install with `sudo pacman -U spigen-pulse-__VERSION__-1-any.pkg.tar.zst`.
- **All Other Linux Distros:** `spigen-pulse-__TAG__-linux.tar.gz` — extract & run `./install.sh --install-deps`.
- **Verification:** `SHA256SUMS.txt`

### What's fixed in v1.0.1
- **Windows app now opens its window** — fixed an unreachable launch block that made `SpigenPulse.exe` exit immediately.
- Fixed a Windows BLE disconnect/reconnect race and hardened the local API against foreign `Host` headers.
- Fixed Linux `--mac` to also apply to BLE discovery.
- Fixed Arch `PKGBUILD` and RPM spec to build from the release tarball cleanly.
- CI now tests/lints all Python modules, builds Android/Windows/Linux/Arch artifacts, and publishes this release automatically.

### Notes
- The SA-HP P10 allows one active BLE GATT control connection at a time (`SA-HP P10-APP`). Close the phone app before connecting from Linux/Windows (or vice versa).
- `SpigenPulse.exe` is unsigned; Windows SmartScreen may warn — click **More info → Run anyway**.
- The APK is self-signed; allow installing from unknown sources when prompted.
