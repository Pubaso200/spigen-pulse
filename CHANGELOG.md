# Changelog

All notable changes to Sound Pulse are documented here.

## [1.5.0] - 2026-06-13

### Added
- **Sony MDR support (Linux/Windows/Android):** Sony mode with Tandem v1/v2 RFCOMM controls (ANC/ambient, EQ presets, clear bass, connection mode, auto power off, DSEE, speak-to-chat, wearing detection, voice guidance where supported).
- **Model-aware 2D heroes:** Sony/Spigen hero artwork selection and refreshed device visuals.
- **Windows Sony discovery fallback:** best-effort PowerShell/PnP paired-device scan when BlueZ discovery is unavailable.

### Fixed
- **Web UI:** removed duplicate Sony panel/IDs, made hero/battery/ANC animation/connect burst/diagnostics brand-aware, and fixed `heroPop` lerp sticking at 0.88 after model switches.
- **Linux/GTK:** aligned mode setting with `device_pref`, isolated Sony mode from P10 hero/name/connect/stage state, and made system diagnostics/logs brand-aware.
- **Sony RFCOMM:** serialized command/ACK writes and cleared stale connecting-socket refs on failed connect (Linux/Android).
- **Android:** Sony mode UI state now owns connect/title/sub/battery/stage/diagnostics consistently; P10 controls are disabled in Sony mode.

### Changed
- App/UI branding updated to **Sound Pulse** (package IDs/binary names kept for compatibility).

## [1.0.2] - 2026-12-31

### Added
- **Desktop (Linux + Windows):** responsive wide/fullscreen layout — hero, battery, connection, and ANC controls move to the left panel while settings/controls use the right panel; narrow windows keep the original single-column flow.
- **Desktop (Linux + Windows):** responsive Simple Mode two-pane layout for wide windows.
- New desktop screenshots showing the responsive layout.
- Windows release signing pipeline in CI: signs `SpigenPulse.exe` with Authenticode when `WINDOWS_CERT_PFX_BASE64` / `WINDOWS_CERT_PASSWORD` secrets are configured, and reports signature status.

### Fixed
- **EQ (Linux + Windows/web):** hardware EQ sliders no longer snap back during adjustment; preset changes apply immediately to the UI and headset.
- **Linux install/packaging:** installer and release packaging now include `web_ui/` and Windows host files (tarball/PKGBUILD/spec).

### Changed
- Full README overhaul with file-based install instructions for Windows, Android, and Linux.
- Android UI motion/overscroll polish and wide-layout refinements.

## [1.0.1] - 2026-12-30

### Fixed
- **Windows:** fixed a launch bug where `SpigenPulse.exe` started and exited immediately without opening the app window (unreachable `pywebview`/browser launch block in `win_app.py`).
- **Windows BLE:** disconnect/reconnect race could attach again after the user clicked Disconnect; connection attempts are now generation-tracked and pending retries are cancelled cleanly.
- **Android BLE:** ignore late GATT callbacks from a replaced connection, retry after scan failures, and read battery even when the notification descriptor is missing.
- **Linux:** `--mac` now also applies to BLE discovery, not only to the classic BlueZ audio device.
- **Windows UI server:** reject requests with foreign `Host` headers to mitigate DNS-rebinding attacks against the local API.
- **Packaging:** `PKGBUILD` now uses a real downloadable source tarball with checksum and builds in a clean `$srcdir`; RPM spec is self-contained.
- Removed unused imports and added zip strictness in the RCSP encoder.

### Added
- Regression tests for the Windows launch path, local API host validation, and release version consistency.
- GitHub Actions now lints Python, syntax-checks all Python modules, builds the Android APK, Linux tarball, and Arch package, and publishes all release assets with `SHA256SUMS.txt` when a version tag is pushed.
- Community files: contributing guide, code of conduct, security policy, issue/PR templates, Dependabot config, docs index.

## [1.0.0] - 2026-12-29

### Added
- Initial release for Linux (GTK4/Libadwaita), Windows 10/11 (WebView2/WinRT BLE), and Android 7.0–17.
- 7 ANC modes, 10-band onboard DSP EQ, gaming mode, button remapping, sleep timer, battery/firmware readout, 9 themes, Simple Mode, Legacy Mode.
