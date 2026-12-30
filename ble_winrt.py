"""Cross-platform / Windows WinRT BLE GATT controller for Spigen SA-HP P10.

Uses `bleak` (WinRT on Windows 10/11, BlueZ on Linux, CoreBluetooth on macOS)
and shares the pure-Python RCSP protocol from `rcsp.py`.
Developed by Asmit Upadhyay.
"""
from __future__ import annotations

import asyncio
import threading
from typing import Callable

from rcsp import (
    ANC_BY_KEY,
    P10_OUI,
    BleState,
    RcspStreamParser,
    apply_rcsp_frame,
    encode_anc,
    encode_custom_read,
    encode_gaming,
    encode_hw_eq,
    encode_key_map,
    encode_sleep_timer,
    pack_rcsp,
    uuid_short,
)

try:
    from bleak import BleakClient, BleakScanner
except Exception:
    BleakClient = None
    BleakScanner = None


class BleakSpigenController:
    """Asyncio-backed BLE GATT controller powered by bleak (Windows WinRT native)."""

    def __init__(self, on_change: Callable[[BleState], None], hint_mac: str = "") -> None:
        self.state = BleState()
        self._on_change = on_change
        self._hint_mac = hint_mac.strip().upper()
        self._state_lock = threading.RLock()
        self._parser = RcspStreamParser()
        self._sn = 1
        self._closing = False
        self._manual_disconnect = False
        self._loop: asyncio.AbstractEventLoop | None = None
        self._thread: threading.Thread | None = None
        self._client = None
        self._write_char: str | None = None
        self._write_response = False
        self._connect_gen = 0
        self._retry_handle: asyncio.TimerHandle | None = None

    def _next_sn(self) -> int:
        with self._state_lock:
            self._sn = (self._sn + 1) % 255
            if self._sn == 0:
                self._sn = 1
            return self._sn

    def _emit(self) -> None:
        if self._closing:
            return
        with self._state_lock:
            snap = self.state.clone()
        try:
            self._on_change(snap)
        except Exception:
            pass

    def _log(self, tag: str, msg: str) -> None:
        with self._state_lock:
            self.state.tx_rx_log.append(f"[{tag}] {msg}")
            if len(self.state.tx_rx_log) > 24:
                del self.state.tx_rx_log[:-24]

    def _ensure_loop(self) -> asyncio.AbstractEventLoop:
        if self._loop is not None and self._thread is not None and self._thread.is_alive():
            return self._loop
        ready = threading.Event()

        def runner() -> None:
            loop = asyncio.new_event_loop()
            asyncio.set_event_loop(loop)
            self._loop = loop
            ready.set()
            loop.run_forever()
            loop.close()

        self._thread = threading.Thread(target=runner, name="spigen-ble-bleak", daemon=True)
        self._thread.start()
        ready.wait(timeout=2.0)
        assert self._loop is not None
        return self._loop

    def _is_current_locked(self, gen: int) -> bool:
        return not self._closing and not self._manual_disconnect and gen == self._connect_gen

    def _begin_connect(self, *, force: bool) -> None:
        if BleakScanner is None or BleakClient is None:
            with self._state_lock:
                self._manual_disconnect = False
                self._connect_gen += 1
                self.state.connected = False
                self.state.connecting = False
                self.state.status_text = "Install bleak for BLE control"
            self._log("BLE", "Python package 'bleak' not installed")
            self._emit()
            return
        with self._state_lock:
            self._manual_disconnect = False
            if self.state.connected:
                return
            if self.state.connecting and not force:
                return
            self._connect_gen += 1
            gen = self._connect_gen
            self.state.connecting = True
            self.state.status_text = "Scanning BLE…"
        self._emit()
        loop = self._ensure_loop()
        asyncio.run_coroutine_threadsafe(self._connect_loop(gen), loop)

    def start(self) -> None:
        self._begin_connect(force=False)

    def reconnect_now(self) -> None:
        self._begin_connect(force=True)

    def disconnect(self) -> None:
        with self._state_lock:
            self._manual_disconnect = True
            self._connect_gen += 1
            client = self._client
            self._client = None
            self._write_char = None
            self._write_response = False
            self.state.connected = False
            self.state.connecting = False
            self.state.status_text = "BLE Disconnected"
            self._parser.reset()
        self._log("BLE", "Disconnected by user")
        self._emit()
        self._disconnect_client(client)

    def _disconnect_client(self, client) -> None:
        loop = self._loop
        if client is None or loop is None or not loop.is_running():
            return
        try:
            asyncio.run_coroutine_threadsafe(self._disconnect_client_async(client), loop)
        except RuntimeError:
            pass

    async def _disconnect_client_async(self, client) -> None:
        if client is None:
            return
        try:
            await client.disconnect()
        except Exception:
            pass

    def _schedule_retry(self, delay: float, gen: int) -> None:
        loop = self._loop
        if loop is None or not loop.is_running():
            return
        try:
            loop.call_soon_threadsafe(self._arm_retry, delay, gen)
        except RuntimeError:
            pass

    def _arm_retry(self, delay: float, gen: int) -> None:
        with self._state_lock:
            if not self._is_current_locked(gen):
                return
        if self._retry_handle is not None:
            self._retry_handle.cancel()
        self._retry_handle = self._loop.call_later(delay, self._retry_fire, gen)

    def _retry_fire(self, gen: int) -> None:
        self._retry_handle = None
        with self._state_lock:
            if not self._is_current_locked(gen):
                return
            if self.state.connected or self.state.connecting:
                return
        self._begin_connect(force=False)

    def _is_candidate(self, addr: str, name: str) -> bool:
        a = addr.upper()
        n = name.upper()
        return bool(
            (self._hint_mac and a == self._hint_mac)
            or "SA-HP" in n
            or "SPIGEN" in n
            or "P10" in n
            or a.startswith(P10_OUI)
        )

    def _on_notify(self, _sender, data: bytearray) -> None:
        raw = bytes(data)
        self._log("RX", raw.hex().upper())
        dirty = False
        with self._state_lock:
            for _flags, opcode, status, _sn, payload in self._parser.push(raw):
                dirty |= apply_rcsp_frame(self.state, opcode, status, payload)
        if dirty:
            self._emit()

    def _on_disconnected(self, client) -> None:
        with self._state_lock:
            # Ignore callbacks from clients that were already replaced or cancelled.
            if client is not None and client is not self._client:
                return
            self._client = None
            self._write_char = None
            self._write_response = False
            self.state.connected = False
            self.state.connecting = False
            self.state.status_text = "BLE Disconnected"
            self._parser.reset()
            gen = self._connect_gen
            should_retry = not self._manual_disconnect and not self._closing
        self._log("BLE", "Disconnected")
        self._emit()
        if should_retry:
            self._schedule_retry(4.0, gen)

    async def _connect_loop(self, gen: int) -> None:
        def current() -> bool:
            with self._state_lock:
                return self._is_current_locked(gen)

        try:
            if not current():
                return
            self._log("BLE", "Scanning for SA-HP P10 BLE GATT…")
            devices = await BleakScanner.discover(timeout=6.0)
            if not current():
                return
            candidates = []
            for d in devices:
                addr = str(getattr(d, "address", "") or "").upper()
                name = str(getattr(d, "name", "") or "")
                if self._is_candidate(addr, name):
                    rank = (
                        1 if (self._hint_mac and addr == self._hint_mac) else 0,
                        1 if name.upper().endswith("-APP") else 0,
                    )
                    candidates.append((rank, d))
            candidates.sort(key=lambda x: x[0], reverse=True)

            attached = False
            for _rank, dev in candidates:
                if not current():
                    return
                client = None
                try:
                    client = BleakClient(dev, disconnected_callback=self._on_disconnected)
                    await client.connect(timeout=10.0)
                    if not current():
                        await self._disconnect_client_async(client)
                        return
                    w_uuid = None
                    w_resp = False
                    n_uuids = []
                    bat_uuid = None
                    for svc in client.services:
                        for ch in svc.characteristics:
                            u = ch.uuid.lower()
                            props = set(ch.properties)
                            if (uuid_short(u, "ae01") or uuid_short(u, "0001")) and (
                                "write-without-response" in props or "write" in props
                            ):
                                w_uuid = ch.uuid
                                w_resp = "write-without-response" not in props
                            if (uuid_short(u, "ae02") or uuid_short(u, "0002")) and "notify" in props:
                                n_uuids.append(ch.uuid)
                            if uuid_short(u, "2a19") and "read" in props:
                                bat_uuid = ch.uuid
                    if not w_uuid:
                        await self._disconnect_client_async(client)
                        continue

                    for nu in n_uuids:
                        try:
                            await client.start_notify(nu, self._on_notify)
                        except Exception as e:
                            self._log("BLE", f"Notify err: {e}")

                    bat_val = None
                    if bat_uuid:
                        try:
                            raw_b = await client.read_gatt_char(bat_uuid)
                            if raw_b:
                                bat_val = int(raw_b[0])
                        except Exception:
                            pass

                    with self._state_lock:
                        stale = not self._is_current_locked(gen)
                        if not stale:
                            addr = str(getattr(dev, "address", "") or "").upper()
                            self._client = client
                            self._write_char = w_uuid
                            self._write_response = w_resp
                            self._parser.reset()
                            self.state.connected = True
                            self.state.connecting = False
                            self.state.status_text = "BLE Ready"
                            self.state.ble_mac = addr
                            self.state.write_uuid = w_uuid.lower()
                            self.state.notify_uuid = n_uuids[0].lower() if n_uuids else ""
                            if bat_val is not None:
                                self.state.battery = bat_val
                    if stale:
                        await self._disconnect_client_async(client)
                        return

                    self._log("OK", f"Attached {self.state.ble_mac}")
                    self._emit()
                    await asyncio.sleep(0.15)
                    if current():
                        await self._query_all_async()
                    attached = True
                    break
                except Exception as e:
                    if client is not None:
                        await self._disconnect_client_async(client)
                    if not current():
                        return
                    self._log("BLE", f"Skip {getattr(dev, 'address', '?')}: {e}")

            if not attached:
                with self._state_lock:
                    if not self._is_current_locked(gen):
                        return
                    self.state.connected = False
                    self.state.connecting = False
                    self.state.status_text = "BLE not advertising (close phone app & retry)"
                self._emit()
                self._schedule_retry(6.0, gen)
        except Exception as e:
            with self._state_lock:
                if not self._is_current_locked(gen):
                    return
                self.state.connected = False
                self.state.connecting = False
                self.state.status_text = "BLE error (retrying…)"
            self._log("ERR", str(e))
            self._emit()
            self._schedule_retry(6.0, gen)

    async def _write_async(self, pkt: bytes, label: str = "") -> bool:
        client = self._client
        w_char = self._write_char
        if client is None or not w_char or not self.state.connected:
            return False
        try:
            await client.write_gatt_char(w_char, pkt, response=self._write_response)
            self._log("TX", f"{label + ' ' if label else ''}{pkt.hex().upper()}")
            return True
        except Exception as e:
            self._log("ERR", f"Write failed: {e}")
            return False

    def _send(self, pkt: bytes, label: str = "") -> None:
        if self._loop is not None:
            asyncio.run_coroutine_threadsafe(self._write_async(pkt, label), self._loop)

    async def _query_all_async(self) -> None:
        await self._write_async(pack_rcsp(0xC1, b"\xff\xff\xff\xff", self._next_sn()), "ADV")
        await asyncio.sleep(0.12)
        await self._write_async(encode_custom_read(23, self._next_sn()), "ANC?")
        await asyncio.sleep(0.12)
        await self._write_async(encode_custom_read(32, self._next_sn()), "EQ?")
        await asyncio.sleep(0.12)
        await self._write_async(encode_custom_read(20, self._next_sn()), "SLP?")

    def refresh_hardware(self) -> None:
        if not self.state.connected:
            self.reconnect_now()
        elif self._loop is not None:
            asyncio.run_coroutine_threadsafe(self._query_all_async(), self._loop)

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
        self._send(encode_anc(m.mode, m.scene, send_lvl, self._next_sn()), f"ANC:{m.key}/{send_lvl}")

    def set_gaming(self, enabled: bool) -> None:
        with self._state_lock:
            self.state.gaming_mode = bool(enabled)
        self._emit()
        self._send(encode_gaming(bool(enabled), self._next_sn()), f"GAME:{int(bool(enabled))}")

    def set_hw_eq(self, gains: list[float], master: float = 0.0) -> None:
        if len(gains) != 10:
            raise ValueError("Need 10 EQ bands")
        clean = [max(-8.0, min(8.0, float(g))) for g in gains]
        with self._state_lock:
            self.state.eq_gains = clean
            self.state.eq_master = master
        self._emit()
        self._send(encode_hw_eq(clean, master, 126, self._next_sn()), "EQ")

    def set_sleep_timer(self, minutes: int) -> None:
        with self._state_lock:
            self.state.sleep_minutes = int(minutes)
        self._emit()
        self._send(encode_sleep_timer(int(minutes), self._next_sn()), f"SLP:{minutes}")

    def set_key_mapping(self, key_num: int, action: int, fn: int) -> None:
        with self._state_lock:
            self.state.key_map[(int(key_num), int(action))] = int(fn)
        self._emit()
        self._send(encode_key_map(int(key_num), int(action), int(fn), self._next_sn()), f"KEY:{key_num}/{action}->{fn}")

    def close(self) -> None:
        with self._state_lock:
            self._closing = True
            self._manual_disconnect = True
            self._connect_gen += 1
            client = self._client
            self._client = None
            self._write_char = None
        loop = self._loop
        if loop is not None and loop.is_running():
            if self._retry_handle is not None:
                try:
                    loop.call_soon_threadsafe(self._retry_handle.cancel)
                except Exception:
                    pass
            if client is not None:
                try:
                    fut = asyncio.run_coroutine_threadsafe(self._disconnect_client_async(client), loop)
                    fut.result(timeout=1.5)
                except Exception:
                    pass
            try:
                loop.call_soon_threadsafe(loop.stop)
            except Exception:
                pass
