(() => {
  "use strict";

  const INTENSITY_MULT = { subtle: 0.48, balanced: 0.80, expressive: 1.18 };
  const POLL_MS = { fast: 1000, balanced: 1500, eco: 3500 };
  const esc = (v) => String(v ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const lerp = (cur, tgt, dt, rate = 9) => cur + (tgt - cur) * (1 - Math.exp(-rate * dt));
  const fmtDb = (v) => {
    if (Math.abs(v) < 0.05) return "0";
    if (Math.abs(v - Math.round(v)) < 0.05) return `${v > 0 ? "+" : ""}${Math.round(v)}`;
    return `${v > 0 ? "+" : ""}${v.toFixed(1)}`;
  };
  const hexToRgb = (hex) => {
    const h = (hex || "#2d6cdf").replace("#", "");
    return [parseInt(h.slice(0, 2), 16) || 45, parseInt(h.slice(2, 4), 16) || 108, parseInt(h.slice(4, 6), 16) || 223];
  };

  let state = null;
  let token = "";
  let builtMeta = false;
  let builtSonyMeta = false;
  let builtHeroCatalog = false;
  let lastHeroKey = "";
  let currentHeroUrl = "/hero.png";
  let heroPop = 1;
  let lastAncKey = "off";
  let lastAncGroup = "adaptive";
  let lastActiveConn = null;
  let lastActiveAncMode = "off";
  let eqTimer = null;
  let eqTouchUntil = 0;
  const EQ_TOUCH_MS = 1800;
  let volTimer = null;
  let pollHandle = null;
  let activePollMs = 1500;
  let activePage = "device";
  let rafHandle = null;

  const heroImg = new Image();
  heroImg.onload = () => {
    if (state?.settings.legacy_mode) flushLegacyFrame();
  };
  heroImg.onerror = () => {
    if (heroImg.src && !heroImg.src.endsWith("/hero.png")) {
      heroImg.src = "/hero.png";
    }
  };
  heroImg.src = "/hero.png";

  let phase = 0;
  let ancBlend = 0;
  let transBlend = 0;
  let connBlend = 0;
  let ripple = 1;
  let connBurst = 1;
  let prevConnected = null;
  let batDisplay = 0;
  let batPulse = 0;
  let batComet = 0;
  const eqTarget = new Array(10).fill(0);
  const eqDisplay = new Array(10).fill(0);
  let lastFrameMs = 0;
  let nextDrawMs = 0;
  let fpsCount = 0;
  let fpsWinStart = performance.now();
  let measuredFps = 0;

  const $ = (id) => document.getElementById(id);
  const $$ = (sel) => Array.from(document.querySelectorAll(sel));

  function byId(id) { const el = $(id); return el ? [el] : []; }

  async function postAction(action, extra = {}) {
    if (!token) return;
    try {
      await fetch("/api/action", {
        method: "POST",
        headers: { "Content-Type": "application/json", "X-Spigen-Token": token },
        body: JSON.stringify({ action, ...extra }),
      });
      setTimeout(poll, 90);
    } catch (_) {}
  }

  function goPage(page) {
    const isSony = state?.active_brand === "sony";
    if (isSony && page === "sound") page = "device";
    activePage = page;
    $$(".nav-item[data-page]").forEach((b) => b.classList.toggle("active", b.dataset.page === page));
    $$(".page").forEach((p) => p.classList.toggle("active", p.id === `page-${page}`));
    const devName = isSony
      ? (state?.sony?.name || state?.active_hero?.display_name || "Sony Headphones")
      : (state?.ble?.name || "SA-HP P10");
    const titleMap = { device: devName, sound: "Sound", tips: "Discover", menu: "Menu" };
    const eyebrowMap = { device: "MY DEVICE", sound: "SOUND", tips: "DISCOVER", menu: "MENU" };
    if ($("pageTitle")) $("pageTitle").textContent = titleMap[page] || "Sound Pulse";
    if ($("pageEyebrow")) $("pageEyebrow").textContent = eyebrowMap[page] || "";
    const content = $("content");
    if (content) content.scrollTop = 0;
    window.scrollTo({ top: 0, behavior: state?.settings.legacy_mode ? "auto" : "smooth" });
    if (state?.settings.legacy_mode) flushLegacyFrame();
  }

  function applyTheme(t, legacy) {
    const r = document.documentElement.style;
    const [ar, ag, ab] = hexToRgb(t.accent);
    r.setProperty("--bg", t.bg);
    r.setProperty("--surface", t.surface);
    r.setProperty("--block", t.block);
    r.setProperty("--pill-bg", t.pill_bg);
    r.setProperty("--pill-hover", t.pill_hover);
    r.setProperty("--fg", t.fg);
    r.setProperty("--fg-muted", t.fg_muted);
    r.setProperty("--fg-dim", t.fg_dim);
    r.setProperty("--accent", t.accent);
    r.setProperty("--accent-fg", t.accent_fg);
    r.setProperty("--accent-soft", `rgba(${ar},${ag},${ab},0.12)`);
    r.setProperty("--border", t.border);
    r.setProperty("--border-strong", t.border_strong);
    r.setProperty("--track", t.track);
    r.setProperty("--ms", legacy ? "0ms" : "160ms");
    document.body.classList.toggle("frosted", !!t.frosted);
    document.body.classList.toggle("legacy", !!legacy);
  }
  function buildSceneRow(container, modes) {
    if (!container) return;
    container.innerHTML = "";
    modes.filter((m) => !["off", "transparency"].includes(m.key)).forEach((m) => {
      const b = document.createElement("button");
      b.className = "chip";
      b.type = "button";
      b.dataset.scene = m.key;
      b.textContent = m.title;
      b.onclick = () => postAction("anc", { key: m.key });
      container.appendChild(b);
    });
  }

  function buildPresetRow(container, presets) {
    if (!container) return;
    container.innerHTML = "";
    Object.entries(presets).forEach(([name, gains]) => {
      const b = document.createElement("button");
      b.className = "chip";
      b.type = "button";
      b.textContent = name;
      b.onclick = () => {
        if (eqTimer) { clearTimeout(eqTimer); eqTimer = null; }
        eqTouchUntil = performance.now() + EQ_TOUCH_MS;
        gains.forEach((g, i) => {
          eqTarget[i] = g;
          if (state?.settings.legacy_mode) eqDisplay[i] = g;
          const sc = $(`eqs-${i}`);
          const vl = $(`eqv-${i}`);
          if (sc) sc.value = String(g);
          if (vl) vl.textContent = fmtDb(g);
        });
        postAction("eq", { gains });
      };
      container.appendChild(b);
    });
  }

  function buildMetaOnce(s) {
    if (builtMeta) return;
    builtMeta = true;

    buildSceneRow($("sceneRow"), s.meta.anc_modes);
    buildSceneRow($("sceneRowSound"), s.meta.anc_modes);
    buildPresetRow($("presetRow"), s.meta.eq_presets);
    buildPresetRow($("presetRowPreview"), s.meta.eq_presets);

    const faders = $("eqFaders");
    if (faders) {
      faders.innerHTML = "";
      s.meta.eq_labels.forEach((lbl, idx) => {
        const col = document.createElement("div");
        col.className = "eq-col";
        const val = document.createElement("span");
        val.className = "eq-val";
        val.id = `eqv-${idx}`;
        val.textContent = "0";
        const sc = document.createElement("input");
        sc.type = "range";
        sc.min = "-8"; sc.max = "8"; sc.step = "0.5"; sc.value = "0";
        sc.id = `eqs-${idx}`;
        const markTouched = () => { eqTouchUntil = performance.now() + EQ_TOUCH_MS; };
        sc.addEventListener("pointerdown", markTouched);
        sc.addEventListener("touchstart", markTouched, { passive: true });
        sc.oninput = () => {
          const g = parseFloat(sc.value);
          val.textContent = fmtDb(g);
          eqTarget[idx] = g;
          eqTouchUntil = performance.now() + EQ_TOUCH_MS;
          if (state?.settings.legacy_mode) { eqDisplay[idx] = g; flushLegacyFrame(); }
          const gains = s.meta.eq_labels.map((_, i) => parseFloat($(`eqs-${i}`).value));
          if (eqTimer) clearTimeout(eqTimer);
          eqTimer = setTimeout(() => { eqTimer = null; postAction("eq", { gains }); }, 70);
        };
        const fl = document.createElement("span");
        fl.className = "eq-lbl";
        fl.textContent = lbl;
        col.append(val, sc, fl);
        faders.appendChild(col);
      });
    }

    const remapCard = $("remapCard");
    if (remapCard) {
      remapCard.innerHTML = "";
      s.meta.remap_rows.forEach((row) => {
        const r = document.createElement("div");
        r.className = "kv-row";
        const left = document.createElement("div");
        left.innerHTML = `<div class="kv-title">${esc(row.badge)} · ${esc(row.label)}</div><div class="kv-sub">${esc(row.gesture)}</div>`;
        const sel = document.createElement("select");
        sel.id = `rm-${row.key_num}-${row.action}`;
        s.meta.key_functions.forEach((fn) => {
          const opt = document.createElement("option");
          opt.value = fn.id;
          opt.textContent = fn.label;
          sel.appendChild(opt);
        });
        sel.value = String(row.default_fn);
        sel.onchange = () => postAction("remap", { key_num: row.key_num, action: row.action, fn: parseInt(sel.value, 10) });
        r.append(left, sel);
        remapCard.appendChild(r);
      });
    }

    const sleepRow = $("sleepRow");
    if (sleepRow) {
      sleepRow.innerHTML = "";
      [[s.meta.sleep_off, "Off"], [15, "15m"], [30, "30m"], [60, "60m"], [90, "90m"], [120, "120m"]].forEach(([mins, label]) => {
        const b = document.createElement("button");
        b.className = "chip";
        b.type = "button";
        b.dataset.sleep = String(mins);
        b.textContent = label;
        b.onclick = () => postAction("sleep", { minutes: mins });
        sleepRow.appendChild(b);
      });
    }
  }

  let lastThemeSig = "";
  let volOptimistic = null;
  let volOptimisticUntil = 0;

  function renderThemeGrid(s) {
    const sig = s.themes.map((t) => `${t.key}:${t.accent}:${t.key === s.settings.theme}`).join("|");
    if (sig === lastThemeSig) return;
    lastThemeSig = sig;
    const grid = $("themeGrid");
    if (!grid) return;
    grid.innerHTML = "";
    s.themes.forEach((th) => {
      const b = document.createElement("button");
      b.className = "theme-card" + (th.key === s.settings.theme ? " on" : "");
      b.type = "button";
      b.title = th.desc || "";
      const sub = th.key === "system" ? th.accent.toUpperCase() : (th.frosted ? "Glass" : (th.is_light ? "Light" : "Dark"));
      b.innerHTML = `<span class="theme-swatch" style="background:linear-gradient(135deg,${esc(th.bg)} 45%,${esc(th.accent)} 46%);border-color:${esc(th.accent)}"></span><div><div class="theme-name">${esc(th.name)}</div><div class="theme-sub">${esc(sub)}</div></div>`;
      b.onclick = () => postAction("settings", { updates: { theme: th.key } });
      grid.appendChild(b);
    });
  }
  function setText(id, value) { const el = $(id); if (el) el.textContent = value; }
  function setClass(id, cls, on) { const el = $(id); if (el) el.classList.toggle(cls, on); }

  function render(s) {
    state = s;
    token = s.token;
    buildMetaOnce(s);
    const cfg = s.settings;
    const ble = s.ble;
    const sy = s.sony || {};
    const isSony = s.active_brand === "sony";
    const audio = s.audio;
    const legacy = !!cfg.legacy_mode;

    applyTheme(s.theme, legacy);
    renderThemeGrid(s);

    // Sony Mode toggle & body adaptation
    document.body.classList.toggle("sony-mode", isSony);
    const smBtn = $("sonyModeToggle");
    if (smBtn) {
      smBtn.classList.toggle("on", isSony);
      smBtn.setAttribute("aria-pressed", isSony ? "true" : "false");
    }
    setText("railSub", isSony ? (s.active_hero?.display_name || "Sony Mode") : (ble.name || "SA-HP P10"));

    // Populate Sony 3D model gallery selector once
    if (!builtHeroCatalog && Array.isArray(s.model_heroes) && s.model_heroes.length) {
      builtHeroCatalog = true;
      const sel = $("sonyModelSelect");
      if (sel) {
        sel.innerHTML = `<option value="auto">Auto-detect model</option>` +
          s.model_heroes.map((m) => `<option value="${esc(m.key)}">${esc(m.display_name)}</option>`).join("");
        sel.onchange = (e) => postAction("settings", { updates: { sony_preview_model: e.target.value } });
      }
    }
    setClass("sonyModelPickerRow", "hidden", !isSony);
    const mSel = $("sonyModelSelect");
    if (mSel && document.activeElement !== mSel) mSel.value = cfg.sony_preview_model || "auto";

    // Swap 2D studio hero image automatically when connected device/model changes
    const newHeroKey = s.active_hero?.key || "spigen_p10";
    const newHeroUrl = s.active_hero?.image_url || "/hero.png";
    if (newHeroUrl !== currentHeroUrl) {
      currentHeroUrl = newHeroUrl;
      heroImg.src = newHeroUrl;
    }
    if (newHeroKey !== lastHeroKey) {
      lastHeroKey = newHeroKey;
      if (!legacy) heroPop = 0.88;
    }

    // Build Sony preset/mode/sleep chips once
    if (!builtSonyMeta && s.sony_meta) {
      builtSonyMeta = true;
      const pr = $("sonyPresetRow");
      if (pr) {
        pr.innerHTML = "";
        s.sony_meta.eq_presets.forEach((p) => {
          const b = document.createElement("button");
          b.className = "chip";
          b.type = "button";
          b.dataset.sonyPreset = String(p.id);
          b.textContent = p.name;
          b.onclick = () => postAction("sony_eq_preset", { preset_id: p.id });
          pr.appendChild(b);
        });
      }
      const cm = $("sonyConnModeRow");
      if (cm) {
        cm.innerHTML = "";
        s.sony_meta.connection_modes.forEach((m) => {
          const b = document.createElement("button");
          b.className = "chip";
          b.type = "button";
          b.dataset.sonyMode = String(m.id);
          b.textContent = m.label;
          b.onclick = () => postAction("sony_connection_mode", { mode: m.id });
          cm.appendChild(b);
        });
      }
      const sl = $("sonySleepRow");
      if (sl) {
        sl.innerHTML = "";
        s.sony_meta.auto_power_off.forEach((o) => {
          const b = document.createElement("button");
          b.className = "chip";
          b.type = "button";
          b.dataset.sonySleep = String(o.minutes);
          b.textContent = o.label;
          b.onclick = () => postAction("sony_auto_power_off", { minutes: o.minutes });
          sl.appendChild(b);
        });
      }
    }

    setClass("sonyPanel", "hidden", !isSony);
    setClass("spigenSoundSection", "hidden", isSony);
    setClass("sonyPowerOffBtn", "hidden", !isSony || !sy.connected);
    setClass("metaCodec", "hidden", !isSony || !sy.audio_codec);
    const hasTws = isSony && (sy.battery_left >= 0 || sy.battery_right >= 0 || sy.battery_case >= 0);
    setClass("twsBatteryRow", "hidden", !hasTws);
    if (hasTws) {
      setText("batLeftChip", sy.battery_left >= 0 ? `L ${sy.battery_left}%${sy.left_charging ? "⚡" : ""}` : "L —");
      setText("batRightChip", sy.battery_right >= 0 ? `R ${sy.battery_right}%${sy.right_charging ? "⚡" : ""}` : "R —");
      setText("batCaseChip", sy.battery_case >= 0 ? `Case ${sy.battery_case}%${sy.case_charging ? "⚡" : ""}` : "Case —");
    }
    if (isSony) {
      setText("heroBrandEyebrow", `SONY SOUND CONNECT · ${(sy.protocol_version || "v2").toUpperCase()}`);
      setText("metaCodec", sy.audio_codec || "");
      $$(".seg-btn[data-sony-anc]").forEach((b) => {
        b.classList.toggle("on", b.dataset.sonyAnc === sy.anc_mode);
        b.classList.toggle("active", b.dataset.sonyAnc === sy.anc_mode);
        b.disabled = !sy.connected;
      });
      setText("sonyAncBadge", (sy.anc_mode || "off").toUpperCase());
      setClass("sonyAncBadge", "on", sy.connected && sy.anc_mode !== "off");
      setText("sonyAncDesc", sy.connected ? (sy.anc_mode === "asm" ? `Ambient Sound level ${sy.asm_level}/20${sy.asm_voice ? " · Voice Focus" : ""}` : (sy.anc_mode === "nc" ? "Active Noise Canceling engaged" : "Noise control off")) : (sy.status_text || "Pair Sony headphones to connect"));
      setClass("sonyAsmLevelRow", "hidden", sy.anc_mode !== "asm");
      const asmSl = $("sonyAsmSlider");
      if (asmSl && document.activeElement !== asmSl) asmSl.value = String(sy.asm_level ?? 10);
      setText("sonyAsmVal", String(sy.asm_level ?? 10));
      const asmV = $("sonyAsmVoice"); if (asmV) { asmV.checked = !!sy.asm_voice; asmV.disabled = !sy.connected; }
      const sD = $("sonyDsee"); if (sD) { sD.checked = !!sy.dsee_enabled; sD.disabled = !sy.connected; }
      const sS = $("sonySpeak"); if (sS) { sS.checked = !!sy.speak_to_chat; sS.disabled = !sy.connected; }
      const sW = $("sonyWear"); if (sW) { sW.checked = !!sy.wearing_detection; sW.disabled = !sy.connected; }
      const sV = $("sonyVg"); if (sV) { sV.checked = !!sy.voice_guidance; sV.disabled = !sy.connected; }
      const cbSl = $("sonyClearBassSlider");
      if (cbSl && document.activeElement !== cbSl) cbSl.value = String(sy.clear_bass ?? 0);
      if (cbSl) cbSl.disabled = !sy.connected;
      setText("sonyClearBassVal", (sy.clear_bass > 0 ? "+" : "") + String(sy.clear_bass ?? 0));
      $$(".chip[data-sony-preset]").forEach((b) => { b.classList.toggle("on", parseInt(b.dataset.sonyPreset, 10) === sy.eq_preset_id); b.disabled = !sy.connected; });
      $$(".chip[data-sony-mode]").forEach((b) => { b.classList.toggle("on", parseInt(b.dataset.sonyMode, 10) === sy.connection_mode); b.disabled = !sy.connected; });
      $$(".chip[data-sony-sleep]").forEach((b) => { b.classList.toggle("on", parseInt(b.dataset.sonySleep, 10) === sy.auto_power_off); b.disabled = !sy.connected; });
    } else {
      setText("heroBrandEyebrow", "SPIGEN AUDIO");
    }

    const simple = !!cfg.simple_mode;
    setClass("simpleToggle", "on", simple);
    setClass("simpleView", "hidden", !simple);
    setClass("content", "hidden", simple);
    setClass("bottomNav", "hidden", simple);

    const devName = isSony ? (sy.connected && sy.name ? sy.name : (s.active_hero?.display_name || "Sony Headphones")) : (ble.name || "SA-HP P10");
    setText("heroName", devName);
    setText("pageTitle", activePage === "device" ? devName : ($("pageTitle")?.textContent || devName));
    if (activePage === "device") setText("pageTitle", devName);

    const activeConn = isSony ? sy.connected : ble.connected;
    const activeConnecting = isSony ? sy.connecting : ble.connecting;
    const activeBat = isSony ? (sy.battery >= 0 ? sy.battery : null) : ble.battery;
    const activeChg = isSony ? sy.battery_charging : ble.charging;
    const activeFw = isSony ? sy.firmware : ble.firmware;
    const activeMac = isSony ? sy.mac : ble.ble_mac;

    const connText = activeConn ? "Connected" : (activeConnecting ? "Connecting…" : "Not connected");
    setText("connPill", connText);
    setClass("connPill", "live", !!activeConn);

    const statusText = activeConn
      ? (activeChg ? "Charging over USB" : "Ready")
      : ((isSony ? sy.status_text : ble.status_text) || "Searching for your headphones…");
    setText("heroStatus", statusText);
    setText("metaFw", `FW ${activeFw || "—"}`);
    setText("metaMac", activeMac || (isSony ? "RFCOMM —" : "BLE —"));
    setText("batteryLabel", activeBat != null ? `${activeBat}%` : "Battery");
    setText("batterySub", activeBat == null ? (activeConn ? "Reading…" : "Not connected") : (activeChg ? "Charging" : "Remaining"));

    setText("connBtn", activeConn ? "Disconnect" : (activeConnecting ? "Connecting…" : "Connect"));
    setText("sConnBtn", activeConn ? "Disconnect" : (activeConnecting ? "Connecting…" : "Connect"));
    setText("sTitle", activeConn ? "Headphones Connected" : "Headphones Ready");
    setText("sSub", activeBat != null ? `Battery: ${activeBat}%${activeChg ? " (Charging)" : ""}` : statusText);

    const activeAncKey = isSony ? (sy.anc_mode || "off") : (ble.anc_key || "off");
    if (activeAncKey !== lastActiveAncMode && !legacy) ripple = 0;
    lastActiveAncMode = activeAncKey;
    if (ble.anc_key !== lastAncKey) lastAncKey = ble.anc_key;
    const justConnected = activeConn && lastActiveConn === false;
    if (activeConn !== lastActiveConn) {
      if (justConnected && !legacy) connBurst = 0;
      lastActiveConn = activeConn;
    }
    const ancDef = s.meta.anc_modes.find((m) => m.key === ble.anc_key) || s.meta.anc_modes[s.meta.anc_modes.length - 1];
    const topGroup = ble.anc_key === "off" ? "off" : (ble.anc_key === "transparency" ? "transparency" : "anc");
    if (topGroup === "anc") lastAncGroup = ble.anc_key;

    $$(".seg-btn[data-top], .big-btn[data-top]").forEach((b) => {
      b.classList.toggle("on", b.dataset.top === topGroup);
      b.classList.toggle("active", b.dataset.top === topGroup);
      b.disabled = !ble.connected || isSony;
    });
    const ancDesc = isSony
      ? (sy.connected ? "Sony ambient control is active above." : "Switch to Sony mode and connect to use Sony ambient control.")
      : (ble.connected ? ancDef.desc : `${ble.status_text || "Searching…"} · tap Refresh to re-attach`);
    setText("ancDesc", ancDesc);
    setText("ancDescSound", ancDesc);
    const badge = topGroup === "anc" ? (ancDef.short || ancDef.title || "ANC").toUpperCase() : (topGroup === "transparency" ? "AMBIENT" : "OFF");
    setText("ancStateBadge", badge);
    setText("ancStateBadgeSound", badge);
    setClass("ancStateBadge", "on", ble.connected && topGroup !== "off" && !isSony);
    setClass("ancStateBadgeSound", "on", ble.connected && topGroup !== "off" && !isSony);

    ["sceneRow", "sceneRowSound"].forEach((id) => {
      const el = $(id);
      if (el) el.classList.toggle("hidden", topGroup !== "anc" || isSony);
    });
    ["levelRow", "levelRowSound"].forEach((id) => {
      const el = $(id);
      if (el) el.classList.toggle("hidden", !(topGroup === "anc" && ancDef.has_levels) || isSony);
    });
    $$(".chip[data-scene]").forEach((b) => b.classList.toggle("on", b.dataset.scene === ble.anc_key));
    $$(".chip[data-lvl]").forEach((b) => b.classList.toggle("on", parseInt(b.dataset.lvl, 10) === ble.anc_level));

    ["gamingSwitch", "gamingSwitchSound"].forEach((id) => {
      const el = $(id);
      if (el) { el.checked = !!ble.gaming_mode; el.disabled = !ble.connected || isSony; }
    });
    setText("gamingFoot", isSony ? "Gaming mode is a Spigen P10 hardware feature." : (ble.gaming_mode ? "Gaming Mode is on." : "Stored on headset hardware."));

    // Sony mode isolates P10-only UI
    setClass("spigenDeviceSection", "hidden", isSony);
    $$(".nav-item[data-page='sound']").forEach((b) => b.classList.toggle("hidden", isSony));
    if (isSony && activePage === "sound") goPage("device");

    // Audio
    const canAudio = !!audio.available;
    ["volSlider", "volSliderSound"].forEach((id) => { const el = $(id); if (el) el.disabled = !canAudio; });
    ["muteBtn", "muteBtnSound", "sMuteBtn", "sVolDown", "sVolUp"].forEach((id) => { const el = $(id); if (el) el.disabled = !canAudio; });
    if (canAudio) {
      if (volOptimistic !== null && (performance.now() >= volOptimisticUntil || audio.volume_pct === volOptimistic)) {
        volOptimistic = null;
      }
      const dv = volOptimistic !== null ? volOptimistic : audio.volume_pct;
      ["volSlider", "volSliderSound"].forEach((id) => {
        const el = $(id);
        if (el && document.activeElement !== el) el.value = String(dv);
      });
      setText("volLbl", `${dv}%`);
      setText("volLblSound", `${dv}%`);
      setText("sVolLbl", audio.muted ? "MUTED" : `${dv}%`);
      const muteLabel = audio.muted ? "Unmute" : "Mute";
      setText("muteBtn", muteLabel);
      setText("muteBtnSound", muteLabel);
      setText("sMuteBtn", audio.muted ? "Unmute Sound" : "Mute Sound");
      const hint = audio.sink_name || "System output";
      setText("audioHint", hint);
      setText("audioHintSound", hint);
    } else {
      setText("volLbl", "--%");
      setText("volLblSound", "--%");
      setText("sVolLbl", "--%");
      setText("audioHint", "Install pycaw on Windows for master volume control.");
      setText("audioHintSound", "Install pycaw on Windows for master volume control.");
    }

    // EQ
    const eqEditing = performance.now() < eqTouchUntil;
    ble.eq_gains.forEach((g, i) => {
      const sc = $(`eqs-${i}`);
      if (sc) sc.disabled = !ble.connected;
      if (eqEditing) return;
      eqTarget[i] = g;
      if (legacy) eqDisplay[i] = g;
      if (sc && document.activeElement !== sc) {
        if (Math.abs(parseFloat(sc.value) - g) > 0.01) {
          sc.value = String(g);
          const vl = $(`eqv-${i}`);
          if (vl) vl.textContent = fmtDb(g);
        } else {
          const vl = $(`eqv-${i}`);
          if (vl && vl.textContent !== fmtDb(g)) vl.textContent = fmtDb(g);
        }
      }
    });

    // Key remap
    s.meta.remap_rows.forEach((row) => {
      const sel = $(`rm-${row.key_num}-${row.action}`);
      if (!sel) return;
      sel.disabled = !ble.connected;
      const v = ble.key_map[`${row.key_num}:${row.action}`];
      if (v !== undefined) sel.value = String(v);
    });

    // Sleep
    $$(".chip[data-sleep]").forEach((b) => {
      b.classList.toggle("on", parseInt(b.dataset.sleep, 10) === ble.sleep_minutes);
      b.disabled = !ble.connected;
    });

    // Settings controls
    const swLegacy = $("swLegacy");
    if (swLegacy) swLegacy.checked = legacy;
    const swPause = $("swPause");
    const swFloat = $("swFloat");
    const swParticles = $("swParticles");
    const swHarman = $("swHarman");
    if (swPause) swPause.checked = !!cfg.pause_unfocused;
    if (swFloat) swFloat.checked = !!cfg.hero_float;
    if (swParticles) swParticles.checked = !!cfg.particles;
    if (swHarman) swHarman.checked = !!cfg.harman_overlay;
    [swPause, swFloat, swParticles].forEach((el) => { if (el) el.disabled = legacy; });
    $$(".chip[data-fps]").forEach((b) => b.classList.toggle("on", b.dataset.fps === cfg.fps_mode));
    $$(".chip[data-int]").forEach((b) => b.classList.toggle("on", b.dataset.int === cfg.anim_intensity));
    $$(".chip[data-poll]").forEach((b) => b.classList.toggle("on", b.dataset.poll === (cfg.poll_rate || "balanced")));
    const desiredPoll = POLL_MS[cfg.poll_rate] || 1500;
    if (desiredPoll !== activePollMs) {
      activePollMs = desiredPoll;
      if (pollHandle) clearInterval(pollHandle);
      pollHandle = setInterval(poll, activePollMs);
    }

    // Device info / diagnostics
    const infoRows = isSony ? [
      ["Device", devName],
      ["Brand", "Sony (Tandem)"],
      ["Connection", connText],
      ["Battery", sy.battery != null && sy.battery >= 0 ? `${sy.battery}%${sy.battery_charging ? " (Charging)" : ""}` : "—"],
      ["Firmware", sy.firmware || "—"],
      ["MAC / UUID", sy.mac || "—"],
      ["Model", sy.model_name || s.active_hero?.display_name || "—"],
      ["Protocol", (sy.protocol_version || "—").toUpperCase()],
      ["Codec", sy.audio_codec || "—"],
      ["ANC", sy.anc_mode || "—"],
    ] : [
      ["Device", devName],
      ["Brand", "Spigen (RCSP)"],
      ["Connection", connText],
      ["Battery", ble.battery != null ? `${ble.battery}%${ble.charging ? " (Charging)" : ""}` : "—"],
      ["Firmware", ble.firmware || "—"],
      ["BLE MAC", ble.ble_mac || "Searching…"],
      ["ANC Raw State", `mode=${ble.anc_mode_raw} scene=${ble.anc_scene_raw} level=${ble.anc_level}`],
    ];
    const devInfo = $("deviceInfoCard");
    if (devInfo) {
      devInfo.innerHTML = infoRows.map(([k, v]) => `<div class="kv-row"><span class="kv-title">${esc(k)}</span><span class="mono">${esc(v)}</span></div>`).join("");
    }
    const sysInfo = $("sysInfoCard");
    if (sysInfo) {
      const sysRows = isSony ? [
        ["Platform", s.platform],
        ["Sony MAC", sy.mac || "—"],
        ["Firmware", sy.firmware || "—"],
        ["Model", sy.model_name || "—"],
        ["Protocol", (sy.protocol_version || "—").toUpperCase()],
        ["Codec", sy.audio_codec || "—"],
        ["ANC Mode", sy.anc_mode || "—"],
        ["ASM Level", sy.asm_level != null ? String(sy.asm_level) : "—"],
      ] : [
        ["Platform", s.platform],
        ["BLE Control MAC", ble.ble_mac || "Searching…"],
        ["Firmware", ble.firmware || "—"],
        ["ANC Raw State", `mode=${ble.anc_mode_raw} scene=${ble.anc_scene_raw} level=${ble.anc_level}`],
        ["GATT Write UUID", ble.write_uuid || "—"],
        ["GATT Notify UUID", ble.notify_uuid || "—"],
      ];
      sysInfo.innerHTML = sysRows.map(([k, v]) => `<div class="kv-row"><span class="kv-title">${esc(k)}</span><span class="mono">${esc(v)}</span></div>`).join("");
    }
    const log = $("packetLog");
    if (log) {
      const lines = isSony ? (sy.tx_rx_log || []) : (ble.tx_rx_log || []);
      log.textContent = lines.length ? lines.join("\n") : (isSony ? "No Sony MDR packets yet." : "No BLE packets yet.");
    }
    setText("aboutVersion", `Version ${s.version || "—"} · ${s.platform || ""}`);

    const activeBatForAnim = isSony ? (sy.battery >= 0 ? sy.battery : null) : ble.battery;
    if (legacy && activeBatForAnim != null) batDisplay = activeBatForAnim;
    syncAnimationLoop();
  }
  function drawHero(canvasId) {
    const c = $(canvasId);
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height, cx = w / 2, cy = h / 2, maxR = Math.min(w, h) / 2 - 8;
    ctx.clearRect(0, 0, w, h);

    const isSony = state.active_brand === "sony";
    const [ar, ag, ab] = hexToRgb(isSony ? "#5e7be0" : state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const connected = isSony ? !!(state.sony && state.sony.connected) : !!state.ble.connected;

    // Soft ambient radial aura
    const glowR = maxR * 0.98;
    const g = ctx.createRadialGradient(cx, cy, maxR * 0.10, cx, cy, glowR);
    g.addColorStop(0, `rgba(${ar},${ag},${ab},${connected ? 0.24 : 0.09})`);
    g.addColorStop(0.55, `rgba(${ar},${ag},${ab},${connected ? 0.07 : 0.02})`);
    g.addColorStop(1, `rgba(${ar},${ag},${ab},0)`);
    ctx.fillStyle = g;
    ctx.beginPath(); ctx.arc(cx, cy, glowR, 0, Math.PI * 2); ctx.fill();

    // Outer acoustic halo ring
    const ringR = maxR - 14;
    ctx.lineWidth = 2;
    ctx.strokeStyle = `rgba(${fr},${fg},${fb},${connected ? 0.16 : 0.09})`;
    ctx.beginPath(); ctx.arc(cx, cy, ringR, 0, Math.PI * 2); ctx.stroke();

    if (connected) {
      const start = legacy ? -Math.PI * 0.65 : phase * 0.85;
      ctx.lineWidth = 3; ctx.lineCap = "round";
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},0.80)`;
      ctx.beginPath(); ctx.arc(cx, cy, ringR, start, start + Math.PI * 0.62); ctx.stroke();
    }

    // Mode-change ripple burst
    if (!legacy && ripple < 1) {
      const e = 1 - Math.pow(1 - ripple, 3);
      ctx.lineWidth = 2.4 * (1 - 0.55 * ripple);
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${(1 - ripple) * 0.55})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR * (0.48 + 0.50 * e), 0, Math.PI * 2); ctx.stroke();
    }

    // Crisp 2D studio product image with subtle hover & scale-pop
    if (heroImg.complete && heroImg.naturalWidth > 0) {
      const bob = (!legacy && state.settings.hero_float) ? Math.sin(phase * 1.4) * (h * 0.015) : 0;
      const sc = legacy ? 1 : heroPop;
      const drawSize = Math.min(w, h) * 0.78 * sc;
      const iw = heroImg.naturalWidth;
      const ih = heroImg.naturalHeight;
      const ratio = iw / ih;
      const dw = ratio >= 1 ? drawSize : drawSize * ratio;
      const dh = ratio >= 1 ? drawSize / ratio : drawSize;
      ctx.save();
      ctx.globalAlpha = connected ? 1 : 0.82;
      ctx.drawImage(heroImg, cx - dw / 2, cy - dh / 2 + bob, dw, dh);
      ctx.restore();
    }
  }

  function drawBattery() {
    const c = $("batteryCanvas");
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height, cx = w / 2, cy = h / 2, r = w / 2 - 9;
    ctx.clearRect(0, 0, w, h);
    const isSony = state.active_brand === "sony";
    const sy = state.sony || {};
    const [ar, ag, ab] = hexToRgb(isSony ? "#5e7be0" : state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const bat = isSony ? (sy.battery >= 0 ? sy.battery : null) : state.ble.battery;
    const charging = isSony ? !!sy.battery_charging : !!state.ble.charging;

    for (let i = 0; i < 24; i++) {
      const a = (i * 15 - 90) * Math.PI / 180;
      const len = i % 6 === 0 ? 6 : 3;
      const r1 = r + 3.2;
      const r0 = r1 - len;
      ctx.lineWidth = 1.8;
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},${i % 6 === 0 ? 0.17 : 0.09})`;
      ctx.beginPath();
      ctx.moveTo(cx + Math.cos(a) * r0, cy + Math.sin(a) * r0);
      ctx.lineTo(cx + Math.cos(a) * r1, cy + Math.sin(a) * r1);
      ctx.stroke();
    }

    ctx.lineWidth = 5.2; ctx.lineCap = "round";
    ctx.strokeStyle = `rgba(${fr},${fg},${fb},0.12)`;
    ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.stroke();

    if (bat != null) {
      const frac = Math.max(0, Math.min(1, batDisplay / 100));
      let ac = [ar, ag, ab];
      if (!charging && bat <= 15) ac = [255, 90, 95];
      else if (!charging && bat <= 30) ac = [255, 176, 32];
      const [cr, cg, cb] = ac;
      const a = (charging && !legacy) ? 0.72 + 0.28 * Math.sin(batPulse) : 1;
      ctx.strokeStyle = `rgba(${cr},${cg},${cb},${a})`;
      ctx.beginPath(); ctx.arc(cx, cy, r, -Math.PI / 2, -Math.PI / 2 + Math.PI * 2 * frac); ctx.stroke();

      if (!legacy && frac > 0.01) {
        const end = -Math.PI / 2 + Math.PI * 2 * frac;
        const hx = cx + Math.cos(end) * r;
        const hy = cy + Math.sin(end) * r;
        const halo = ctx.createRadialGradient(hx, hy, 0, hx, hy, 11);
        halo.addColorStop(0, `rgba(${cr},${cg},${cb},0.66)`);
        halo.addColorStop(0.5, `rgba(${cr},${cg},${cb},0.22)`);
        halo.addColorStop(1, `rgba(${cr},${cg},${cb},0)`);
        ctx.fillStyle = halo;
        ctx.beginPath(); ctx.arc(hx, hy, 11, 0, Math.PI * 2); ctx.fill();
        ctx.fillStyle = `rgb(${cr},${cg},${cb})`;
        ctx.beginPath(); ctx.arc(hx, hy, 3.8, 0, Math.PI * 2); ctx.fill();
      }

      if (!legacy && charging) {
        ctx.lineWidth = 5.2;
        ctx.strokeStyle = `rgba(${fr},${fg},${fb},0.58)`;
        ctx.beginPath(); ctx.arc(cx, cy, r, batComet, batComet + 46 * Math.PI / 180); ctx.stroke();
        ctx.lineWidth = 3.2;
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},0.82)`;
        ctx.beginPath(); ctx.arc(cx, cy, r, batComet + 22 * Math.PI / 180, batComet + 48 * Math.PI / 180); ctx.stroke();
      }
    }
    const txt = bat != null ? `${charging ? "⚡" : ""}${bat}%` : "--";
    ctx.fillStyle = `rgba(${fr},${fg},${fb},${bat != null ? 0.96 : 0.42})`;
    ctx.font = "bold 21px Consolas, monospace";
    ctx.textAlign = "center"; ctx.textBaseline = "middle";
    ctx.fillText(txt, cx, cy);
  }
  function drawEqTo(canvasId, opts = {}) {
    const c = $(canvasId);
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height;
    const px = opts.px ?? 28, py = opts.py ?? 18, gw = w - px * 2, gh = h - py * 2, midY = py + gh / 2;
    ctx.clearRect(0, 0, w, h);
    const [ar, ag, ab] = hexToRgb(state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const pt = (i, db) => [px + (i / 9) * gw, midY - (Math.max(-8, Math.min(8, db)) / 8) * (gh / 2)];

    for (let i = 0; i < 10; i++) {
      const x = px + (i / 9) * gw;
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},${i === 0 || i === 9 ? 0.11 : 0.055})`;
      ctx.lineWidth = 1.2;
      ctx.beginPath(); ctx.moveTo(x, py); ctx.lineTo(x, h - py); ctx.stroke();
    }

    [[8, 0.06], [0, 0.14], [-8, 0.06]].forEach(([db, a]) => {
      const [, y] = pt(0, db);
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},${a})`;
      ctx.lineWidth = 1.2;
      ctx.beginPath(); ctx.moveTo(px, y); ctx.lineTo(w - px, y); ctx.stroke();
    });

    if (state.settings.harman_overlay) {
      const harman = state.meta.eq_presets.Harman;
      const hp = harman.map((g, i) => pt(i, g));
      ctx.save(); ctx.setLineDash([6, 10]);
      ctx.lineDashOffset = legacy ? 0 : -phase * 6;
      ctx.lineWidth = 2;
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},0.22)`;
      ctx.beginPath(); ctx.moveTo(...hp[0]);
      for (let i = 0; i < 9; i++) {
        const mx = (hp[i][0] + hp[i + 1][0]) / 2;
        ctx.bezierCurveTo(mx, hp[i][1], mx, hp[i + 1][1], ...hp[i + 1]);
      }
      ctx.stroke(); ctx.restore();
    }

    const pts = eqDisplay.map((g, i) => pt(i, g));
    ctx.beginPath(); ctx.moveTo(pts[0][0], midY); ctx.lineTo(...pts[0]);
    for (let i = 0; i < 9; i++) {
      const mx = (pts[i][0] + pts[i + 1][0]) / 2;
      ctx.bezierCurveTo(mx, pts[i][1], mx, pts[i + 1][1], ...pts[i + 1]);
    }
    ctx.lineTo(pts[9][0], midY); ctx.closePath();
    const grad = ctx.createLinearGradient(0, py, 0, h - py);
    grad.addColorStop(0, `rgba(${ar},${ag},${ab},0.22)`);
    grad.addColorStop(0.5, `rgba(${ar},${ag},${ab},0.02)`);
    grad.addColorStop(1, `rgba(${ar},${ag},${ab},0.14)`);
    ctx.fillStyle = grad; ctx.fill();

    const glowPulse = legacy ? 1 : (0.82 + 0.18 * Math.sin(phase * 2));
    ctx.lineWidth = opts.glowWidth ?? 10;
    ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.14 * glowPulse})`;
    ctx.beginPath(); ctx.moveTo(...pts[0]);
    for (let i = 0; i < 9; i++) {
      const mx = (pts[i][0] + pts[i + 1][0]) / 2;
      ctx.bezierCurveTo(mx, pts[i][1], mx, pts[i + 1][1], ...pts[i + 1]);
    }
    ctx.stroke();

    ctx.lineWidth = opts.lineWidth ?? 4;
    ctx.strokeStyle = `rgba(${ar},${ag},${ab},0.96)`;
    ctx.beginPath(); ctx.moveTo(...pts[0]);
    for (let i = 0; i < 9; i++) {
      const mx = (pts[i][0] + pts[i + 1][0]) / 2;
      ctx.bezierCurveTo(mx, pts[i][1], mx, pts[i + 1][1], ...pts[i + 1]);
    }
    ctx.stroke();

    if (!legacy && !opts.simple) {
      const u = (phase / (Math.PI * 2)) % 1;
      const seg = Math.min(8, Math.floor(u * 9));
      const t = u * 9 - seg;
      const [x0, y0] = pts[seg], [x1, y1] = pts[seg + 1];
      const mx = (x0 + x1) / 2;
      const mt = 1 - t;
      const x = mt * mt * mt * x0 + 3 * mt * mt * t * mx + 3 * mt * t * t * mx + t * t * t * x1;
      const yRaw = y0 * mt * mt * (1 + 2 * t) + y1 * t * t * (3 - 2 * t);
      const halo = ctx.createRadialGradient(x, yRaw, 0, x, yRaw, 20);
      halo.addColorStop(0, `rgba(${ar},${ag},${ab},0.66)`);
      halo.addColorStop(0.45, `rgba(${ar},${ag},${ab},0.18)`);
      halo.addColorStop(1, `rgba(${ar},${ag},${ab},0)`);
      ctx.fillStyle = halo;
      ctx.beginPath(); ctx.arc(x, yRaw, 20, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = `rgba(${ar},${ag},${ab},1)`;
      ctx.beginPath(); ctx.arc(x, yRaw, 4.2, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = `rgba(${fr},${fg},${fb},0.92)`;
      ctx.beginPath(); ctx.arc(x, yRaw, 1.8, 0, Math.PI * 2); ctx.fill();
    }

    pts.forEach(([x, y], i) => {
      if (!legacy && !opts.simple) {
        const breath = 0.5 + 0.5 * Math.sin(phase * 1.6 + i * 0.55);
        ctx.fillStyle = `rgba(${ar},${ag},${ab},${0.1 + 0.12 * breath})`;
        ctx.beginPath(); ctx.arc(x, y, 8 + 2.6 * breath, 0, Math.PI * 2); ctx.fill();
        const diff = Math.abs(eqTarget[i] - eqDisplay[i]);
        if (diff > 0.05) {
          const ring = Math.min(1, diff / 2.5);
          ctx.lineWidth = 2.2;
          ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.62 * ring})`;
          ctx.beginPath(); ctx.arc(x, y, 11 + 9 * ring, 0, Math.PI * 2); ctx.stroke();
        }
      }
      ctx.fillStyle = state.theme.bg || "#fff";
      ctx.beginPath(); ctx.arc(x, y, opts.dotR ?? 6.5, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = state.theme.accent;
      ctx.beginPath(); ctx.arc(x, y, opts.dotInner ?? 4.2, 0, Math.PI * 2); ctx.fill();
    });
  }

  function drawEq() { drawEqTo("eqCanvas"); }
  function drawEqPreview() { drawEqTo("eqPreviewCanvas", { simple: true, dotR: 5, dotInner: 3.2, lineWidth: 3.2, glowWidth: 8 }); }
  function drawCurrentView() {
    if (!state) return;
    if (state.settings.simple_mode) {
      drawHero("simpleHeroCanvas");
      return;
    }
    if (activePage === "device") {
      drawHero("heroCanvas");
      drawBattery();
      drawEqPreview();
    } else if (activePage === "sound") {
      drawEq();
    } else if (activePage === "menu") {
      // no animated canvases, but keep eq state warm
    }
  }

  function flushLegacyFrame() {
    if (!state || !state.settings.legacy_mode) return;
    const isSony = state.active_brand === "sony";
    const sy = state.sony || {};
    const connected = isSony ? !!sy.connected : !!state.ble.connected;
    const ancKey = isSony ? (sy.anc_mode || "off") : (state.ble.anc_key || "off");
    const tAnc = (connected && (ancKey === "nc" || (!isSony && !["off", "transparency"].includes(ancKey)))) ? 1 : 0;
    const tTr = (connected && (ancKey === "transparency" || (isSony && ancKey === "asm"))) ? 1 : 0;
    ancBlend = tAnc; transBlend = tTr; connBlend = connected ? 1 : 0; ripple = 1;
    connBurst = 1; batPulse = 0; batComet = 0; phase = 0;
    for (let i = 0; i < 10; i++) eqDisplay[i] = eqTarget[i];
    const bat = isSony ? (sy.battery >= 0 ? sy.battery : null) : state.ble.battery;
    if (bat != null) batDisplay = bat;
    heroPop = 1;
    drawCurrentView();
    fpsCount = 0; fpsWinStart = performance.now();
    setText("perfLbl", "Legacy Mode ON · animations off");
  }

  function scheduleFrame() {
    if (rafHandle !== null || !state || state.settings.legacy_mode) return;
    rafHandle = requestAnimationFrame(frame);
  }

  function syncAnimationLoop() {
    if (state?.settings.legacy_mode) {
      if (rafHandle !== null) {
        cancelAnimationFrame(rafHandle);
        rafHandle = null;
      }
      flushLegacyFrame();
    } else {
      const perf = $("perfLbl");
      if (perf && perf.textContent.startsWith("Legacy Mode")) {
        fpsCount = 0; fpsWinStart = performance.now();
        perf.textContent = "VSync active";
      }
      scheduleFrame();
      if (state.settings.pause_unfocused && !document.hasFocus()) drawCurrentView();
    }
  }

  function frame(now) {
    rafHandle = null;
    if (!state) return;
    if (state.settings.legacy_mode) {
      flushLegacyFrame();
      return;
    }
    rafHandle = requestAnimationFrame(frame);
    if (state.settings.pause_unfocused && !document.hasFocus()) {
      lastFrameMs = 0; nextDrawMs = 0; return;
    }
    const fpsMode = state.settings.fps_mode;
    if (fpsMode === "60" || fpsMode === "120") {
      const period = 1000 / Number(fpsMode);
      if (nextDrawMs === 0 || (now - nextDrawMs) > period * 2) nextDrawMs = now;
      else if (now + 3 < nextDrawMs) return;
      nextDrawMs += period;
    }
    const dt = lastFrameMs ? Math.max(0.001, Math.min(0.05, (now - lastFrameMs) / 1000)) : 1 / 60;
    lastFrameMs = now;

    const isSony = state.active_brand === "sony";
    const sy = state.sony || {};
    const activeConnected = isSony ? !!sy.connected : !!state.ble.connected;
    const activeAncKey = isSony ? (sy.anc_mode || "off") : (state.ble.anc_key || "off");
    const activeBat = isSony ? (sy.battery >= 0 ? sy.battery : null) : state.ble.battery;
    const activeCharging = isSony ? !!sy.battery_charging : !!state.ble.charging;

    const tAnc = (activeConnected && !["off", "transparency", "asm"].includes(activeAncKey) || (activeConnected && isSony && activeAncKey === "nc")) ? 1 : 0;
    const tTr = (activeConnected && (activeAncKey === "transparency" || (isSony && activeAncKey === "asm"))) ? 1 : 0;
    const tConn = activeConnected ? 1 : 0;
    ancBlend = lerp(ancBlend, tAnc, dt, 6.5);
    transBlend = lerp(transBlend, tTr, dt, 6.5);
    connBlend = lerp(connBlend, tConn, dt, 5.5);
    const mult = INTENSITY_MULT[state.settings.anim_intensity] || 1;
    phase = (phase + dt * (0.95 + 0.85 * ancBlend + 0.45 * transBlend) * (0.7 + 0.3 * mult)) % (200 * Math.PI);
    if (ripple < 1) ripple = Math.min(1, ripple + dt * 1.45);
    if (connBurst < 1) connBurst = Math.min(1, connBurst + dt * 1.15);
    if (activeBat != null) batDisplay = lerp(batDisplay, activeBat, dt, 7);
    if (activeCharging) {
      batPulse = (batPulse + dt * 3) % (Math.PI * 2);
      batComet = (batComet + dt * 1.55) % (Math.PI * 2);
    }
    heroPop = lerp(heroPop, 1, dt, 10);
    for (let i = 0; i < 10; i++) eqDisplay[i] = lerp(eqDisplay[i], eqTarget[i], dt, 13);

    drawCurrentView();

    fpsCount++;
    if (now - fpsWinStart >= 850) {
      measuredFps = fpsCount / ((now - fpsWinStart) / 1000);
      fpsCount = 0; fpsWinStart = now;
      const perf = $("perfLbl");
      if (perf) perf.textContent = `VSync active · ${Math.round(measuredFps)} FPS`;
    }
  }

  async function poll() {
    try {
      const res = await fetch("/api/state", { cache: "no-store" });
      if (res.ok) render(await res.json());
    } catch (_) {}
  }

  // Navigation
  $$(".nav-item[data-page]").forEach((b) => {
    b.onclick = () => goPage(b.dataset.page);
  });
  $$(".text-btn[data-goto]").forEach((b) => {
    b.onclick = () => goPage(b.dataset.goto);
  });
  const openEqBtn = $("openEqBtn");
  if (openEqBtn) openEqBtn.onclick = () => goPage("sound");
  const openButtonsBtn = $("openButtonsBtn");
  if (openButtonsBtn) openButtonsBtn.onclick = () => goPage("menu");

  // Top actions
  const simpleToggle = $("simpleToggle");
  if (simpleToggle) simpleToggle.onclick = () => postAction("settings", { updates: { simple_mode: !state?.settings.simple_mode } });
  const tipSimpleBtn = $("tipSimpleBtn");
  if (tipSimpleBtn) tipSimpleBtn.onclick = () => postAction("settings", { updates: { simple_mode: !state?.settings.simple_mode } });

  function doRefresh() {
    if (!state?.settings.legacy_mode) {
      const btn = $("refreshBtn");
      if (btn) { btn.classList.remove("spin"); void btn.offsetWidth; btn.classList.add("spin"); }
    }
    postAction(state?.active_brand === "sony" ? "sony_refresh" : "refresh");
  }
  const refreshBtn = $("refreshBtn");
  if (refreshBtn) refreshBtn.onclick = doRefresh;
  const heroRefreshBtn = $("heroRefreshBtn");
  if (heroRefreshBtn) heroRefreshBtn.onclick = doRefresh;
  const readEqBtn = $("readEqBtn");
  if (readEqBtn) readEqBtn.onclick = () => postAction("refresh");

  const connBtn = $("connBtn");
  if (connBtn) connBtn.onclick = () => {
    const isSony = state?.active_brand === "sony";
    if (isSony) postAction(state?.sony?.connected ? "sony_disconnect" : "sony_connect");
    else postAction(state?.ble.connected ? "disconnect" : "connect");
  };
  const sConnBtn = $("sConnBtn");
  if (sConnBtn) sConnBtn.onclick = () => {
    const isSony = state?.active_brand === "sony";
    if (isSony) postAction(state?.sony?.connected ? "sony_disconnect" : "sony_connect");
    else postAction(state?.ble.connected ? "disconnect" : "connect");
  };

  // Top-bar Sony Mode toggle
  const sonyModeToggle = $("sonyModeToggle");
  if (sonyModeToggle) {
    sonyModeToggle.onclick = () => {
      const next = state?.active_brand === "sony" ? "spigen" : "sony";
      postAction("settings", { updates: { device_pref: next } });
    };
  }

  // Sony MDR Controls
  $$(".seg-btn[data-sony-anc]").forEach((b) => {
    b.onclick = () => postAction("sony_anc", { mode: b.dataset.sonyAnc });
  });
  const sonyAsmSlider = $("sonyAsmSlider");
  if (sonyAsmSlider) {
    sonyAsmSlider.oninput = (e) => setText("sonyAsmVal", e.target.value);
    sonyAsmSlider.onchange = (e) => postAction("sony_anc", { mode: "asm", asm_level: parseInt(e.target.value, 10) });
  }
  const sonyAsmVoice = $("sonyAsmVoice");
  if (sonyAsmVoice) sonyAsmVoice.onchange = (e) => postAction("sony_anc", { mode: state?.sony?.anc_mode || "asm", asm_voice: e.target.checked });
  const sonyClearBass = $("sonyClearBassSlider");
  if (sonyClearBass) {
    sonyClearBass.oninput = (e) => setText("sonyClearBassVal", (parseInt(e.target.value, 10) > 0 ? "+" : "") + e.target.value);
    sonyClearBass.onchange = (e) => postAction("sony_clear_bass", { level: parseInt(e.target.value, 10) });
  }
  [["sonyDsee", "sony_dsee"], ["sonySpeak", "sony_speak_to_chat"], ["sonyWear", "sony_wearing_detection"], ["sonyVg", "sony_voice_guidance"]].forEach(([id, act]) => {
    const el = $(id);
    if (el) el.onchange = (e) => postAction(act, { enabled: e.target.checked });
  });
  const sonyPowerOffBtn = $("sonyPowerOffBtn");
  if (sonyPowerOffBtn) sonyPowerOffBtn.onclick = () => postAction("sony_power_off");

  // ANC
  $$(".seg-btn[data-top], .big-btn[data-top]").forEach((b) => {
    b.onclick = () => {
      const g = b.dataset.top;
      if (g === "off") postAction("anc", { key: "off" });
      else if (g === "transparency") postAction("anc", { key: "transparency" });
      else postAction("anc", { key: lastAncGroup });
    };
  });
  $$(".chip[data-lvl]").forEach((b) => {
    b.onclick = () => postAction("anc", { key: state?.ble.anc_key, level: parseInt(b.dataset.lvl, 10) });
  });

  // Gaming
  ["gamingSwitch", "gamingSwitchSound"].forEach((id) => {
    const el = $(id);
    if (el) el.onchange = (e) => postAction("gaming", { enabled: e.target.checked });
  });

  // Volume / mute
  ["muteBtn", "muteBtnSound", "sMuteBtn"].forEach((id) => {
    const el = $(id);
    if (el) el.onclick = () => postAction("mute", { muted: !state?.audio.muted });
  });
  const nudgeWinVol = (delta) => {
    const now = performance.now();
    const base = (volOptimistic !== null && now < volOptimisticUntil) ? volOptimistic : (state?.audio.volume_pct || 0);
    const nv = Math.max(0, Math.min(100, base + delta));
    volOptimistic = nv;
    volOptimisticUntil = now + 2000;
    ["volSlider", "volSliderSound"].forEach((id) => { const el = $(id); if (el) el.value = String(nv); });
    setText("volLbl", `${nv}%`);
    setText("volLblSound", `${nv}%`);
    setText("sVolLbl", state?.audio.muted ? "MUTED" : `${nv}%`);
    postAction("volume", { pct: nv });
  };
  const sVolDown = $("sVolDown");
  if (sVolDown) sVolDown.onclick = () => nudgeWinVol(-10);
  const sVolUp = $("sVolUp");
  if (sVolUp) sVolUp.onclick = () => nudgeWinVol(10);
  ["volSlider", "volSliderSound"].forEach((id) => {
    const el = $(id);
    if (!el) return;
    el.oninput = (e) => {
      const v = parseInt(e.target.value, 10);
      volOptimistic = v;
      volOptimisticUntil = performance.now() + 2000;
      setText("volLbl", `${v}%`);
      setText("volLblSound", `${v}%`);
      setText("sVolLbl", state?.audio.muted ? "MUTED" : `${v}%`);
      ["volSlider", "volSliderSound"].forEach((oid) => { const o = $(oid); if (o && o !== el) o.value = String(v); });
      if (volTimer) clearTimeout(volTimer);
      volTimer = setTimeout(() => { volTimer = null; postAction("volume", { pct: v }); }, 40);
    };
  });

  // Media / open
  $$(".ghost-btn[data-media], .big-btn[data-media]").forEach((b) => {
    b.onclick = () => postAction("media", { verb: b.dataset.media });
  });
  $$(".ghost-btn[data-open]").forEach((b) => {
    b.onclick = () => postAction("open_settings", { target: b.dataset.open });
  });

  // Settings
  [["swLegacy", "legacy_mode"], ["swPause", "pause_unfocused"], ["swFloat", "hero_float"], ["swParticles", "particles"], ["swHarman", "harman_overlay"]].forEach(([id, key]) => {
    const el = $(id);
    if (el) el.onchange = (e) => postAction("settings", { updates: { [key]: e.target.checked } });
  });
  $$(".chip[data-fps]").forEach((b) => { b.onclick = () => postAction("settings", { updates: { fps_mode: b.dataset.fps } }); });
  $$(".chip[data-int]").forEach((b) => { b.onclick = () => postAction("settings", { updates: { anim_intensity: b.dataset.int } }); });
  $$(".chip[data-poll]").forEach((b) => { b.onclick = () => postAction("settings", { updates: { poll_rate: b.dataset.poll } }); });

  const resetSettingsBtn = $("resetSettingsBtn");
  if (resetSettingsBtn) resetSettingsBtn.onclick = () => postAction("reset_settings");

  const copyJsonBtn = $("copyJsonBtn");
  if (copyJsonBtn) copyJsonBtn.onclick = async () => {
    if (!state) return;
    const text = JSON.stringify({ app: state.app, version: state.version, author: state.author, ble: state.ble, audio: state.audio }, null, 2);
    try {
      await navigator.clipboard.writeText(text);
    } catch (_) {
      const ta = document.createElement("textarea");
      ta.value = text;
      document.body.appendChild(ta);
      ta.select();
      try { document.execCommand("copy"); } catch (__) {}
      ta.remove();
    }
    copyJsonBtn.textContent = "Copied ✓";
    setTimeout(() => { copyJsonBtn.textContent = "Copy JSON"; }, 1800);
  };

  // Ripple
  document.addEventListener("pointerdown", (e) => {
    if (document.body.classList.contains("legacy")) return;
    const el = e.target.closest("button, .theme-card, .chip, .seg-btn, .nav-item");
    if (!el || el.disabled) return;
    const rect = el.getBoundingClientRect();
    const r = Math.max(rect.width, rect.height) * 1.15;
    const sp = document.createElement("span");
    sp.className = "ripple";
    sp.style.width = sp.style.height = `${r}px`;
    sp.style.left = `${e.clientX - rect.left - r / 2}px`;
    sp.style.top = `${e.clientY - rect.top - r / 2}px`;
    el.appendChild(sp);
    sp.addEventListener("animationend", () => sp.remove(), { once: true });
  });

  goPage("device");
  poll();
  pollHandle = setInterval(poll, activePollMs);
  scheduleFrame();
})();
