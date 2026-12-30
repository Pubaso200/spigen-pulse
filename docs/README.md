# Spigen Pulse documentation

- Main README: [../README.md](../README.md) — features, downloads, installation, troubleshooting.
- Changelog: [../CHANGELOG.md](../CHANGELOG.md)
- Contributing: [../CONTRIBUTING.md](../CONTRIBUTING.md)
- Security policy: [../SECURITY.md](../SECURITY.md)

## Screenshots

The `screenshots/` folder contains Linux, Windows, and Android previews used in the README.

## Architecture

- `rcsp.py` / `RcspCodec.java` — JieLi RCSP protocol codec and shared state model.
- `ble_ctrl.py` — Linux BlueZ D-Bus BLE GATT controller.
- `ble_winrt.py` — Windows WinRT/bleak BLE controller.
- `backend.py` — Linux BlueZ / PipeWire / MPRIS integration.
- `win_app.py` + `web_ui/` — Windows loopback HTTP bridge and WebView2/browser UI.
- `app.py` + `themes.py` — Linux GTK4/Libadwaita UI.
- `android/` — native Android app (no Gradle required; see README build section).
