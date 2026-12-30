"""Windows 10/11 system audio, media keys & accent-theme helper for Spigen Pulse.

Gracefully degrades if optional packages (pycaw/comtypes) are not installed or
when executed inside Wine / non-Windows environments.
Developed by Asmit Upadhyay.
"""
from __future__ import annotations

import ctypes
import os
import subprocess
import sys
from typing import Any

# Windows virtual-key codes for global media playback control
_VK_MEDIA_NEXT = 0xB0
_VK_MEDIA_PREV = 0xB1
_VK_MEDIA_PLAY_PAUSE = 0xB3
_KEYEVENTF_KEYUP = 0x0002


def _has_pycaw() -> bool:
    if sys.platform != "win32":
        return False
    try:
        import comtypes  # noqa: F401
        import pycaw.pycaw  # noqa: F401
        return True
    except Exception:
        return False


def get_audio_state() -> dict[str, Any]:
    """Return current Windows master output volume/mute and availability."""
    if not _has_pycaw():
        return {"available": False, "volume_pct": 0, "muted": False, "sink_name": ""}
    try:
        from ctypes import POINTER, cast
        from comtypes import CLSCTX_ALL
        from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume

        devices = AudioUtilities.GetSpeakers()
        interface = devices.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
        vol = cast(interface, POINTER(IAudioEndpointVolume))
        pct = int(round(max(0.0, min(1.0, float(vol.GetMasterVolumeLevelScalar()))) * 100))
        muted = bool(vol.GetMute())
        name = str(getattr(devices, "FriendlyName", "") or "Default Speakers")
        return {"available": True, "volume_pct": pct, "muted": muted, "sink_name": name}
    except Exception:
        return {"available": False, "volume_pct": 0, "muted": False, "sink_name": ""}


def set_volume(pct: int) -> bool:
    if not _has_pycaw():
        return False
    try:
        from ctypes import POINTER, cast
        from comtypes import CLSCTX_ALL
        from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume

        devices = AudioUtilities.GetSpeakers()
        interface = devices.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
        vol = cast(interface, POINTER(IAudioEndpointVolume))
        vol.SetMasterVolumeLevelScalar(max(0.0, min(1.0, float(pct) / 100.0)), None)
        return True
    except Exception:
        return False


def set_mute(muted: bool) -> bool:
    if not _has_pycaw():
        return False
    try:
        from ctypes import POINTER, cast
        from comtypes import CLSCTX_ALL
        from pycaw.pycaw import AudioUtilities, IAudioEndpointVolume

        devices = AudioUtilities.GetSpeakers()
        interface = devices.Activate(IAudioEndpointVolume._iid_, CLSCTX_ALL, None)
        vol = cast(interface, POINTER(IAudioEndpointVolume))
        vol.SetMute(1 if muted else 0, None)
        return True
    except Exception:
        return False


def media_action(verb: str) -> bool:
    """Send a Windows global media key event (previous / play-pause / next)."""
    if sys.platform != "win32":
        return False
    vk_map = {
        "previous": _VK_MEDIA_PREV,
        "play-pause": _VK_MEDIA_PLAY_PAUSE,
        "next": _VK_MEDIA_NEXT,
    }
    vk = vk_map.get(verb)
    if vk is None:
        return False
    try:
        user32 = ctypes.windll.user32
        user32.keybd_event(vk, 0, 0, 0)
        user32.keybd_event(vk, 0, _KEYEVENTF_KEYUP, 0)
        return True
    except Exception:
        return False


def open_system_settings(target: str) -> bool:
    """Open Windows Sound, Bluetooth or classic Sound Control Panel settings."""
    if sys.platform != "win32":
        return False
    uri_map = {
        "sound": "ms-settings:sound",
        "bluetooth": "ms-settings:bluetooth",
    }
    try:
        if target in uri_map:
            os.startfile(uri_map[target])  # type: ignore[attr-defined]
            return True
        if target == "control_sound":
            subprocess.Popen(["control.exe", "mmsys.cpl"])
            return True
    except Exception:
        return False
    return False
