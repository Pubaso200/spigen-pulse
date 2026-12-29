Name:           spigen-pulse
Version:        1.0.0
Release:        1%{?dist}
Summary:        Native Linux GTK4/Libadwaita companion app for Spigen Audio SA-HP P10
License:        MIT
BuildArch:      noarch

Requires:       python3 >= 3.10
Requires:       python3-gobject
Requires:       python3-cairo
Requires:       python3-dbus
Requires:       gtk4
Requires:       libadwaita
Requires:       bluez
Requires:       pulseaudio-utils
Recommends:     playerctl

%description
Native Linux companion app for the Spigen Audio SA-HP P10 (SA2403) wireless
ANC headphones with live BlueZ BLE GATT / JieLi RCSP control, 10-band hardware
DSP EQ, button remapping, sleep timer, and PipeWire/PulseAudio controls.
Developed by Asmit Upadhyay.

%install
mkdir -p %{buildroot}%{_datadir}/spigen-pulse
install -m644 app.py backend.py ble_ctrl.py rcsp.py themes.py deps.py hero.png icon.png \
    %{buildroot}%{_datadir}/spigen-pulse/
install -Dm755 spigen-pulse %{buildroot}%{_bindir}/spigen-pulse
install -Dm644 /dev/stdin %{buildroot}%{_datadir}/applications/spigen-pulse.desktop <<'EOF'
[Desktop Entry]
Type=Application
Name=Spigen Pulse
Comment=Companion app for Spigen Audio SA-HP P10 headphones
Exec=spigen-pulse
Icon=spigen-pulse
Terminal=false
Categories=AudioVideo;Audio;
Keywords=headphones;bluetooth;spigen;p10;anc;eq;
StartupWMClass=dev.ryoku.spigenpulse
EOF

python3 - icon.png %{buildroot}%{_datadir}/icons/hicolor <<'PY'
import sys, pathlib, gi
gi.require_version("GdkPixbuf", "2.0")
from gi.repository import GdkPixbuf
src, root = sys.argv[1], pathlib.Path(sys.argv[2])
for sz in (48, 64, 128, 256, 512):
    out = root / f"{sz}x{sz}" / "apps"
    out.mkdir(parents=True, exist_ok=True)
    pb = GdkPixbuf.Pixbuf.new_from_file_at_scale(src, sz, sz, True)
    pb.savev(str(out / "spigen-pulse.png"), "png", [], [])
PY

%files
%{_bindir}/spigen-pulse
%{_datadir}/spigen-pulse/
%{_datadir}/applications/spigen-pulse.desktop
%{_datadir}/icons/hicolor/*/apps/spigen-pulse.png
