"""Cross-platform Bluetooth RFCOMM controller for Sony Tandem MDR v1/v2 headphones.

Works on Linux (BlueZ D-Bus discovery + AF_BLUETOOTH/BTPROTO_RFCOMM) and Windows 10/11
(AF_BLUETOOTH/BTPROTO_RFCOMM with SDP/channel probing). Never disturbs A2DP audio or
Spigen P10 BLE GATT connections.

Developed by Asmit Upadhyay.
"""
from __future__ import annotations

import re
import shutil
import socket
import subprocess
import threading
import time
from typing import Callable

import sony_mdr

try:
    import dbus
except Exception:
    dbus = None

BLUEZ = "org.bluez"
OBJECT_MANAGER = "org.freedesktop.DBus.ObjectManager"
DEVICE_IFACE = "org.bluez.Device1"


def _discover_linux_sony_candidates(hint_mac: str = "") -> list[tuple[str, str, list[str]]]:
    """Return list of (mac, name, uuids) for paired/connected Sony MDR devices via BlueZ."""
    if dbus is None:
        return []
    out: list[tuple[str, str, list[str]]] = []
    bus = None
    try:
        bus = dbus.SystemBus(private=True)
        mgr = dbus.Interface(bus.get_object(BLUEZ, "/"), OBJECT_MANAGER)
        objs = mgr.GetManagedObjects()
        for _path, ifaces in objs.items():
            dev = ifaces.get(DEVICE_IFACE)
            if not dev:
                continue
            mac = str(dev.get("Address", "")).upper()
            name = str(dev.get("Name") or dev.get("Alias") or "")
            uuids = [str(u).lower() for u in dev.get("UUIDs", [])]
            has_mdr = sony_mdr.MDR_V2_UUID in uuids or sony_mdr.MDR_V1_UUID in uuids
            connected = bool(dev.get("Connected", False))
            paired = bool(dev.get("Paired", False))
            if not (connected or paired):
                continue
            if has_mdr or sony_mdr.is_sony_device_name(name) or (hint_mac and mac == hint_mac.upper()):
                # Prefer connected + MDR UUID devices first
                out.append((mac, name, uuids))
    except Exception:
        return []
    finally:
        if bus is not None:
            try:
                bus.close()
            except Exception:
                pass
    out.sort(key=lambda item: (
        0 if (sony_mdr.MDR_V2_UUID in item[2] or sony_mdr.MDR_V1_UUID in item[2]) else 1,
        0 if (hint_mac and item[0] == hint_mac.upper()) else 1,
    ))
    return out


def _discover_windows_sony_candidates(hint_mac: str = "") -> list[tuple[str, str, list[str]]]:
    """Best-effort Windows paired Sony device discovery via PowerShell/PnP."""
    if not shutil.which("powershell") and not shutil.which("pwsh"):
        return []
    ps = shutil.which("powershell") or shutil.which("pwsh")
    cmd = [
        ps, "-NoProfile", "-NonInteractive", "-Command",
        "Get-PnpDevice -Class Bluetooth -ErrorAction SilentlyContinue | "
        "Select-Object Status,FriendlyName,InstanceId | ConvertTo-Json -Compress"
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, timeout=8, check=False)
        raw = (res.stdout or "").strip()
    except Exception:
        return []
    if not raw:
        return []
    try:
        import json
        data = json.loads(raw)
    except Exception:
        return []
    if isinstance(data, dict):
        data = [data]
    if not isinstance(data, list):
        return []
    out: list[tuple[str, str, list[str]]] = []
    seen: set[str] = set()
    for item in data:
        if not isinstance(item, dict):
            continue
        name = str(item.get("FriendlyName") or "")
        inst = str(item.get("InstanceId") or "")
        status = str(item.get("Status") or "")
        if not name and not inst:
            continue
        m = re.search(r"([0-9A-Fa-f]{12})(?:_C\d+)?$", inst)
        if not m:
            m = re.search(r"Dev_([0-9A-Fa-f]{12})", inst)
        if not m:
            continue
        mac = ":".join(m.group(1)[i:i+2] for i in range(0, 12, 2)).upper()
        if mac in seen:
            continue
        seen.add(mac)
        is_sony = sony_mdr.is_sony_device_name(name) or (hint_mac and mac == hint_mac.upper())
        if not is_sony:
            continue
        out.append((mac, name, []))
    out.sort(key=lambda item: (0 if (hint_mac and item[0] == hint_mac.upper()) else 1, item[1].lower()))
    return out


