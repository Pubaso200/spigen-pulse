## Sound Pulse __TAG__
*Developed by **Asmit Upadhyay***

Cross-platform companion app for **Spigen Audio SA-HP P10 (`SA2403`)** and **Sony MDR (Tandem/RFCOMM) headphones** across **Windows 10/11**, **Android 7.0 – 17**, and **Linux**.

### Downloads
- **Windows 10/11:** `SpigenPulse.exe` — download and double-click (no Python, no terminal).
- **Android 7.0 – 17 (API 24+):** `SpigenPulse-__TAG__.apk` — download on your phone and tap to install.
- **Arch / CachyOS / Manjaro / EndeavourOS:** `spigen-pulse-__VERSION__-1-any.pkg.tar.zst` — open with your software installer (or `sudo pacman -U ...`).
- **All Other Linux Distros:** `spigen-pulse-__TAG__-linux.tar.gz` — extract and run `install.sh`.
- **Verification:** `SHA256SUMS.txt`

### What's new in v1.5.0
- **Sound Pulse rebrand:** app/UI renamed to Sound Pulse while keeping package IDs and install compatibility.
- **Sony MDR support (Linux/Windows/Android):** Sony mode with Tandem v1/v2 RFCOMM controls (ANC/ambient, EQ presets/clear bass, connection mode, auto power off, DSEE/speak-to-chat/wearing detection/voice guidance where supported), model-aware 2D hero art, and Sony diagnostics.
- **UI polish:** refreshed Sony-inspired device layout, improved hero/stage behavior, and brand-aware web/desktop controls.
- **Bug fixes:** fixed web duplicate Sony panel/IDs and brand-state animation/diagnostic leaks, serialized Sony RFCOMM command/ACK writes, hardened Android RFCOMM connect/cleanup state, and isolated GTK Sony mode from P10 UI/name state.

### Notes
- The SA-HP P10 allows one active BLE GATT control connection at a time (`SA-HP P10-APP`). Close the phone app before connecting from Linux/Windows (or vice versa).
- Sony controls require a paired Sony headset and OS Bluetooth support; feature availability depends on the model/protocol.
- Windows SmartScreen warning appears only for unsigned builds. Configure a trusted Authenticode certificate in GitHub secrets to publish signed Windows releases.
- The APK is signed; Android may ask once to allow installing from unknown sources.
