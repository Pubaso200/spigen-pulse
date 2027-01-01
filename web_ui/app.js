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
    const h = (hex || "#f5f5f5").replace("#", "");
    return [parseInt(h.slice(0, 2), 16) || 245, parseInt(h.slice(2, 4), 16) || 245, parseInt(h.slice(4, 6), 16) || 245];
  };

  let state = null;
  let token = "";
  let builtMeta = false;
  let lastAncKey = "off";
  let lastAncGroup = "adaptive";
  let eqTimer = null;
  let eqTouchUntil = 0;
  const EQ_TOUCH_MS = 1800;
  let volTimer = null;
  let pollHandle = null;
  let activePollMs = 1500;
  let activeTab = "control";
  let rafHandle = null;

  const heroImg = new Image();
  heroImg.src = "/hero.png";

  // Animation state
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
    r.setProperty("--accent-soft", `rgba(${ar},${ag},${ab},0.16)`);
    r.setProperty("--border", t.border);
    r.setProperty("--border-strong", t.border_strong);
    r.setProperty("--track", t.track);
    r.setProperty("--ms", legacy ? "0ms" : "160ms");
    document.body.classList.toggle("frosted", !!t.frosted);
    document.body.classList.toggle("legacy", !!legacy);
  }

  function buildMetaOnce(s) {
    if (builtMeta) return;
    builtMeta = true;

    const sceneRow = $("sceneRow");
    s.meta.anc_modes.filter((m) => !["off", "transparency"].includes(m.key)).forEach((m) => {
      const b = document.createElement("button");
      b.className = "chip";
      b.type = "button";
      b.dataset.scene = m.key;
      b.textContent = m.title;
      b.onclick = () => postAction("anc", { key: m.key });
      sceneRow.appendChild(b);
    });

    const presetRow = $("presetRow");
    Object.entries(s.meta.eq_presets).forEach(([name, gains]) => {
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
      presetRow.appendChild(b);
    });

    const faders = $("eqFaders");
    s.meta.eq_labels.forEach((lbl, idx) => {
      const col = document.createElement("div");
      col.className = "eq-col";
      const val = document.createElement("span");
      val.className = "mono-dim";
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
      fl.className = "mono-dim";
      fl.textContent = lbl;
      col.append(val, sc, fl);
      faders.appendChild(col);
    });

    const remapCard = $("remapCard");
    s.meta.remap_rows.forEach((row) => {
      const r = document.createElement("div");
      r.className = "kv-row";
      const left = document.createElement("div");
      left.innerHTML = `<div class="mono">${esc(row.badge)} · ${esc(row.label)}</div><div class="mono-dim">${esc(row.gesture)}</div>`;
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

    const sleepRow = $("sleepRow");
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

  let lastThemeSig = "";
  let volOptimistic = null;
  let volOptimisticUntil = 0;

  function renderThemeGrid(s) {
    const sig = s.themes.map((t) => `${t.key}:${t.accent}:${t.key === s.settings.theme}`).join("|");
    if (sig === lastThemeSig) return;
    lastThemeSig = sig;
    const grid = $("themeGrid");
    grid.innerHTML = "";
    s.themes.forEach((th) => {
      const b = document.createElement("button");
      b.className = "theme-card" + (th.key === s.settings.theme ? " on" : "");
      b.type = "button";
      b.title = th.desc;
      const sub = th.key === "system" ? th.accent.toUpperCase() : (th.frosted ? "Glass" : (th.is_light ? "Light" : "Dark"));
      b.innerHTML = `<span class="swatch" style="background:linear-gradient(135deg,${esc(th.bg)} 45%,${esc(th.accent)} 46%);border-color:${esc(th.accent)}"></span><div><div class="mono">${esc(th.name)}</div><div class="mono-dim">${esc(sub)}</div></div>`;
      b.onclick = () => postAction("settings", { updates: { theme: th.key } });
      grid.appendChild(b);
    });
  }

  function render(s) {
    state = s;
    token = s.token;
    buildMetaOnce(s);
    const cfg = s.settings;
    const ble = s.ble;
    const audio = s.audio;
    const legacy = !!cfg.legacy_mode;

    applyTheme(s.theme, legacy);
    renderThemeGrid(s);

    const simple = !!cfg.simple_mode;
    $("simpleToggle").classList.toggle("on", simple);
    $("proView").classList.toggle("hidden", simple);
    $("simpleView").classList.toggle("hidden", !simple);

    $("heroName").textContent = ble.name || "SA-HP P10";
    $("blePill").textContent = ble.connected ? "BLE LIVE" : "BLE WAIT";
    $("blePill").classList.toggle("status-live", ble.connected);
    $("heroMeta").textContent = ble.ble_mac || "Auto-discovering SA-HP P10…";
    $("bleHint").textContent = ble.connected ? (ble.firmware ? `FW ${ble.firmware}` : "Hardware synced") : ble.status_text;
    $("connBtn").textContent = ble.connected ? "Disconnect" : "Connect";
    $("sConnBtn").textContent = ble.connected ? "Disconnect" : "Connect";
    $("sTitle").textContent = ble.connected ? "Headphones Connected" : "Headphones Ready";
    $("sSub").textContent = ble.battery != null ? `Battery: ${ble.battery}%${ble.charging ? " (Charging)" : ""}` : ble.status_text;

    if (ble.anc_key !== lastAncKey && !legacy) ripple = 0;
    lastAncKey = ble.anc_key;
    const justConnected = ble.connected && prevConnected === false;
    prevConnected = ble.connected;
    if (justConnected && !legacy) connBurst = 0;
    const ancDef = s.meta.anc_modes.find((m) => m.key === ble.anc_key) || s.meta.anc_modes[s.meta.anc_modes.length - 1];
    const topGroup = ble.anc_key === "off" ? "off" : (ble.anc_key === "transparency" ? "transparency" : "anc");
    if (topGroup === "anc") lastAncGroup = ble.anc_key;

    document.querySelectorAll("[data-top]").forEach((b) => {
      b.classList.toggle("on", b.dataset.top === topGroup);
      b.disabled = !ble.connected;
    });
    $("sceneRow").classList.toggle("hidden", topGroup !== "anc");
    $("levelRow").classList.toggle("hidden", !(topGroup === "anc" && ancDef.has_levels));
    document.querySelectorAll("[data-scene]").forEach((b) => b.classList.toggle("on", b.dataset.scene === ble.anc_key));
    document.querySelectorAll("[data-lvl]").forEach((b) => b.classList.toggle("on", parseInt(b.dataset.lvl, 10) === ble.anc_level));
    $("ancDesc").textContent = ble.connected ? ancDef.desc : `${ble.status_text} · click Refresh to re-attach`;

    $("gamingSwitch").checked = !!ble.gaming_mode;
    $("gamingSwitch").disabled = !ble.connected;

    // Audio
    const canAudio = !!audio.available;
    $("volSlider").disabled = !canAudio;
    $("muteBtn").disabled = !canAudio;
    $("sVolDown").disabled = !canAudio;
    $("sVolUp").disabled = !canAudio;
    $("sMuteBtn").disabled = !canAudio;
    if (canAudio) {
      if (volOptimistic !== null && (performance.now() >= volOptimisticUntil || audio.volume_pct === volOptimistic)) {
        volOptimistic = null;
      }
      const dv = volOptimistic !== null ? volOptimistic : audio.volume_pct;
      if (document.activeElement !== $("volSlider")) {
        $("volSlider").value = String(dv);
      }
      $("volLbl").textContent = `${dv}%`;
      $("sVolLbl").textContent = audio.muted ? "MUTED" : `${dv}%`;
      $("muteBtn").textContent = audio.muted ? "Unmute" : "Mute";
      $("sMuteBtn").textContent = audio.muted ? "Unmute Sound" : "Mute Sound";
      $("audioHint").textContent = audio.sink_name;
    } else {
      $("volLbl").textContent = "--%";
      $("sVolLbl").textContent = "--%";
      $("audioHint").textContent = "Install pycaw on Windows for master volume control.";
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
          $(`eqv-${i}`).textContent = fmtDb(g);
        } else if ($(`eqv-${i}`).textContent !== fmtDb(g)) {
          $(`eqv-${i}`).textContent = fmtDb(g);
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
    document.querySelectorAll("[data-sleep]").forEach((b) => {
      b.classList.toggle("on", parseInt(b.dataset.sleep, 10) === ble.sleep_minutes);
      b.disabled = !ble.connected;
    });

    // Settings controls
    $("swLegacy").checked = legacy;
    $("swPause").checked = !!cfg.pause_unfocused;
    $("swFloat").checked = !!cfg.hero_float;
    $("swParticles").checked = !!cfg.particles;
    $("swHarman").checked = !!cfg.harman_overlay;
    [$("swPause"), $("swFloat"), $("swParticles")].forEach((el) => { el.disabled = legacy; });
    document.querySelectorAll("[data-fps]").forEach((b) => b.classList.toggle("on", b.dataset.fps === cfg.fps_mode));
    document.querySelectorAll("[data-int]").forEach((b) => b.classList.toggle("on", b.dataset.int === cfg.anim_intensity));
    document.querySelectorAll("[data-poll]").forEach((b) => b.classList.toggle("on", b.dataset.poll === (cfg.poll_rate || "balanced")));
    const desiredPoll = POLL_MS[cfg.poll_rate] || 1500;
    if (desiredPoll !== activePollMs) {
      activePollMs = desiredPoll;
      if (pollHandle) clearInterval(pollHandle);
      pollHandle = setInterval(poll, activePollMs);
    }

    // System info (escaped so Bluetooth device strings can never inject HTML)
    $("sysInfoCard").innerHTML = [
      ["Platform", s.platform],
      ["BLE Control MAC", ble.ble_mac || "Searching…"],
      ["Firmware", ble.firmware || "—"],
      ["ANC Raw State", `mode=${ble.anc_mode_raw} scene=${ble.anc_scene_raw} level=${ble.anc_level}`],
      ["GATT Write UUID", ble.write_uuid || "—"],
      ["GATT Notify UUID", ble.notify_uuid || "—"],
    ].map(([k, v]) => `<div class="kv-row"><span class="sub">${esc(k)}</span><span class="mono">${esc(v)}</span></div>`).join("");
    $("packetLog").textContent = ble.tx_rx_log.length ? ble.tx_rx_log.join("\n") : "No BLE packets yet.";

    if (legacy && ble.battery != null) batDisplay = ble.battery;
    syncAnimationLoop();
  }

  function drawHero(canvasId) {
    const c = $(canvasId);
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height, cx = w / 2, cy = h / 2, maxR = Math.min(w, h) / 2 - 8;
    ctx.clearRect(0, 0, w, h);

    const [ar, ag, ab] = hexToRgb(state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const mult = INTENSITY_MULT[state.settings.anim_intensity] || 1;

    const burstFlare = (!legacy && connBurst < 1) ? 0.12 * (1 - connBurst) : 0;
    const glowA = Math.min(0.55,
      (state.theme.is_light ? 0.08 : 0.14) * (0.45 + 0.55 * connBlend) + 0.15 * ancBlend + 0.1 * transBlend + burstFlare);
    const grad = ctx.createRadialGradient(cx, cy, maxR * 0.08, cx, cy, maxR);
    grad.addColorStop(0, `rgba(${ar},${ag},${ab},${glowA})`);
    grad.addColorStop(0.55, `rgba(${ar},${ag},${ab},${glowA * 0.32})`);
    grad.addColorStop(1, `rgba(${ar},${ag},${ab},0)`);
    ctx.fillStyle = grad;
    ctx.beginPath(); ctx.arc(cx, cy, maxR, 0, Math.PI * 2); ctx.fill();

    ctx.lineWidth = 2;
    ctx.strokeStyle = `rgba(${fr},${fg},${fb},${0.1 + 0.06 * connBlend})`;
    ctx.beginPath(); ctx.arc(cx, cy, maxR - 12, 0, Math.PI * 2); ctx.stroke();

    // Disconnected radar search sweep
    if (!legacy && connBlend < 0.85) {
      const scanA = (1 - connBlend) * 0.3 * mult;
      const start = phase * 1.15 - Math.PI / 2;
      ctx.lineCap = "round";
      ctx.lineWidth = 4;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.min(0.45, scanA)})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR - 16, start, start + (76 * Math.PI) / 180); ctx.stroke();
      ctx.lineWidth = 2.2;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.min(0.3, scanA * 0.55)})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR - 16, start - (110 * Math.PI) / 180, start - (68 * Math.PI) / 180); ctx.stroke();
      const hx = cx + Math.cos(start + (76 * Math.PI) / 180) * (maxR - 16);
      const hy = cy + Math.sin(start + (76 * Math.PI) / 180) * (maxR - 16);
      ctx.fillStyle = `rgba(${ar},${ag},${ab},${Math.min(0.9, scanA * 2.1)})`;
      ctx.beginPath(); ctx.arc(hx, hy, 6, 0, Math.PI * 2); ctx.fill();
    }

    // Slow counter-rotating ambient highlight arc when connected
    if (!legacy && connBlend > 0.05) {
      ctx.lineCap = "round";
      ctx.lineWidth = 3.2;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.34 * connBlend})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR - 12, -phase * 0.55, -phase * 0.55 + (96 * Math.PI) / 180); ctx.stroke();
    }

    // Connection handshake burst (double expanding echo)
    if (!legacy && connBurst < 1) {
      const t = connBurst;
      const e = 1 - Math.pow(1 - t, 3);
      ctx.lineWidth = 5.6 * (1 - 0.55 * t);
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.pow(1 - t, 1.7) * 0.78})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR * (0.52 + 0.48 * e), 0, Math.PI * 2); ctx.stroke();
      if (t > 0.16) {
        const t2 = (t - 0.16) / 0.84;
        const e2 = 1 - Math.pow(1 - t2, 3);
        ctx.lineWidth = 3.2 * (1 - 0.5 * t2);
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.pow(1 - t2, 1.8) * 0.48})`;
        ctx.beginPath(); ctx.arc(cx, cy, maxR * (0.46 + 0.48 * e2), 0, Math.PI * 2); ctx.stroke();
      }
    }

    // Orbital motes circling the stage while connected
    if (!legacy && state.ble.connected && state.settings.particles && connBlend > 0.1) {
      for (let p = 0; p < 5; p++) {
        const dir = p % 2 === 0 ? 1 : -1;
        const ang = phase * (0.34 + 0.1 * p) * dir + p * 1.2566;
        const pr = maxR - 10 - (p % 3) * 13;
        const ping = 0.5 + 0.5 * Math.sin(phase * 0.9 + p * 1.7);
        const mx = cx + Math.cos(ang) * pr;
        const my = cy + Math.sin(ang) * pr;
        ctx.fillStyle = `rgba(${ar},${ag},${ab},${connBlend * (0.18 + 0.3 * ping)})`;
        ctx.beginPath(); ctx.arc(mx, my, 2.2 + 1.4 * ping, 0, Math.PI * 2); ctx.fill();
      }
    }

    if (!legacy && ripple < 1) {
      const e = 1 - Math.pow(1 - ripple, 3);
      ctx.lineWidth = 4.2 * (1 - 0.6 * ripple);
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.min(0.85, Math.pow(1 - ripple, 1.6) * 0.65 * mult)})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR * (0.42 + 0.58 * e), 0, Math.PI * 2); ctx.stroke();
      if (ripple > 0.14) {
        const r2 = Math.min(1, (ripple - 0.14) / 0.86);
        const e2 = 1 - Math.pow(1 - r2, 3);
        ctx.lineWidth = 2.6 * (1 - 0.5 * r2);
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},${Math.min(0.6, Math.pow(1 - r2, 1.8) * 0.42 * mult)})`;
        ctx.beginPath(); ctx.arc(cx, cy, maxR * (0.36 + 0.54 * e2), 0, Math.PI * 2); ctx.stroke();
      }
    }

    if (!legacy && connBlend > 0.05 && ancBlend < 0.2 && transBlend < 0.2) {
      const breath = (Math.sin(phase * 0.9) + 1) * 0.5;
      ctx.lineWidth = 2.4;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${connBlend * (0.06 + 0.12 * breath)})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR - 6 + breath * 5 * mult, 0, Math.PI * 2); ctx.stroke();
    }

    if (ancBlend > 0.01) {
      for (let i = 0; i < 3; i++) {
        const wave = Math.sin(phase * 1.35 - i * 1.15);
        const r = maxR - 4 - i * 19 + (legacy ? 0 : wave * 5.2 * mult);
        ctx.lineWidth = i === 0 ? 2.7 : 1.8;
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},${ancBlend * (0.34 - i * 0.08) * (0.8 + 0.2 * wave)})`;
        ctx.beginPath(); ctx.arc(cx, cy, Math.max(8, r), 0, Math.PI * 2); ctx.stroke();
      }
      ctx.lineCap = "round";
      const a1 = phase * 0.95;
      ctx.lineWidth = 4.4;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.85 * ancBlend})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR, a1, a1 + Math.PI * 0.58); ctx.stroke();
      const a2 = -phase * 0.62 + Math.PI;
      ctx.lineWidth = 2.8;
      ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.5 * ancBlend})`;
      ctx.beginPath(); ctx.arc(cx, cy, maxR - 10, a2, a2 + Math.PI * 0.34); ctx.stroke();

      if (!legacy && state.settings.particles) {
        const hx = cx + Math.cos(a1 + Math.PI * 0.58) * maxR;
        const hy = cy + Math.sin(a1 + Math.PI * 0.58) * maxR;
        ctx.fillStyle = `rgba(${ar},${ag},${ab},${0.95 * ancBlend})`;
        ctx.beginPath(); ctx.arc(hx, hy, 6, 0, Math.PI * 2); ctx.fill();
        for (let p = 0; p < 4; p++) {
          const pa = phase * (0.45 + 0.14 * p) + p * Math.PI * 0.5;
          const pr = maxR - 24 - (p % 2) * 16;
          ctx.fillStyle = `rgba(${ar},${ag},${ab},${0.32 * ancBlend})`;
          ctx.beginPath(); ctx.arc(cx + Math.cos(pa) * pr, cy + Math.sin(pa) * pr, 3.4, 0, Math.PI * 2); ctx.fill();
        }
      }
    }

    if (transBlend > 0.01) {
      ctx.save();
      ctx.setLineDash([10, 15]);
      ctx.lineDashOffset = legacy ? 0 : -phase * 24;
      for (let i = 0; i < 3; i++) {
        const r = maxR - 36 + i * 17;
        ctx.lineWidth = 2.4;
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},${transBlend * (0.42 - i * 0.11)})`;
        ctx.beginPath(); ctx.arc(cx, cy, r, 0, Math.PI * 2); ctx.stroke();
      }
      ctx.restore();
    }

    if (heroImg.complete && heroImg.naturalWidth > 0) {
      const s = Math.min(w, h) * 0.84;
      const bob = (!legacy && state.settings.hero_float && state.ble.connected) ? Math.sin(phase * 0.72) * 4.8 * mult : 0;
      ctx.globalAlpha = 0.46 + 0.52 * connBlend;
      ctx.drawImage(heroImg, cx - s / 2, cy - s / 2 + bob, s, s);
      ctx.globalAlpha = 1;
    }
  }

  function drawBattery() {
    const c = $("batteryCanvas");
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height, cx = w / 2, cy = h / 2, r = w / 2 - 9;
    ctx.clearRect(0, 0, w, h);
    const [ar, ag, ab] = hexToRgb(state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const bat = state.ble.battery;

    // Faint 24-tick outer ring (every 6th longer)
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
      if (!state.ble.charging && bat <= 15) ac = [255, 90, 95];
      else if (!state.ble.charging && bat <= 30) ac = [255, 176, 32];
      const [cr, cg, cb] = ac;
      const a = (state.ble.charging && !legacy) ? 0.72 + 0.28 * Math.sin(batPulse) : 1;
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

      if (!legacy && state.ble.charging) {
        ctx.lineWidth = 5.2;
        ctx.strokeStyle = `rgba(${fr},${fg},${fb},0.58)`;
        ctx.beginPath(); ctx.arc(cx, cy, r, batComet, batComet + 46 * Math.PI / 180); ctx.stroke();
        ctx.lineWidth = 3.2;
        ctx.strokeStyle = `rgba(${ar},${ag},${ab},0.82)`;
        ctx.beginPath(); ctx.arc(cx, cy, r, batComet + 22 * Math.PI / 180, batComet + 48 * Math.PI / 180); ctx.stroke();
      }
    }
    const txt = bat != null ? `${state.ble.charging ? "⚡" : ""}${bat}%` : "--";
    ctx.fillStyle = `rgba(${fr},${fg},${fb},${bat != null ? 0.96 : 0.42})`;
    ctx.font = "bold 21px Consolas, monospace";
    ctx.textAlign = "center"; ctx.textBaseline = "middle";
    ctx.fillText(txt, cx, cy);
  }

  function drawEq() {
    const c = $("eqCanvas");
    if (!c || !state) return;
    const ctx = c.getContext("2d");
    const w = c.width, h = c.height, px = 28, py = 18, gw = w - px * 2, gh = h - py * 2, midY = py + gh / 2;
    ctx.clearRect(0, 0, w, h);
    const [ar, ag, ab] = hexToRgb(state.theme.accent);
    const [fr, fg, fb] = hexToRgb(state.theme.fg);
    const legacy = !!state.settings.legacy_mode;
    const pt = (i, db) => [px + (i / 9) * gw, midY - (Math.max(-8, Math.min(8, db)) / 8) * (gh / 2)];

    // Vertical band guides
    for (let i = 0; i < 10; i++) {
      const x = px + (i / 9) * gw;
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},${i === 0 || i === 9 ? 0.11 : 0.055})`;
      ctx.lineWidth = 1.4;
      ctx.beginPath(); ctx.moveTo(x, py); ctx.lineTo(x, h - py); ctx.stroke();
    }

    [[8, 0.06], [0, 0.14], [-8, 0.06]].forEach(([db, a]) => {
      const [, y] = pt(0, db);
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},${a})`;
      ctx.lineWidth = 1.5;
      ctx.beginPath(); ctx.moveTo(px, y); ctx.lineTo(w - px, y); ctx.stroke();
    });

    if (state.settings.harman_overlay) {
      const harman = state.meta.eq_presets.Harman;
      const hp = harman.map((g, i) => pt(i, g));
      ctx.save(); ctx.setLineDash([6, 10]);
      ctx.lineDashOffset = legacy ? 0 : -phase * 6;
      ctx.lineWidth = 2;
      ctx.strokeStyle = `rgba(${fr},${fg},${fb},0.26)`;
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

    // Soft glowing halo under the live EQ curve (breathes gently)
    const glowPulse = legacy ? 1 : (0.82 + 0.18 * Math.sin(phase * 2));
    ctx.lineWidth = 10; ctx.strokeStyle = `rgba(${ar},${ag},${ab},${0.16 * glowPulse})`;
    ctx.beginPath(); ctx.moveTo(...pts[0]);
    for (let i = 0; i < 9; i++) {
      const mx = (pts[i][0] + pts[i + 1][0]) / 2;
      ctx.bezierCurveTo(mx, pts[i][1], mx, pts[i + 1][1], ...pts[i + 1]);
    }
    ctx.stroke();

    ctx.lineWidth = 4; ctx.strokeStyle = `rgba(${ar},${ag},${ab},0.96)`;
    ctx.beginPath(); ctx.moveTo(...pts[0]);
    for (let i = 0; i < 9; i++) {
      const mx = (pts[i][0] + pts[i + 1][0]) / 2;
      ctx.bezierCurveTo(mx, pts[i][1], mx, pts[i + 1][1], ...pts[i + 1]);
    }
    ctx.stroke();

    // Flowing signal pulse travelling along the curve
    if (!legacy) {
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
      ctx.beginPath(); ctx.arc(x, yRaw, 4.4, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = `rgba(${fr},${fg},${fb},0.92)`;
      ctx.beginPath(); ctx.arc(x, yRaw, 2, 0, Math.PI * 2); ctx.fill();
    }

    pts.forEach(([x, y], i) => {
      if (!legacy) {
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
      ctx.fillStyle = state.theme.bg; ctx.beginPath(); ctx.arc(x, y, 7, 0, Math.PI * 2); ctx.fill();
      ctx.fillStyle = state.theme.accent; ctx.beginPath(); ctx.arc(x, y, 4.5, 0, Math.PI * 2); ctx.fill();
    });
  }

  function drawCurrentView() {
    if (!state) return;
    if (state.settings.simple_mode) drawHero("simpleHeroCanvas");
    else {
      drawHero("heroCanvas");
      drawBattery();
      if (activeTab === "eq") drawEq();
    }
  }

  function flushLegacyFrame() {
    if (!state || !state.settings.legacy_mode) return;
    const ble = state.ble;
    const tAnc = (ble.connected && !["off", "transparency"].includes(ble.anc_key)) ? 1 : 0;
    const tTr = (ble.connected && ble.anc_key === "transparency") ? 1 : 0;
    ancBlend = tAnc; transBlend = tTr; connBlend = ble.connected ? 1 : 0; ripple = 1;
    connBurst = 1; batPulse = 0; batComet = 0; phase = 0;
    for (let i = 0; i < 10; i++) eqDisplay[i] = eqTarget[i];
    if (ble.battery != null) batDisplay = ble.battery;
    drawCurrentView();
    fpsCount = 0; fpsWinStart = performance.now();
    $("perfLbl").textContent = "Legacy Mode ON · animations off";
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
      if ($("perfLbl").textContent.startsWith("Legacy Mode")) {
        fpsCount = 0; fpsWinStart = performance.now();
        $("perfLbl").textContent = "VSync active";
      }
      scheduleFrame();
      // Keep a crisp static frame painted even when the window is unfocused and paused.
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

    const tAnc = (state.ble.connected && !["off", "transparency"].includes(state.ble.anc_key)) ? 1 : 0;
    const tTr = (state.ble.connected && state.ble.anc_key === "transparency") ? 1 : 0;
    const tConn = state.ble.connected ? 1 : 0;
    ancBlend = lerp(ancBlend, tAnc, dt, 6.5);
    transBlend = lerp(transBlend, tTr, dt, 6.5);
    connBlend = lerp(connBlend, tConn, dt, 5.5);
    const mult = INTENSITY_MULT[state.settings.anim_intensity] || 1;
    phase = (phase + dt * (0.95 + 0.85 * ancBlend + 0.45 * transBlend) * (0.7 + 0.3 * mult)) % (200 * Math.PI);
    if (ripple < 1) ripple = Math.min(1, ripple + dt * 1.45);
    if (connBurst < 1) connBurst = Math.min(1, connBurst + dt * 1.15);
    if (state.ble.battery != null) batDisplay = lerp(batDisplay, state.ble.battery, dt, 7);
    if (state.ble.charging) {
      batPulse = (batPulse + dt * 3) % (Math.PI * 2);
      batComet = (batComet + dt * 1.55) % (Math.PI * 2);
    }
    for (let i = 0; i < 10; i++) eqDisplay[i] = lerp(eqDisplay[i], eqTarget[i], dt, 13);

    drawCurrentView();

    fpsCount++;
    if (now - fpsWinStart >= 850) {
      measuredFps = fpsCount / ((now - fpsWinStart) / 1000);
      fpsCount = 0; fpsWinStart = now;
      $("perfLbl").textContent = `VSync active · ${Math.round(measuredFps)} FPS`;
    }
  }

  async function poll() {
    try {
      const res = await fetch("/api/state", { cache: "no-store" });
      if (res.ok) render(await res.json());
    } catch (_) {}
  }

  // Wire UI events
  $("simpleToggle").onclick = () => postAction("settings", { updates: { simple_mode: !state?.settings.simple_mode } });
  $("refreshBtn").onclick = () => {
    if (!state?.settings.legacy_mode) {
      const btn = $("refreshBtn");
      btn.classList.remove("spin");
      void btn.offsetWidth;
      btn.classList.add("spin");
    }
    postAction("refresh");
  };
  $("readEqBtn").onclick = () => postAction("refresh");
  $("connBtn").onclick = $("sConnBtn").onclick = () => postAction(state?.ble.connected ? "disconnect" : "connect");
  document.querySelectorAll("[data-top]").forEach((b) => {
    b.onclick = () => {
      const g = b.dataset.top;
      if (g === "off") postAction("anc", { key: "off" });
      else if (g === "transparency") postAction("anc", { key: "transparency" });
      else postAction("anc", { key: lastAncGroup });
    };
  });
  document.querySelectorAll("[data-lvl]").forEach((b) => {
    b.onclick = () => postAction("anc", { key: state?.ble.anc_key, level: parseInt(b.dataset.lvl, 10) });
  });
  $("gamingSwitch").onchange = (e) => postAction("gaming", { enabled: e.target.checked });
  $("muteBtn").onclick = $("sMuteBtn").onclick = () => postAction("mute", { muted: !state?.audio.muted });
  const nudgeWinVol = (delta) => {
    const now = performance.now();
    const base = (volOptimistic !== null && now < volOptimisticUntil) ? volOptimistic : (state?.audio.volume_pct || 0);
    const nv = Math.max(0, Math.min(100, base + delta));
    volOptimistic = nv;
    volOptimisticUntil = now + 2000;
    $("volSlider").value = String(nv);
    $("volLbl").textContent = `${nv}%`;
    $("sVolLbl").textContent = state?.audio.muted ? "MUTED" : `${nv}%`;
    postAction("volume", { pct: nv });
  };
  $("sVolDown").onclick = () => nudgeWinVol(-10);
  $("sVolUp").onclick = () => nudgeWinVol(10);
  $("volSlider").oninput = (e) => {
    const v = parseInt(e.target.value, 10);
    volOptimistic = v;
    volOptimisticUntil = performance.now() + 2000;
    $("volLbl").textContent = `${v}%`;
    $("sVolLbl").textContent = state?.audio.muted ? "MUTED" : `${v}%`;
    if (volTimer) clearTimeout(volTimer);
    volTimer = setTimeout(() => { volTimer = null; postAction("volume", { pct: v }); }, 40);
  };
  document.querySelectorAll("[data-media]").forEach((b) => {
    b.onclick = () => postAction("media", { verb: b.dataset.media });
  });
  document.querySelectorAll("[data-open]").forEach((b) => {
    b.onclick = () => postAction("open_settings", { target: b.dataset.open });
  });
  document.querySelectorAll(".tab").forEach((t) => {
    t.onclick = () => {
      activeTab = t.dataset.tab;
      document.querySelectorAll(".tab").forEach((x) => x.classList.toggle("tab-on", x === t));
      document.querySelectorAll(".panel").forEach((p) => p.classList.toggle("active", p.id === `tab-${t.dataset.tab}`));
      if (state?.settings.legacy_mode) flushLegacyFrame();
    };
  });
  [["swLegacy", "legacy_mode"], ["swPause", "pause_unfocused"], ["swFloat", "hero_float"], ["swParticles", "particles"], ["swHarman", "harman_overlay"]].forEach(([id, key]) => {
    $(id).onchange = (e) => postAction("settings", { updates: { [key]: e.target.checked } });
  });
  document.querySelectorAll("[data-fps]").forEach((b) => {
    b.onclick = () => postAction("settings", { updates: { fps_mode: b.dataset.fps } });
  });
  document.querySelectorAll("[data-int]").forEach((b) => {
    b.onclick = () => postAction("settings", { updates: { anim_intensity: b.dataset.int } });
  });
  document.querySelectorAll("[data-poll]").forEach((b) => {
    b.onclick = () => postAction("settings", { updates: { poll_rate: b.dataset.poll } });
  });
  $("resetSettingsBtn").onclick = () => postAction("reset_settings");
  $("copyJsonBtn").onclick = async () => {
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
    $("copyJsonBtn").textContent = "Copied ✓";
    setTimeout(() => { $("copyJsonBtn").textContent = "Copy JSON"; }, 1800);
  };

  // Tactile press feedback: ripple + elastic pop (skipped entirely under Legacy Mode)
  document.addEventListener("pointerdown", (e) => {
    if (document.body.classList.contains("legacy")) return;
    const el = e.target.closest("button, .theme-card, .chip");
    if (!el || el.disabled) return;
    el.classList.remove("pop");
    void el.offsetWidth;
    el.classList.add("pop");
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

  poll();
  pollHandle = setInterval(poll, activePollMs);
  scheduleFrame();
})();
