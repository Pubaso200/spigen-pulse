package dev.ryoku.spigenpulse;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.animation.LayoutTransition;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Spigen Pulse — clean, mobile-first native Android companion app for SA-HP P10.
 * Supports Android 7.0 (API 24) through Android 17 (API 37).
 * Developed by Asmit Upadhyay.
 */
public final class MainActivity extends Activity implements BleController.Listener, A2dpCodecController.Listener, SonyRfcommController.Listener {
    private static final int REQ_BT_PERMS = 1001;
    private static final String PREFS = "spigen_pulse_prefs";

    private SharedPreferences prefs;
    private AudioManager audio;
    private BleController ble;
    private SonyRfcommController sonyCtrl;
    private SonyMdrCodec.SonyState sonyState = new SonyMdrCodec.SonyState();
    private A2dpCodecController codecController;
    private TextView sonyStatusLbl;
    private Button sonyConnBtn;
    private Button sonyPowerBtn;
    private final Map<String, Button> sonyAncBtns = new HashMap<>();
    private ElasticSliderView sonyAsmSeek;
    private TextView sonyAsmLbl;
    private ElasticSliderView sonyCbSeek;
    private TextView sonyCbLbl;
    private Switch sonyVoiceSw;
    private Switch sonyDseeSw;
    private Switch sonySpeakSw;
    private Switch sonyWearSw;
    private Switch sonyVgSw;
    private boolean sonySyncing = false;
    private ThemePalette theme;
    private RcspCodec.BleState bleState = new RcspCodec.BleState();
    private final Handler main = new Handler(Looper.getMainLooper());

    private boolean simpleMode = false;
    private boolean sonyMode = false;
    private String sonyPreviewModel = "auto";
    private Button sonyModeToggle;
    private boolean legacyMode = false;
    private boolean heroFloat = true;
    private boolean showParticles = true;
    private boolean harmanOverlay = true;
    private boolean diagExpanded = false;
    private String themeKey = "system";
    private String activeTab = "home";
    private String lastAncGroup = "adaptive";
    private boolean syncing = false;
    private Runnable pendingEqCommit = null;

    // Live view refs
    private LinearLayout root;
    private TextView headerStatus;
    private Button simpleToggle;
    private View proShell;
    private View simpleShell;
    private LinearLayout navBar;
    private ElasticPillDock navDock;
    private ElasticPillDock ancDock;
    private LinearLayout sonyCardRef;
    private LinearLayout ancCardRef;
    private String lastAncTopGroup = "off";
    private String lastHeaderStatus = "";
    private String lastHomeStatus = "";
    private String lastCodecStatus = "";
    private boolean lastConnForMotion = false;
    private SparkOverlay sparkOverlay;

    // Home views
    private HeroStageView heroStage;
    private BatteryRingView batRing;
    private TextView homeStatus;
    private Button connBtn;
    private LinearLayout sceneRow;
    private LinearLayout levelRow;
    private TextView ancDesc;
    private Button muteBtn;
    private ElasticSliderView volSeek;
    private TextView volLbl;
    private Switch gamingSwitch;

    // A2DP codec views
    private LinearLayout codecDockHost;
    private TextView codecStatusLbl;
    private TextView codecHint;
    private ElasticPillDock codecDock;
    private String codecDockSig = "";

    // EQ views
    private EqCurveView eqView;
    private final ElasticSliderView[] eqSeeks = new ElasticSliderView[10];
    private final TextView[] eqValLbls = new TextView[10];

    // Settings / Diagnostics views
    private LinearLayout diagBody;
    private Button diagToggleBtn;
    private TextView sysInfoText;
    private TextView packetLogText;

    // Simple mode views
    private HeroStageView sHeroStage;
    private TextView sTitle;
    private TextView sSub;
    private Button sConnBtn;
    private TextView sVolLbl;
    private Button sMuteBtn;

    private final Map<String, Button> topAncBtns = new HashMap<>();
    private final Map<String, Button> simpleAncBtns = new HashMap<>();
    private final Map<String, Button> sceneBtns = new HashMap<>();
    private final Map<Integer, Button> levelBtns = new HashMap<>();
    private final Map<Integer, Button> sleepBtns = new HashMap<>();
    private final Map<String, Button> navBtns = new HashMap<>();
    private final Map<String, View> tabPanels = new HashMap<>();
    private final Map<String, Spinner> remapSpinners = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        audio = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        themeKey = prefs.getString("theme", "system");
        simpleMode = prefs.getBoolean("simple_mode", false);
        sonyMode = prefs.getBoolean("sony_mode", false);
        sonyPreviewModel = prefs.getString("sony_preview_model", "auto");
        legacyMode = prefs.getBoolean("legacy_mode", false);
        heroFloat = prefs.getBoolean("hero_float", true);
        showParticles = prefs.getBoolean("particles", true);
        harmanOverlay = prefs.getBoolean("harman_overlay", true);
        MotionHub.setLegacy(legacyMode);

