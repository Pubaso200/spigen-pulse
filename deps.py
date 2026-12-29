"""Cross-distro dependency detection and helpful install commands for Spigen Pulse."""
from __future__ import annotations

import importlib
import pathlib
import shutil
import sys
from typing import NamedTuple


class DistroInfo(NamedTuple):
    distro_id: str
    family: str
    pretty_name: str
    install_cmd: str


DISTRO_COMMANDS: dict[str, str] = {
    "arch": (
        "sudo pacman -S --needed python python-gobject python-cairo python-dbus "
        "gtk4 libadwaita bluez bluez-utils libpulse playerctl"
    ),
    "debian": (
        "sudo apt install python3 python3-gi python3-gi-cairo python3-cairo "
        "python3-dbus gir1.2-gtk-4.0 gir1.2-adw-1 bluez pulseaudio-utils playerctl"
    ),
    "fedora": (
        "sudo dnf install python3 python3-gobject python3-cairo python3-dbus "
        "gtk4 libadwaita bluez pulseaudio-utils playerctl"
    ),
    "opensuse": (
        "sudo zypper install python3 python3-gobject python3-gobject-cairo "
        "python3-cairo python3-dbus-python gtk4 typelib-1_0-Gtk-4_0 libadwaita "
        "typelib-1_0-Adw-1 bluez pulseaudio-utils playerctl"
    ),
    "void": (
        "sudo xbps-install -S python3 python3-gobject python3-cairo python3-dbus "
        "gtk4 libadwaita bluez pulseaudio-utils playerctl"
    ),
    "alpine": (
        "sudo apk add python3 py3-gobject3 py3-cairo py3-dbus gtk4.0 "
        "libadwaita bluez pulseaudio-utils playerctl"
    ),
    "gentoo": (
        "sudo emerge --ask dev-python/pygobject dev-python/pycairo dev-python/dbus-python "
        "gui-libs/gtk gui-libs/libadwaita net-wireless/bluez media-libs/libpulse media-sound/playerctl"
    ),
    "nixos": (
        "nix-shell -p python3Packages.pygobject3 python3Packages.pycairo "
        "python3Packages.dbus-python gtk4 libadwaita bluez pulseaudio playerctl "
        "gobject-introspection"
    ),
    "unknown": (
        "Install: python3 (>=3.10), PyGObject (gi), GTK4 (4.0), Libadwaita (1), "
        "pycairo, dbus-python, BlueZ, PipeWire/PulseAudio (pactl), and optional playerctl."
    ),
}

_FAMILY_MATCHERS: tuple[tuple[str, tuple[str, ...]], ...] = (
    ("arch", ("arch", "manjaro", "endeavouros", "cachyos", "garuda", "artix", "steamos")),
    ("debian", ("debian", "ubuntu", "linuxmint", "pop", "elementary", "zorin", "kali", "raspbian", "mx")),
    ("fedora", ("fedora", "nobara", "bazzite", "rhel", "centos", "rocky", "almalinux", "ol")),
    ("opensuse", ("opensuse", "opensuse-tumbleweed", "opensuse-leap", "sles", "suse")),
    ("void", ("void",)),
    ("alpine", ("alpine",)),
    ("gentoo", ("gentoo",)),
    ("nixos", ("nixos",)),
)


def detect_distro() -> DistroInfo:
    data: dict[str, str] = {}
    os_release = pathlib.Path("/etc/os-release")
    if os_release.is_file():
        for raw in os_release.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            data[k.strip()] = v.strip().strip('"').strip("'")

    did = data.get("ID", "unknown").lower()
    id_like = data.get("ID_LIKE", "").lower().split()
    tokens = [did, *id_like]
    pretty = data.get("PRETTY_NAME") or data.get("NAME") or did

    family = "unknown"
    for fam, names in _FAMILY_MATCHERS:
        if any(tok in names for tok in tokens):
            family = fam
            break

    return DistroInfo(
        distro_id=did,
        family=family,
        pretty_name=pretty,
        install_cmd=DISTRO_COMMANDS.get(family, DISTRO_COMMANDS["unknown"]),
    )


