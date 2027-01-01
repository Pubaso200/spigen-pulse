# -*- mode: python ; coding: utf-8 -*-
# PyInstaller spec for Windows 10/11 SpigenPulse.exe
# Developed by Asmit Upadhyay
from pathlib import Path

ROOT = Path(SPECPATH).resolve().parent

datas = [
    (str(ROOT / "web_ui"), "web_ui"),
    (str(ROOT / "heroes"), "heroes"),
    (str(ROOT / "hero.png"), "."),
    (str(ROOT / "icon.png"), "."),
    (str(ROOT / "icon.ico"), "."),
]

hiddenimports = [
    "bleak.backends.winrt",
    "bleak.backends.winrt.client",
    "bleak.backends.winrt.scanner",
    "webview",
    "pycaw.pycaw",
    "comtypes",
]

a = Analysis(
    [str(ROOT / "win_app.py")],
    pathex=[str(ROOT)],
    binaries=[],
    datas=datas,
    hiddenimports=hiddenimports,
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=["gi", "cairo", "dbus", "tkinter"],
    noarchive=False,
)

pyz = PYZ(a.pure)

icon_path = ROOT / "icon.ico"

exe = EXE(
    pyz,
    a.scripts,
    a.binaries,
    a.datas,
    [],
    name="SpigenPulse",
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=True,
    console=False,
    disable_windowed_traceback=False,
    icon=str(icon_path) if icon_path.is_file() else None,
    version=str(ROOT / "packaging" / "windows_version_info.txt"),
)
