"""Release metadata consistency tests."""
from __future__ import annotations

import pathlib
import re
import sys
import unittest

ROOT = pathlib.Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

import backend
import rcsp


class TestReleaseMetadata(unittest.TestCase):
    def test_versions_are_consistent(self) -> None:
        version = rcsp.APP_VERSION
        self.assertRegex(version, r"^\d+\.\d+\.\d+$")

        assert (ROOT / "pyproject.toml").read_text().count(f'version = "{version}"') == 1
        assert f'APP_VERSION = "{version}"' in (ROOT / "android/src/dev/ryoku/spigenpulse/RcspCodec.java").read_text()
        manifest = (ROOT / "android/AndroidManifest.xml").read_text()
        assert f'android:versionName="{version}"' in manifest
        assert int(re.search(r'android:versionCode="(\d+)"', manifest).group(1)) >= 2
        assert f"pkgver={version}" in (ROOT / "packaging/PKGBUILD").read_text()
        assert f"Version:        {version}" in (ROOT / "packaging/spigen-pulse.spec").read_text()
        win_ver = (ROOT / "packaging/windows_version_info.txt").read_text()
        dotted = f"{version}.0"
        assert f"'{dotted}'" in win_ver
        assert f'version-{version}-' in (ROOT / "README.md").read_text()

        snap = backend.DeviceSnapshot()
        self.assertEqual(backend.build_report_dict(snap)["version"], version)


if __name__ == "__main__":
    unittest.main()