def check_dependencies() -> tuple[list[str], list[str]]:
    """Return (missing_required, missing_optional)."""
    missing_req: list[str] = []
    missing_opt: list[str] = []

    if sys.version_info < (3, 10):
        missing_req.append(f"python >= 3.10 (found {sys.version.split()[0]})")

    if sys.platform == "win32":
        for mod, purpose in (
            ("bleak", "WinRT Bluetooth LE GATT control (ANC, EQ, buttons, battery)"),
            ("webview", "pywebview Edge WebView2 native desktop window (falls back to browser)"),
            ("pycaw", "Windows master volume & mute control"),
        ):
            try:
                importlib.import_module(mod)
            except Exception:
                missing_opt.append(f"{mod} ({purpose})")
        return missing_req, missing_opt

    for mod, label in (
        ("cairo", "pycairo (cairo)"),
        ("dbus", "dbus-python (dbus)"),
        ("dbus.mainloop.glib", "dbus-python GLib mainloop"),
    ):
        try:
            importlib.import_module(mod)
        except Exception:
            missing_req.append(label)

    try:
        gi = importlib.import_module("gi")
        for ns, ver, label in (
            ("Gtk", "4.0", "GTK4 typelib (Gtk 4.0)"),
            ("Adw", "1", "Libadwaita typelib (Adw 1)"),
            ("GdkPixbuf", "2.0", "GdkPixbuf typelib (GdkPixbuf 2.0)"),
        ):
            try:
                gi.require_version(ns, ver)
                importlib.import_module(f"gi.repository.{ns}")
            except Exception:
                missing_req.append(label)
    except Exception:
        missing_req.append("PyGObject (gi)")
        missing_req.extend(
            [
                "GTK4 typelib (Gtk 4.0)",
                "Libadwaita typelib (Adw 1)",
                "GdkPixbuf typelib (GdkPixbuf 2.0)",
            ]
        )

    for tool, purpose in (
        ("pactl", "PipeWire/PulseAudio volume, default sink & codec switching"),
        ("playerctl", "MPRIS media controls (Prev / Play-Pause / Next)"),
        ("bluetoothctl", "optional Bluetooth CLI fallback"),
    ):
        if shutil.which(tool) is None:
            missing_opt.append(f"{tool} ({purpose})")

    return missing_req, missing_opt


def format_report(missing_req: list[str], missing_opt: list[str]) -> str:
    if sys.platform == "win32":
        lines = [
            "Spigen Pulse environment check — Windows",
            "Developed by Asmit Upadhyay",
            f"Python: {sys.version.split()[0]} ({sys.executable})",
            "Required dependencies: OK" if not missing_req else "Missing REQUIRED dependencies:",
        ]
        for item in missing_req:
            lines.append(f"  - {item}")
        if missing_opt:
            lines.append("Missing optional packages (app still runs with graceful fallback):")
            for item in missing_opt:
                lines.append(f"  - {item}")
            lines.append("\nInstall command for Windows:")
            lines.append("  pip install -r requirements-windows.txt")
        else:
            lines.append("Optional packages: OK (bleak, pywebview, pycaw)")
        return "\n".join(lines)

    info = detect_distro()
    lines = [
        f"Spigen Pulse environment check — {info.pretty_name} ({info.family})",
        "Developed by Asmit Upadhyay",
        f"Python: {sys.version.split()[0]} ({sys.executable})",
    ]
    if not missing_req:
        lines.append("Required dependencies: OK")
    else:
        lines.append("Missing REQUIRED dependencies:")
        for item in missing_req:
            lines.append(f"  - {item}")
    if missing_opt:
        lines.append("Missing optional tools (app still runs with graceful fallback):")
        for item in missing_opt:
            lines.append(f"  - {item}")
    else:
        lines.append("Optional tools: OK (pactl, playerctl, bluetoothctl)")

    if missing_req or missing_opt:
        lines.append(f"\nInstall command for {info.pretty_name}:")
        lines.append(f"  {info.install_cmd}")
    return "\n".join(lines)


if __name__ == "__main__":
    req, opt = check_dependencies()
    print(format_report(req, opt))
    sys.exit(1 if req else 0)
