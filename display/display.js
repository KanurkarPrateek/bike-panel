/*
 * Bike Panel display engine.
 *
 * The same file draws the screen in the studio preview and on the phone, so what a rider
 * designs is exactly what their APK shows.
 *
 *   BP.render(screenEl, config, {editing})   build the layout from a config
 *   BP.update(data)                          push live data (speed, nav, music...) into every widget
 *   BP.onAction = (name) => {}               called when a button on the display is tapped
 *
 * Live data is always metric; the display converts to mph when the config asks for it.
 */
(function () {
  const BP = {};

  BP.TEMPLATES = {
    split: { name: "Map split", cols: "310px 1fr", rows: "168px 1fr 70px", areas: "'a m' 'b m' 'c e'",
      slots: { a: "Top left", b: "Middle left", c: "Bottom left", m: "Big right", e: "Bottom right" },
      mini: { cols: "36% 1fr", rows: "1.6fr 2fr 1fr", areas: "'a m' 'b m' 'c e'" } },
    hero: { name: "Big gauge", cols: "400px 150px 1fr", rows: "1fr 106px", areas: "'a m m' 'b b c'",
      slots: { a: "Big left", m: "Top right", b: "Bottom left", c: "Bottom right" },
      mini: { cols: "40% 15% 1fr", rows: "2.6fr 1fr", areas: "'a m m' 'b b c'" } },
    focus: { name: "Focus", cols: "560px 1fr", rows: "118px 1fr 72px", areas: "'a b' 'a c' 'a d'",
      slots: { a: "Big left", b: "Top right", c: "Middle right", d: "Bottom right" },
      mini: { cols: "57% 1fr", rows: "1.2fr 2fr 0.8fr", areas: "'a b' 'a c' 'a d'" } },
    duo: { name: "Two halves", cols: "1fr 1fr", rows: "1fr 64px", areas: "'a b' 'c c'",
      slots: { a: "Left half", b: "Right half", c: "Bottom strip" },
      mini: { cols: "1fr 1fr", rows: "3fr 1fr", areas: "'a b' 'c c'" } },
  };

  // tier = rider priority (1 critical … 4 rarely). needs = what the phone must do for it;
  // the APK build only includes the permissions and code for the widgets that are used.
  BP.WIDGETS = {
    speed:   { name: "Speed: big digits", tier: 1, needs: ["gps"] },
    arc:     { name: "Speed: round gauge", tier: 1, needs: ["gps"] },
    turn:    { name: "Next turn (Google Maps)", tier: 1, needs: ["nav"] },
    map:     { name: "Google Map", tier: 2, needs: ["gps", "internet"] },
    eta:     { name: "Arrival · time · km left", tier: 2, needs: ["nav"] },
    lean:    { name: "Lean angle + speed", tier: 2, needs: ["gps", "motion"] },
    music:   { name: "Music", tier: 3, needs: ["media"] },
    trip:    { name: "Trip · ride time · avg", tier: 3, needs: ["gps"] },
    grid4:   { name: "Ride info (4 values)", tier: 3, needs: ["gps"] },
    clock:   { name: "Clock", tier: 3, needs: [] },
    compass: { name: "Heading", tier: 4, needs: ["gps"] },
    odo:     { name: "Odometer", tier: 4, needs: ["gps"] },
    alt:     { name: "Altitude", tier: 4, needs: ["gps"] },
    battery: { name: "Phone battery", tier: 4, needs: [] },
    engine:  { name: "Engine: RPM · gear (OBD)", tier: 2, needs: ["obd"] },
    none:    { name: "Empty", tier: 5, needs: [] },
  };
  BP.TIER_NAMES = { 1: "Critical", 2: "Glance often", 3: "Now and then", 4: "Rarely", 5: "Other" };
  BP.FONTS = {
    cond: ["Condensed", '"Barlow Condensed","Roboto Condensed",sans-serif-condensed,"Arial Narrow",sans-serif'],
    round: ["Rounded", "Nunito,sans-serif"],
    mono: ["Mono", '"JetBrains Mono",monospace'],
  };

  /** Everything the phone needs to do for a config: drives permissions in the APK build. */
  BP.needs = function (cfg) {
    const s = new Set();
    Object.values(cfg.widgets || {}).forEach(w => (BP.WIDGETS[w] || { needs: [] }).needs.forEach(n => s.add(n)));
    if (cfg.statusBar) s.add("gps");
    return [...s].sort();
  };

  // ------------------------------------------------------------------ helpers
  const P = (cx, cy, r, a) => [cx + r * Math.cos(a * Math.PI / 180), cy + r * Math.sin(a * Math.PI / 180)];
  const arcPath = (cx, cy, r, a0, a1) => {
    const [x0, y0] = P(cx, cy, r, a0), [x1, y1] = P(cx, cy, r, a1);
    return `M${x0} ${y0}A${r} ${r} 0 ${Math.abs(a1 - a0) > 180 ? 1 : 0} ${a1 > a0 ? 1 : 0} ${x1} ${y1}`;
  };
  const esc = s => String(s == null ? "" : s).replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  BP.esc = esc;

  let cfg = {};
  const mph = () => cfg.units === "mph";
  const toU = v => (mph() ? v * 0.621371 : v);
  const unit = () => (mph() ? "mph" : "km/h");
  const distUnit = () => (mph() ? "mi" : "km");

  const ARROWS = {
    right: '<path d="M18 56V30a8 8 0 0 1 8-8h16" fill="none" stroke="currentColor" stroke-width="8" stroke-linecap="round" stroke-linejoin="round"/><path d="M38 10l14 12-14 12z" fill="currentColor"/>',
    left: '<path d="M46 56V30a8 8 0 0 0-8-8H22" fill="none" stroke="currentColor" stroke-width="8" stroke-linecap="round" stroke-linejoin="round"/><path d="M26 10 12 22l14 12z" fill="currentColor"/>',
    straight: '<path d="M32 58V20" stroke="currentColor" stroke-width="8" stroke-linecap="round"/><path d="M18 24 32 6l14 18z" fill="currentColor"/>',
    slight: '<path d="M22 58V40l18-18" fill="none" stroke="currentColor" stroke-width="8" stroke-linecap="round" stroke-linejoin="round"/><path d="M30 12h20v20z" fill="currentColor"/>',
    uturn: '<path d="M44 58V26a12 12 0 0 0-24 0v16" fill="none" stroke="currentColor" stroke-width="8" stroke-linecap="round"/><path d="M8 38h24L20 54z" fill="currentColor"/>',
    round: '<circle cx="32" cy="28" r="12" fill="none" stroke="currentColor" stroke-width="7"/><path d="M32 40v18" stroke="currentColor" stroke-width="8" stroke-linecap="round"/><path d="M42 6l12 8-14 6z" fill="currentColor"/>',
    pin: '<path d="M32 6a18 18 0 0 0-18 18c0 14 18 34 18 34s18-20 18-34A18 18 0 0 0 32 6z" fill="currentColor"/><circle cx="32" cy="24" r="7" fill="#0E7A47"/>',
  };
  const MI = {
    search: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round"><circle cx="10.5" cy="10.5" r="6.5"/><path d="m15.5 15.5 5 5"/></svg>',
    layer:  '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linejoin="round"><path d="m12 3 9 5-9 5-9-5z"/><path d="m3 13 9 5 9-5"/></svg>',
    plus:   '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"><path d="M12 5v14M5 12h14"/></svg>',
    minus:  '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"><path d="M5 12h14"/></svg>',
    target: '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"><circle cx="12" cy="12" r="7"/><circle cx="12" cy="12" r="2.5" fill="currentColor"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3"/></svg>',
    nav:    '<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2 4.5 20.3l.7.7L12 18l6.8 3 .7-.7z"/></svg>',
    x:      '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round"><path d="M6 6l12 12M18 6 6 18"/></svg>',
  };
  const NEARBY = [["Petrol", "petrol pump"], ["Food", "restaurant"], ["Bike repair", "bike repair"], ["ATM", "atm"], ["Hospital", "hospital"], ["Parking", "parking"]];
  const GPIN = '<svg viewBox="0 0 24 24"><path fill="#4285F4" d="M12 2a7 7 0 0 0-7 7c0 5.2 7 13 7 13s7-7.8 7-13a7 7 0 0 0-7-7z"/><circle cx="12" cy="9" r="2.6" fill="#fff"/></svg>';
  const I_PREV = '<svg viewBox="0 0 24 24"><path d="M6 5h2v14H6zM9.5 12 19 5v14z"/></svg>';
  const I_NEXT = '<svg viewBox="0 0 24 24"><path d="M16 5h2v14h-2zM14.5 12 5 19V5z"/></svg>';
  const I_PAUSE = '<svg viewBox="0 0 24 24"><path d="M7 5h4v14H7zM13 5h4v14h-4z"/></svg>';
  const I_PLAY = '<svg viewBox="0 0 24 24"><path d="M7 4.5v15L19.5 12z"/></svg>';

  /** Pick an arrow from Google Maps' instruction text when we don't have its icon. */
  function arrowFor(text) {
    const t = (text || "").toLowerCase();
    if (/u-?turn/.test(t)) return "uturn";
    if (/roundabout|rotary/.test(t)) return "round";
    if (/arriv|destination/.test(t)) return "pin";
    if (/slight|keep|bear|exit|merge|ramp/.test(t)) return "slight";
    if (/left/.test(t)) return "left";
    if (/right/.test(t)) return "right";
    return "straight";
  }

  // ------------------------------------------------------------------ widgets
  const stat = (l, v) => `<div class="card w-stat"><div class="lbl">${l}</div><div class="num">${v}</div></div>`;

  function widget(id) {
    switch (id) {
      case "speed":
        return `<div class="card w-speed"><div class="row"><div class="num" data-speed>0</div>
          <div class="sinfo"><div class="lbl">${unit()}</div>${cfg.speedSign !== false ? `<div class="limit">${Math.round(toU(cfg.speedWarningKmh || 60))}</div>` : ""}</div></div>
          <div class="bar"><b data-speedbar></b></div></div>`;
      case "arc": {
        const max = gaugeMax(), step = max / 8, ticks = [];
        for (let v = 0; v <= max + 0.1; v += step) {
          const [x, y] = P(200, 150, 96, 140 + 260 * v / max);
          ticks.push(`<text x="${x}" y="${y + 4}" fill="var(--faint)" font-size="11" font-family="Inter" font-weight="600" text-anchor="middle">${Math.round(v)}</text>`);
        }
        return `<div class="card w-svg"><svg viewBox="0 0 400 276" data-max="${max}">
          <path d="${arcPath(200, 150, 118, 140, 400)}" stroke-width="10" fill="none" stroke-linecap="round" style="stroke:color-mix(in srgb,var(--text) 8%,transparent)"/>
          <path class="arcP" stroke="var(--accent)" stroke-width="10" fill="none" stroke-linecap="round"/>
          ${ticks.join("")}
          <text data-speed x="200" y="182" fill="var(--text)" font-size="112" font-weight="600" text-anchor="middle" style="font-family:var(--num)">0</text>
          <text x="200" y="210" fill="var(--mute)" font-size="11" font-weight="600" letter-spacing="1.5" text-anchor="middle" font-family="Inter">${unit().toUpperCase()}</text>
        </svg></div>`;
      }
      case "turn":
        return `<div class="card w-turn" data-act="openMaps">
          <div class="top"><div class="arrowBox" data-turnicon></div>
            <div class="meta"><div class="dist" data-dist></div><div class="road meta2" data-road></div></div></div>
          <div class="road" data-road></div>
          <div class="then" data-thenrow></div></div>`;
      case "map":
        return `<div class="card w-map ${cfg.mapStyle === "light" ? "light" : "dark"}" data-map>
          <div class="vig"></div>
          <svg class="me" viewBox="0 0 46 46"><circle cx="23" cy="23" r="22" fill="#4285F433"/><circle cx="23" cy="23" r="12" fill="#4285F4" stroke="#fff" stroke-width="3"/><path d="M23 4 30 15H16z" fill="#4285F4"/></svg>
          <div class="gbadge" data-act="openMaps">${GPIN}Google Maps</div>
          <div class="mtools">
            <button data-m="search" aria-label="Search">${MI.search}</button>
            <button data-m="layer" aria-label="Map or satellite">${MI.layer}</button>
            <button data-m="in" aria-label="Zoom in">${MI.plus}</button>
            <button data-m="out" aria-label="Zoom out">${MI.minus}</button>
          </div>
          <button class="mfollow" data-m="follow">${MI.target}<span>Recenter</span></button>
          <div class="mplace"><div class="pq"></div><button class="pgo" data-m="go">${MI.nav}<span>Navigate</span></button><button class="px" data-m="clear" aria-label="Close">${MI.x}</button></div>
          <form class="msearch">
            <div class="srow">${MI.search}<input enterkeyhint="search" placeholder="Search Google Maps" maxlength="120" autocomplete="off"><button type="button" class="px" data-m="close" aria-label="Close">${MI.x}</button></div>
            <div class="chips">${NEARBY.map(([l, q]) => `<button type="button" data-q="${q}">${l}</button>`).join("")}</div>
          </form></div>`;
      case "eta":
        return `<div class="card w-eta" data-act="openMaps">
          <div class="first"><div class="num" data-eta>--:--</div><div class="lbl">Arrive</div></div>
          <div><div class="num" data-left>–</div><div class="lbl">Left</div></div>
          <div><div class="num" data-navdist>–</div><div class="lbl">Distance</div></div></div>`;
      case "lean": {
        const cx = 280, cy = 330, LA = (d, r) => P(cx, cy, r, -90 + d), ticks = [];
        [-60, -45, -30, -15, 0, 15, 30, 45, 60].forEach(d => {
          const [x1, y1] = LA(d, 232), [x2, y2] = LA(d, 222), [tx, ty] = LA(d, 206);
          ticks.push(`<line x1="${x1}" y1="${y1}" x2="${x2}" y2="${y2}" stroke="var(--faint)" stroke-width="2"/><text x="${tx}" y="${ty + 4}" fill="var(--faint)" font-size="11" font-family="Inter" font-weight="600" text-anchor="middle">${Math.abs(d)}°</text>`);
        });
        return `<div class="card w-svg"><svg viewBox="0 0 560 432">
          <path d="${arcPath(cx, cy, 250, -150, -30)}" stroke-width="14" fill="none" stroke-linecap="round" style="stroke:color-mix(in srgb,var(--text) 8%,transparent)"/>
          ${ticks.join("")}
          <path class="leanP" stroke="var(--accent)" stroke-width="14" fill="none" stroke-linecap="round"/>
          <line class="mL" stroke="var(--text)" stroke-width="3"/><line class="mR" stroke="var(--text)" stroke-width="3"/>
          <text x="280" y="24" fill="var(--mute)" font-size="10.5" font-family="Inter" font-weight="600" letter-spacing="1.5" text-anchor="middle">LEAN</text>
          <text class="leanT" x="280" y="58" fill="var(--text)" font-size="34" font-weight="600" text-anchor="middle" style="font-family:var(--num)">0°</text>
          <text data-speed x="280" y="268" fill="var(--text)" font-size="132" font-weight="600" text-anchor="middle" style="font-family:var(--num)">0</text>
          <text x="280" y="296" fill="var(--mute)" font-size="11" font-family="Inter" font-weight="600" letter-spacing="1.5" text-anchor="middle">${unit().toUpperCase()}</text>
          <text x="28" y="372" fill="var(--mute)" font-size="10.5" font-family="Inter" font-weight="600" letter-spacing="1.5">MAX LEFT</text>
          <text class="maxL" x="28" y="412" fill="var(--text)" font-size="40" font-weight="600" style="font-family:var(--num)">0°</text>
          <text x="532" y="372" fill="var(--mute)" font-size="10.5" font-family="Inter" font-weight="600" letter-spacing="1.5" text-anchor="end">MAX RIGHT</text>
          <text class="maxR" x="532" y="412" fill="var(--text)" font-size="40" font-weight="600" text-anchor="end" style="font-family:var(--num)">0°</text>
        </svg></div>`;
      }
      case "music":
        return `<div class="card w-music"><div class="art" data-art data-act="openMusic"></div>
          <div class="meta" data-act="openMusic"><div class="tt" data-title>Music</div><div class="ar" data-artist>Start a song in any app</div><div class="prog"><b></b></div></div>
          <div class="btns"><div class="mb prev" data-act="prev">${I_PREV}</div><div class="mb play" data-act="play" data-playbtn>${I_PLAY}</div><div class="mb" data-act="next">${I_NEXT}</div></div></div>`;
      case "trip":
        return `<div class="card w-trip">
          <div><div class="num" data-trip>0.0</div><div class="lbl">Trip ${distUnit()}</div></div>
          <div><div class="num" data-ride>0:00</div><div class="lbl">Ride</div></div>
          <div><div class="num" data-avg>0</div><div class="lbl">Avg</div></div></div>`;
      case "grid4":
        return `<div class="card w-grid4">
          <div><div class="lbl">Top speed</div><div class="num" data-top>0</div></div>
          <div><div class="lbl">Trip ${distUnit()}</div><div class="num" data-trip>0.0</div></div>
          <div><div class="lbl">Altitude</div><div class="num"><span data-alt>–</span><small> m</small></div></div>
          <div><div class="lbl">Time</div><div class="num" data-clock>--:--</div></div></div>`;
      case "clock": return stat("Time", '<span data-clock>--:--</span>');
      case "compass": return stat("Heading", '<span data-heading>–</span>');
      case "odo": return stat("Odometer", `<span data-odo>0</span><small>${distUnit()}</small>`);
      case "alt": return stat("Altitude", '<span data-alt>–</span><small>m</small>');
      case "battery": return stat("Phone battery", '<span data-batt>–</span><small>%</small>');
      case "engine":
        return `<div class="card w-engine">
          <div class="head"><div class="lbl">RPM</div><span class="obd" data-obdtag>OBD adapter</span></div>
          <div class="rpm" data-rpm>${"<i></i>".repeat(16)}</div>
          <div class="vals"><div><div class="lbl">Gear</div><div class="num gear" data-gear>–</div></div>
            <div class="small"><div class="lbl">Coolant</div><div class="num"><span data-coolant>–</span>°C</div></div></div></div>`;
      default:
        return `<div class="card empty">Empty</div>`;
    }
  }

  function gaugeMax() {
    const kmh = (cfg.bike && cfg.bike.gaugeMaxKmh) || 160;
    return mph() ? Math.ceil(kmh * 0.621371 / 20) * 20 : kmh;
  }

  // ------------------------------------------------------------------ render
  BP.render = function (el, config, opts = {}) {
    cfg = config;
    const T = BP.TEMPLATES[cfg.layout] || BP.TEMPLATES.split;
    el.className = "screen t-" + (cfg.theme || "dark") + (opts.editing ? " editing" : "") + (opts.full ? " full" : "");
    el.style.setProperty("--accent", cfg.accent || "#FFB547");
    el.style.setProperty("--num", (BP.FONTS[cfg.numberFont] || BP.FONTS.cond)[1]);
    el.style.setProperty("--r", (cfg.cornerRadius || 22) + "px");
    const bikeName = cfg.bike && cfg.bike.name ? cfg.bike.name : "";
    const st = cfg.statusBar ? `<div class="st"><span data-clock>--:--</span><span class="c">${esc(bikeName)}</span>
       <span class="gps" data-gps><svg viewBox="0 0 24 24" fill="currentColor"><circle cx="12" cy="12" r="4"/><path d="M12 2v3M12 19v3M2 12h3M19 12h3" stroke="currentColor" stroke-width="2"/></svg> GPS</span>
       <span><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="2" y="7" width="18" height="10" rx="2"/><rect x="4" y="9" width="12" height="6" fill="currentColor" stroke="none"/><path d="M22 10v4"/></svg> <span data-batt>–</span>%</span></div>` : "";
    const slots = Object.keys(T.slots).map(k => {
      const w = (cfg.widgets || {})[k] || "none";
      return `<div class="slot${opts.focus === k ? " focus" : ""}" data-slot="${k}" data-tag="${k.toUpperCase()}" style="grid-area:${k}">${widget(BP.WIDGETS[w] ? w : "none")}</div>`;
    }).join("");
    el.innerHTML = st + `<div class="grid" style="grid-template-columns:${T.cols};grid-template-rows:${T.rows};grid-template-areas:${T.areas}">${slots}</div>`;
    mapState.clear();
    el.querySelectorAll("[data-map]").forEach(m => wireMap(m, !!opts.editing));
    if (!opts.editing) {
      el.querySelectorAll("[data-act]").forEach(b => b.addEventListener("click", e => {
        e.stopPropagation();
        BP.onAction && BP.onAction(b.dataset.act);
      }));
    }
    if (last) BP.update(last);
  };

  // ------------------------------------------------------------------ live data
  let last = null;
  const mapState = new Map();   // map element -> {lat, lon} it is centred on
  const all = s => document.querySelectorAll(s);
  const put = (s, v) => all(s).forEach(e => { if (e.innerHTML !== String(v)) e.innerHTML = v; });
  const DIRS = ["N", "NE", "E", "SE", "S", "SW", "W", "NW"];

  function metres(a, b) {
    const R = 6371000, r = Math.PI / 180;
    const dLat = (b.lat - a.lat) * r, dLon = (b.lon - a.lon) * r;
    const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.lat * r) * Math.cos(b.lat * r) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.asin(Math.sqrt(h));
  }

  // ------------------------------------------------------------------ Google map
  // The map is Google's embedded map. Inside it the rider can drag and pinch like in Google Maps.
  // Around it: our own large buttons for zoom, map/satellite, search and nearby places, and
  // "Navigate", which hands the destination to the Google Maps app for turn-by-turn.
  function mapOf(m) {
    let st = mapState.get(m);
    if (!st) { st = { z: 16, sat: false, follow: true, q: null, at: null, me: null, since: 0 }; mapState.set(m, st); }
    return st;
  }
  function drawMap(m) {
    const st = mapOf(m), c = st.at || st.me;
    if (!c && !st.q) return;
    const ll = c ? `${c.lat.toFixed(5)},${c.lon.toFixed(5)}` : "";
    const q = st.q ? encodeURIComponent(st.q) + (ll ? "&ll=" + ll : "") : ll;
    let f = m.querySelector("iframe");
    if (!f) {
      f = document.createElement("iframe");
      f.setAttribute("loading", "eager");
      f.setAttribute("title", "Google Map");
      m.prepend(f);
    }
    f.src = `https://maps.google.com/maps?q=${q}&z=${st.z}${st.sat ? "&t=k" : ""}&output=embed`;
    m.classList.toggle("sat", st.sat);
    m.classList.toggle("explore", !st.follow);
    m.classList.toggle("hasq", !!st.q);
    const pq = m.querySelector(".pq");
    if (pq) pq.textContent = st.q || "";
  }
  function explore(m) {
    const st = mapOf(m);
    if (st.follow) { st.follow = false; st.since = Date.now(); m.classList.add("explore"); }
  }
  function follow(m) {
    const st = mapOf(m);
    st.follow = true; st.q = null; st.at = st.me;
    m.classList.remove("searching");
    drawMap(m);
  }
  function search(m, q) {
    q = String(q || "").trim().slice(0, 120);
    if (!q) return;
    const st = mapOf(m);
    st.q = q; st.follow = false; st.since = Date.now(); st.at = st.me; st.z = Math.min(st.z, 14);
    m.classList.remove("searching");
    const i = m.querySelector("input"); if (i) i.blur();
    drawMap(m);
  }
  function navigateTo(q) {
    if (BP.onAction) return BP.onAction("nav:" + q);
    window.open("https://www.google.com/maps/dir/?api=1&travelmode=two-wheeler&destination=" + encodeURIComponent(q), "_blank", "noopener");
  }
  function wireMap(m, editing) {
    if (editing) return;
    m.addEventListener("click", e => {
      const b = e.target.closest("[data-m],[data-q]");
      if (!b || !m.contains(b)) return;
      e.stopPropagation();
      const st = mapOf(m), k = b.dataset.m;
      if (b.dataset.q) return search(m, b.dataset.q);
      if (k === "in" || k === "out") { st.z = Math.max(3, Math.min(21, st.z + (k === "in" ? 1 : -1))); if (st.follow) st.at = st.me; drawMap(m); }
      else if (k === "layer") { st.sat = !st.sat; drawMap(m); }
      else if (k === "follow") follow(m);
      else if (k === "search") { m.classList.add("searching"); const i = m.querySelector("input"); i.value = ""; i.focus(); }
      else if (k === "close") m.classList.remove("searching");
      else if (k === "clear") follow(m);
      else if (k === "go" && st.q) navigateTo(st.q);
    });
    const form = m.querySelector("form");
    form.addEventListener("submit", e => { e.preventDefault(); search(m, form.querySelector("input").value); });
  }
  // A touch inside Google's map moves focus into it: that is the rider exploring, so stop following.
  window.addEventListener("blur", () => setTimeout(() => {
    const f = document.activeElement;
    if (f && f.tagName === "IFRAME" && f.parentElement && f.parentElement.matches("[data-map]")) {
      explore(f.parentElement);   // tapping any of our buttons brings focus back, ready for the next touch
    }
  }, 0));

  /**
   * data = {
   *   speed, lat, lon, accuracy, heading, alt, trip, odo, rideMs, avg, top, lean, maxL, maxR, battery,
   *   nav:   {active, dist, instruction, then, icon (data URL), eta, left, total},
   *   music: {title, artist, app, playing, art (data URL)},
   *   engine:{rpm, redline, gear, coolant} | null
   * }
   */
  BP.update = function (d) {
    last = d;
    const kmh = d.speed || 0, over = kmh > (cfg.speedWarningKmh || 999);
    const v = Math.round(toU(kmh));
    all("[data-speed]").forEach(e => { if (e.textContent !== String(v)) e.textContent = v; e.classList.toggle("over", over); });
    all("[data-speedbar]").forEach(e => { e.style.width = Math.min(100, kmh / ((cfg.bike && cfg.bike.gaugeMaxKmh) || 160) * 100) + "%"; e.style.background = over ? "var(--red)" : "var(--accent)"; });
    all(".arcP").forEach(e => {
      const max = +e.closest("svg").dataset.max;
      e.setAttribute("d", arcPath(200, 150, 118, 140, 140 + 260 * Math.min(toU(kmh), max) / max + 0.1));
      e.setAttribute("stroke", over ? "var(--red)" : "var(--accent)");
    });

    // navigation (from Google Maps)
    const n = d.nav || {};
    if (n.active) {
      put("[data-dist]", esc(n.dist || "").replace(/^([\d.,]+)\s*(\D+)$/, "$1<small>$2</small>"));
      put("[data-road]", esc(n.instruction || ""));
      all("[data-turnicon]").forEach(e => {
        const key = n.icon ? "img:" + n.icon.length : "svg:" + arrowFor(n.instruction);
        if (e.dataset.k === key) return;
        e.dataset.k = key;
        e.innerHTML = n.icon ? `<img class="arrow" src="${n.icon}" alt="">` : `<svg class="arrow" viewBox="0 0 64 64">${ARROWS[arrowFor(n.instruction)]}</svg>`;
      });
      put("[data-thenrow]", n.then ? `Then <svg viewBox="0 0 64 64">${ARROWS[arrowFor(n.then)]}</svg><span>${esc(n.then.replace(/^(turn \w+ onto|turn \w+ to|continue on(to)?|keep \w+ (towards|at)|head \w+ on)\s+/i, ""))}</span>` : "");
      put("[data-eta]", esc(n.eta || "--:--")); put("[data-left]", esc(n.left || "–")); put("[data-navdist]", esc(n.total || "–"));
      all(".w-turn").forEach(e => e.classList.remove("idle"));
    } else {
      all(".w-turn").forEach(e => e.classList.add("idle"));
      put("[data-dist]", "Where to?");
      put("[data-road]", "Tap to start a route in Google Maps");
      all("[data-turnicon]").forEach(e => { if (e.dataset.k !== "idle") { e.dataset.k = "idle"; e.innerHTML = `<svg class="arrow" viewBox="0 0 64 64">${ARROWS.pin}</svg>`; } });
      put("[data-thenrow]", "");
      put("[data-eta]", "--:--"); put("[data-left]", "–"); put("[data-navdist]", "–");
    }

    // map: re-centre the Google map when we've moved far enough from where it was drawn
    if (d.lat != null) {
      all("[data-map]").forEach(m => {
        const st = mapOf(m), here = { lat: d.lat, lon: d.lon };
        st.me = here;
        // Hand the map back to "follow me" if the rider explored it and then rode on for a while.
        if (!st.follow && !st.q && kmh > 15 && Date.now() - st.since > 60000) { st.follow = true; st.at = null; }
        if (!st.follow) return;
        if (st.at && metres(st.at, here) < 250) return;
        st.at = here;
        drawMap(m);
      });
    }

    // music
    const mu = d.music;
    put("[data-title]", esc(mu && mu.title ? mu.title : "Music"));
    put("[data-artist]", esc(mu && mu.title ? [mu.artist, mu.app].filter(Boolean).join(" · ") : "Start a song in any app"));
    all("[data-playbtn]").forEach(e => { const want = mu && mu.playing ? I_PAUSE : I_PLAY; if (e.innerHTML !== want) e.innerHTML = want; });
    all("[data-art]").forEach(e => { const bg = mu && mu.art ? `url("${mu.art}") center/cover` : ""; if (e.style.background !== bg) e.style.background = bg; });

    // ride numbers
    const now = new Date();
    put("[data-clock]", now.toTimeString().slice(0, 5));
    put("[data-trip]", toU(d.trip || 0).toFixed(1));
    put("[data-odo]", Math.floor(toU(d.odo || 0)));
    put("[data-top]", Math.round(toU(d.top || 0)));
    put("[data-avg]", Math.round(toU(d.avg || 0)));
    const mins = Math.floor((d.rideMs || 0) / 60000);
    put("[data-ride]", `${Math.floor(mins / 60)}:${String(mins % 60).padStart(2, "0")}`);
    put("[data-alt]", d.alt != null ? Math.round(d.alt) : "–");
    put("[data-batt]", d.battery != null ? Math.round(d.battery) : "–");
    put("[data-heading]", d.heading != null ? `${DIRS[Math.floor((d.heading + 22.5) / 45) % 8]} <small>${Math.round(d.heading)}°</small>` : "–");
    all("[data-gps]").forEach(e => e.style.color = d.accuracy != null && d.accuracy <= 20 ? "var(--green)" : "var(--amber, #FFB547)");

    // lean
    const lv = d.lean || 0, c = Math.max(-60, Math.min(60, lv)), LA = (deg, r) => P(280, 330, r, -90 + deg);
    all(".leanP").forEach(e => e.setAttribute("d", Math.abs(c) < 0.5 ? "" : arcPath(280, 330, 250, -90, -90 + c)));
    all(".leanT").forEach(e => e.textContent = Math.round(Math.abs(lv)) + "°" + (lv < -1 ? " L" : lv > 1 ? " R" : ""));
    const mark = (cls, deg) => { const [x1, y1] = LA(deg, 264), [x2, y2] = LA(deg, 236); all(cls).forEach(e => { e.setAttribute("x1", x1); e.setAttribute("y1", y1); e.setAttribute("x2", x2); e.setAttribute("y2", y2); }); };
    mark(".mL", -Math.min(d.maxL || 0, 60)); mark(".mR", Math.min(d.maxR || 0, 60));
    all(".maxL").forEach(e => e.textContent = Math.round(d.maxL || 0) + "°");
    all(".maxR").forEach(e => e.textContent = Math.round(d.maxR || 0) + "°");

    // engine (OBD adapter; phase 2)
    const en = d.engine;
    put("[data-gear]", en && en.gear != null ? (en.gear === 0 ? "N" : en.gear) : "–");
    put("[data-coolant]", en && en.coolant != null ? Math.round(en.coolant) : "–");
    all("[data-obdtag]").forEach(e => e.style.display = en ? "none" : "");
    const frac = en && en.rpm ? Math.min(1, en.rpm / (en.redline || 9000)) : 0;
    all("[data-rpm]").forEach(e => [...e.children].forEach((b, i) => { const on = i / 16 < frac; b.className = on ? (i >= 13 ? "on hot" : "on") : ""; }));
  };

  BP.arrowFor = arrowFor;
  window.BP = BP;
})();
