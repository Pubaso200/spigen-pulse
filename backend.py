"""Spigen Pulse backend — cross-distro BlueZ D-Bus, PipeWire/PulseAudio & MPRIS layer
for Spigen Audio SA-HP P10 headphones (auto-discovered on any adapter).
"""
from __future__ import annotations

import json
import os
import pathlib
import re
import shutil
import subprocess
from dataclasses import dataclass, field
from typing import Any

from rcsp import APP_VERSION

try:
    import dbus
except Exception:
    dbus = None

# Known Spigen SA-HP P10 identifiers (auto-discovery works for any unit's MAC/adapter).
DEFAULT_OUI = "84:AC:60"
A2DP_SINK_UUID = "0000110b-0000-1000-8000-00805f9b34fb"
BLUEZ = "org.bluez"
OBJECT_MANAGER = "org.freedesktop.DBus.ObjectManager"
DEVICE_IFACE = "org.bluez.Device1"
BATTERY_IFACE = "org.bluez.Battery1"
MEDIA_ENDPOINT_IFACE = "org.bluez.MediaEndpoint1"
MEDIA_TRANSPORT_IFACE = "org.bluez.MediaTransport1"

SETTINGS_PATH = (
    pathlib.Path(os.environ["APPDATA"]) / "spigen-pulse" / "settings.json"
    if os.name == "nt" and os.environ.get("APPDATA")
    else pathlib.Path(os.environ.get("XDG_CONFIG_HOME") or (pathlib.Path.home() / ".config"))
    / "spigen-pulse"
    / "settings.json"
)

_C_ENV = {**os.environ, "LC_ALL": "C", "LANG": "C"}

UUID_NAMES = {
    "00001101-0000-1000-8000-00805f9b34fb": "Serial Port (SPP / RFCOMM)",
    "0000110b-0000-1000-8000-00805f9b34fb": "Audio Sink (A2DP)",
    "0000110c-0000-1000-8000-00805f9b34fb": "A/V Remote Control Target (AVRCP)",
    "0000110d-0000-1000-8000-00805f9b34fb": "Advanced Audio Distribution (A2DP)",
    "0000110e-0000-1000-8000-00805f9b34fb": "A/V Remote Control (AVRCP)",
    "0000111e-0000-1000-8000-00805f9b34fb": "Handsfree (HFP)",
    "00001200-0000-1000-8000-00805f9b34fb": "PnP Device Information",
    "fe010000-1234-5678-abcd-00805f9b34fb": "Vendor Custom SPP (JieLi RCSP family)",
}

CODEC_NAMES = {
    0: "SBC",
    1: "MPEG-1,2 Audio",
    2: "MPEG-2,4 AAC",
    4: "ATRAC",
    255: "Vendor Codec",
}

PROFILE_LABELS = {
    "a2dp-sink": ("AAC", "High fidelity · MPEG-2 AAC LC"),
    "a2dp-sink-sbc_xq": ("SBC-XQ", "High-bitrate SBC · Enhanced"),
    "a2dp-sink-sbc": ("SBC", "Low latency · Classic A2DP"),
    "headset-head-unit": ("Handsfree", "HFP / CVSD · Enables mic"),
    "off": ("Off", "Profile suspended"),
}


