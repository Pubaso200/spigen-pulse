"""Launch-path regression tests for the Windows entry point."""
from __future__ import annotations

import pathlib
import sys
import types
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import win_app


class _FakeBridge:
    def __init__(self, hint_mac: str = "", force_simple: bool = False, force_legacy: bool = False) -> None:
        self.started = False
        self.closed = False

    def start_ble(self) -> None:
        self.started = True

    def close(self) -> None:
        self.closed = True


class _FakeServer:
    def __init__(self) -> None:
        self.server_address = ("127.0.0.1", 54321)
        self.shutdown_called = False
        self.closed = False

    def shutdown(self) -> None:
        self.shutdown_called = True

    def server_close(self) -> None:
        self.closed = True


class TestWinAppMain(unittest.TestCase):
    def test_default_launch_opens_webview_window(self) -> None:
        """Regression test: normal launch must not exit without opening a UI."""
        events: list[tuple] = []
        fake_webview = types.ModuleType("webview")
        fake_webview.create_window = lambda *args, **kwargs: events.append(("window", args, kwargs))
        fake_webview.start = lambda: events.append(("start",))

        bridge = _FakeBridge()
        server = _FakeServer()
        with (
            mock.patch.dict(sys.modules, {"webview": fake_webview}),
            mock.patch.object(win_app, "PulseBridge", return_value=bridge),
            mock.patch.object(win_app, "start_server", return_value=server),
        ):
            rc = win_app.main([])

        self.assertEqual(rc, 0)
        self.assertTrue(bridge.started)
        self.assertTrue(bridge.closed)
        self.assertTrue(server.shutdown_called)
        self.assertTrue(server.closed)
        self.assertIn(("start",), events)
        window = next(e for e in events if e[0] == "window")
        self.assertEqual(window[1][0], "Spigen Pulse")
        self.assertEqual(window[1][1], "http://127.0.0.1:54321/")

    def test_missing_webview_falls_back_to_browser(self) -> None:
        bridge = _FakeBridge()
        server = _FakeServer()

        class _StopWait:
            def wait(self) -> None:
                raise KeyboardInterrupt

        with (
            mock.patch.dict(sys.modules, {"webview": None}),
            mock.patch.object(win_app, "PulseBridge", return_value=bridge),
            mock.patch.object(win_app, "start_server", return_value=server),
            mock.patch.object(win_app.webbrowser, "open") as open_browser,
            mock.patch.object(win_app.threading, "Event", return_value=_StopWait()),
        ):
            rc = win_app.main([])

        self.assertEqual(rc, 0)
        open_browser.assert_called_once_with("http://127.0.0.1:54321/")
        self.assertTrue(bridge.closed)
        self.assertTrue(server.shutdown_called)


if __name__ == "__main__":
    unittest.main()
