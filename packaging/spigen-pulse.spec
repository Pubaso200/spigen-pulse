Name:           spigen-pulse
Version:        1.0.3
Release:        1%{?dist}
Summary:        Native Linux GTK4/Libadwaita companion app for Spigen Audio SA-HP P10
License:        MIT
URL:            https://github.com/Pubaso200/spigen-pulse
Source0:        %{url}/releases/download/v%{version}/spigen-pulse-v%{version}-linux.tar.gz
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

%prep
%autosetup -n spigen-pulse-%{version}

%build
# Pure Python application; nothing to compile.

%install
install -dm755 %{buildroot}%{_datadir}/spigen-pulse
install -m644 app.py backend.py ble_ctrl.py ble_winrt.py rcsp.py themes.py deps.py win_app.py win_audio.py hero.png icon.png icon.ico \
    %{buildroot}%{_datadir}/spigen-pulse/
cp -r web_ui %{buildroot}%{_datadir}/spigen-pulse/web_ui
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

install -Dm644 icon.png %{buildroot}%{_datadir}/icons/hicolor/512x512/apps/spigen-pulse.png

%files
%{_bindir}/spigen-pulse
%{_datadir}/spigen-pulse/
%{_datadir}/applications/spigen-pulse.desktop
%{_datadir}/icons/hicolor/512x512/apps/spigen-pulse.png

%changelog
* Wed Dec 31 2026 Asmit Upadhyay <207376490+Pubaso200@users.noreply.github.com> - 1.0.3-1
- Refresh screenshots and README with file-based install instructions.
- Add Windows Authenticode signing pipeline in CI (when cert secrets are configured).
- Fix Linux packaging to include web UI and Windows host files.

* Wed Dec 31 2026 Asmit Upadhyay <207376490+Pubaso200@users.noreply.github.com> - 1.0.2-1
- Revamp desktop layout for wide/fullscreen windows and fix EQ slider snap-back.

* Wed Dec 30 2026 Asmit Upadhyay <207376490+Pubaso200@users.noreply.github.com> - 1.0.1-1
- Fix Windows window launch, harden BLE/UI handling, add release automation and docs.

* Tue Dec 29 2026 Asmit Upadhyay <207376490+Pubaso200@users.noreply.github.com> - 1.0.0-1
- Initial release.
