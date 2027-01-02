// UI building blocks. Everything from the API goes in through textContent/attributes (never innerHTML), so a title
// can't inject markup; the only innerHTML is the constant icon SVGs below.

/** h("div.card", {onclick}, child, …): tag with optional .classes/#id, props/attrs, children (strings, nodes, arrays). */
export function h(spec, props, ...kids) {
  const [, tag = "div", rest = ""] = /^([a-z0-9-]*)(.*)$/i.exec(spec);
  const el = document.createElement(tag || "div");
  for (const m of rest.matchAll(/([.#])([\w-]+)/g)) m[1] === "." ? el.classList.add(m[2]) : (el.id = m[2]);
  if (props && (typeof props !== "object" || props instanceof Node || Array.isArray(props))) {
    kids.unshift(props);
    props = null;
  }
  for (const [k, v] of Object.entries(props || {})) {
    if (v == null || v === false) continue;
    if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "class") el.className += " " + v;
    else if (k === "style" && typeof v === "object") Object.assign(el.style, v);
    else if (k in el && k !== "list" && typeof v !== "string") el[k] = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  append(el, kids);
  return el;
}
function append(el, kids) {
  for (const k of kids.flat(Infinity)) {
    if (k == null || k === false) continue;
    el.append(k instanceof Node ? k : String(k));
  }
}

// ── icons (Material-style, 24px, currentColor) ──────────────────────────────
const PATHS = {
  home: "M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z",
  search: "M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14",
  browse: "M4 6H2v14c0 1.1.9 2 2 2h14v-2H4zm16-4H8c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2m-8 12.5v-9l6 4.5z",
  list: "M3 13h2v-2H3zm0 4h2v-2H3zm0-8h2V7H3zm4 4h14v-2H7zm0 4h14v-2H7zM7 7v2h14V7z",
  settings: "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.49.49 0 0 0-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54a.48.48 0 0 0-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96a.48.48 0 0 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6",
  play: "M8 5v14l11-7z",
  info: "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2m1 15h-2v-6h2zm0-8h-2V7h2z",
  add: "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6z",
  check: "M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z",
  checkCircle: "M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2m0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8m-2-5.83-2.59-2.58L6 13l4 4 8-8-1.41-1.42z",
  layers: "m11.99 18.54-7.37-5.73L3 14.07l9 7 9-7-1.63-1.27zM12 16l7.36-5.73L21 9l-9-7-9 7 1.63 1.27z",
  bell: "M12 22c1.1 0 2-.9 2-2h-4a2 2 0 0 0 2 2m6-6v-5c0-3.07-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68C7.63 5.36 6 7.92 6 11v5l-2 2v1h16v-1z",
  bellOff: "M20 18.69 7.84 6.14 5.27 3.49 4 4.76l2.8 2.8v.01c-.52.99-.8 2.16-.8 3.42v5l-2 2v1h13.73l2 2L21 19.72zM12 22c1.11 0 2-.89 2-2h-4c0 1.11.89 2 2 2m6-7.32V11c0-3.08-1.64-5.64-4.5-6.32V4c0-.83-.67-1.5-1.5-1.5s-1.5.67-1.5 1.5v.68c-.15.03-.29.08-.42.12-.1.03-.2.07-.3.11h-.01c-.01 0-.01 0-.02.01-.23.09-.46.2-.68.31 0 0-.01 0-.01.01z",
  back: "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20z",
  close: "M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z",
  replay: "M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8",
  movie: "m18 4 2 4h-3l-2-4h-2l2 4h-3l-2-4H8l2 4H7L5 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4z",
  subtitles: "M20 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2M4 12h4v2H4zm10 6H4v-2h10zm6 0h-4v-2h4zm0-4H10v-2h10z",
  audio: "M3 9v6h4l5 5V4L7 9zm13.5 3A4.5 4.5 0 0 0 14 7.97v8.05c1.48-.73 2.5-2.25 2.5-4.02M14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77",
  skipNext: "M6 18l8.5-6L6 6zM16 6v12h2V6z",
  hide: "M12 7c2.76 0 5 2.24 5 5 0 .65-.13 1.26-.36 1.83l2.92 2.92c1.51-1.26 2.7-2.89 3.43-4.75-1.73-4.39-6-7.5-11-7.5-1.4 0-2.74.25-3.98.7l2.16 2.16C10.74 7.13 11.35 7 12 7M2 4.27l2.28 2.28.46.46A11.8 11.8 0 0 0 1 12c1.73 4.39 6 7.5 11 7.5 1.55 0 3.03-.3 4.38-.84l.42.42L19.73 22 21 20.73 3.27 3zM7.53 9.8l1.55 1.55c-.05.21-.08.43-.08.65 0 1.66 1.34 3 3 3 .22 0 .44-.03.65-.08l1.55 1.55c-.67.33-1.41.53-2.2.53-2.76 0-5-2.24-5-5 0-.79.2-1.53.53-2.2m4.31-.78 3.15 3.15.02-.16c0-1.66-1.34-3-3-3z",
  up: "M7.41 15.41 12 10.83l4.59 4.58L18 14l-6-6-6 6z",
  down: "M7.41 8.59 12 13.17l4.59-4.58L18 10l-6 6-6-6z",
  chevronLeft: "M15.41 7.41 14 6l-6 6 6 6 1.41-1.41L10.83 12z",
  chevronRight: "M10 6 8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z",
  more: "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2m0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2m0 6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2",
  tv: "M21 3H3c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h5v2h8v-2h5c1.1 0 1.99-.9 1.99-2L23 5c0-1.1-.9-2-2-2m0 14H3V5h18z",
  person: "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4m0 2c-2.67 0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4",
  download: "M19 9h-4V3H9v6H5l7 7zM5 18v2h14v-2z",
};
export function icon(name, cls = "") {
  const span = document.createElement("span");
  span.className = "ic " + cls;
  span.setAttribute("aria-hidden", "true");
  span.innerHTML = `<svg viewBox="0 0 24 24"><path fill="currentColor" d="${PATHS[name] || ""}"/></svg>`;
  return span;
}

export function brand() {
  return h("span.brand", h("img", { src: "/static/brand/emblem.png", alt: "", width: 30, height: 30 }),
    h("img.wordmark", { src: "/static/brand/wordmark.svg", alt: "ftbtv", height: 22, width: 70 }));
}

// ── navigation (app.js installs the router) ─────────────────────────────────
let navImpl = (url) => (location.href = url);
export const navigate = (url, opts) => navImpl(url, opts);
export const setNavigator = (fn) => (navImpl = fn);

/** Where a card goes: shows' episodes open the show page on that episode (like the apps' Next up). */
export function cardHref(c, playDirect = false) {
  if (playDirect && c.kind !== "show") return `/watch/${c.id}`;
  if (c.kind === "episode") return `/title/${c.id.split(":")[0]}?ep=${encodeURIComponent(c.id)}`;
  return `/title/${c.id}`;
}

/** Back (installed web apps have no browser toolbar). Falls back to Home when there's no in-app history. */
export function backButton(cls = "") {
  return h("button.backbtn" + cls, { type: "button", "aria-label": "Back",
    onclick: () => (history.state?.idx > 0 ? history.back() : navigate("/")) }, icon("back"));
}

// ── formatting ──────────────────────────────────────────────────────────────
export function fmtDuration(ms) {
  const m = Math.round(ms / 60000);
  return m >= 60 ? `${Math.floor(m / 60)}h ${m % 60}m` : `${m}m`;
}
export const fmtRuntime = (min) => (min ? fmtDuration(min * 60000) : null);
export function timeLeft(p) {
  if (!p || !p.durationMs) return null;
  const left = Math.max(0, p.durationMs - p.positionMs);
  return left < 60000 ? "Almost done" : `${fmtDuration(left)} left`;
}
export function fmtDate(iso, opts = { day: "numeric", month: "short", year: "numeric" }) {
  if (!iso) return null;
  const d = new Date(iso.length === 10 ? iso + "T12:00:00" : iso);
  return isNaN(d) ? null : d.toLocaleDateString(undefined, opts);
}
export function airsLabel(iso) {
  if (!iso) return "Coming soon";
  const d = new Date(iso + "T12:00:00");
  const days = Math.round((d - new Date()) / 86400000);
  if (days <= 0) return "Airs today";
  if (days === 1) return "Airs tomorrow";
  if (days < 7) return "Airs " + d.toLocaleDateString(undefined, { weekday: "long" });
  return "Airs " + fmtDate(iso, { day: "numeric", month: "short" });
}
export const plural = (n, word) => `${n} ${word}${n === 1 ? "" : "s"}`;
export const img = (url, size) => (url ? url.replace(/\/t\/p\/[^/]+\//, `/t/p/${size}/`) : null);

// ── cards & rows ────────────────────────────────────────────────────────────
export function progressBar(p) {
  if (!p || p.watched || !p.percent) return null;
  return h("div.progress", h("div", { style: { width: Math.min(100, Math.max(2, p.percent)) + "%" } }));
}

/** A Card (docs/api.md). style: "poster" | "landscape". `playDirect` makes the card start playback instead. `menu(card)` adds a
 * "More" button, also on right-click. */
export function card(c, { style = "poster", go, playDirect = false, menu } = {}) {
  const landscape = style === "landscape";
  const src = landscape ? img(c.images?.still || c.images?.backdrop, "w780") : img(c.images?.poster, "w342");
  const href = cardHref(c, playDirect);
  const watched = c.progress?.watched;
  const sub = c.airDate && !c.progress && c.kind === "episode" && new Date(c.airDate + "T23:59:59") > new Date()
    ? `${airsLabel(c.airDate)} · ${c.subtitle || ""}` : c.progress && landscape && !watched
      ? [timeLeft(c.progress), c.subtitle].filter(Boolean).join(" · ") : c.subtitle || (c.year ? String(c.year) : "");
  const more = menu && ((e) => { e.preventDefault(); e.stopPropagation(); menu(c); });
  return h("a.card" + (landscape ? ".land" : ".poster"), { href, onclick: go, title: c.title, ...(more && { oncontextmenu: more }) },
    h("div.thumb",
      src ? h("img", { src, alt: "", loading: "lazy", decoding: "async" }) : h("div.noimg", c.title),
      c.isNew && h("span.badge.new", "NEW"),
      watched && h("span.badge.done", icon("check")),
      playDirect && landscape && h("span.playover", icon("play")),
      more && h("button.cardmore", { type: "button", "aria-label": `More for ${c.title}`, onclick: more }, icon("more")),
      progressBar(c.progress)),
    h("div.meta", h("div.t", c.title), sub && h("div.s", sub)));
}

/** `action`: a button for the right of the heading. */
export function row(r, { go, playDirect = false, menu, action } = {}) {
  const track = h("div.track", r.items.map((c) => card(c, { style: r.style, go, playDirect, menu: menu && ((x) => menu(r, x)) })));
  const scroll = (dir) => track.scrollBy({ left: dir * track.clientWidth * 0.85, behavior: "smooth" });
  return h("section.row",
    h("div.rowhead", h("h2", r.title), action,
      r.browse && h("a.seeall", { href: `/list?path=${encodeURIComponent(r.browse)}&title=${encodeURIComponent(r.title)}`, onclick: go }, "See all")),
    h("div.trackwrap", track,
      h("button.arrow.l", { type: "button", "aria-label": "Scroll left", onclick: () => scroll(-1) }, icon("chevronLeft")),
      h("button.arrow.r", { type: "button", "aria-label": "Scroll right", onclick: () => scroll(1) }, icon("chevronRight"))));
}

export const grid = (cards, opts) => h("div.grid", cards.map((c) => card(c, opts)));

export const spinner = (label = "") => h("div.loading", h("div.spin"), label && h("p", label));

export function errorBox(err, retry) {
  return h("div.errorbox", h("p", err?.message || String(err)),
    retry && h("button.btn", { type: "button", onclick: retry }, "Try again"));
}

// ── overlays ────────────────────────────────────────────────────────────────
export function toast(msg, ms = 3000) {
  const t = h("div.toast", { role: "status" }, msg);
  document.body.append(t);
  requestAnimationFrame(() => t.classList.add("in"));
  setTimeout(() => {
    t.classList.remove("in");
    setTimeout(() => t.remove(), 300);
  }, ms);
}

/** Bottom sheet (phones) / centred dialog (wide). Returns {el, close}. */
export function sheet(title, ...body) {
  const close = () => {
    wrap.classList.remove("in");
    document.removeEventListener("keydown", onKey);
    setTimeout(() => wrap.remove(), 250);
  };
  const onKey = (e) => e.key === "Escape" && close();
  const panel = h("div.sheet", { role: "dialog", "aria-label": title },
    h("div.sheethead", h("h3", title), h("button.iconbtn", { type: "button", "aria-label": "Close", onclick: close }, icon("close"))),
    h("div.sheetbody", body));
  const wrap = h("div.scrim", { onclick: (e) => e.target === wrap && close() }, panel);
  document.body.append(wrap);
  document.addEventListener("keydown", onKey);
  requestAnimationFrame(() => wrap.classList.add("in"));
  return { el: panel.querySelector(".sheetbody"), close };
}

export function confirmSheet(title, text, okLabel, onOk) {
  const s = sheet(title, h("p.muted", text), h("div.btnrow",
    h("button.btn", { type: "button", onclick: () => s.close() }, "Cancel"),
    h("button.btn.primary", { type: "button", onclick: () => { s.close(); onOk(); } }, okLabel)));
}

// Ratings strip (Ratings type): Rotten Tomatoes critics/audience, IMDb, Metacritic.
export function ratings(r, tmdbRating) {
  if (!r && !tmdbRating) return null;
  const parts = [];
  if (r?.tomatometer != null) parts.push(h("span.rt" + (r.tomatometerState === "rotten" ? ".low" : ""), { title: "Rotten Tomatoes critics" }, "🍅", ` ${r.tomatometer}%`));
  if (r?.audienceScore != null) parts.push(h("span.rt" + (r.audienceState === "spilled" ? ".low" : ""), { title: "Rotten Tomatoes audience" }, "🍿", ` ${r.audienceScore}%`));
  if (r?.imdb != null) parts.push(h("span.imdb", { title: "IMDb" }, h("b", "IMDb"), ` ${r.imdb.toFixed(1)}`));
  if (r?.metacritic != null) parts.push(h("span.mc" + (r.metacritic >= 61 ? ".good" : r.metacritic >= 40 ? ".mid" : ".bad"), { title: "Metacritic" }, String(r.metacritic)));
  if (!parts.length && (r?.tmdb ?? tmdbRating)) parts.push(h("span.star", `★ ${(r?.tmdb ?? tmdbRating).toFixed(1)}`));
  return parts.length ? h("div.ratings", parts) : null;
}
