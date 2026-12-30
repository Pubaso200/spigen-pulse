"""Real BlueZ D-Bus BLE GATT & JieLi RCSP controller for Spigen SA-HP P10 (Linux).

Protocol details match the open-source MIT-licensed Spigen-Audio-CTRL-Linux /
Spigen-audio-ctrl implementations verified live against SA-HP P10 firmware JL00.
Developed by Asmit Upadhyay.
"""
from __future__ import annotations

import threading
import time
from concurrent.futures import ThreadPoolExecutor
from typing import Callable

import dbus
from gi.repository import GLib

# Re-export pure-Python RCSP protocol & models for full backwards compatibility
from rcsp import (
    ANC_BY_KEY,
    ANC_MODES,
    HW_EQ_FREQS,
    HW_EQ_LABELS,
    HW_EQ_PRESETS,
    HW_EQ_Q,
    KEY_FUNCTIONS,
    P10_OUI,
    REMAP_ROWS,
    SLEEP_OFF,
    AncModeDef,
    BleState,
    RcspStreamParser,
    RemapRow,
    apply_rcsp_frame,
    encode_anc,
    encode_custom_read,
    encode_gaming,
    encode_hw_balance,
    encode_hw_eq,
    encode_key_map,
    encode_sleep_timer,
    find_anc_key,
    pack_rcsp,
    parse_adv_payload,
    uuid_short,
)

__all__ = [
    "ANC_BY_KEY",
    "ANC_MODES",
    "HW_EQ_FREQS",
    "HW_EQ_LABELS",
    "HW_EQ_PRESETS",
    "HW_EQ_Q",
    "KEY_FUNCTIONS",
    "P10_OUI",
    "REMAP_ROWS",
    "SLEEP_OFF",
    "AncModeDef",
    "BleState",
    "RcspStreamParser",
    "RemapRow",
    "SpigenBleController",
    "apply_rcsp_frame",
    "encode_anc",
    "encode_custom_read",
    "encode_gaming",
    "encode_hw_balance",
    "encode_hw_eq",
    "encode_key_map",
    "encode_sleep_timer",
    "find_anc_key",
    "pack_rcsp",
    "parse_adv_payload",
    "uuid_short",
]

BLUEZ = "org.bluez"
OBJECT_MANAGER = "org.freedesktop.DBus.ObjectManager"
PROPERTIES = "org.freedesktop.DBus.Properties"
ADAPTER = "org.bluez.Adapter1"
DEVICE = "org.bluez.Device1"
CHARACTERISTIC = "org.bluez.GattCharacteristic1"
BATTERY = "org.bluez.Battery1"


