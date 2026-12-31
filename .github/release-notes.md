## Spigen Pulse __TAG__
*Developed by **Asmit Upadhyay***

Native companion app for **Spigen Audio SA-HP P10 (`SA2403`)** wireless ANC headphones across **Windows 10/11**, **Android 7.0 – 17**, and **Linux**.

### Downloads
- **Windows 10/11:** `SpigenPulse.exe` — download and double-click (no Python, no terminal).
- **Android 7.0 – 17 (API 24+):** `SpigenPulse-__TAG__.apk` — download on your phone and tap to install.
- **Arch / CachyOS / Manjaro / EndeavourOS:** `spigen-pulse-__VERSION__-1-any.pkg.tar.zst` — open with your software installer (or `sudo pacman -U ...`).
- **All Other Linux Distros:** `spigen-pulse-__TAG__-linux.tar.gz` — extract and run `install.sh`.
- **Verification:** `SHA256SUMS.txt`

### What's new in v1.0.3
- **New screenshots & refreshed README:** updated app screenshots and a full README overhaul with clear, file-based install steps for Windows, Android, and Linux.
- **Windows signing pipeline:** release CI now Authenticode-signs `SpigenPulse.exe` automatically when `WINDOWS_CERT_PFX_BASE64` / `WINDOWS_CERT_PASSWORD` repository secrets are configured, and reports signing status in builds.
- **Linux packaging fix:** release tarball/PKGBUILD/spec now include `web_ui/` and Windows host files so packaged installs contain the full desktop UI.
- **Desktop revamp (from 1.0.2 line):** responsive hero-left layout for wide/fullscreen windows; EQ sliders no longer snap back during adjustment.

### Notes
- The SA-HP P10 allows one active BLE GATT control connection at a time (`SA-HP P10-APP`). Close the phone app before connecting from Linux/Windows (or vice versa).
- Windows SmartScreen warning appears only for unsigned builds. Configure a trusted Authenticode certificate in GitHub secrets to publish signed Windows releases.
- The APK is signed; Android may ask once to allow installing from unknown sources.
