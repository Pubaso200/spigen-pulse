"""Integration tests for the Windows desktop loopback HTTP bridge & Web UI."""
from __future__ import annotations

import http.client
import json
import pathlib
import sys
import unittest
import urllib.error
import urllib.request
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import rcsp
import win_app
import win_audio


class TestWinAppBridge(unittest.TestCase):
    def setUp(self) -> None:
        self.bridge = win_app.PulseBridge()
        # Use fake state without touching Bluetooth radio
        self.bridge.ble_state = rcsp.BleState(connected=False, status_text="Test mode")
        self.server = win_app.start_server(self.bridge, port=0)
        self.base = f"http://127.0.0.1:{self.server.server_address[1]}"

    def tearDown(self) -> None:
        self.bridge.close()
        self.server.shutdown()
        self.server.server_close()

    def _get(self, path: str) -> tuple[int, bytes]:
        with urllib.request.urlopen(self.base + path, timeout=3) as resp:
            return resp.status, resp.read()

    def _post(self, path: str, body: dict, token: str | None) -> tuple[int, dict]:
        headers = {"Content-Type": "application/json"}
        if token is not None:
            headers["X-Spigen-Token"] = token
        req = urllib.request.Request(
            self.base + path,
            data=json.dumps(body).encode("utf-8"),
            headers=headers,
            method="POST",
        )
        try:
            with urllib.request.urlopen(req, timeout=3) as resp:
                return resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as e:
            try:
                return e.code, json.loads(e.read().decode("utf-8"))
            finally:
                e.close()

    def test_static_assets_and_author(self) -> None:
        for path in ("/", "/style.css", "/app.js", "/hero.png", "/icon.png"):
            code, data = self._get(path)
            self.assertEqual(code, 200, f"Failed GET {path}")
            self.assertGreater(len(data), 100)
        _, html = self._get("/")
        self.assertIn(b"Asmit Upadhyay", html)

    def test_state_and_token_protected_actions(self) -> None:
        code, raw = self._get("/api/state")
        self.assertEqual(code, 200)
        st = json.loads(raw.decode("utf-8"))
        self.assertEqual(st["author"], "Asmit Upadhyay")
        self.assertEqual(st["version"], rcsp.APP_VERSION)
        self.assertEqual(len(st["themes"]), 9)
        token = st["token"]

        # Reject missing token
        c_bad, _ = self._post("/api/action", {"action": "gaming", "enabled": True}, token="wrong")
        self.assertEqual(c_bad, 403)

        # Accept valid token for optimistic hardware commands
        c_ok, res = self._post("/api/action", {"action": "anc", "key": "deep", "level": 2}, token=token)
        self.assertEqual(c_ok, 200)
        self.assertTrue(res["ok"])

        c_eq, res_eq = self._post("/api/action", {"action": "eq", "gains": [1.0] * 10}, token=token)
        self.assertEqual(c_eq, 200)
        self.assertTrue(res_eq["ok"])

        c_bad_act, _ = self._post("/api/action", {"action": "nonexistent"}, token=token)
        self.assertEqual(c_bad_act, 400)

    def test_open_settings_action_dispatches(self) -> None:
        _, raw = self._get("/api/state")
        token = json.loads(raw.decode("utf-8"))["token"]
        with mock.patch.object(win_audio, "open_system_settings", return_value=True) as opened:
            code, res = self._post("/api/action", {"action": "open_settings", "target": "bluetooth"}, token=token)
        self.assertEqual(code, 200)
        self.assertTrue(res["ok"])
        opened.assert_called_once_with("bluetooth")

    def test_open_system_settings_targets(self) -> None:
        with mock.patch.object(win_audio.sys, "platform", "win32"), \
                mock.patch.object(win_audio.os, "startfile", create=True) as startfile:
            self.assertTrue(win_audio.open_system_settings("sound"))
            startfile.assert_called_once_with("ms-settings:sound")
        with mock.patch.object(win_audio.sys, "platform", "win32"), \
                mock.patch.object(win_audio.os, "startfile", create=True) as startfile:
            self.assertTrue(win_audio.open_system_settings("bluetooth"))
            startfile.assert_called_once_with("ms-settings:bluetooth")
        with mock.patch.object(win_audio.sys, "platform", "win32"), \
                mock.patch.object(win_audio.subprocess, "Popen") as popen:
            self.assertTrue(win_audio.open_system_settings("control_sound"))
            popen.assert_called_once_with(["control.exe", "mmsys.cpl"])
        with mock.patch.object(win_audio.sys, "platform", "win32"):
            self.assertFalse(win_audio.open_system_settings("unknown"))
        with mock.patch.object(win_audio.sys, "platform", "linux"):
            self.assertFalse(win_audio.open_system_settings("sound"))

    def test_rejects_foreign_host_header(self) -> None:
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_address[1], timeout=3)
        try:
            conn.request("GET", "/api/state", headers={"Host": "evil.example"})
            resp = conn.getresponse()
            resp.read()
            self.assertEqual(resp.status, 403)
        finally:
            conn.close()


if __name__ == "__main__":
    unittest.main()