class SpigenBleController:
    """Event-driven BLE GATT controller for SA-HP P10 hardware features (BlueZ)."""

    def __init__(self, on_change: Callable[[BleState], None], hint_mac: str = "") -> None:
        self.state = BleState()
        self._on_change = on_change
        self._hint_mac = hint_mac.strip().upper()
        # Main-thread D-Bus connection (signals & teardown only).
        self.bus = dbus.SystemBus()
        # Dedicated private D-Bus connection created lazily on the worker thread
        # so libdbus connections are never shared across threads.
        self._wbus: dbus.SystemBus | None = None
        self._wmanager = None
        self.executor = ThreadPoolExecutor(max_workers=1, thread_name_prefix="spigen-ble")
        self._parser = RcspStreamParser()
        self._state_lock = threading.RLock()
        self._write_path: str | None = None
        self._write_type = "command"
        self._notify_paths: set[str] = set()
        self._device_path: str | None = None
        self._sn = 1
        self._closing = False
        self._reconnect_id: int | None = None
        self._manual_disconnect = False
        self._connect_started_at = 0.0

        self._signal_match = self.bus.add_signal_receiver(
            self._on_props_changed,
            signal_name="PropertiesChanged",
            dbus_interface=PROPERTIES,
            path_keyword="path",
        )

    def _worker_bus(self) -> dbus.SystemBus:
        if self._wbus is None:
            self._wbus = dbus.SystemBus(private=True)
            self._wmanager = dbus.Interface(self._wbus.get_object(BLUEZ, "/"), OBJECT_MANAGER)
        return self._wbus

    def _next_sn(self) -> int:
        with self._state_lock:
            self._sn = (self._sn + 1) % 255
            if self._sn == 0:
                self._sn = 1
            return self._sn

    def _snapshot(self) -> BleState:
        with self._state_lock:
            return self.state.clone()

    def _emit(self) -> None:
        if not self._closing:
            snap = self._snapshot()
            GLib.idle_add(self._on_change_safe, snap)

    def _on_change_safe(self, snap: BleState) -> bool:
        if self._closing:
            return False
        try:
            self._on_change(snap)
        except Exception:
            pass
        return False

    def _log(self, tag: str, msg: str) -> None:
        line = f"[{tag}] {msg}"
        with self._state_lock:
            self.state.tx_rx_log.append(line)
            if len(self.state.tx_rx_log) > 24:
                del self.state.tx_rx_log[:-24]

    def _cancel_reconnect(self) -> None:
        if self._reconnect_id is not None:
            GLib.source_remove(self._reconnect_id)
            self._reconnect_id = None

    def _schedule_reconnect(self, delay_sec: int = 4) -> None:
        def schedule() -> bool:
            if not self._manual_disconnect and not self._closing and self._reconnect_id is None:
                self._reconnect_id = GLib.timeout_add_seconds(delay_sec, self._auto_reconnect)
            return False

        GLib.idle_add(schedule)

    def start(self) -> None:
        self._manual_disconnect = False
        self._cancel_reconnect()
        with self._state_lock:
            if self.state.connected or self.state.connecting:
                return
            self.state.connecting = True
            self.state.status_text = "Connecting BLE…"
            self._connect_started_at = time.monotonic()
        self._emit()
        self.executor.submit(self._connect_worker)

    def reconnect_now(self) -> None:
        self._manual_disconnect = False
        self._cancel_reconnect()
        with self._state_lock:
            if self.state.connected:
                return
            # Allow manual Refresh to recover if a previous connect hung > 12s
            if self.state.connecting and (time.monotonic() - self._connect_started_at) < 12.0:
                return
            self.state.connecting = False
        self.start()

    def disconnect(self) -> None:
        self._manual_disconnect = True
        self._cancel_reconnect()
        with self._state_lock:
            dev_path = self._device_path
            self._device_path = None
            self._write_path = None
            self._notify_paths.clear()
            self._parser.reset()
            self.state.connected = False
            self.state.connecting = False
            self.state.status_text = "BLE Disconnected"
        self._log("BLE", "Disconnected by user")
        self._emit()
        if dev_path and not self._closing:
            self.executor.submit(self._disconnect_worker, dev_path)

    def _disconnect_worker(self, dev_path: str) -> None:
        try:
            wbus = self._worker_bus()
            dbus.Interface(wbus.get_object(BLUEZ, dev_path), DEVICE).Disconnect()
        except Exception:
            pass

    def _objects(self):
        self._worker_bus()
        return self._wmanager.GetManagedObjects()

    @staticmethod
    def _uuid_short(uuid: str, short: str) -> bool:
        return uuid_short(uuid, short)

    def _candidates(self, objects) -> list[tuple[str, dict]]:
        found = []
        for path, ifaces in objects.items():
            d = ifaces.get(DEVICE)
            if not d:
                continue
            addr = str(d.get("Address", "")).upper()
            name = str(d.get("Name") or d.get("Alias") or "").upper()
            uuids = {str(u).lower() for u in d.get("UUIDs", [])}
            has_gatt = any(
                str(cp).startswith(str(path) + "/")
                and (c := ci.get(CHARACTERISTIC))
                and (uuid_short(str(c.get("UUID", "")), "ae01") or uuid_short(str(c.get("UUID", "")), "0001"))
                for cp, ci in objects.items()
            )
            # Skip Classic-only BR/EDR A2DP audio endpoints (they have no RCSP GATT)
            # unless they actually expose the RCSP GATT characteristic or match hint_mac.
            is_classic_audio = (
                "0000110b-0000-1000-8000-00805f9b34fb" in uuids
                and not name.endswith("-APP")
                and not has_gatt
                and not (self._hint_mac and addr == self._hint_mac)
            )
            if is_classic_audio:
                continue
            if (
                (self._hint_mac and addr == self._hint_mac)
                or "SPIGEN" in name
                or "SA-HP" in name
                or "P10" in name
                or addr.startswith(P10_OUI)
            ):
                found.append((str(path), d))

        def rank(item: tuple[str, dict]) -> tuple[int, int, int, int]:
            path, d = item
            addr = str(d.get("Address", "")).upper()
            name = str(d.get("Name") or d.get("Alias") or "").upper()
            has_gatt = any(
                str(cp).startswith(path + "/")
                and (c := ci.get(CHARACTERISTIC))
                and (uuid_short(str(c.get("UUID", "")), "ae01") or uuid_short(str(c.get("UUID", "")), "0001"))
                for cp, ci in objects.items()
            )
            return (
                1 if has_gatt else 0,
                1 if (self._hint_mac and addr == self._hint_mac) else 0,
                1 if name.endswith("-APP") else 0,
                1 if bool(d.get("Connected")) else 0,
            )

        return sorted(found, key=rank, reverse=True)

    def _scan_le(self, adapter_path: str) -> None:
        wbus = self._worker_bus()
        adapter = dbus.Interface(wbus.get_object(BLUEZ, adapter_path), ADAPTER)
        started = False
        try:
            adapter.SetDiscoveryFilter({"Transport": dbus.String("le")})
            try:
                adapter.StartDiscovery()
                started = True
            except dbus.DBusException as e:
                if "InProgress" not in e.get_dbus_name():
                    raise
            deadline = time.monotonic() + 7.5
            while time.monotonic() < deadline and not self._closing and not self._manual_disconnect:
                time.sleep(0.35)
                objs = self._objects()
                if any(
                    (self._hint_mac and str(d.get("Address", "")).upper() == self._hint_mac)
                    or str(d.get("Name") or d.get("Alias") or "").upper().endswith("-APP")
                    for _p, d in self._candidates(objs)
                ):
                    break
        except Exception as e:
            self._log("BLE", f"LE scan note: {e}")
        finally:
            if started:
                try:
                    adapter.StopDiscovery()
                except Exception:
                    pass

    def _try_attach(self, path: str, props_dict: dict) -> bool:
        try:
            if self._closing or self._manual_disconnect:
                return False
            wbus = self._worker_bus()
            dev = dbus.Interface(wbus.get_object(BLUEZ, path), DEVICE)
            props = dbus.Interface(wbus.get_object(BLUEZ, path), PROPERTIES)
            addr = str(props_dict.get("Address", "")).upper()
            was_conn = bool(props.Get(DEVICE, "Connected"))
            if not was_conn:
                try:
                    dev.Connect()
                except dbus.DBusException as e:
                    if "AlreadyConnected" not in e.get_dbus_name():
                        raise
            timeout = 3.0 if was_conn else 10.0
            deadline = time.monotonic() + timeout
            while time.monotonic() < deadline:
                if self._closing or self._manual_disconnect:
                    return False
                if bool(props.Get(DEVICE, "ServicesResolved")):
                    break
                time.sleep(0.2)
            else:
                return False

            objs = self._objects()
            w_path = None
            w_uuid = ""
            w_type = "command"
            n_paths: list[tuple[str, str]] = []
            bat_path = None
            for cp, ci in objs.items():
                cps = str(cp)
                if not cps.startswith(path + "/"):
                    continue
                ch = ci.get(CHARACTERISTIC)
                if not ch:
                    continue
                u = str(ch.get("UUID", "")).lower()
                fl = {str(f) for f in ch.get("Flags", [])}
                if (uuid_short(u, "ae01") or uuid_short(u, "0001")) and (fl & {"write", "write-without-response"}):
                    w_path = cps
                    w_uuid = u
                    w_type = "command" if "write-without-response" in fl else "request"
                if (uuid_short(u, "ae02") or uuid_short(u, "0002")) and ("notify" in fl):
                    n_paths.append((cps, u))
                if uuid_short(u, "2a19"):
                    bat_path = cps

            if not w_path or self._closing or self._manual_disconnect:
                return False

            started_notify: set[str] = set()
            for np, _u in n_paths:
                try:
                    dbus.Interface(wbus.get_object(BLUEZ, np), CHARACTERISTIC).StartNotify()
                    started_notify.add(np)
                except dbus.DBusException as e:
                    if "AlreadyNotifying" in e.get_dbus_name():
                        started_notify.add(np)
                    else:
                        self._log("BLE", f"Notify err: {e}")

            bat_val = None
            if bat_path:
                try:
                    val = dbus.Interface(wbus.get_object(BLUEZ, bat_path), CHARACTERISTIC).ReadValue({})
                    if val:
                        bat_val = int(val[0])
                except Exception:
                    pass

            with self._state_lock:
                self._device_path = path
                self._write_path = w_path
                self._write_type = w_type
                self._notify_paths = started_notify
                self._parser.reset()
                self.state.ble_mac = addr
                self.state.ble_path = path
                self.state.write_uuid = w_uuid
                self.state.notify_uuid = n_paths[0][1] if n_paths else ""
                if bat_val is not None:
                    self.state.battery = bat_val
            return True
        except Exception as e:
            self._log("BLE", f"Skip {path.rsplit('/', 1)[-1]}: {e}")
            return False

    def _connect_worker(self) -> None:
        try:
            if self._closing or self._manual_disconnect:
                with self._state_lock:
                    self.state.connecting = False
                return
            objs = self._objects()
            adapter_path = next((str(p) for p, i in objs.items() if ADAPTER in i), None)
            if not adapter_path:
                raise RuntimeError("No Bluetooth adapter")

            attached = False
            for p, d in self._candidates(objs):
                if self._closing or self._manual_disconnect:
                    break
                if self._try_attach(p, d):
                    attached = True
                    break

            if not attached and not self._closing and not self._manual_disconnect:
                self._log("BLE", "Scanning LE for P10 control service…")
                self._scan_le(adapter_path)
                objs = self._objects()
                for p, d in self._candidates(objs):
                    if self._closing or self._manual_disconnect:
                        break
                    if self._try_attach(p, d):
                        attached = True
                        break

            if not attached:
                with self._state_lock:
                    self.state.connected = False
                    self.state.connecting = False
                    self.state.status_text = (
                        "BLE not advertising (close phone app & retry)"
                        if not self._manual_disconnect
                        else "BLE Disconnected"
                    )
                self._emit()
                if not self._manual_disconnect and not self._closing:
                    self._schedule_reconnect(6)
                return

            with self._state_lock:
                self.state.connected = True
                self.state.connecting = False
                self.state.status_text = "BLE Ready"
                mac = self.state.ble_mac
            self._log("OK", f"Attached {mac}")
            self._emit()
            time.sleep(0.15)
            self._query_all_worker()
        except Exception as e:
            with self._state_lock:
                self.state.connected = False
                self.state.connecting = False
                self.state.status_text = "BLE error"
            self._log("ERR", str(e))
            self._emit()
            if not self._manual_disconnect and not self._closing:
                self._schedule_reconnect(6)

    def _mark_disconnected(self, reason: str, schedule_retry: bool = True) -> None:
        with self._state_lock:
            self.state.connected = False
            self.state.connecting = False
            self._device_path = None
            self._write_path = None
            self._notify_paths.clear()
            self._parser.reset()
            self.state.status_text = reason
        self._log("BLE", reason)
        self._emit()
        if schedule_retry and not self._manual_disconnect and not self._closing:
            self._schedule_reconnect(4)

    def _write(self, pkt: bytes, label: str = "") -> bool:
        with self._state_lock:
            if not self.state.connected or not self._write_path:
                return False
            w_path = self._write_path
            w_type = self._write_type
        try:
            wbus = self._worker_bus()
            ch = dbus.Interface(wbus.get_object(BLUEZ, w_path), CHARACTERISTIC)
            ch.WriteValue(dbus.ByteArray(pkt), {"type": dbus.String(w_type)})
            self._log("TX", f"{label + ' ' if label else ''}{pkt.hex().upper()}")
            return True
        except dbus.DBusException as e:
            name = e.get_dbus_name() or ""
            self._log("ERR", f"Write failed: {e}")
            if any(tok in name for tok in ("NotConnected", "UnknownObject", "ServiceUnknown", "Failed", "NoReply")):
                self._mark_disconnected("BLE Disconnected")
            return False
        except Exception as e:
            self._log("ERR", f"Write failed: {e}")
            return False

    def _query_all_worker(self) -> None:
        self._write(pack_rcsp(0xC1, b"\xff\xff\xff\xff", self._next_sn()), "ADV")
        time.sleep(0.12)
        self._write(encode_custom_read(23, self._next_sn()), "ANC?")
        time.sleep(0.12)
        self._write(encode_custom_read(32, self._next_sn()), "EQ?")
        time.sleep(0.12)
        self._write(encode_custom_read(20, self._next_sn()), "SLP?")

    def refresh_hardware(self) -> None:
        with self._state_lock:
            conn = self.state.connected
        if not conn:
            self.reconnect_now()
        else:
            self.executor.submit(self._query_all_worker)

    def _on_props_changed(self, iface: str, changed, _inv, path: str) -> None:
        ps = str(path)
        with self._state_lock:
            dev_path = self._device_path
            is_notify = ps in self._notify_paths

        if iface == DEVICE and ps == dev_path and "Connected" in changed:
            if not bool(changed["Connected"]):
                self._mark_disconnected("BLE Disconnected")
            return

        if iface != CHARACTERISTIC or not is_notify or "Value" not in changed:
            return
        raw = bytes(changed["Value"])
        self._log("RX", raw.hex().upper())
        dirty = False
        with self._state_lock:
            for _flags, opcode, status, _sn, payload in self._parser.push(raw):
                dirty |= apply_rcsp_frame(self.state, opcode, status, payload)
        if dirty:
            self._emit()

    def _auto_reconnect(self) -> bool:
        self._reconnect_id = None
        if not self._manual_disconnect and not self._closing and not self.state.connected:
            self.start()
        return False

    # ── Hardware Commands ────────────────────────────────────────────────────

    def set_anc(self, key: str, level: int | None = None) -> None:
        m = ANC_BY_KEY.get(key)
        if not m:
            return
        with self._state_lock:
            lvl = self.state.anc_level if level is None else max(0, min(2, int(level)))
            send_lvl = lvl if m.has_levels else m.fixed_level
            self.state.anc_key = m.key
            self.state.anc_mode_raw = m.mode
            self.state.anc_scene_raw = m.scene
            if m.has_levels:
                self.state.anc_level = lvl
        self._emit()
        self.executor.submit(self._write, encode_anc(m.mode, m.scene, send_lvl, self._next_sn()), f"ANC:{m.key}/{send_lvl}")

    def set_gaming(self, enabled: bool) -> None:
        with self._state_lock:
            self.state.gaming_mode = enabled
        self._emit()
        self.executor.submit(self._write, encode_gaming(enabled, self._next_sn()), f"GAME:{int(enabled)}")

    def set_hw_eq(self, gains: list[float], master: float = 0.0) -> None:
        if len(gains) != 10:
            raise ValueError("Need 10 EQ bands")
        clean = [max(-8.0, min(8.0, float(g))) for g in gains]
        with self._state_lock:
            self.state.eq_gains = clean
            self.state.eq_master = master
        self._emit()
        self.executor.submit(self._write, encode_hw_eq(clean, master, 126, self._next_sn()), "EQ")

    def set_sleep_timer(self, minutes: int) -> None:
        with self._state_lock:
            self.state.sleep_minutes = minutes
        self._emit()
        self.executor.submit(self._write, encode_sleep_timer(minutes, self._next_sn()), f"SLP:{minutes}")

    def set_key_mapping(self, key_num: int, action: int, fn: int) -> None:
        with self._state_lock:
            self.state.key_map[(key_num, action)] = fn
        self._emit()
        self.executor.submit(self._write, encode_key_map(key_num, action, fn, self._next_sn()), f"KEY:{key_num}/{action}->{fn}")

    def close(self) -> None:
        self._closing = True
        self._manual_disconnect = True
        self._cancel_reconnect()
        try:
            self._signal_match.remove()
        except Exception:
            pass
        with self._state_lock:
            n_paths = tuple(self._notify_paths)
            self._notify_paths.clear()
        for np in n_paths:
            try:
                dbus.Interface(self.bus.get_object(BLUEZ, np), CHARACTERISTIC).StopNotify()
            except Exception:
                pass
        self.executor.shutdown(wait=False, cancel_futures=True)