def load_settings() -> dict[str, Any]:
    try:
        if SETTINGS_PATH.is_file():
            data = json.loads(SETTINGS_PATH.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                return data
    except Exception:
        pass
    return {"simple_mode": False, "active_mode": "normal"}


def save_settings(data: dict[str, Any]) -> None:
    try:
        SETTINGS_PATH.parent.mkdir(parents=True, exist_ok=True)
        tmp = SETTINGS_PATH.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        tmp.replace(SETTINGS_PATH)
    except Exception:
        pass


def _run(cmd: list[str], timeout: float = 2.5) -> tuple[int, str]:
    try:
        proc = subprocess.run(
            cmd,
            stdout=subprocess.PIPE,
            stderr=subprocess.DEVNULL,
            text=True,
            timeout=timeout,
            check=False,
            env=_C_ENV,
        )
        return proc.returncode, proc.stdout
    except Exception:
        return 1, ""


def _has(tool: str) -> bool:
    return shutil.which(tool) is not None


def _is_classic_p10(d: dict[str, Any], hint_mac: str = "") -> bool:
    addr = str(d.get("Address", "")).upper()
    if hint_mac and addr == hint_mac.upper():
        return True
    name = str(d.get("Name") or d.get("Alias") or "").upper()
    modalias = str(d.get("Modalias") or "").upper()
    uuids = {str(u).lower() for u in d.get("UUIDs", [])}
    is_audio = A2DP_SINK_UUID in uuids or "0000111e-0000-1000-8000-00805f9b34fb" in uuids
    matches_id = (
        "SA-HP P10" in name
        or "SPIGEN" in name
        or "V05D6P000A" in modalias
        or (addr.startswith(DEFAULT_OUI) and not name.endswith("-APP"))
    )
    return bool(matches_id and (is_audio or not name.endswith("-APP")))


def _discover_classic_device(objects: dict, hint_mac: str = "") -> tuple[str, dict] | None:
    best: tuple[tuple[int, int, int, int], str, dict] | None = None
    for path, ifaces in objects.items():
        d = ifaces.get(DEVICE_IFACE)
        if not d:
            continue
        if not _is_classic_p10(d, hint_mac):
            continue
        addr = str(d.get("Address", "")).upper()
        uuids = {str(u).lower() for u in d.get("UUIDs", [])}
        score = (
            1 if (hint_mac and addr == hint_mac.upper()) else 0,
            1 if A2DP_SINK_UUID in uuids else 0,
            1 if bool(d.get("Connected")) else 0,
            1 if bool(d.get("Paired")) else 0,
        )
        if best is None or score > best[0]:
            best = (score, str(path), d)
    return (best[1], best[2]) if best else None


def decode_a2dp_config(codec_id: int | None, raw_bytes: list[int]) -> dict[str, str]:
    if codec_id is None or not raw_bytes:
        return {}
    out: dict[str, str] = {
        "Codec ID": f"{codec_id} ({CODEC_NAMES.get(codec_id, 'Unknown')})",
        "Raw Bytes": " ".join(f"{b:02X}" for b in raw_bytes),
    }
    if codec_id == 2 and len(raw_bytes) >= 6:
        obj = []
        if raw_bytes[0] & 0x80:
            obj.append("MPEG-2 AAC LC")
        if raw_bytes[0] & 0x40:
            obj.append("MPEG-4 AAC LC")
        if raw_bytes[0] & 0x20:
            obj.append("MPEG-4 AAC LTP")
        if raw_bytes[0] & 0x10:
            obj.append("MPEG-4 AAC Scalable")
        freqs = []
        if raw_bytes[1] & 0x01:
            freqs.append("44.1 kHz")
        if raw_bytes[2] & 0x80:
            freqs.append("48 kHz")
        if raw_bytes[2] & 0x40:
            freqs.append("64 kHz")
        if raw_bytes[2] & 0x20:
            freqs.append("88.2 kHz")
        if raw_bytes[2] & 0x10:
            freqs.append("96 kHz")
        ch = []
        if raw_bytes[2] & 0x08:
            ch.append("Mono")
        if raw_bytes[2] & 0x04:
            ch.append("Stereo")
        vbr = bool(raw_bytes[3] & 0x80)
        bitrate = ((raw_bytes[3] & 0x7F) << 16) | (raw_bytes[4] << 8) | raw_bytes[5]
        out["Object Type"] = ", ".join(obj) or f"0x{raw_bytes[0]:02X}"
        out["Sample Rate"] = ", ".join(freqs) or "Unknown"
        out["Channels"] = ", ".join(ch) or "Unknown"
        out["Rate Control"] = "VBR" if vbr else "CBR"
        out["Max Bitrate"] = f"{bitrate:,} bps (~{round(bitrate / 1000)} kbps)"
    elif codec_id == 0 and len(raw_bytes) >= 4:
        freq_map = [(0x80, "16 kHz"), (0x40, "32 kHz"), (0x20, "44.1 kHz"), (0x10, "48 kHz")]
        mode_map = [(0x08, "Mono"), (0x04, "Dual Channel"), (0x02, "Stereo"), (0x01, "Joint Stereo")]
        blk_map = [(0x80, "4"), (0x40, "8"), (0x20, "12"), (0x10, "16")]
        sub_map = [(0x08, "4"), (0x04, "8")]
        alloc_map = [(0x02, "SNR"), (0x01, "Loudness")]
        out["Sample Rate"] = ", ".join(v for m, v in freq_map if raw_bytes[0] & m) or "Unknown"
        out["Channel Mode"] = ", ".join(v for m, v in mode_map if raw_bytes[0] & m) or "Unknown"
        out["Blocks"] = ", ".join(v for m, v in blk_map if raw_bytes[1] & m) or "Unknown"
        out["Subbands"] = ", ".join(v for m, v in sub_map if raw_bytes[1] & m) or "Unknown"
        out["Allocation"] = ", ".join(v for m, v in alloc_map if raw_bytes[1] & m) or "Unknown"
        out["Bitpool Range"] = f"{raw_bytes[2]} – {raw_bytes[3]}"
    return out


@dataclass
class ProfileInfo:
    name: str
    title: str
    subtitle: str
    raw_desc: str
    available: bool = True


@dataclass
class DeviceSnapshot:
    mac: str = ""
    device_path: str = ""
    card_name: str = ""
    name: str = "SA-HP P10"
    alias: str = "SA-HP P10"
    connected: bool = False
    paired: bool = False
    trusted: bool = False
    device_class: str = ""
    modalias: str = ""
    battery: int | None = None
    uuids: list[str] = field(default_factory=list)
    active_profile: str = ""
    profiles: list[ProfileInfo] = field(default_factory=list)
    sink_name: str = ""
    sink_format: str = ""
    sink_state: str = ""
    is_default_sink: bool = False
    default_sink: str = ""
    vol_left: int = 0
    vol_right: int = 0
    muted: bool = False
    transport_path: str = ""
    transport_state: str = ""
    transport_volume: int | None = None
    codec_id: int | None = None
    codec_decoded: dict[str, str] = field(default_factory=dict)
    endpoints: list[tuple[str, int | None]] = field(default_factory=list)
    media_status: str = "Stopped"
    media_title: str = ""
    media_artist: str = ""
    media_player: str = ""
    audio_available: bool = True
    media_available: bool = True

    @property
    def volume_pct(self) -> int:
        return max(self.vol_left, self.vol_right)

    @property
    def balance(self) -> float:
        hi = max(self.vol_left, self.vol_right)
        if hi <= 0:
            return 0.0
        return max(-1.0, min(1.0, (self.vol_right - self.vol_left) / hi))

    @property
    def chipset_label(self) -> str:
        m = re.search(r"v([0-9A-Fa-f]{4})p([0-9A-Fa-f]{4})d([0-9A-Fa-f]{4})", self.modalias)
        if not m:
            return self.modalias or "Bluetooth 5.4 Audio"
        vid, pid, rev = m.groups()
        vendor = "JieLi / Actions" if vid.upper() == "05D6" else f"0x{vid.upper()}"
        return f"{vendor} · {vid.upper()}:{pid.upper()} · rev {rev.upper()}"


class HardwareCache:
    """Cross-distro BlueZ D-Bus + PipeWire/PulseAudio + MPRIS reader."""

    def __init__(self, hint_mac: str = "") -> None:
        self.hint_mac = hint_mac.strip().upper()
        self._bus = None
        self._om = None
        self.device_path: str = ""
        self.mac: str = self.hint_mac
        self.endpoints: list[tuple[str, int | None]] = []
        self.transport_path: str = ""
        self.codec_id: int | None = None
        self.codec_decoded: dict[str, str] = {}
        self.profiles: list[ProfileInfo] = []
        self.last_connected: bool | None = None
        self.last_profile: str = ""

    def set_hint_mac(self, mac: str) -> None:
        self.hint_mac = mac.strip().upper()

    def _get_objects(self) -> dict | None:
        if dbus is None:
            return None
        try:
            if self._bus is None:
                self._bus = dbus.SystemBus(private=True)
                self._om = dbus.Interface(self._bus.get_object(BLUEZ, "/"), OBJECT_MANAGER)
            return self._om.GetManagedObjects()
        except Exception:
            try:
                if self._bus is not None:
                    self._bus.close()
            except Exception:
                pass
            self._bus = None
            self._om = None
            return None

    def _parse_bt_dbus(self, objects: dict, snap: DeviceSnapshot, deep: bool) -> bool:
        found = _discover_classic_device(objects, self.hint_mac)
        if not found:
            return False
        path, d = found
        self.device_path = path
        addr = str(d.get("Address", "")).upper()
        self.mac = addr
        snap.device_path = path
        snap.mac = addr
        snap.card_name = f"bluez_card.{addr.replace(':', '_')}"
        snap.name = str(d.get("Name") or "SA-HP P10")
        snap.alias = str(d.get("Alias") or snap.name)
        cls = d.get("Class")
        if cls is not None:
            snap.device_class = f"0x{int(cls):06x}"
        snap.connected = bool(d.get("Connected", False))
        snap.paired = bool(d.get("Paired", False))
        snap.trusted = bool(d.get("Trusted", False))
        snap.modalias = str(d.get("Modalias") or "")
        snap.uuids = [str(u).lower() for u in d.get("UUIDs", [])]

        bat_iface = objects.get(path, {}).get(BATTERY_IFACE)
        if bat_iface is not None and "Percentage" in bat_iface:
            snap.battery = int(bat_iface["Percentage"])

        if snap.connected:
            prefix = path + "/"
            seps: list[tuple[str, int | None]] = []
            transports: list[tuple[str, dict]] = []
            for op, ifaces in objects.items():
                ops = str(op)
                if not ops.startswith(prefix):
                    continue
                if MEDIA_ENDPOINT_IFACE in ifaces and re.fullmatch(r"sep\d+", ops[len(prefix):]):
                    cid = ifaces[MEDIA_ENDPOINT_IFACE].get("Codec")
                    seps.append((ops.rsplit("/", 1)[-1], int(cid) if cid is not None else None))
                if MEDIA_TRANSPORT_IFACE in ifaces and re.fullmatch(r"sep\d+/fd\d+", ops[len(prefix):]):
                    transports.append((ops, ifaces[MEDIA_TRANSPORT_IFACE]))
            if deep or not self.endpoints or not self.transport_path:
                self.endpoints = sorted(seps, key=lambda x: x[0])
            if transports:
                tp, tprops = sorted(transports, key=lambda x: x[0])[0]
                tp_changed = tp != self.transport_path
                self.transport_path = tp
                snap.transport_state = str(tprops.get("State") or "")
                vol = tprops.get("Volume")
                if vol is not None:
                    snap.transport_volume = int(vol)
                if deep or tp_changed or self.codec_id is None:
                    cid = tprops.get("Codec")
                    self.codec_id = int(cid) if cid is not None else None
                    cfg = tprops.get("Configuration")
                    raw = [int(b) for b in cfg] if cfg is not None else []
                    self.codec_decoded = decode_a2dp_config(self.codec_id, raw)
            else:
                self.transport_path = ""
                self.codec_id = None
                self.codec_decoded = {}
        else:
            self.endpoints = []
            self.transport_path = ""
            self.codec_id = None
            self.codec_decoded = {}
        return True

    def _parse_bt_cli_fallback(self, snap: DeviceSnapshot) -> None:
        if not self.mac or not _has("bluetoothctl"):
            return
        rc, out = _run(["bluetoothctl", "info", self.mac], timeout=1.8)
        if rc != 0 or not out:
            return
        snap.mac = self.mac
        snap.card_name = f"bluez_card.{self.mac.replace(':', '_')}"
        for line in out.splitlines():
            s = line.strip()
            if s.startswith("Name:"):
                snap.name = s.split(":", 1)[1].strip()
            elif s.startswith("Alias:"):
                snap.alias = s.split(":", 1)[1].strip()
            elif s.startswith("Class:"):
                snap.device_class = s.split(":", 1)[1].strip()
            elif s.startswith("Connected:"):
                snap.connected = s.split(":", 1)[1].strip().lower() == "yes"
            elif s.startswith("Paired:"):
                snap.paired = s.split(":", 1)[1].strip().lower() == "yes"
            elif s.startswith("Trusted:"):
                snap.trusted = s.split(":", 1)[1].strip().lower() == "yes"
            elif s.startswith("Modalias:"):
                snap.modalias = s.split(":", 1)[1].strip()
            elif s.startswith("Battery Percentage:"):
                m = re.search(r"\((\d+)\)", s)
                if m:
                    snap.battery = int(m.group(1))
            elif s.startswith("UUID:"):
                m = re.search(r"\(([0-9a-fA-F-]+)\)", s)
                if m:
                    snap.uuids.append(m.group(1).lower())

    def _parse_pipewire(self, snap: DeviceSnapshot, deep: bool) -> None:
        snap.audio_available = _has("pactl")
        if not snap.audio_available or not snap.mac:
            return
        mac_u = snap.mac.replace(":", "_")
        card_name = f"bluez_card.{mac_u}"
        snap.card_name = card_name

        rc, def_sink = _run(["pactl", "get-default-sink"], timeout=1.2)
        if rc == 0:
            snap.default_sink = def_sink.strip()

        # Always check active profile & availability so external codec/HFP
        # switches are detected even on cached polls.
        profiles: list[ProfileInfo] = []
        rc, cards_out = _run(["pactl", "list", "cards"], timeout=2.0)
        if rc == 0:
            for blk in re.split(r"\n(?=Card #)", cards_out):
                if f"Name: {card_name}" not in blk:
                    continue
                in_profiles = False
                for line in blk.splitlines():
                    st = line.strip()
                    if st == "Profiles:":
                        in_profiles = True
                        continue
                    if st.startswith("Active Profile:"):
                        in_profiles = False
                        snap.active_profile = st.split(":", 1)[1].strip()
                        continue
                    if st == "Ports:":
                        in_profiles = False
                        continue
                    if in_profiles:
                        m = re.match(r"^\s+([^:\s]+):\s+(.+?)\s+\(sinks:.*\)$", line)
                        if m:
                            pname, raw_desc = m.group(1), m.group(2)
                            avail = "available: yes" in line
                            title, subtitle = PROFILE_LABELS.get(pname, (pname, raw_desc))
                            profiles.append(ProfileInfo(pname, title, subtitle, raw_desc, avail))
                break
            self.profiles = profiles
        elif not deep:
            snap.active_profile = self.last_profile
        snap.profiles = list(self.profiles)

        rc, sinks_out = _run(["pactl", "list", "sinks"], timeout=1.6)
        if rc == 0:
            for blk in re.split(r"\n(?=Sink #)", sinks_out):
                if mac_u not in blk:
                    continue
                for line in blk.splitlines():
                    s = line.strip()
                    if s.startswith("Name:"):
                        snap.sink_name = s.split(":", 1)[1].strip()
                    elif s.startswith("State:"):
                        snap.sink_state = s.split(":", 1)[1].strip()
                    elif s.startswith("Sample Specification:"):
                        snap.sink_format = s.split(":", 1)[1].strip()
                    elif s.startswith("Mute:"):
                        snap.muted = s.split(":", 1)[1].strip().lower() == "yes"
                    elif s.startswith("Volume:") and "Base Volume" not in s:
                        pcts = [int(x) for x in re.findall(r"(\d+)%", s)]
                        if len(pcts) >= 2:
                            snap.vol_left, snap.vol_right = pcts[0], pcts[1]
                        elif len(pcts) == 1:
                            snap.vol_left = snap.vol_right = pcts[0]
                break
        snap.is_default_sink = bool(snap.sink_name and snap.sink_name == snap.default_sink)

    def fetch(self, deep: bool = False) -> DeviceSnapshot:
        snap = DeviceSnapshot(mac=self.mac, device_path=self.device_path)
        objects = self._get_objects()
        if objects is not None:
            self._parse_bt_dbus(objects, snap, deep=deep)
        else:
            self._parse_bt_cli_fallback(snap)

        conn_changed = snap.connected != self.last_connected
        self._parse_pipewire(snap, deep=deep or conn_changed)

        snap.endpoints = list(self.endpoints)
        snap.transport_path = self.transport_path
        snap.codec_id = self.codec_id
        snap.codec_decoded = dict(self.codec_decoded)

        self.last_connected = snap.connected
        self.last_profile = snap.active_profile

        snap.media_available = _has("playerctl")
        if snap.media_available:
            rc, status = _run(["playerctl", "status"], timeout=1.0)
            if rc == 0 and status.strip():
                snap.media_status = status.strip()
                _, meta = _run(["playerctl", "metadata", "--format", "{{playerName}}\t{{title}}\t{{artist}}"], timeout=1.0)
                parts = meta.strip().split("\t")
                if len(parts) >= 1:
                    snap.media_player = parts[0]
                if len(parts) >= 2:
                    snap.media_title = parts[1]
                if len(parts) >= 3:
                    snap.media_artist = parts[2]
        else:
            snap.media_status = "Install playerctl"

        return snap

    def close(self) -> None:
        if self._bus is not None:
            try:
                self._bus.close()
            except Exception:
                pass
            self._bus = None
            self._om = None


# ── Actions ──────────────────────────────────────────────────────────────────

def _bt_dbus_call(device_path: str, method: str) -> tuple[bool, str] | None:
    if dbus is None or not device_path:
        return None
    bus = None
    try:
        bus = dbus.SystemBus(private=True)
        dev = dbus.Interface(bus.get_object(BLUEZ, device_path), DEVICE_IFACE)
        getattr(dev, method)()
        return True, ""
    except Exception as e:
        return False, str(e)
    finally:
        if bus is not None:
            try:
                bus.close()
            except Exception:
                pass


def bt_connect(mac: str = "", device_path: str = "") -> tuple[bool, str]:
    res = _bt_dbus_call(device_path, "Connect")
    if res is not None:
        return res
    if mac and _has("bluetoothctl"):
        rc, out = _run(["bluetoothctl", "connect", mac], timeout=12.0)
        return rc == 0, out.strip()
    return False, "No SA-HP P10 paired yet"


def bt_disconnect(mac: str = "", device_path: str = "") -> tuple[bool, str]:
    res = _bt_dbus_call(device_path, "Disconnect")
    if res is not None:
        return res
    if mac and _has("bluetoothctl"):
        rc, out = _run(["bluetoothctl", "disconnect", mac], timeout=8.0)
        return rc == 0, out.strip()
    return False, "No active device"


def set_profile(card_name: str, profile: str) -> bool:
    if not card_name or not _has("pactl"):
        return False
    rc, _ = _run(["pactl", "set-card-profile", card_name, profile], timeout=5.0)
    return rc == 0


def set_default_sink(sink_name: str) -> bool:
    if not sink_name or not _has("pactl"):
        return False
    rc, _ = _run(["pactl", "set-default-sink", sink_name], timeout=3.0)
    if _has("ryoku-eq"):
        _run(["ryoku-eq", "retarget"], timeout=2.5)
    return rc == 0


def set_volume_balance(sink_name: str, volume_pct: int, balance: float) -> bool:
    if not sink_name or not _has("pactl"):
        return False
    v = max(0, min(150, int(round(volume_pct))))
    b = max(-1.0, min(1.0, float(balance)))
    left = v if b <= 0 else int(round(v * (1.0 - b)))
    right = v if b >= 0 else int(round(v * (1.0 + b)))
    rc, _ = _run(["pactl", "set-sink-volume", sink_name, f"{left}%", f"{right}%"], timeout=1.8)
    return rc == 0


def set_mute(sink_name: str, muted: bool) -> bool:
    if not sink_name or not _has("pactl"):
        return False
    rc, _ = _run(["pactl", "set-sink-mute", sink_name, "1" if muted else "0"], timeout=1.8)
    return rc == 0


def media_action(verb: str) -> bool:
    if verb not in {"previous", "play-pause", "next"} or not _has("playerctl"):
        return False
    rc, _ = _run(["playerctl", verb], timeout=1.5)
    return rc == 0


def build_report_dict(snap: DeviceSnapshot) -> dict[str, Any]:
    return {
        "app": "Spigen Pulse",
        "version": APP_VERSION,
        "author": "Asmit Upadhyay",
        "credit": "Developed by Asmit Upadhyay",
        "name": snap.name,
        "alias": snap.alias,
        "mac": snap.mac,
        "chipset": snap.chipset_label,
        "modalias": snap.modalias,
        "class": snap.device_class,
        "connected": snap.connected,
        "paired": snap.paired,
        "trusted": snap.trusted,
        "battery_percent": snap.battery,
        "active_profile": snap.active_profile,
        "profiles": [
            {"name": p.name, "description": p.raw_desc, "available": p.available}
            for p in snap.profiles
        ],
        "sink": {
            "name": snap.sink_name,
            "state": snap.sink_state,
            "format": snap.sink_format,
            "default": snap.is_default_sink,
            "volume_left_pct": snap.vol_left,
            "volume_right_pct": snap.vol_right,
            "muted": snap.muted,
        },
        "transport": {
            "path": snap.transport_path,
            "state": snap.transport_state,
            "hardware_volume_0_127": snap.transport_volume,
            "codec_decoded": snap.codec_decoded,
        },
        "endpoints": [
            {"name": n, "codec_id": c, "codec": CODEC_NAMES.get(c, "Unknown") if c is not None else "Unknown"}
            for n, c in snap.endpoints
        ],
        "uuids": [
            {"uuid": u, "label": UUID_NAMES.get(u, "Unknown")}
            for u in snap.uuids
        ],
        "hardware_anc_status": "Live over BLE GATT (JieLi RCSP opcode 0xFF, type 23) — 7 ANC modes, Transparency, and Off.",
    }
