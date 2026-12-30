"""Mocked unit tests for BleakSpigenController (Windows WinRT BLE transport)."""
from __future__ import annotations

import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import ble_winrt
import rcsp


class TestBleakController(unittest.TestCase):
    def test_candidate_matching_and_commands(self) -> None:
        events: list[rcsp.BleState] = []
        ctrl = ble_winrt.BleakSpigenController(events.append, hint_mac="")
        try:
            self.assertTrue(ctrl._is_candidate("84:AC:60:B4:A5:2C", "SA-HP P10-APP"))
            self.assertTrue(ctrl._is_candidate("AA:BB:CC:DD:EE:FF", "Spigen P10"))
            self.assertFalse(ctrl._is_candidate("11:22:33:44:55:66", "Random Mouse"))

            ctrl.set_anc("deep", 2)
            self.assertEqual(events[-1].anc_key, "deep")
            self.assertEqual(events[-1].anc_level, 2)

            ctrl.set_gaming(True)
            self.assertTrue(events[-1].gaming_mode)

            ctrl.set_hw_eq([12.0, -12.0] + [0.0] * 8)
            self.assertEqual(events[-1].eq_gains[0], 8.0)
            self.assertEqual(events[-1].eq_gains[1], -8.0)

            ctrl.set_sleep_timer(30)
            self.assertEqual(events[-1].sleep_minutes, 30)

            ctrl.set_key_mapping(7, 1, 3)
            self.assertEqual(events[-1].key_map[(7, 1)], 3)

            with self.assertRaises(ValueError):
                ctrl.set_hw_eq([0.0] * 5)

            # Simulate incoming BLE notification (ANC -> transparency)
            pkt = rcsp.pack_rcsp(0xFF, bytes((23, 3, 3, 1, 4)), sn=9, expect_reply=True)
            ctrl._on_notify(None, bytearray(pkt))
            self.assertEqual(events[-1].anc_key, "transparency")

            ctrl.disconnect()
            self.assertFalse(events[-1].connected)
        finally:
            ctrl.close()

    def test_stale_disconnect_callback_and_retry_ignored(self) -> None:
        events: list[rcsp.BleState] = []
        ctrl = ble_winrt.BleakSpigenController(events.append)
        try:
            active = object()
            stale = object()
            ctrl._client = active
            before = len(events)
            ctrl._on_disconnected(stale)
            self.assertIs(ctrl._client, active)
            self.assertEqual(len(events), before)

            ctrl.disconnect()
            stale_gen = ctrl._connect_gen
            ctrl.reconnect_now()  # Bleak unavailable in unit tests; bumps generation too
            self.assertFalse(ctrl._is_current_locked(stale_gen))
            before = len(events)
            ctrl._retry_fire(stale_gen)
            self.assertEqual(len(events), before)
        finally:
            ctrl.close()


if __name__ == "__main__":
    unittest.main()
