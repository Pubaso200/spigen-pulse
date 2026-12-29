package dev.ryoku.spigenpulse;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.os.Build;

/**
 * 9 live hot-swappable themes including Android 12+ Material You System accent
 * and Frosted Glass. Developed by Asmit Upadhyay.
 */
public final class ThemePalette {
    public final String key;
    public final String name;
    public final int bg;
    public final int surface;
    public final int block;
    public final int pillBg;
    public final int pillHover;
    public final int fg;
    public final int fgMuted;
    public final int fgDim;
    public final int accent;
    public final int accentFg;
    public final int border;
    public final int borderStrong;
    public final int track;
    public final boolean isLight;
    public final boolean frosted;

    public ThemePalette(
            String key, String name,
            int bg, int surface, int block, int pillBg, int pillHover,
            int fg, int fgMuted, int fgDim, int accent, int accentFg,
            int border, int borderStrong, int track,
            boolean isLight, boolean frosted
    ) {
        this.key = key;
        this.name = name;
        this.bg = bg;
        this.surface = surface;
        this.block = block;
        this.pillBg = pillBg;
        this.pillHover = pillHover;
        this.fg = fg;
        this.fgMuted = fgMuted;
        this.fgDim = fgDim;
        this.accent = accent;
        this.accentFg = accentFg;
        this.border = border;
        this.borderStrong = borderStrong;
        this.track = track;
        this.isLight = isLight;
        this.frosted = frosted;
    }

    public static final String[] KEYS = {
            "system", "obsidian", "graphite", "midnight", "emerald", "crimson", "amber", "paper", "frosted"
    };

    public static ThemePalette resolve(Context ctx, String key) {
        if ("system".equals(key)) return buildSystem(ctx);
        switch (key) {
            case "graphite":
                return dark("graphite", "Graphite", 0xFF0B0E13, 0xFF10141B, 0xFF161B24, 0xFF181E28, 0xFF232B38, 0xFFE8EEF7, 0xFF8B97AA, 0xFF5C6778, 0xFFC8DAF5, 0xFF0B0E13, 0xFF232A36, false);
            case "midnight":
                return dark("midnight", "Midnight", 0xFF060714, 0xFF0B0D1F, 0xFF11142C, 0xFF141833, 0xFF1E2447, 0xFFEEF0FF, 0xFF8C93BE, 0xFF5B628C, 0xFF9AA8FF, 0xFF060714, 0xFF20254A, false);
            case "emerald":
                return dark("emerald", "Emerald", 0xFF050C09, 0xFF09130F, 0xFF0E1B16, 0xFF11211B, 0xFF193027, 0xFFE8F7F0, 0xFF7EA696, 0xFF507365, 0xFF6EE7B7, 0xFF050C09, 0xFF1A2F26, false);
            case "crimson":
                return dark("crimson", "Crimson", 0xFF0C0507, 0xFF13090C, 0xFF1B0E12, 0xFF211116, 0xFF2E181F, 0xFFFAEEF0, 0xFFA9858D, 0xFF75555D, 0xFFFF6B7E, 0xFF0C0507, 0xFF2F1A20, false);
            case "amber":
                return dark("amber", "Amber", 0xFF0C0905, 0xFF130F09, 0xFF1C160D, 0xFF221A0F, 0xFF302516, 0xFFFAF2E4, 0xFFA89578, 0xFF73634B, 0xFFF5B864, 0xFF0C0905, 0xFF2F2416, false);
            case "paper":
                return new ThemePalette("paper", "Paper",
                        0xFFF4F4F1, 0xFFEAEAE6, 0xFFFFFFFF, 0xFFE6E6E1, 0xFFDADAD3,
                        0xFF111111, 0xFF5F5F5A, 0xFF8C8C85, 0xFF111111, 0xFFFFFFFF,
                        0x18000000, 0x48000000, 0xFFD8D8D2, true, false);
            case "frosted":
                return new ThemePalette("frosted", "Frosted",
                        0xFF0B111C, 0x66121A28, 0x1EFFFFFF, 0x1AFFFFFF, 0x30FFFFFF,
                        0xFFF2F6FC, 0xFFA2B0C8, 0xFF7585A1, 0xFFD8E8FF, 0xFF0B1019,
                        0x28FFFFFF, 0x66FFFFFF, 0x2BFFFFFF, false, true);
            case "obsidian":
            default:
                return dark("obsidian", "Obsidian", 0xFF050505, 0xFF0B0B0B, 0xFF101010, 0xFF121212, 0xFF1E1E1E, 0xFFF4F4F4, 0xFF8E8E8E, 0xFF656565, 0xFFF5F5F5, 0xFF050505, 0xFF222222, false);
        }
    }

    private static ThemePalette dark(
            String key, String name, int bg, int surface, int block, int pillBg, int pillHover,
            int fg, int fgMuted, int fgDim, int accent, int accentFg, int track, boolean frosted
    ) {
        int border = withAlpha(accent, 0x1A);
        int borderStrong = withAlpha(accent, 0x5C);
        return new ThemePalette(key, name, bg, surface, block, pillBg, pillHover, fg, fgMuted, fgDim, accent, accentFg, border, borderStrong, track, false, frosted);
    }

    public static ThemePalette buildSystem(Context ctx) {
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        boolean isLight = (night == Configuration.UI_MODE_NIGHT_NO);
        int accent = isLight ? 0xFF1C71D8 : 0xFF9AC5FF;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                int resId = isLight ? android.R.color.system_accent1_600 : android.R.color.system_accent1_200;
                accent = ctx.getColor(resId);
            } catch (Throwable ignored) {
            }
        }
        int accentFg = bestFg(accent);
        if (isLight) {
            return new ThemePalette("system", "System",
                    0xFFF4F4F2, 0xFFEAEAE6, 0xFFFFFFFF, 0xFFE5E5E0, 0xFFD9D9D2,
                    0xFF141414, 0xFF5D5D58, 0xFF878780, accent, accentFg,
                    0x1A000000, 0x48000000, 0xFFD5D5CE, true, false);
        }
        int bg = 0xFF0B0B0D;
        int surface = 0xFF121215;
        int block = 0xFF18181C;
        int pill = 0xFF202026;
        int pillH = 0xFF2C2C34;
        return dark("system", "System", bg, surface, block, pill, pillH,
                0xFFECECF0, 0xFF9696A0, 0xFF686872, accent, accentFg, 0xFF282830, false);
    }

    public static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    public static int bestFg(int bg) {
        double r = Color.red(bg) / 255.0;
        double g = Color.green(bg) / 255.0;
        double b = Color.blue(bg) / 255.0;
        double lum = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        return lum > 0.52 ? 0xFF0A0A0A : 0xFFFFFFFF;
    }

    public static String hex(int color) {
        return String.format("#%06X", (0xFFFFFF & color));
    }
}