        ble = new BleController(this, this, prefs.getString("ble_mac_hint", ""));
        sonyCtrl = new SonyRfcommController(this, this);
        codecController = new A2dpCodecController(this, this);
        rebuildUi();
        codecController.start();
        requestBlePermissionsAndStart();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (codecController != null) codecController.refresh();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (codecController != null && codecController.onActivityResult(requestCode, resultCode, data)) return;
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        main.removeCallbacksAndMessages(null);
        cancelPendingEq();
        if (sparkOverlay != null) {
            sparkOverlay.clearAll();
            sparkOverlay = null;
        }
        if (ble != null) ble.close();
        if (sonyCtrl != null) sonyCtrl.close();
        if (codecController != null) codecController.close();
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if ("system".equals(themeKey)) rebuildUi();
    }

    private void savePrefs() {
        prefs.edit()
                .putString("theme", themeKey)
                .putBoolean("simple_mode", simpleMode)
                .putBoolean("sony_mode", sonyMode)
                .putString("sony_preview_model", sonyPreviewModel)
                .putBoolean("legacy_mode", legacyMode)
                .putBoolean("hero_float", heroFloat)
                .putBoolean("particles", showParticles)
                .putBoolean("harman_overlay", harmanOverlay)
                .apply();
    }

    private boolean hasBlePermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBlePermissionsAndStart() {
        if (hasBlePermissions()) {
            ble.start();
            if (sonyCtrl != null) sonyCtrl.start();
            return;
        }
        String[] perms = Build.VERSION.SDK_INT >= 31
                ? new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT}
                : new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
        requestPermissions(perms, REQ_BT_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_BT_PERMS) {
            if (hasBlePermissions()) {
                ble.start();
                if (sonyCtrl != null) sonyCtrl.start();
                if (codecController != null) codecController.refresh();
            } else Toast.makeText(this, "Bluetooth permission is needed to connect SA-HP P10", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onCodecState(A2dpCodecController.CodecState st) {
        renderCodecState(st);
    }

    @Override
    public void onSonyStateChanged(SonyMdrCodec.SonyState st) {
        sonyState = st;
        refreshHeroModel();
        renderSonyState(st);
    }

    @Override
    public void onStateChanged(RcspCodec.BleState st) {
        bleState = st;
        if (st.bleMac != null && !st.bleMac.isEmpty() && !st.bleMac.equals(prefs.getString("ble_mac_hint", ""))) {
            prefs.edit().putString("ble_mac_hint", st.bleMac).apply();
            ble.setHintMac(st.bleMac);
        }
        syncStateToUi();
    }

    // ── UI Builder ───────────────────────────────────────────────────────────

    private void rebuildUi() {
        theme = ThemePalette.resolve(this, themeKey);
        MotionHub.setLegacy(legacyMode);
        if (legacyMode) Springs.get().finishAll();

        topAncBtns.clear();
        simpleAncBtns.clear();
        sceneBtns.clear();
        levelBtns.clear();
        sleepBtns.clear();
        navBtns.clear();
        tabPanels.clear();
        remapSpinners.clear();

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        if (theme.frosted) {
            root.setBackground(new GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF0E1728, 0xFF0A101B, 0xFF16253E}
            ));
        } else {
            root.setBackgroundColor(theme.bg);
        }
        applyEdgeInsets(root);

        // Minimal, airy top bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(16), dp(8));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        titleCol.addView(label("Sound Pulse", 22, theme.fg, true, false));
        headerStatus = label(sonyMode ? "Sony Mode · Searching…" : "SA-HP P10 · Searching…", 12, theme.fgMuted, false, false);
        headerStatus.setPadding(0, dp(1), 0, 0);
        titleCol.addView(headerStatus);
        header.addView(titleCol);

        sonyModeToggle = makeGhostButton("Sony", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.88f);
                sonyMode = !sonyMode;
                savePrefs();
                styleToggle(sonyModeToggle, sonyMode);
                refreshHeroModel();
                syncStateToUi();
                renderSonyState(sonyState);
            }
        });
        styleToggle(sonyModeToggle, sonyMode);
        LinearLayout.LayoutParams smlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smlp.rightMargin = dp(6);
        header.addView(sonyModeToggle, smlp);

        simpleToggle = makeGhostButton("Simple", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.88f);
                simpleMode = !simpleMode;
                savePrefs();
                updateModeVisibility(true);
                styleToggle(simpleToggle, simpleMode);
            }
        });
        styleToggle(simpleToggle, simpleMode);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(6);
        header.addView(simpleToggle, slp);

        Button refreshIcon = makeGhostButton("↻", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!legacyMode) {
                    v.animate().cancel();
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                    v.setRotation(0f);
                    v.animate().rotation(360f).setDuration(480)
                            .setInterpolator(new OvershootInterpolator(1.2f)).start();
                }
                if (hasBlePermissions()) ble.refreshHardware();
                else requestBlePermissionsAndStart();
                syncAudioToUi();
            }
        });
        refreshIcon.setTextSize(15);
        refreshIcon.setMinWidth(0);
        refreshIcon.setMinimumWidth(0);
        refreshIcon.setPadding(dp(12), dp(5), dp(12), dp(5));
        header.addView(refreshIcon);
        root.addView(header);

        // Pro shell (full-screen tab panel + clean bottom navigation bar)
        LinearLayout pro = new LinearLayout(this);
        pro.setOrientation(LinearLayout.VERTICAL);
        LinearLayout panelHost = new LinearLayout(this);
        panelHost.setOrientation(LinearLayout.VERTICAL);
        pro.addView(panelHost, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        View pHome = wrapScroll(buildHomeTab());
        View pEq = wrapScroll(buildEqTab());
        View pDiscover = wrapScroll(buildDiscoverTab());
        View pSettings = wrapScroll(buildMenuTab());
        tabPanels.put("home", pHome);
        tabPanels.put("eq", pEq);
        tabPanels.put("discover", pDiscover);
        tabPanels.put("settings", pSettings);
        for (View v : tabPanels.values()) {
            panelHost.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        // Bottom navigation bar with elastic rubber-band sliding pill
        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER);
        navBar.setPadding(dp(12), dp(8), dp(12), dp(12));
        navDock = new ElasticPillDock(
                this,
                theme.surface,
                theme.border,
                theme.accent,
                theme.accentFg,
                theme.fgMuted,
                1.35f,
                12.5f,
                10
        );
        navDock.setLegacy(legacyMode);
        String[][] tabs = {
                {"home", "My Device"},
                {"eq", "Sound"},
                {"discover", "Discover"},
                {"settings", "Menu"}
        };
        for (final String[] t : tabs) {
            Button b = navDock.addItem(t[0], t[1], 1f, 12.5f, 10, new ElasticPillDock.OnSelect() {
                @Override
                public void onSelected(String key, Button button) {
                    switchTab(key);
                }
            });
            navBtns.put(t[0], b);
        }
        navBar.addView(navDock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pro.addView(navBar);

        proShell = pro;
        simpleShell = buildSimpleView();
        root.addView(proShell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        root.addView(simpleShell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        sparkOverlay = SparkOverlay.attach(this, theme);
        if (legacyMode) sparkOverlay.clearAll();
        applySystemBars();
        updateModeVisibility(false);
        switchTab(activeTab, false);
        syncStateToUi();
        syncAudioToUi();
        if (codecController != null) renderCodecState(codecController.getState());
    }

    private void updateModeVisibility() {
        updateModeVisibility(false);
    }

    private void updateModeVisibility(boolean animate) {
        View incoming = simpleMode ? simpleShell : proShell;
        View outgoing = simpleMode ? proShell : simpleShell;
        if (!animate || legacyMode) {
            proShell.setVisibility(simpleMode ? View.GONE : View.VISIBLE);
            simpleShell.setVisibility(simpleMode ? View.VISIBLE : View.GONE);
            incoming.setAlpha(1f);
            incoming.setScaleX(1f);
            incoming.setScaleY(1f);
            incoming.setTranslationY(0f);
            return;
        }
        outgoing.animate().cancel();
        incoming.animate().cancel();
        outgoing.setVisibility(View.GONE);
        incoming.setVisibility(View.VISIBLE);
        incoming.setAlpha(0f);
        incoming.setScaleX(0.96f);
        incoming.setScaleY(0.96f);
        incoming.setTranslationY(dp(18));
        incoming.animate()
                .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(320)
                .setInterpolator(new OvershootInterpolator(1.15f))
                .start();
    }

    // ── Tab 1: Home (Zen, spacious, zero clutter) ────────────────────────────

    private LinearLayout buildHomeTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(6), dp(20), dp(20));

        // Big airy hero stage with subtle battery ring tucked top-right
        android.widget.FrameLayout stageFrame = new android.widget.FrameLayout(this);
        heroStage = new HeroStageView(this, theme);
        heroStage.setOptions(legacyMode, heroFloat, showParticles);
        android.widget.FrameLayout.LayoutParams hlp = new android.widget.FrameLayout.LayoutParams(dp(220), dp(220));
        hlp.gravity = Gravity.CENTER;
        stageFrame.addView(heroStage, hlp);

        batRing = new BatteryRingView(this, theme);
        android.widget.FrameLayout.LayoutParams blp = new android.widget.FrameLayout.LayoutParams(dp(56), dp(56));
        blp.gravity = Gravity.TOP | Gravity.END;
        blp.topMargin = dp(6);
        stageFrame.addView(batRing, blp);

        col.addView(stageFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(236)));

        // Single calm status line + connect pill
        homeStatus = label("Connecting…", 13, theme.fgMuted, false, false);
        homeStatus.setGravity(Gravity.CENTER);
        col.addView(homeStatus);

        connBtn = makeGhostButton("Connect", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.90f);
                toggleConnect();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        clp.topMargin = dp(10);
        col.addView(connBtn, clp);

        // ANC 3-pill elastic rubber-band dock
        LinearLayout ancCard = makeCard();
        ancCardRef = ancCard;
        applyAncLayoutTransition(ancCard);
        ancDock = new ElasticPillDock(
                this,
                theme.isLight ? 0x10000000 : 0x18FFFFFF,
                Color.TRANSPARENT,
                theme.accent,
                theme.accentFg,
                theme.fgMuted,
                1.45f,
                12f,
                10
        );
        ancDock.setLegacy(legacyMode);
        String[][] topModes = {{"anc", "Noise Cancel"}, {"off", "Off"}, {"transparency", "Ambient"}};
        float[] ancWeights = {1.35f, 0.78f, 1.0f};
        for (int i = 0; i < topModes.length; i++) {
            final String[] tm = topModes[i];
            Button b = ancDock.addItem(tm[0], tm[1], ancWeights[i], 12f, 10, new ElasticPillDock.OnSelect() {
                @Override
                public void onSelected(String key, Button button) {
                    onTopAnc(key);
                }
            });
            topAncBtns.put(tm[0], b);
        }
        ancCard.addView(ancDock);

        // Contextual ANC scenes (horizontally scrollable so chips never wrap!)
        HorizontalScrollView sceneScroll = new HorizontalScrollView(this);
        sceneScroll.setHorizontalScrollBarEnabled(false);
        sceneRow = new LinearLayout(this);
        sceneRow.setOrientation(LinearLayout.HORIZONTAL);
        sceneRow.setPadding(0, dp(10), 0, 0);
        String[] scenes = {"adaptive", "deep", "commuting", "indoor", "anti_wind"};
        for (final String sk : scenes) {
            Button b = makeChipButton(RcspCodec.ancByKey(sk).title, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ble.setAnc(sk, -1);
                }
            });
            sceneBtns.put(sk, b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            sceneRow.addView(b, lp);
        }
        sceneScroll.addView(sceneRow);
        ancCard.addView(sceneScroll);

        // Strength selector (only visible for Deep/Commuting/Indoor)
        levelRow = new LinearLayout(this);
        levelRow.setOrientation(LinearLayout.HORIZONTAL);
        levelRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.topMargin = dp(10);
        String[][] lvls = {{"0", "Gentle"}, {"1", "Balanced"}, {"2", "Max"}};
        for (int i = 0; i < lvls.length; i++) {
            final int lv = Integer.parseInt(lvls[i][0]);
            Button b = makeChipButton(lvls[i][1], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ble.setAnc(bleState.ancKey, lv);
                }
            });
            levelBtns.put(lv, b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(6);
            levelRow.addView(b, lp);
        }
        ancCard.addView(levelRow, llp);

        ancDesc = label("Passive seal · longest battery", 12, theme.fgMuted, false, false);
        ancDesc.setGravity(Gravity.CENTER);
        ancDesc.setPadding(0, dp(10), 0, dp(2));
        ancCard.addView(ancDesc);
        addCard(col, ancCard, 18);

        // Volume & Playback combined cleanly
        LinearLayout mediaCard = makeCard();
        LinearLayout vh = new LinearLayout(this);
        vh.setOrientation(LinearLayout.HORIZONTAL);
        vh.setGravity(Gravity.CENTER_VERTICAL);
        TextView vlTitle = label("Volume", 13.5f, theme.fg, true, false);
        vlTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        vh.addView(vlTitle);
        volLbl = label("--%", 13, theme.fgMuted, true, true);
        volLbl.setPadding(0, 0, dp(10), 0);
        vh.addView(volLbl);
        muteBtn = makeChipButton("Mute", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
            }
        });
        vh.addView(muteBtn);
        mediaCard.addView(vh);

        volSeek = new ElasticSliderView(this, theme, 100);
        volSeek.setOnChangeListener(new ElasticSliderView.OnChange() {
            @Override
            public void onProgressChanged(ElasticSliderView slider, int p, boolean fromUser) {
                if (fromUser && audio != null) {
                    int max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(p * max / 100f), 0);
                    volLbl.setText(p == 0 ? "Muted" : p + "%");
                    sVolLbl.setText(p == 0 ? "MUTED" : p + "%");
                }
            }
            @Override public void onStartTrackingTouch(ElasticSliderView slider) {}
            @Override public void onStopTrackingTouch(ElasticSliderView slider) {}
        });
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50));
        vlp.topMargin = dp(2);
        mediaCard.addView(volSeek, vlp);

        LinearLayout mBtns = new LinearLayout(this);
        mBtns.setOrientation(LinearLayout.HORIZONTAL);
        mBtns.setPadding(0, dp(4), 0, 0);
        Object[][] mb = {
                {"◀", KeyEvent.KEYCODE_MEDIA_PREVIOUS},
                {"⏯  Play / Pause", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE},
                {"▶", KeyEvent.KEYCODE_MEDIA_NEXT}
        };
        float[] weights = {1f, 2f, 1f};
        for (int i = 0; i < mb.length; i++) {
            final int kc = (Integer) mb[i][1];
            Button b = makeGhostButton((String) mb[i][0], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    bounce(v, 0.90f);
                    sendMediaKey(kc);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weights[i]);
            if (i > 0) lp.leftMargin = dp(8);
            mBtns.addView(b, lp);
        }
        mediaCard.addView(mBtns);
        addCard(col, mediaCard, 12);

        // Clean single Gaming Mode card
        LinearLayout gameCard = makeCard();
        gameCard.setOrientation(LinearLayout.HORIZONTAL);
        gameCard.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout gi = new LinearLayout(this);
        gi.setOrientation(LinearLayout.VERTICAL);
        gi.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        gi.addView(label("Gaming Mode", 14, theme.fg, true, false));
        gi.addView(label("Lower wireless audio delay", 12, theme.fgMuted, false, false));
        gameCard.addView(gi);
        gamingSwitch = new Switch(this);
        tintSwitch(gamingSwitch);
        RubberTouch.install(gamingSwitch, 0.55f, false);
        gamingSwitch.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                if (!syncing && bleState.connected) {
                    RubberTouch.stretch(b, checked ? 1.15f : 0.88f, checked ? 0.88f : 1.13f);
                    bounce(b, 0.88f);
                    ble.setGaming(checked);
                }
            }
        });
        gameCard.addView(gamingSwitch);
        addCard(col, gameCard, 12);

        // Audio Format & Codec card — in-app A2DP switching (AAC / SBC ...)
        LinearLayout codecCard = makeCard();
        LinearLayout codecHdr = new LinearLayout(this);
        codecHdr.setOrientation(LinearLayout.HORIZONTAL);
        codecHdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout ci = new LinearLayout(this);
        ci.setOrientation(LinearLayout.VERTICAL);
        ci.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ci.addView(label("Audio Format & Codec", 14, theme.fg, true, false));
        codecStatusLbl = label("Reading A2DP codec…", 11.5f, theme.fgMuted, false, false);
        ci.addView(codecStatusLbl);
        codecHdr.addView(ci);
        Button codecSysBtn = makeChipButton("System", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openBluetoothSettings();
            }
        });
        codecHdr.addView(codecSysBtn);
        codecCard.addView(codecHdr);

        codecDockHost = new LinearLayout(this);
        codecDockHost.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clhp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clhp.topMargin = dp(10);
        codecCard.addView(codecDockHost, clhp);
        codecDock = null;
        codecDockSig = "";

        codecHint = label("", 11, theme.fgDim, false, false);
        codecHint.setPadding(0, dp(8), 0, 0);
        codecHint.setVisibility(View.GONE);
        codecCard.addView(codecHint);

        addCard(col, codecCard, 12);

        // Sony Sound Connect (Tandem MDR v1/v2 RFCOMM) card
        LinearLayout sonyCard = makeCard();
        sonyCardRef = sonyCard;
        LinearLayout shdr = new LinearLayout(this);
        shdr.setOrientation(LinearLayout.HORIZONTAL);
        shdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout stc = new LinearLayout(this);
        stc.setOrientation(LinearLayout.VERTICAL);
        stc.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        stc.addView(label("Sony Sound Connect", 14, theme.fg, true, false));
        sonyStatusLbl = label("Searching for paired Sony headphones…", 11.5f, theme.fgMuted, false, false);
        stc.addView(sonyStatusLbl);
        shdr.addView(stc);
        sonyConnBtn = makeChipButton("Connect", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!hasBlePermissions()) { requestBlePermissionsAndStart(); return; }
                if (sonyState.connected) sonyCtrl.disconnect();
                else sonyCtrl.reconnectNow();
            }
        });
        shdr.addView(sonyConnBtn);
        sonyPowerBtn = makeChipButton("Off", new View.OnClickListener() {
            @Override public void onClick(View v) { sonyCtrl.powerOff(); }
        });
        sonyPowerBtn.setEnabled(false);
        LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        splp.leftMargin = dp(6);
        shdr.addView(sonyPowerBtn, splp);
        sonyCard.addView(shdr);

        LinearLayout sAncRow = new LinearLayout(this);
        sAncRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams salp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        salp.topMargin = dp(10);
        sonyAncBtns.clear();
        String[][] sAncItems = {{"nc", "NC"}, {"off", "Off"}, {"asm", "Ambient"}};
        for (int i = 0; i < sAncItems.length; i++) {
            final String ak = sAncItems[i][0];
            Button ab = makeChipButton(sAncItems[i][1], new View.OnClickListener() {
                @Override public void onClick(View v) { sonyCtrl.setAnc(ak, null, null); }
            });
            ab.setEnabled(false);
            sonyAncBtns.put(ak, ab);
            LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) sblp.leftMargin = dp(6);
            sAncRow.addView(ab, sblp);
        }
        sonyCard.addView(sAncRow, salp);

        LinearLayout sAsmRow = new LinearLayout(this);
        sAsmRow.setOrientation(LinearLayout.HORIZONTAL);
        sAsmRow.setGravity(Gravity.CENTER_VERTICAL);
        sAsmRow.setPadding(0, dp(8), 0, 0);
        sAsmRow.addView(label("Ambient", 11.5f, theme.fgMuted, true, false));
        sonyAsmSeek = new ElasticSliderView(this, theme, 20);
        sonyAsmSeek.setProgress(10, false);
        sonyAsmSeek.setEnabled(false);
        sonyAsmSeek.setOnChangeListener(new ElasticSliderView.OnChange() {
            @Override public void onProgressChanged(ElasticSliderView sb, int p, boolean fromUser) {
                sonyAsmLbl.setText(String.valueOf(p));
                if (fromUser && !sonySyncing && sonyState.connected) sonyCtrl.setAnc("asm", p, null);
            }
            @Override public void onStartTrackingTouch(ElasticSliderView sb) {}
            @Override public void onStopTrackingTouch(ElasticSliderView sb) {}
        });
        sAsmRow.addView(sonyAsmSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sonyAsmLbl = label("10", 11.5f, theme.fg, true, true);
        sAsmRow.addView(sonyAsmLbl);
        sonyCard.addView(sAsmRow);

        LinearLayout sCbRow = new LinearLayout(this);
        sCbRow.setOrientation(LinearLayout.HORIZONTAL);
        sCbRow.setGravity(Gravity.CENTER_VERTICAL);
        sCbRow.setPadding(0, dp(4), 0, 0);
        sCbRow.addView(label("Clear Bass", 11.5f, theme.fgMuted, true, false));
        sonyCbSeek = new ElasticSliderView(this, theme, 20);
        sonyCbSeek.setProgress(10, false);
        sonyCbSeek.setEnabled(false);
        sonyCbSeek.setOnChangeListener(new ElasticSliderView.OnChange() {
            @Override public void onProgressChanged(ElasticSliderView sb, int p, boolean fromUser) {
                int lv = p - 10;
                sonyCbLbl.setText((lv > 0 ? "+" : "") + lv);
                if (fromUser && !sonySyncing && sonyState.connected) sonyCtrl.setClearBass(lv);
            }
            @Override public void onStartTrackingTouch(ElasticSliderView sb) {}
            @Override public void onStopTrackingTouch(ElasticSliderView sb) {}
        });
        sCbRow.addView(sonyCbSeek, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sonyCbLbl = label("0", 11.5f, theme.fg, true, true);
        sCbRow.addView(sonyCbLbl);
        sonyCard.addView(sCbRow);

        sonyVoiceSw = new Switch(this); tintSwitch(sonyVoiceSw); sonyVoiceSw.setEnabled(false);
        sonyVoiceSw.setOnCheckedChangeListener((b, c) -> { if (!sonySyncing && sonyState.connected) sonyCtrl.setAnc(sonyState.ancMode, null, c); });
        sonyCard.addView(wrapNamedSwitch("Focus on Voice", "Emphasize voices in Ambient mode", sonyVoiceSw));

        sonyDseeSw = new Switch(this); tintSwitch(sonyDseeSw); sonyDseeSw.setEnabled(false);
        sonyDseeSw.setOnCheckedChangeListener((b, c) -> { if (!sonySyncing && sonyState.connected) sonyCtrl.setDsee(c); });
        sonyCard.addView(wrapNamedSwitch("DSEE Upscaling", "Restore compressed audio detail", sonyDseeSw));

        sonySpeakSw = new Switch(this); tintSwitch(sonySpeakSw); sonySpeakSw.setEnabled(false);
        sonySpeakSw.setOnCheckedChangeListener((b, c) -> { if (!sonySyncing && sonyState.connected) sonyCtrl.setSpeakToChat(c); });
        sonyCard.addView(wrapNamedSwitch("Speak-to-Chat", "Pause audio when speaking", sonySpeakSw));

        sonyWearSw = new Switch(this); tintSwitch(sonyWearSw); sonyWearSw.setEnabled(false);
        sonyWearSw.setOnCheckedChangeListener((b, c) -> { if (!sonySyncing && sonyState.connected) sonyCtrl.setWearingDetection(c); });
        sonyCard.addView(wrapNamedSwitch("Wearing Detection", "Auto-pause when removed", sonyWearSw));

        sonyVgSw = new Switch(this); tintSwitch(sonyVgSw); sonyVgSw.setEnabled(false);
        sonyVgSw.setOnCheckedChangeListener((b, c) -> { if (!sonySyncing && sonyState.connected) sonyCtrl.setVoiceGuidance(c); });
        sonyCard.addView(wrapNamedSwitch("Voice Guidance", "Spoken battery & mode alerts", sonyVgSw));

        HorizontalScrollView sPresetScroll = new HorizontalScrollView(this);
        sPresetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sPresetRow = new LinearLayout(this);
        sPresetRow.setOrientation(LinearLayout.HORIZONTAL);
        sPresetRow.setPadding(0, dp(8), 0, 0);
        for (int i = 0; i < SonyMdrCodec.EQ_PRESET_IDS.length; i++) {
            final int pid = SonyMdrCodec.EQ_PRESET_IDS[i];
            Button pb = makeChipButton(SonyMdrCodec.EQ_PRESET_NAMES[i], new View.OnClickListener() {
                @Override public void onClick(View v) { if (sonyState.connected) sonyCtrl.setEqPreset(pid); }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.rightMargin = dp(6);
            sPresetRow.addView(pb, plp);
        }
        sPresetScroll.addView(sPresetRow);
        sonyCard.addView(sPresetScroll);

        // 2D Sony Headphone Model Preview Picker
        Spinner modelSp = new Spinner(this);
        String[] modelLabels = new String[SonyMdrCodec.HERO_KEYS.length + 1];
        modelLabels[0] = "Hero: Auto-detect device";
        int selModelIdx = 0;
        for (int i = 0; i < SonyMdrCodec.HERO_KEYS.length; i++) {
            modelLabels[i + 1] = "Hero: " + SonyMdrCodec.HERO_NAMES[i];
            if (SonyMdrCodec.HERO_KEYS[i].equals(sonyPreviewModel)) selModelIdx = i + 1;
        }
        ArrayAdapter<String> mAd = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, modelLabels);
        mAd.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modelSp.setAdapter(mAd);
        modelSp.setSelection(selModelIdx, false);
        modelSp.setTag(selModelIdx);
        modelSp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                Object prev = modelSp.getTag();
                if (prev instanceof Integer && ((Integer) prev) == pos) return;
                modelSp.setTag(pos);
                sonyPreviewModel = pos == 0 ? "auto" : SonyMdrCodec.HERO_KEYS[pos - 1];
                savePrefs();
                refreshHeroModel();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        LinearLayout.LayoutParams mplp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mplp.topMargin = dp(8);
        sonyCard.addView(modelSp, mplp);
        addCard(col, sonyCard, 12);

        refreshHeroModel();
        if ("home".equals(activeTab)) animateHomeEntrance(col);
        return col;
    }

    private void refreshHeroModel() {
        String a2dpName = "";
        try {
            if (hasBlePermissions()) {
                android.bluetooth.BluetoothManager bm = (android.bluetooth.BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                android.bluetooth.BluetoothAdapter ad = bm != null ? bm.getAdapter() : null;
                if (ad != null && ad.getBondedDevices() != null) {
                    for (android.bluetooth.BluetoothDevice d : ad.getBondedDevices()) {
                        String dn = d.getName();
                        if (dn != null && SonyMdrCodec.isSonyName(dn)) {
                            a2dpName = dn;
                            break;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}

        boolean autoSony = (sonyState != null && sonyState.connected && !bleState.connected);
        boolean effSony = sonyMode || autoSony;
        String heroKey;
        String displayName;
        if (effSony) {
            if (!"auto".equals(sonyPreviewModel)) {
                heroKey = sonyPreviewModel;
                displayName = SonyMdrCodec.heroDisplayName(heroKey);
            } else {
                String detected = (sonyState != null && !sonyState.name.isEmpty()) ? sonyState.name : a2dpName;
                heroKey = SonyMdrCodec.matchHeroKey(detected, "wh_1000xm5");
                displayName = SonyMdrCodec.heroDisplayName(heroKey);
            }
        } else {
            heroKey = "spigen_p10";
            displayName = "SA-HP P10";
        }
        if (heroStage != null) heroStage.setHeroKey(heroKey);
        if (sHeroStage != null) sHeroStage.setHeroKey(heroKey);
        if (ancCardRef != null) ancCardRef.setVisibility(effSony ? View.GONE : View.VISIBLE);
        if (sonyCardRef != null) sonyCardRef.setVisibility(effSony ? View.VISIBLE : View.GONE);
        if (effSony && headerStatus != null) {
            headerStatus.setText(sonyState != null && sonyState.connected
                    ? "● " + displayName + " · Sony Mode"
                    : "○ " + displayName + " · Sony Mode");
        }
    }

    private LinearLayout wrapNamedSwitch(String title, String sub, Switch sw) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(6), 0, dp(6));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(label(title, 12.5f, theme.fg, true, false));
        info.addView(label(sub, 10.5f, theme.fgMuted, false, false));
        r.addView(info);
        r.addView(sw);
        return r;
    }

    private void renderSonyState(SonyMdrCodec.SonyState st) {
        if (st == null || sonyStatusLbl == null) return;
        sonySyncing = true;
        try {
            boolean conn = st.connected;
            sonyConnBtn.setText(conn ? "Disconnect" : "Connect");
            sonyPowerBtn.setEnabled(conn);
            if (conn) {
                StringBuilder sb = new StringBuilder();
                sb.append(st.name.isEmpty() ? "Sony Headphones" : st.name).append(" · ").append(st.protocolVersion.toUpperCase());
                if (!st.firmware.isEmpty()) sb.append(" · FW ").append(st.firmware);
                if (!st.audioCodec.isEmpty()) sb.append(" · ").append(st.audioCodec);
                if (st.batteryLeft >= 0 || st.batteryRight >= 0) {
                    sb.append("\nL ").append(st.batteryLeft >= 0 ? st.batteryLeft + "%" : "—")
                      .append(" · R ").append(st.batteryRight >= 0 ? st.batteryRight + "%" : "—");
                    if (st.batteryCase >= 0) sb.append(" · Case ").append(st.batteryCase).append("%");
                } else if (st.battery >= 0) {
                    sb.append(" · ").append(st.battery).append("%").append(st.batteryCharging ? " ⚡" : "");
                }
                sonyStatusLbl.setText(sb.toString());
            } else {
                sonyStatusLbl.setText(st.statusText);
            }
            for (Map.Entry<String, Button> e : sonyAncBtns.entrySet()) {
                e.getValue().setEnabled(conn);
                styleChip(e.getValue(), e.getKey().equals(st.ancMode));
            }
            sonyAsmSeek.setEnabled(conn && "asm".equals(st.ancMode));
            sonyAsmSeek.setProgress(st.asmLevel, false);
            sonyAsmLbl.setText(String.valueOf(st.asmLevel));
            sonyCbSeek.setEnabled(conn);
            sonyCbSeek.setProgress(st.clearBass + 10, false);
            sonyCbLbl.setText((st.clearBass > 0 ? "+" : "") + st.clearBass);
            sonyVoiceSw.setEnabled(conn); sonyVoiceSw.setChecked(st.asmVoice);
            sonyDseeSw.setEnabled(conn); sonyDseeSw.setChecked(st.dseeEnabled);
            sonySpeakSw.setEnabled(conn); sonySpeakSw.setChecked(st.speakToChat);
            sonyWearSw.setEnabled(conn); sonyWearSw.setChecked(st.wearingDetection);
            sonyVgSw.setEnabled(conn); sonyVgSw.setChecked(st.voiceGuidance);
        } finally {
            sonySyncing = false;
        }
    }

    private void renderCodecState(final A2dpCodecController.CodecState st) {
        if (st == null || codecStatusLbl == null) return;
        animateStatusText(codecStatusLbl, st.statusLine, lastCodecStatus, false);
        lastCodecStatus = st.statusLine == null ? "" : st.statusLine;
        boolean isError = st.error != null && !st.error.isEmpty();
        codecStatusLbl.setTextColor(isError ? 0xFFE5484D : theme.fgMuted);

        String hint = st.hint == null ? "" : st.hint;
        if (hint.isEmpty()) {
            codecHint.setVisibility(View.GONE);
        } else {
            codecHint.setVisibility(View.VISIBLE);
            codecHint.setText(hint);
            codecHint.setTextColor(isError ? 0xFFE5484D : theme.fgDim);
        }
        if (codecDockHost == null) return;

        boolean showDock = st.connected && st.options != null && !st.options.isEmpty();
        if (!showDock) {
            codecDockHost.setVisibility(View.GONE);
            return;
        }
        codecDockHost.setVisibility(View.VISIBLE);

        final int selectedType = st.switching && st.pendingType >= 0 ? st.pendingType : st.activeType;
        StringBuilder sig = new StringBuilder();
        for (A2dpCodecController.CodecOption o : st.options) {
            sig.append(o.type).append(':').append(o.name).append('|');
        }
        sig.append("legacy=").append(legacyMode);
        String sigStr = sig.toString();

        if (codecDock == null || !sigStr.equals(codecDockSig)) {
            codecDockSig = sigStr;
            codecDockHost.removeAllViews();
            codecDock = new ElasticPillDock(
                    this,
                    theme.isLight ? 0x12000000 : 0x1AFFFFFF,
                    Color.TRANSPARENT,
                    theme.accent,
                    theme.accentFg,
                    theme.fgMuted,
                    1.5f,
                    12.5f,
                    8
            );
            codecDock.setLegacy(legacyMode);
            for (final A2dpCodecController.CodecOption o : st.options) {
                codecDock.addItem(String.valueOf(o.type), o.name, 1f, 12.5f, 8, new ElasticPillDock.OnSelect() {
                    @Override
                    public void onSelected(String key, Button button) {
                        int type = Integer.parseInt(key);
                        A2dpCodecController.CodecState cur = codecController.getState();
                        if (cur.switching) return;
                        if (type == cur.activeType && !cur.needsAssociation) {
                            bounce(button, 0.92f);
                            return;
                        }
                        codecController.selectCodec(type);
                    }
                });
            }
            codecDockHost.addView(codecDock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (selectedType >= 0) {
            codecDock.select(String.valueOf(selectedType), true);
        }
    }

    // ── Tab 2: EQ (Full spacious canvas) ─────────────────────────────────────

    private LinearLayout buildEqTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(20));

        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = label("Equalizer", 16, theme.fg, true, false);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hdr.addView(t);
        hdr.addView(makeChipButton("Read P10", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ble.refreshHardware();
            }
        }));
        col.addView(hdr);

        // Spacious EQ Curve Card
        LinearLayout curveCard = makeCard();
        eqView = new EqCurveView(this, theme);
        eqView.setHarman(harmanOverlay);
        eqView.setEditable(true);
        eqView.setOnBandEditListener(new EqCurveView.OnBandEdit() {
            @Override
            public void onBandEdit(int band, float gainDb, boolean done) {
                if (syncing || !bleState.connected) return;
                int prog = Math.max(0, Math.min(32, Math.round(gainDb * 2f) + 16));
                if (eqSeeks[band] != null) {
                    eqSeeks[band].setProgress(prog, false);
                    eqValLbls[band].setText(RcspCodec.fmtDb((prog - 16) * 0.5f));
                }
                final float[] gains = new float[10];
                for (int k = 0; k < 10; k++) {
                    gains[k] = eqSeeks[k] != null ? (eqSeeks[k].getProgress() - 16) * 0.5f : 0f;
                }
                eqView.setGains(gains, legacyMode);
                cancelPendingEq();
                pendingEqCommit = new Runnable() {
                    @Override
                    public void run() {
                        pendingEqCommit = null;
                        ble.setHwEq(gains);
                    }
                };
                main.postDelayed(pendingEqCommit, done ? 0 : 75);
            }
        });
        curveCard.addView(eqView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(156)));
        TextView cap = label("10-band onboard DSP · ±8 dB", 11, theme.fgDim, false, false);
        cap.setGravity(Gravity.CENTER);
        cap.setPadding(0, dp(6), 0, 0);
        curveCard.addView(cap);
        addCard(col, curveCard, 12);

        // Horizontally scrollable preset chips (clean single strip!)
        HorizontalScrollView pScroll = new HorizontalScrollView(this);
        pScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        pRow.setPadding(0, dp(14), 0, dp(4));
        for (int i = 0; i < RcspCodec.PRESET_NAMES.length; i++) {
            final int idx = i;
            Button b = makeChipButton(RcspCodec.PRESET_NAMES[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    cancelPendingEq();
                    if (bleState.connected) ble.setHwEq(RcspCodec.PRESET_GAINS[idx]);
                }
            });
            b.setPadding(dp(14), dp(8), dp(14), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(7);
            pRow.addView(b, lp);
        }
        pScroll.addView(pRow);
        col.addView(pScroll);

        // Spacious 10-band sliders
        LinearLayout bandCard = makeCard();
        for (int i = 0; i < 10; i++) {
            LinearLayout br = new LinearLayout(this);
            br.setOrientation(LinearLayout.HORIZONTAL);
            br.setGravity(Gravity.CENTER_VERTICAL);
            br.setPadding(0, dp(8), 0, dp(8));
            TextView fl = label(RcspCodec.HW_EQ_LABELS[i], 12, theme.fgMuted, true, true);
            fl.setWidth(dp(46));
            ElasticSliderView sk = new ElasticSliderView(this, theme, 32);
            sk.setProgress(16, false);
            sk.setCenterMark(true);
            final TextView vl = label("0", 12, theme.fg, true, true);
            vl.setWidth(dp(40));
            vl.setGravity(Gravity.END);
            sk.setOnChangeListener(new ElasticSliderView.OnChange() {
                @Override
                public void onProgressChanged(ElasticSliderView slider, int progress, boolean fromUser) {
                    if (!fromUser || syncing || !bleState.connected) return;
                    vl.setText(RcspCodec.fmtDb((progress - 16) * 0.5f));
                    final float[] gains = new float[10];
                    for (int k = 0; k < 10; k++) gains[k] = (eqSeeks[k].getProgress() - 16) * 0.5f;
                    eqView.setGains(gains, legacyMode);
                    cancelPendingEq();
                    pendingEqCommit = new Runnable() {
                        @Override
                        public void run() {
                            pendingEqCommit = null;
                            ble.setHwEq(gains);
                        }
                    };
                    main.postDelayed(pendingEqCommit, 75);
                }
                @Override public void onStartTrackingTouch(ElasticSliderView slider) {}
                @Override public void onStopTrackingTouch(ElasticSliderView slider) {}
            });
            eqSeeks[i] = sk;
            eqValLbls[i] = vl;
            br.addView(fl);
            br.addView(sk, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            br.addView(vl);
            bandCard.addView(br);
            if (i < 9) bandCard.addView(hairline());
        }
        addCard(col, bandCard, 12);
        return col;
    }

    // ── Tab 3: Buttons (Airy grouped list) ───────────────────────────────────

    private LinearLayout buildButtonsTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(20));

        col.addView(label("Button Controls", 16, theme.fg, true, false));
        TextView hint = label("Saved directly to headset memory", 12, theme.fgMuted, false, false);
        hint.setPadding(0, dp(2), 0, dp(10));
        col.addView(hint);

        LinearLayout card = makeCard();
        for (int i = 0; i < RcspCodec.REMAP_ROWS.length; i++) {
            final RcspCodec.RemapRow row = RcspCodec.REMAP_ROWS[i];
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            info.addView(label(row.label, 14, theme.fg, true, false));
            info.addView(label(row.gesture, 12, theme.fgMuted, false, false));
            r.addView(info);

            Spinner sp = new Spinner(this);
            ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, RcspCodec.KEY_FN_LABELS) {
                @Override
                public View getView(int pos, View convert, ViewGroup parent) {
                    TextView tv = (TextView) super.getView(pos, convert, parent);
                    tv.setTextColor(theme.accent);
                    tv.setTextSize(13);
                    tv.setTypeface(Typeface.DEFAULT_BOLD);
                    tv.setGravity(Gravity.END);
                    return tv;
                }
            };
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            sp.setAdapter(ad);
            int initIdx = fnIndex(row.defaultFn);
            sp.setTag(initIdx);
            sp.setSelection(initIdx, false);
            sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    Object prev = sp.getTag();
                    if (prev instanceof Integer && ((Integer) prev) == pos) return;
                    sp.setTag(pos);
                    if (!syncing && bleState.connected) {
                        ble.setKeyMapping(row.keyNum, row.action, RcspCodec.KEY_FN_IDS[pos]);
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            remapSpinners.put(row.keyNum + ":" + row.action, sp);
            r.addView(sp);
            card.addView(r);
            if (i < RcspCodec.REMAP_ROWS.length - 1) card.addView(hairline());
        }
        col.addView(card);
        return col;
    }


    // ── Tab: Discover (Sony-inspired tips) ───────────────────────────────────

    private LinearLayout buildDiscoverTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(24));

        col.addView(label("Discover", 24, theme.fg, true, false));
        TextView sub = label("Get more out of your SA-HP P10", 13, theme.fgMuted, false, false);
        sub.setPadding(0, dp(4), 0, dp(14));
        col.addView(sub);

        LinearLayout hero = makeCard();
        if (theme.frosted) {
            hero.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0x334A8DFF, 0x22121A28}));
        }
        hero.addView(label("SPIGEN PULSE", 10, theme.accent, true, true));
        TextView ht = label("Make your headphones yours.", 22, theme.fg, true, false);
        ht.setPadding(0, dp(6), 0, dp(6));
        hero.addView(ht);
        hero.addView(label("Quick guides and feature tips for the Spigen Audio SA-HP P10.", 13, theme.fgMuted, false, false));
        addCard(col, hero, 0);

        String[][] tips = {
            {"NOISE CONTROL", "Find the right ANC mode", "Adaptive adjusts automatically. Deep, Commuting, Indoor, and Anti-Wind target specific environments. Use Ambient Sound when you need to hear around you."},
            {"EQUALIZER", "Shape your sound", "The 10-band DSP EQ is stored on the headset, so your tuning stays active even when you switch devices. Try Harman for a balanced reference."},
            {"GAMING MODE", "Lower latency when it matters", "Gaming Mode reduces audio delay for games and videos. Toggle it from My Device when you need tighter sync."},
            {"POWER", "Auto power off", "Set a sleep timer to save battery when you forget to turn the headphones off. The timer runs on the headset hardware."},
            {"BUTTONS", "Remap hardware controls", "Assign what single/double/triple click and long press do on the MFB and volume buttons. Changes are written to the headset."},
            {"SIMPLE MODE", "Big buttons, plain language", "Simple Mode turns the app into large, easy controls for noise, volume, and playback. Good for quick use or accessibility."}
        };
        for (String[] tip : tips) {
            LinearLayout c = makeCard();
            c.addView(label(tip[0], 10, theme.accent, true, true));
            TextView tt = label(tip[1], 16, theme.fg, true, false);
            tt.setPadding(0, dp(6), 0, dp(6));
            c.addView(tt);
            c.addView(label(tip[2], 13, theme.fgMuted, false, false));
            addCard(col, c, 12);
        }
        return col;
    }

    private LinearLayout buildMenuTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(24));

        col.addView(label("Menu", 24, theme.fg, true, false));
        TextView sub = label("Settings, device info, and diagnostics", 13, theme.fgMuted, false, false);
        sub.setPadding(0, dp(4), 0, dp(14));
        col.addView(sub);

        // Device info
        LinearLayout infoCard = makeCard();
        infoCard.addView(label("DEVICE", 10, theme.accent, true, true));
        TextView it = label("Headphone Information", 16, theme.fg, true, false);
        it.setPadding(0, dp(6), 0, dp(8));
        infoCard.addView(it);
        // dynamic rows inserted by syncStateToUi via sysInfoText; show a compact static header
        TextView hint = label("Live details appear in Diagnostics below.", 12, theme.fgMuted, false, false);
        infoCard.addView(hint);
        addCard(col, infoCard, 0);

        // Button remap
        col.addView(label("Button Settings", 16, theme.fg, true, false));
        TextView bh = label("Saved directly to headset memory", 12, theme.fgMuted, false, false);
        bh.setPadding(0, dp(2), 0, dp(10));
        col.addView(bh);
        LinearLayout bcard = makeCard();
        for (int i = 0; i < RcspCodec.REMAP_ROWS.length; i++) {
            final RcspCodec.RemapRow row = RcspCodec.REMAP_ROWS[i];
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(0, dp(12), 0, dp(12));

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            info.addView(label(row.label, 14, theme.fg, true, false));
            info.addView(label(row.gesture, 12, theme.fgMuted, false, false));
            r.addView(info);

            Spinner sp = new Spinner(this);
            ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, RcspCodec.KEY_FN_LABELS) {
                @Override
                public View getView(int pos, View convert, ViewGroup parent) {
                    TextView tv = (TextView) super.getView(pos, convert, parent);
                    tv.setTextColor(theme.accent);
                    tv.setTextSize(13);
                    tv.setTypeface(Typeface.DEFAULT_BOLD);
                    tv.setGravity(Gravity.END);
                    return tv;
                }
            };
            ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            sp.setAdapter(ad);
            int initIdx = fnIndex(row.defaultFn);
            sp.setTag(initIdx);
            sp.setSelection(initIdx, false);
            sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override
                public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    Object prev = sp.getTag();
                    if (prev instanceof Integer && ((Integer) prev) == pos) return;
                    sp.setTag(pos);
                    if (!syncing && bleState.connected) {
                        ble.setKeyMapping(row.keyNum, row.action, RcspCodec.KEY_FN_IDS[pos]);
                    }
                }
                @Override public void onNothingSelected(AdapterView<?> parent) {}
            });
            remapSpinners.put(row.keyNum + ":" + row.action, sp);
            r.addView(sp);
            bcard.addView(r);
            if (i < RcspCodec.REMAP_ROWS.length - 1) bcard.addView(hairline());
        }
        addCard(col, bcard, 12);

        // Settings (theme + sleep + diagnostics) from existing builder
        LinearLayout settingsBlock = buildSettingsTab();
        // move children from settingsBlock into col
        while (settingsBlock.getChildCount() > 0) {
            View child = settingsBlock.getChildAt(0);
            settingsBlock.removeViewAt(0);
            col.addView(child);
        }
        return col;
    }
    // ── Tab 4: Settings + Sleep Timer + Collapsible Diagnostics ──────────────

    private LinearLayout buildSettingsTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(10), dp(20), dp(24));

        col.addView(label("Appearance & App", 16, theme.fg, true, false));

        // 3x3 Theme Picker
        LinearLayout tc = makeCard();
        tc.addView(label("Appearance", 13.5f, theme.fg, true, false));
        for (int r = 0; r < 3; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            for (int c = 0; c < 3; c++) {
                final String tk = ThemePalette.KEYS[r * 3 + c];
                ThemePalette tp = ThemePalette.resolve(this, tk);
                boolean active = tk.equals(themeKey);
                Button b = new Button(this);
                b.setAllCaps(false);
                b.setText(tp.name);
                b.setTextSize(12);
                b.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                b.setTextColor(active ? tp.accentFg : theme.fg);
                int borderCol = (!active && tp.isLight && !theme.isLight) ? 0xFFD8D8D2 : tp.accent;
                b.setBackground(roundRect(active ? tp.accent : theme.pillBg, 12, borderCol, active ? 2 : 1));
                b.setPadding(dp(4), dp(11), dp(4), dp(11));
                b.setMinHeight(0);
                b.setMinimumHeight(0);
                installPressElastic(b);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        themeKey = tk;
                        savePrefs();
                        rebuildUi();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) blp.leftMargin = dp(7);
                row.addView(b, blp);
            }
            tc.addView(row, rlp);
        }
        addCard(col, tc, 12);

        // Sleep Timer
        LinearLayout sc = makeCard();
        sc.addView(label("Auto Power-Off", 13.5f, theme.fg, true, false));
        TextView scSub = label("Sleep timer stored on your headset", 11.5f, theme.fgMuted, false, false);
        scSub.setPadding(0, dp(2), 0, dp(10));
        sc.addView(scSub);
        LinearLayout sr = new LinearLayout(this);
        sr.setOrientation(LinearLayout.HORIZONTAL);
        int[] mins = {RcspCodec.SLEEP_OFF, 15, 30, 60, 90, 120};
        String[] lbls = {"Off", "15m", "30m", "60m", "90m", "120m"};
        for (int i = 0; i < mins.length; i++) {
            final int mm = mins[i];
            Button b = makeChipButton(lbls[i], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ble.setSleepTimer(mm);
                }
            });
            b.setSingleLine(true);
            b.setTextSize(11);
            b.setPadding(dp(2), dp(8), dp(2), dp(8));
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            sleepBtns.put(mm, b);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) blp.leftMargin = dp(5);
            sr.addView(b, blp);
        }
        sc.addView(sr);
        addCard(col, sc, 12);

        // Motion & Display switches
        LinearLayout pc = makeCard();
        pc.addView(label("Motion & Display", 13.5f, theme.fg, true, false));
        pc.addView(makeSwitchRow("Legacy Mode", "Disable animations for older phones", legacyMode, new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                legacyMode = checked;
                savePrefs();
                MotionHub.setLegacy(legacyMode);
                if (legacyMode) {
                    if (sparkOverlay != null) sparkOverlay.clearAll();
                    freezeMotion(root);
                }
                if (navDock != null) navDock.setLegacy(legacyMode);
                if (ancDock != null) ancDock.setLegacy(legacyMode);
                if (codecDock != null) codecDock.setLegacy(legacyMode);
                if (ancCardRef != null) applyAncLayoutTransition(ancCardRef);
                if (heroStage != null) heroStage.setOptions(legacyMode, heroFloat, showParticles);
                if (sHeroStage != null) sHeroStage.setOptions(legacyMode, heroFloat, showParticles);
                if (eqView != null) {
                    eqView.setGains(bleState.eqGains, legacyMode);
                    if (legacyMode) eqView.cancelInteraction();
                }
                if (batRing != null) batRing.setBattery(bleState.battery, bleState.charging, legacyMode);
                lastHeaderStatus = "";
                lastHomeStatus = "";
                lastCodecStatus = "";
                syncStateToUi();
                if (codecController != null) renderCodecState(codecController.getState());
            }
        }));
        pc.addView(hairline());
        pc.addView(makeSwitchRow("Floating Headphone", "Subtle hover motion on Home", heroFloat, new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                heroFloat = checked;
                savePrefs();
                heroStage.setOptions(legacyMode, heroFloat, showParticles);
                sHeroStage.setOptions(legacyMode, heroFloat, showParticles);
            }
        }));
        pc.addView(hairline());
        pc.addView(makeSwitchRow("Orbit Particles", "Comet highlight & dots on ANC ring", showParticles, new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                showParticles = checked;
                savePrefs();
                heroStage.setOptions(legacyMode, heroFloat, showParticles);
                sHeroStage.setOptions(legacyMode, heroFloat, showParticles);
            }
        }));
        pc.addView(hairline());
        pc.addView(makeSwitchRow("Harman Target Line", "Show reference curve inside EQ", harmanOverlay, new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                harmanOverlay = checked;
                savePrefs();
                eqView.setHarman(harmanOverlay);
            }
        }));
        addCard(col, pc, 12);

        // Collapsible Diagnostics (keeps normal view clean!)
        LinearLayout dc = makeCard();
        LinearLayout dHdr = new LinearLayout(this);
        dHdr.setOrientation(LinearLayout.HORIZONTAL);
        dHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView dLbl = label("Advanced Diagnostics", 13.5f, theme.fg, true, false);
        dLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dHdr.addView(dLbl);
        diagToggleBtn = makeChipButton(diagExpanded ? "Hide" : "Show", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                diagExpanded = !diagExpanded;
                diagToggleBtn.setText(diagExpanded ? "Hide" : "Show");
                diagBody.animate().cancel();
                if (legacyMode) {
                    diagBody.setAlpha(1f);
                    diagBody.setTranslationY(0f);
                    diagBody.setVisibility(diagExpanded ? View.VISIBLE : View.GONE);
                } else if (diagExpanded) {
                    diagBody.setVisibility(View.VISIBLE);
                    diagBody.setAlpha(0f);
                    diagBody.setTranslationY(-dp(10));
                    diagBody.animate().alpha(1f).translationY(0f).setDuration(260)
                            .setInterpolator(new DecelerateInterpolator(1.7f)).start();
                } else {
                    diagBody.animate().alpha(0f).translationY(-dp(8)).setDuration(170)
                            .withEndAction(new Runnable() {
                                @Override public void run() {
                                    if (!diagExpanded) diagBody.setVisibility(View.GONE);
                                }
                            }).start();
                }
            }
        });
        dHdr.addView(diagToggleBtn);
        dc.addView(dHdr);

        diagBody = new LinearLayout(this);
        diagBody.setOrientation(LinearLayout.VERTICAL);
        diagBody.setVisibility(diagExpanded ? View.VISIBLE : View.GONE);
        diagBody.setPadding(0, dp(10), 0, 0);

        sysInfoText = label("", 11, theme.fg, false, true);
        diagBody.addView(sysInfoText);

        Button copyBtn = makeChipButton("Copy Diagnostics JSON", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyJson();
            }
        });
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbp.topMargin = dp(10);
        diagBody.addView(copyBtn, cbp);

        TextView logHdr = label("RCSP PACKET LOG", 9.5f, theme.fgDim, true, true);
        logHdr.setPadding(0, dp(12), 0, dp(4));
        diagBody.addView(logHdr);
        packetLogText = label("No BLE packets yet.", 10, theme.fgMuted, false, true);
        diagBody.addView(packetLogText);
        dc.addView(diagBody);
        addCard(col, dc, 12);

        Button reset = makeGhostButton("Reset Settings", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                themeKey = "system";
                simpleMode = false;
                legacyMode = false;
                heroFloat = true;
                showParticles = true;
                harmanOverlay = true;
                savePrefs();
                rebuildUi();
            }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(14);
        rlp.gravity = Gravity.CENTER_HORIZONTAL;
        col.addView(reset, rlp);

        TextView credit = label("Spigen Pulse v" + RcspCodec.APP_VERSION + " · Developed by Asmit Upadhyay", 11, theme.fgDim, false, false);
        credit.setGravity(Gravity.CENTER);
        credit.setPadding(0, dp(16), 0, dp(8));
        col.addView(credit);
        return col;
    }

    // ── Simple Mode (Big, serene, effortless) ────────────────────────────────

    private View buildSimpleView() {
        RubberScrollView sv = new RubberScrollView(this);
        sv.setAccent(theme.accent);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(12), dp(22), dp(28));
        box.setGravity(Gravity.CENTER_HORIZONTAL);

        sHeroStage = new HeroStageView(this, theme);
        sHeroStage.setOptions(legacyMode, heroFloat, showParticles);
        box.addView(sHeroStage, new LinearLayout.LayoutParams(dp(190), dp(190)));

        sTitle = label("Headphones Ready", 22, theme.fg, true, false);
        sTitle.setGravity(Gravity.CENTER);
        box.addView(sTitle);
        sSub = label("Battery: --", 13.5f, theme.fgMuted, false, false);
        sSub.setGravity(Gravity.CENTER);
        sSub.setPadding(0, dp(4), 0, dp(12));
        box.addView(sSub);

        sConnBtn = makeGhostButton("Connect", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.90f);
                toggleConnect();
            }
        });
        box.addView(sConnBtn);

        String[][] sAnc = {{"anc", "Block\nNoise"}, {"transparency", "Hear\nAround"}, {"off", "Normal"}};
        LinearLayout ar = new LinearLayout(this);
        ar.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = dp(20);
        for (int i = 0; i < sAnc.length; i++) {
            final String key = sAnc[i][0];
            Button b = makeBigButton(sAnc[i][1], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onTopAnc(key);
                }
            });
            simpleAncBtns.put(key, b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            ar.addView(b, lp);
        }
        box.addView(ar, alp);

        LinearLayout vc = makeCard();
        LinearLayout vr = new LinearLayout(this);
        vr.setOrientation(LinearLayout.HORIZONTAL);
        vr.setGravity(Gravity.CENTER_VERTICAL);
        vr.addView(makeBigButton("− Quieter", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nudgeVolume(-1);
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sVolLbl = label("--%", 28, theme.fg, true, true);
        sVolLbl.setGravity(Gravity.CENTER);
        vr.addView(sVolLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.85f));
        vr.addView(makeBigButton("+ Louder", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nudgeVolume(1);
            }
        }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        vc.addView(vr);

        sMuteBtn = makeBigButton("Mute Sound", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMute();
            }
        });
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(10);
        vc.addView(sMuteBtn, mlp);
        addCard(box, vc, 16);

        LinearLayout pr = new LinearLayout(this);
        pr.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = dp(16);
        Object[][] pb = {
                {"◀ Back", KeyEvent.KEYCODE_MEDIA_PREVIOUS},
                {"⏯ Play", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE},
                {"Next ▶", KeyEvent.KEYCODE_MEDIA_NEXT}
        };
        for (int i = 0; i < pb.length; i++) {
            final int kc = (Integer) pb[i][1];
            Button b = makeBigButton((String) pb[i][0], new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sendMediaKey(kc);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = dp(8);
            pr.addView(b, lp);
        }
        box.addView(pr, plp);

        TextView cr = label("Spigen Pulse · Developed by Asmit Upadhyay", 11, theme.fgDim, false, false);
        cr.setGravity(Gravity.CENTER);
        cr.setPadding(0, dp(18), 0, 0);
        box.addView(cr);

        sv.addView(box);
        return sv;
    }

    // ── Sync State ───────────────────────────────────────────────────────────

    private void syncStateToUi() {
        syncing = true;
        try {
            RcspCodec.BleState st = bleState;
            SonyMdrCodec.SonyState sy = sonyState;
            boolean isSonyUi = sonyMode;
            boolean connChanged = (isSonyUi ? (sy != null && sy.connected) : st.connected) != lastConnForMotion;
            lastConnForMotion = isSonyUi ? (sy != null && sy.connected) : st.connected;
            if (connChanged && !legacyMode && sparkOverlay != null && lastConnForMotion) {
                final View host = simpleMode ? sHeroStage : heroStage;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        if (sparkOverlay != null && host != null) {
                            sparkOverlay.celebrateFromView(host, 44);
                        }
                    }
                });
            }

            String headerText;
            String homeText;
            if (isSonyUi) {
                String sModel = "auto".equals(sonyPreviewModel)
                        ? SonyMdrCodec.heroDisplayName(SonyMdrCodec.matchHeroKey(sy != null ? sy.name : "", "wh_1000xm5"))
                        : SonyMdrCodec.heroDisplayName(sonyPreviewModel);
                boolean sConn = sy != null && sy.connected;
                headerText = (sConn ? "● " : "○ ") + sModel + " · Sony";
                homeText = sConn ? (sy.statusText == null ? "Connected" : sy.statusText) : (sy != null && sy.statusText != null ? sy.statusText : "Sony Mode active");
                headerStatus.setTextColor(sConn ? theme.accent : theme.fgMuted);
                connBtn.setText(sConn ? "Disconnect" : "Connect");
                sConnBtn.setText(sConn ? "Disconnect" : "Connect");
                sTitle.setText(sConn ? "Sony Connected" : "Sony Ready");
                int sBat = (sy != null) ? sy.battery : -1;
                boolean sChg = sy != null && sy.batteryCharging;
                sSub.setText(sBat >= 0 ? "Battery: " + sBat + "%" + (sChg ? " (Charging)" : "") : (sy != null ? sy.statusText : "Not connected"));
                batRing.setBattery(sBat, sChg, legacyMode);
                String sonyAncKey = (sy != null && "nc".equals(sy.ancMode)) ? "noise_cancelling" : ((sy != null && "asm".equals(sy.ancMode)) ? "transparency" : "off");
                heroStage.setState(sConn, sonyAncKey);
                sHeroStage.setState(sConn, sonyAncKey);
            } else if (st.connected) {
                String batPart = st.battery >= 0 ? (" · " + st.battery + "%" + (st.charging ? " ⚡" : "")) : "";
                headerText = "● Connected" + batPart;
                headerStatus.setTextColor(theme.accent);
                homeText = (st.firmware.isEmpty() ? "Hardware ready" : "Firmware " + st.firmware) + batPart;
                connBtn.setText("Disconnect");
                sConnBtn.setText("Disconnect");
                sTitle.setText("Connected");
                sSub.setText(st.battery >= 0 ? "Battery: " + st.battery + "%" + (st.charging ? " (Charging)" : "") : st.statusText);
                batRing.setBattery(st.battery, st.charging, legacyMode);
                heroStage.setState(st.connected, st.ancKey);
                sHeroStage.setState(st.connected, st.ancKey);
            } else {
                headerText = "○ " + st.statusText;
                headerStatus.setTextColor(theme.fgMuted);
                homeText = st.statusText;
                connBtn.setText("Connect");
                sConnBtn.setText("Connect");
                sTitle.setText("Headphones Ready");
                sSub.setText(st.battery >= 0 ? "Battery: " + st.battery + "%" + (st.charging ? " (Charging)" : "") : st.statusText);
                batRing.setBattery(st.battery, st.charging, legacyMode);
                heroStage.setState(st.connected, st.ancKey);
                sHeroStage.setState(st.connected, st.ancKey);
            }
            animateStatusText(headerStatus, headerText, lastHeaderStatus, connChanged);
            animateStatusText(homeStatus, homeText, lastHomeStatus, false);
            lastHeaderStatus = headerText;
            lastHomeStatus = homeText;

            // P10 controls (disabled in Sony mode)
            boolean p10Ui = !isSonyUi;
            RcspCodec.AncMode m = RcspCodec.ancByKey(st.ancKey);
            String topGroup = "off".equals(st.ancKey) ? "off" : ("transparency".equals(st.ancKey) ? "transparency" : "anc");
            if ("anc".equals(topGroup)) lastAncGroup = st.ancKey;

            boolean ancGroupChanged = !topGroup.equals(lastAncTopGroup);
            lastAncTopGroup = topGroup;
            if (ancDock != null) {
                ancDock.setItemsEnabled(p10Ui && st.connected);
                ancDock.select(topGroup, ancGroupChanged);
            }
            for (Map.Entry<String, Button> e : simpleAncBtns.entrySet()) {
                boolean on = e.getKey().equals(topGroup);
                Button b = e.getValue();
                b.setEnabled(p10Ui && st.connected);
                b.setTextColor(on ? theme.accentFg : theme.fg);
                b.setBackground(roundRect(on ? theme.accent : theme.block, 16, on ? theme.accent : theme.border, 1));
                if (on && ancGroupChanged) bounce(b, 0.90f);
            }

            sceneRow.setVisibility("anc".equals(topGroup) ? View.VISIBLE : View.GONE);
            levelRow.setVisibility(("anc".equals(topGroup) && m.hasLevels) ? View.VISIBLE : View.GONE);
            for (Map.Entry<String, Button> e : sceneBtns.entrySet()) {
                e.getValue().setEnabled(p10Ui && st.connected);
                styleChip(e.getValue(), e.getKey().equals(st.ancKey));
            }
            for (Map.Entry<Integer, Button> e : levelBtns.entrySet()) {
                e.getValue().setEnabled(p10Ui && st.connected);
                styleChip(e.getValue(), e.getKey() == st.ancLevel);
            }
            ancDesc.setText(isSonyUi ? "Sony controls are in the Sony panel above." : (st.connected ? m.desc : "Connect your P10 to switch noise control"));

            gamingSwitch.setChecked(st.gamingMode);
            gamingSwitch.setEnabled(p10Ui && st.connected);

            for (Map.Entry<Integer, Button> e : sleepBtns.entrySet()) {
                Button b = e.getValue();
                b.setEnabled(p10Ui && st.connected);
                styleChip(b, e.getKey() == st.sleepMinutes);
            }

            eqView.setGains(st.eqGains, legacyMode);
            for (int i = 0; i < 10; i++) {
                if (eqSeeks[i] != null) {
                    float g = st.eqGains[i];
                    eqSeeks[i].setEnabled(p10Ui && st.connected);
                    eqSeeks[i].setProgress(Math.round(g * 2f) + 16, true);
                    eqValLbls[i].setText(RcspCodec.fmtDb(g));
                }
            }

            for (Map.Entry<String, Spinner> e : remapSpinners.entrySet()) {
                Spinner sp = e.getValue();
                sp.setEnabled(p10Ui && st.connected);
                Integer fn = st.keyMap.get(e.getKey());
                if (fn != null) {
                    int idx = fnIndex(fn);
                    sp.setTag(idx);
                    sp.setSelection(idx, false);
                }
            }

            if (sysInfoText != null) {
                if (isSonyUi) {
                    sysInfoText.setText(
                            "Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                            "Sony MAC: " + ((sy == null || sy.mac.isEmpty()) ? "—" : sy.mac) + "\n" +
                            "Name: " + ((sy == null || sy.name.isEmpty()) ? "—" : sy.name) + "\n" +
                            "Firmware: " + ((sy == null || sy.firmware.isEmpty()) ? "—" : sy.firmware) + "\n" +
                            "Protocol: " + ((sy == null || sy.protocolVersion.isEmpty()) ? "—" : sy.protocolVersion.toUpperCase()) + "\n" +
                            "Codec: " + ((sy == null || sy.audioCodec.isEmpty()) ? "—" : sy.audioCodec) + "\n" +
                            "ANC: " + ((sy == null) ? "—" : sy.ancMode) + "\n" +
                            "ASM Level: " + ((sy == null) ? "—" : String.valueOf(sy.asmLevel))
                    );
                } else {
                    sysInfoText.setText(
                            "Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n" +
                            "BLE MAC: " + (st.bleMac.isEmpty() ? "Searching…" : st.bleMac) + "\n" +
                            "Firmware: " + (st.firmware.isEmpty() ? "—" : st.firmware) + "\n" +
                            "ANC Raw: mode=" + st.ancModeRaw + " scene=" + st.ancSceneRaw + " level=" + st.ancLevel + "\n" +
                            "Write UUID: " + (st.writeUuid.isEmpty() ? "—" : st.writeUuid) + "\n" +
                            "Notify UUID: " + (st.notifyUuid.isEmpty() ? "—" : st.notifyUuid)
                    );
                }
            }
            if (packetLogText != null) {
                java.util.List<String> lines = (isSonyUi && sy != null) ? sy.log : st.log;
                if (lines == null || lines.isEmpty()) packetLogText.setText(isSonyUi ? "No Sony MDR packets yet." : "No BLE packets yet.");
                else {
                    StringBuilder sb = new StringBuilder();
                    int start = Math.max(0, lines.size() - 10);
                    for (int i = start; i < lines.size(); i++) {
                        if (i > start) sb.append('\n');
                        sb.append(lines.get(i));
                    }
                    packetLogText.setText(sb.toString());
                }
            }
        } finally {
            syncing = false;
        }
    }

    private void syncAudioToUi() {
        if (audio == null) return;
        int cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        int pct = Math.round(cur * 100f / max);
        boolean muted = cur == 0;
        if (volSeek != null) volSeek.setProgress(pct, true);
        if (volLbl != null) volLbl.setText(muted ? "Muted" : pct + "%");
        if (sVolLbl != null) sVolLbl.setText(muted ? "MUTED" : pct + "%");
        if (muteBtn != null) muteBtn.setText(muted ? "Unmute" : "Mute");
        if (sMuteBtn != null) sMuteBtn.setText(muted ? "Unmute Sound" : "Mute Sound");
    }

    // ── Actions ──────────────────────────────────────────────────────────────

    private void switchTab(String key) {
        switchTab(key, true);
    }

    private void switchTab(String key, boolean animate) {
        int oldIdx = tabIndex(activeTab);
        int newIdx = tabIndex(key);
        boolean changed = !key.equals(activeTab);
        activeTab = key;

        if (navDock != null) {
            navDock.select(key, animate && changed);
        }

        for (Map.Entry<String, View> e : tabPanels.entrySet()) {
            View p = e.getValue();
            boolean show = e.getKey().equals(key);
            if (!show) {
                p.animate().cancel();
                p.setVisibility(View.GONE);
                p.setAlpha(1f);
                p.setTranslationX(0f);
                p.setScaleX(1f);
                p.setScaleY(1f);
            } else {
                p.animate().cancel();
                p.setVisibility(View.VISIBLE);
                if (animate && changed && !legacyMode) {
                    float dir = newIdx >= oldIdx ? 1f : -1f;
                    p.setAlpha(0f);
                    p.setTranslationX(dir * dp(36));
                    p.setScaleX(0.965f);
                    p.setScaleY(0.965f);
                    p.animate()
                            .alpha(1f)
                            .translationX(0f)
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(330)
                            .setInterpolator(new OvershootInterpolator(1.18f))
                            .start();
                    animateTabChildren(p, newIdx >= oldIdx ? 1f : -1f);
                } else {
                    p.setAlpha(1f);
                    p.setTranslationX(0f);
                    p.setScaleX(1f);
                    p.setScaleY(1f);
                }
            }
        }
    }

    private static int tabIndex(String key) {
        switch (key) {
            case "home": return 0;
            case "eq": return 1;
            case "discover": return 2;
            case "settings": return 3;
            case "menu": return 3;
            case "buttons": return 3;
            default: return 0;
        }
    }

    private void bounce(View v, float minScale) {
        if (legacyMode || v == null) return;
        RubberTouch.bounce(v);
    }

    /** Crossfades a status label when its text changes (instant under Legacy Mode). */
    private void animateStatusText(TextView tv, String newText, String oldText, boolean pop) {
        if (tv == null) return;
        String next = newText == null ? "" : newText;
        String prev = oldText == null ? "" : oldText;
        tv.setText(next);
        if (legacyMode || next.equals(prev)) return;
        tv.animate().cancel();
        tv.setAlpha(0.25f);
        tv.setTranslationY(dp(4));
        if (pop) {
            tv.setScaleX(0.90f);
            tv.setScaleY(0.90f);
        } else {
            tv.setScaleX(1f);
            tv.setScaleY(1f);
        }
        tv.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(310)
                .setInterpolator(new OvershootInterpolator(pop ? 2.0f : 1.3f))
                .start();
    }

    /** Tactile rubber-band press for any button: squish, drag-stretch, elastic release. */
    private void installPressElastic(final View v) {
        if (v == null) return;
        RubberTouch.install(v);
    }

    private ViewGroup panelContent(View panel) {
        if (panel instanceof ScrollView) {
            ViewGroup sv = (ViewGroup) panel;
            if (sv.getChildCount() > 0 && sv.getChildAt(0) instanceof ViewGroup) {
                return (ViewGroup) sv.getChildAt(0);
            }
            return null;
        }
        return panel instanceof ViewGroup ? (ViewGroup) panel : null;
    }

    private void staggerChildren(ViewGroup vg, long baseDelayMs, float dir) {
        if (legacyMode || vg == null) return;
        int n = vg.getChildCount();
        for (int i = 0; i < n; i++) {
            View child = vg.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) continue;
            child.animate().cancel();
            child.setAlpha(0f);
            child.setTranslationY(dp(16));
            child.setTranslationX(dir * dp(12));
            child.setScaleX(0.985f);
            child.setScaleY(0.985f);
            child.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(baseDelayMs + Math.min(i, 8) * 36L)
                    .setDuration(340)
                    .setInterpolator(new DecelerateInterpolator(1.9f))
                    .start();
        }
    }

    private void animateTabChildren(View panel, float dir) {
        if (legacyMode) return;
        ViewGroup content = panelContent(panel);
        if (content != null) staggerChildren(content, 28L, dir);
    }

    private void animateHomeEntrance(LinearLayout col) {
        if (legacyMode || col == null) return;
        staggerChildren(col, 0L, 0f);
    }

    /** Cancels every active animator and snaps all transient transforms to rest. */
    private void freezeMotion(View v) {
        if (v == null) return;
        v.animate().cancel();
        RubberTouch.cancel(v);
        if (v instanceof RubberScrollView) ((RubberScrollView) v).snapToRest();
        if (v instanceof ElasticSliderView) ((ElasticSliderView) v).snapToRest();
        if (v instanceof ElasticPillDock) ((ElasticPillDock) v).setLegacy(true);
        v.setAlpha(1f);
        v.setTranslationX(0f);
        v.setTranslationY(0f);
        v.setScaleX(1f);
        v.setScaleY(1f);
        v.setRotation(0f);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) freezeMotion(g.getChildAt(i));
        }
    }

    private void openBluetoothSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Throwable t) {
            Toast.makeText(this, "Could not open Bluetooth settings", Toast.LENGTH_SHORT).show();
        }
    }

    private void applyAncLayoutTransition(LinearLayout card) {
        if (legacyMode) {
            card.setLayoutTransition(null);
            return;
        }
        LayoutTransition lt = new LayoutTransition();
        lt.enableTransitionType(LayoutTransition.CHANGING);
        lt.setDuration(LayoutTransition.APPEARING, 260);
        lt.setDuration(LayoutTransition.DISAPPEARING, 180);
        lt.setDuration(LayoutTransition.CHANGING, 300);
        lt.setInterpolator(LayoutTransition.APPEARING, new OvershootInterpolator(1.3f));
        lt.setInterpolator(LayoutTransition.CHANGING, new DecelerateInterpolator(1.8f));
        card.setLayoutTransition(lt);
    }

    private void onTopAnc(String group) {
        if (!bleState.connected) return;
        if ("off".equals(group)) ble.setAnc("off", -1);
        else if ("transparency".equals(group)) ble.setAnc("transparency", -1);
        else ble.setAnc(lastAncGroup, -1);
    }

    private void toggleConnect() {
        if (sonyMode) {
            if (!hasBlePermissions()) {
                requestBlePermissionsAndStart();
                return;
            }
            if (sonyState != null && sonyState.connected) sonyCtrl.disconnect();
            else sonyCtrl.reconnectNow();
            return;
        }
        if (!hasBlePermissions()) {
            requestBlePermissionsAndStart();
            return;
        }
        if (bleState.connected) ble.disconnect();
        else ble.reconnectNow();
    }

    private void nudgeVolume(int dir) {
        if (audio == null) return;
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                dir > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        syncAudioToUi();
    }

    private void toggleMute() {
        if (audio == null) return;
        if (Build.VERSION.SDK_INT >= 23) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0);
        } else {
            int cur = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, cur == 0 ? 5 : 0, 0);
        }
        main.postDelayed(new Runnable() {
            @Override
            public void run() {
                syncAudioToUi();
            }
        }, 60);
    }

    private void sendMediaKey(int keyCode) {
        if (audio == null) return;
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
        audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
    }

    private void cancelPendingEq() {
        if (pendingEqCommit != null) {
            main.removeCallbacks(pendingEqCommit);
            pendingEqCommit = null;
        }
    }

    private void copyJson() {
        try {
            JSONObject obj = new JSONObject();
            obj.put("app", RcspCodec.APP_NAME);
            obj.put("version", RcspCodec.APP_VERSION);
            obj.put("author", RcspCodec.APP_AUTHOR);
            obj.put("android_release", Build.VERSION.RELEASE);
            obj.put("android_sdk", Build.VERSION.SDK_INT);
            JSONObject b = new JSONObject();
            b.put("connected", bleState.connected);
            b.put("ble_mac", bleState.bleMac);
            b.put("firmware", bleState.firmware);
            b.put("battery", bleState.battery);
            b.put("charging", bleState.charging);
            b.put("anc_key", bleState.ancKey);
            b.put("anc_level", bleState.ancLevel);
            b.put("gaming_mode", bleState.gamingMode);
            JSONArray eq = new JSONArray();
            for (float g : bleState.eqGains) eq.put(g);
            b.put("eq_gains", eq);
            obj.put("ble", b);
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Spigen Pulse", obj.toString(2)));
                Toast.makeText(this, "Diagnostics JSON copied", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
        }
    }

    // ── Styling & System Bars ────────────────────────────────────────────────

    private void applySystemBars() {
        Window w = getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            try {
                w.getDecorView();
                WindowInsetsController ic = w.getInsetsController();
                if (ic != null) {
                    int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    ic.setSystemBarsAppearance(theme.isLight ? mask : 0, mask);
                }
            } catch (Throwable ignored) {
            }
        } else {
            w.setStatusBarColor(theme.bg);
            w.setNavigationBarColor(theme.surface);
            if (Build.VERSION.SDK_INT >= 23) {
                View decor = w.getDecorView();
                int flags = decor.getSystemUiVisibility();
                if (theme.isLight) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    private void applyEdgeInsets(final View target) {
        if (Build.VERSION.SDK_INT >= 30) {
            target.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
                @Override
                public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                    Insets sys = insets.getInsets(WindowInsets.Type.systemBars());
                    v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                    return insets;
                }
            });
        }
    }

    private View wrapScroll(View child) {
        RubberScrollView sv = new RubberScrollView(this);
        sv.setAccent(theme.accent);
        sv.addView(child, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private LinearLayout makeCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.setBackground(roundRect(theme.block, 20, theme.border, 1));
        c.setClickable(true);
        RubberTouch.install(c, 0.30f, true);
        return c;
    }

    private void addCard(LinearLayout parent, View card, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topMarginDp);
        parent.addView(card, lp);
    }

    private View hairline() {
        View v = new View(this);
        v.setBackgroundColor(theme.border);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.75f))));
        return v;
    }

    private LinearLayout makeSwitchRow(String title, String sub, boolean checked, final android.widget.CompoundButton.OnCheckedChangeListener cb) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(10), 0, dp(10));
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        info.addView(label(title, 13.5f, theme.fg, true, false));
        info.addView(label(sub, 11.5f, theme.fgMuted, false, false));
        final Switch sw = new Switch(this);
        sw.setChecked(checked);
        tintSwitch(sw);
        RubberTouch.install(sw, 0.55f, false);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton b, boolean isChecked) {
                if (!syncing && !MotionHub.isLegacy()) {
                    RubberTouch.stretch(b, isChecked ? 1.15f : 0.88f, isChecked ? 0.88f : 1.13f);
                }
                if (cb != null) cb.onCheckedChanged(b, isChecked);
            }
        });
        r.addView(info);
        r.addView(sw);
        return r;
    }

    private TextView label(String text, float sp, int color, boolean bold, boolean mono) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (mono) tv.setTypeface(Typeface.create(Typeface.MONOSPACE, bold ? Typeface.BOLD : Typeface.NORMAL));
        else if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private Button makeGhostButton(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(theme.fg);
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(roundRect(theme.pillBg, 999, theme.border, 1));
        installPressElastic(b);
        b.setOnClickListener(l);
        return b;
    }

    private void styleToggle(Button b, boolean on) {
        b.setTextColor(on ? theme.accentFg : theme.fgMuted);
        b.setBackground(roundRect(on ? theme.accent : theme.pillBg, 999, on ? theme.accent : theme.border, 1));
    }

    private Button makeChipButton(String text, final View.OnClickListener l) {
        Button b = makeGhostButton(text, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.90f);
                if (l != null) l.onClick(v);
            }
        });
        b.setTextSize(11.5f);
        b.setSingleLine(true);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        return b;
    }

    private void styleChip(Button b, boolean on) {
        b.setTextColor(on ? theme.accent : theme.fgMuted);
        b.setBackground(roundRect(
                on ? ThemePalette.withAlpha(theme.accent, 0x26) : theme.pillBg,
                999, on ? theme.accent : theme.border, 1
        ));
    }

    private Button makeBigButton(String text, final View.OnClickListener l) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextSize(14.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(theme.fg);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(16), dp(10), dp(16));
        b.setBackground(roundRect(theme.block, 18, theme.border, 1));
        installPressElastic(b);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                bounce(v, 0.91f);
                if (l != null) l.onClick(v);
            }
        });
        return b;
    }

    private GradientDrawable roundRect(int fill, float radiusDp, int stroke, float strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(Math.max(1, dp(strokeDp)), stroke);
        return d;
    }

    private void tintSwitch(Switch sw) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{theme.accent, theme.fgMuted}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{ThemePalette.withAlpha(theme.accent, 0x77), theme.track}));
    }

    private static int fnIndex(int fnId) {
        for (int i = 0; i < RcspCodec.KEY_FN_IDS.length; i++) {
            if (RcspCodec.KEY_FN_IDS[i] == fnId) return i;
        }
        return 0;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
