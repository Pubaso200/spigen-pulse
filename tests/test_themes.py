"""Unit tests for Spigen Pulse themes, color parsing, contrast & Frosted Glass."""
from __future__ import annotations

import pathlib
import sys
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent.parent))

import themes


class TestThemes(unittest.TestCase):
    def test_nine_themes_including_system_and_frosted(self) -> None:
        keys = [t.key for t in themes.THEMES]
        self.assertEqual(len(keys), 9)
        self.assertIn("system", keys)
        self.assertIn("frosted", keys)
        self.assertTrue(themes.THEME_BY_KEY["frosted"].frosted)

    def test_css_color_parsers(self) -> None:
        self.assertEqual(themes._parse_css_color("#abc"), "#aabbcc")
        self.assertEqual(themes._parse_css_color("#0F1E2D"), "#0f1e2d")
        self.assertEqual(themes._parse_css_color("rgb(53, 132, 228)"), "#3584e4")
        self.assertEqual(themes._parse_css_color("rgba(255, 100, 50, 0.5)"), "#ff6432")
        self.assertIsNone(themes._parse_css_color("not-a-color"))

    def test_contrast_fg(self) -> None:
        self.assertEqual(themes._best_fg("#ffffff"), "#0a0a0a")
        self.assertEqual(themes._best_fg("#000000"), "#ffffff")
        self.assertEqual(themes._best_fg("#c4c4c4", "#2a2a2a"), "#2a2a2a")

    def test_build_css_balanced_braces(self) -> None:
        for legacy in (False, True):
            for th in themes.THEMES:
                css = themes.build_css(themes.resolve_theme(th.key), legacy=legacy)
                self.assertEqual(css.count("{"), css.count("}"), f"Brace mismatch in {th.key}")
                if th.frosted:
                    self.assertIn("linear-gradient", css)
                    self.assertIn("rgba(12, 16, 24", css)
                if legacy:
                    self.assertIn("0ms", css)


if __name__ == "__main__":
    unittest.main()
