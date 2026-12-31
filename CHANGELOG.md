# Changelog

All notable changes to Spigen Pulse are documented here.

## [1.0.3] - 2026-12-31

### Added
- New desktop screenshots showing the responsive wide/fullscreen layout.
- Windows release signing pipeline in CI: signs `SpigenPulse.exe` with Authenticode when `WINDOWS_CERT_PFX_BASE64` / `WINDOWS_CERT_PASSWORD` secrets are configured, and reports signature status.

### Changed
- Full README overhaul with file-based install instructions for Windows, Android, and Linux (no terminal required for normal installs).
- Release notes updated for clearer, file-first download/install guidance.

### Fixed
- Linux release packaging now includes `web_ui/` and Windows host files in the tarball, PKGBUILD, and RPM spec (matching `install.sh`).

## [1.0.2] - 2026-12-31

### Added
- **Desktop (Linux + Windows):** responsive wide/fullscreen layout — hero, battery, connection, and ANC controls move to the left panel while settings/controls use the right panel; narrow windows keep the original single-column flow.
- **Desktop (Linux + Windows):** responsive Simple Mode two-pane layout for wide windows.

### Fixed
- **EQ (Linux + Windows/web):** hardware EQ sliders no longer snap back during adjustment; preset changes apply immediately to the UI and headset.
- **Linux install:** installer now packages `web_ui/` and Windows host files so installed copies include the full desktop UI surface.

### Changed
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