def _discover_sony_candidates(hint_mac: str = "") -> list[tuple[str, str, list[str]]]:
    cands = _discover_linux_sony_candidates(hint_mac)
    if cands:
        return cands
    if dbus is None:
        return _discover_windows_sony_candidates(hint_mac)
    return []


def _find_rfcomm_channel_sdp(mac: str, uuid: str) -> int | None:
    """Look up the RFCOMM channel for a service UUID via sdptool (if installed)."""
    sdptool = shutil.which("sdptool")
    if not sdptool:
        return None
    try:
        res = subprocess.run(
            [sdptool, "search", "--bdaddr", mac, uuid],
            capture_output=True,
            text=True,
            timeout=5,
            check=False,
        )
        m = re.search(r"Channel:\s*(\d+)", res.stdout or "")
        if m:
            ch = int(m.group(1))
            if 1 <= ch <= 30:
                return ch
    except Exception:
        pass
    return None


class SonyRfcommController:
    """Thread-safe RFCOMM SPP controller for Sony Sound Connect headphones."""

    def __init__(
        self,
        on_change: Callable[[sony_mdr.SonyState], None],
        hint_mac: str = "",
    ) -> None:
        self._on_change = on_change
        self._hint_mac = hint_mac.strip().upper()
        self._lock = threading.RLock()
        self._io_lock = threading.Lock()
        self._state = sony_mdr.SonyState()
        self._sock: socket.socket | None = None
        self._connecting_sock: socket.socket | None = None
        self._query_in_flight = False
        self._decoder = sony_mdr.MdrStreamDecoder()
        self._tx_seq = 0
        self._running = False
        self._manual_disconnect = False
        self._thread: threading.Thread | None = None
        self._connect_event = threading.Event()
        self._supported = hasattr(socket, "AF_BLUETOOTH") and hasattr(socket, "BTPROTO_RFCOMM")

    def set_hint_mac(self, mac: str) -> None:
        with self._lock:
            self._hint_mac = mac.strip().upper()

    def get_state(self) -> sony_mdr.SonyState:
        with self._lock:
            return self._state.clone()

    def _emit(self) -> None:
        snap = self.get_state()
        try:
            self._on_change(snap)
        except Exception:
            pass

    def _log(self, direction: str, data_type: int, payload: bytes) -> None:
        hex_p = " ".join(f"{b:02X}" for b in payload[:16])
        if len(payload) > 16:
            hex_p += " …"
        entry = f"{direction} dt=0x{data_type:02X} [{hex_p}]"
        with self._lock:
            self._state.tx_rx_log.append(entry)
            if len(self._state.tx_rx_log) > 24:
                self._state.tx_rx_log = self._state.tx_rx_log[-24:]

    def start(self) -> None:
        if not self._supported:
            with self._lock:
                self._state.status_text = "Bluetooth RFCOMM unavailable on this runtime"
            self._emit()
            return
        with self._lock:
            if self._running:
                return
            self._running = True
            self._manual_disconnect = False
            self._thread = threading.Thread(target=self._run_loop, name="sony-mdr", daemon=True)
            self._thread.start()
        self._connect_event.set()

    def reconnect_now(self, target_mac: str = "") -> None:
        if target_mac:
            self.set_hint_mac(target_mac)
        with self._lock:
            self._manual_disconnect = False
        self._close_socket()
        self._connect_event.set()

    def disconnect(self) -> None:
        with self._lock:
            self._manual_disconnect = True
            self._state.connected = False
            self._state.connecting = False
            self._state.status_text = "Disconnected"
        self._close_socket()
        self._emit()

    def close(self) -> None:
        with self._lock:
            self._running = False
            self._manual_disconnect = True
        self._close_socket()
        self._connect_event.set()

    def _close_socket(self) -> None:
        with self._lock:
            s = self._sock
            cs = self._connecting_sock
            self._sock = None
            self._connecting_sock = None
        for sock in (s, cs):
            if sock is not None:
                try:
                    sock.close()
                except Exception:
                    pass

    def _send_raw(self, data: bytes) -> bool:
        with self._io_lock:
            with self._lock:
                s = self._sock
            if s is None:
                return False
            try:
                s.sendall(data)
                return True
            except Exception:
                return False

    def send_command(self, data_type: int, payload: bytes) -> bool:
        with self._io_lock:
            with self._lock:
                if not self._state.connected or self._sock is None:
                    return False
                seq = self._tx_seq
                self._tx_seq ^= 1
                s = self._sock
            frame = sony_mdr.pack_frame(data_type, seq, payload)
            if s is None:
                return False
            try:
                s.sendall(frame)
            except Exception:
                return False
        self._log("TX", data_type, payload)
        return True

    def refresh_hardware(self) -> None:
        with self._lock:
            if not self._state.connected:
                self._connect_event.set()
                return
            if self._query_in_flight:
                return
            is_v1 = self._state.protocol_version == "v1"
        self._start_query_thread(v1=is_v1)

    def _start_query_thread(self, v1: bool = False) -> None:
        with self._lock:
            if self._query_in_flight:
                return
            self._query_in_flight = True

        def runner() -> None:
            try:
                self._query_all(v1=v1)
            finally:
                with self._lock:
                    self._query_in_flight = False

        threading.Thread(target=runner, name="sony-query", daemon=True).start()

    def _query_all(self, v1: bool = False) -> None:
        cmds: list[tuple[int, bytes]] = [
            sony_mdr.cmd_get_protocol_info(),
            sony_mdr.cmd_get_device_info(sony_mdr.DEV_INFO_MODEL_NAME),
            sony_mdr.cmd_get_device_info(sony_mdr.DEV_INFO_FW_VERSION),
            sony_mdr.cmd_get_power_status(sony_mdr.POWER_INQ_BATTERY, v1=v1),
            sony_mdr.cmd_get_power_status(sony_mdr.POWER_INQ_LR_BATTERY, v1=v1),
        ]
        if not v1:
            cmds.extend([
                sony_mdr.cmd_get_power_status(sony_mdr.POWER_INQ_CRADLE_BATTERY),
                sony_mdr.cmd_get_power_param(sony_mdr.POWER_INQ_AUTO_POWER_OFF),
                sony_mdr.cmd_get_common_status(sony_mdr.COMMON_INQ_AUDIO_CODEC),
                sony_mdr.cmd_get_ncasm_param(sony_mdr.NCASM_INQ_DUAL_ASM_SEAMLESS),
                sony_mdr.cmd_get_ncasm_param(sony_mdr.NCASM_INQ_NC_MODE_ASM_SEAMLESS),
                sony_mdr.cmd_get_eq_param(sony_mdr.EQ_INQ_PRESET_EQ),
                sony_mdr.cmd_get_eq_param(sony_mdr.EQ_INQ_EBB),
                sony_mdr.cmd_get_audio_param(sony_mdr.AUDIO_INQ_CONNECTION_MODE),
                sony_mdr.cmd_get_audio_param(sony_mdr.AUDIO_INQ_UPSCALING),
                sony_mdr.cmd_get_system_param(sony_mdr.SYS_INQ_SMART_TALKING_1),
                sony_mdr.cmd_get_system_param(sony_mdr.SYS_INQ_WEARING_DETECTION),
                sony_mdr.cmd_get_voice_guidance(),
            ])
        else:
            cmds.extend([
                sony_mdr.cmd_get_ncasm_param(sony_mdr.NCASM_INQ_NC_ON_OFF_ASM_SEAMLESS),
                sony_mdr.cmd_get_eq_param(sony_mdr.EQ_INQ_PRESET_EQ),
                sony_mdr.cmd_get_eq_param(sony_mdr.EQ_INQ_EBB),
                sony_mdr.cmd_get_audio_param(sony_mdr.AUDIO_INQ_CONNECTION_MODE),
            ])
        for dt, pl in cmds:
            if not self.send_command(dt, pl):
                break
            time.sleep(0.06)

    # ── High-level Control Methods ───────────────────────────────────────────
    def set_anc(self, mode: str, asm_level: int | None = None, asm_voice: bool | None = None) -> None:
        with self._lock:
            lvl = self._state.asm_level if asm_level is None else max(0, min(20, int(asm_level)))
            voice = self._state.asm_voice if asm_voice is None else bool(asm_voice)
            inq = self._state.nc_asm_type
            self._state.anc_mode = mode
            self._state.asm_level = lvl
            self._state.asm_voice = voice
        dt, pl = sony_mdr.cmd_set_ncasm(mode, lvl, voice, inq_type=inq)
        self.send_command(dt, pl)
        self._emit()

    def set_eq_preset(self, preset_id: int, bands: list[int] | None = None) -> None:
        with self._lock:
            self._state.eq_preset_id = preset_id
            if bands:
                self._state.eq_bands = list(bands)
        dt, pl = sony_mdr.cmd_set_eq_preset(preset_id, bands)
        self.send_command(dt, pl)
        self._emit()

    def set_clear_bass(self, level: int) -> None:
        lv = max(-10, min(10, int(level)))
        with self._lock:
            self._state.clear_bass = lv
        dt, pl = sony_mdr.cmd_set_clear_bass(lv)
        self.send_command(dt, pl)
        self._emit()

    def set_dsee(self, enabled: bool) -> None:
        with self._lock:
            self._state.dsee_enabled = bool(enabled)
        dt, pl = sony_mdr.cmd_set_dsee(bool(enabled))
        self.send_command(dt, pl)
        self._emit()

    def set_speak_to_chat(self, enabled: bool) -> None:
        with self._lock:
            self._state.speak_to_chat = bool(enabled)
            inq = self._state.speak_to_chat_type
        dt, pl = sony_mdr.cmd_set_speak_to_chat(bool(enabled), inq_type=inq)
        self.send_command(dt, pl)
        self._emit()

    def set_wearing_detection(self, enabled: bool) -> None:
        with self._lock:
            self._state.wearing_detection = bool(enabled)
        dt, pl = sony_mdr.cmd_set_wearing_detection(bool(enabled))
        self.send_command(dt, pl)
        self._emit()

    def set_auto_power_off(self, minutes: int) -> None:
        with self._lock:
            self._state.auto_power_off = int(minutes)
        dt, pl = sony_mdr.cmd_set_auto_power_off(int(minutes))
        self.send_command(dt, pl)
        self._emit()

    def set_connection_mode(self, mode: int) -> None:
        m = max(0, min(2, int(mode)))
        with self._lock:
            self._state.connection_mode = m
        dt, pl = sony_mdr.cmd_set_connection_mode(m)
        self.send_command(dt, pl)
        self._emit()

    def set_voice_guidance(self, enabled: bool) -> None:
        with self._lock:
            self._state.voice_guidance = bool(enabled)
        dt, pl = sony_mdr.cmd_set_voice_guidance(bool(enabled))
        self.send_command(dt, pl)
        self._emit()

    def playback(self, verb: str) -> None:
        mapping = {
            "play": sony_mdr.PLAY_CTRL_PLAY,
            "pause": sony_mdr.PLAY_CTRL_PAUSE,
            "next": sony_mdr.PLAY_CTRL_NEXT,
            "previous": sony_mdr.PLAY_CTRL_PREV,
            "stop": sony_mdr.PLAY_CTRL_STOP,
        }
        ctrl = mapping.get(verb.lower())
        if ctrl is not None:
            dt, pl = sony_mdr.cmd_playback(ctrl)
            self.send_command(dt, pl)

    def power_off(self) -> None:
        with self._lock:
            v1 = self._state.protocol_version == "v1"
        dt, pl = sony_mdr.cmd_power_off(v1=v1)
        self.send_command(dt, pl)

    # ── Background Connect & Receive Loop ────────────────────────────────────
    def _try_connect_device(self, mac: str, name: str, uuids: list[str]) -> bool:
        order: list[tuple[str, str]] = []
        if sony_mdr.MDR_V2_UUID in uuids:
            order.append(("v2", sony_mdr.MDR_V2_UUID))
        if sony_mdr.MDR_V1_UUID in uuids:
            order.append(("v1", sony_mdr.MDR_V1_UUID))
        if not order:
            order = list(sony_mdr.MDR_UUIDS)

        for ver, uuid in order:
            if not self._running or self._manual_disconnect:
                return False
            channels: list[int] = []
            sdp_ch = _find_rfcomm_channel_sdp(mac, uuid)
            if sdp_ch:
                channels.append(sdp_ch)
            # Common fallback RFCOMM channels for Sony MDR if SDP lookup unavailable
            for fallback in (1, 2, 3, 4, 8, 9, 10, 12, 16):
                if fallback not in channels:
                    channels.append(fallback)
            for ch in channels[:3]:
                if not self._running or self._manual_disconnect:
                    return False
                sock = None
                try:
                    sock = socket.socket(socket.AF_BLUETOOTH, socket.SOCK_STREAM, socket.BTPROTO_RFCOMM)
                    with self._lock:
                        self._connecting_sock = sock
                    sock.settimeout(4.0)
                    sock.connect((mac, ch))
                    sock.settimeout(1.5)
                    with self._lock:
                        self._connecting_sock = None
                        self._sock = sock
                        self._decoder.reset()
                        self._tx_seq = 0
                        self._state.connected = True
                        self._state.connecting = False
                        self._state.mac = mac
                        self._state.name = name or self._state.name or "Sony Headphones"
                        self._state.protocol_version = ver
                        self._state.status_text = f"Connected ({ver.upper()} RFCOMM ch {ch})"
                    self._emit()
                    return True
                except Exception:
                    with self._lock:
                        if self._connecting_sock is sock:
                            self._connecting_sock = None
                    if sock is not None:
                        try:
                            sock.close()
                        except Exception:
                            pass
        with self._lock:
            if self._connecting_sock is not None and self._sock is None:
                # stale connecting socket ref (should not happen, but keep state clean)
                cs = self._connecting_sock
                self._connecting_sock = None
                try:
                    cs.close()
                except Exception:
                    pass
        return False

    def _run_loop(self) -> None:
        while self._running:
            self._connect_event.wait(timeout=8.0)
            self._connect_event.clear()
            if not self._running or self._manual_disconnect:
                continue

            candidates = _discover_sony_candidates(self._hint_mac)
            if not candidates and self._hint_mac:
                candidates = [(self._hint_mac, "", [])]
            if not candidates:
                with self._lock:
                    if not self._state.connected:
                        self._state.status_text = "No Sony MDR headphones paired/found (pair in OS Bluetooth first)"
                self._emit()
                continue

            with self._lock:
                self._state.connecting = True
                self._state.status_text = f"Connecting to {candidates[0][1] or candidates[0][0]}…"
            self._emit()

            connected = False
            for mac, name, uuids in candidates:
                if self._try_connect_device(mac, name, uuids):
                    connected = True
                    break

            if not connected:
                with self._lock:
                    self._state.connecting = False
                    if not self._manual_disconnect:
                        self._state.status_text = "Sony RFCOMM unavailable (retry in 8s)"
                self._emit()
                continue

            # Connected! Query device state and enter read loop.
            with self._lock:
                is_v1 = self._state.protocol_version == "v1"
            self._start_query_thread(v1=is_v1)

            while self._running and not self._manual_disconnect:
                with self._lock:
                    sock = self._sock
                if sock is None:
                    break
                try:
                    chunk = sock.recv(4096)
                    if not chunk:
                        break
                except socket.timeout:
                    continue
                except Exception:
                    break
                frames = self._decoder.feed(chunk)
                changed = False
                for fr in frames:
                    if fr.data_type in (sony_mdr.DT_DATA_MDR, sony_mdr.DT_DATA_MDR_NO2):
                        # Acknowledge every data frame with toggled seq_no
                        self._send_raw(sony_mdr.pack_ack(fr.seq_no ^ 1))
                        self._log("RX", fr.data_type, fr.payload)
                        with self._lock:
                            if sony_mdr.apply_frame(self._state, fr):
                                changed = True
                if changed:
                    self._emit()

            self._close_socket()
            with self._lock:
                self._state.connected = False
                self._state.connecting = False
                if not self._manual_disconnect:
                    self._state.status_text = "Sony disconnected — retrying…"
            self._emit()
