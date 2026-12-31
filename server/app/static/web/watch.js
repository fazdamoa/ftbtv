// Watch page (/watch/<id>[?t=0][&source=<sourceId>]): asks the server for the best version this browser can play,
// repacks it to fragmented MP4 in the browser (repack.js) and reports progress, with audio/subtitle choice and an
// Up next countdown. One <video> element lives for the whole app: iOS only allows sound after a tap on that element,
// so keeping it means the next episode can start by itself.
import { RepackPlayer } from "./repack.js";
import { apiRaw, deviceProfile, getSettings, post } from "./api.js";
import { h, icon, img, navigate, sheet, spinner, toast } from "./ui.js";

// ── log (Settings → Send player log) ────────────────────────────────────────
const LOG = [];
function log(...parts) {
  const line = `[${new Date().toISOString().slice(11, 19)}] ` + parts.join(" ");
  LOG.push(line);
  if (LOG.length > 800) LOG.splice(0, 200);
  console.debug(line);
}
export const playerLog = () => [`UA: ${navigator.userAgent}`, ...LOG].join("\n");

let video = null;
let player = null;
function ensureVideo() {
  if (!video) {
    video = h("video.vid", { controls: true, preload: "auto", playsinline: true, "webkit-playsinline": true, "x-webkit-airplay": "deny" });
    player = new RepackPlayer(video, { log, audioLang: () => getSettings().audioLang });
    for (const ev of ["waiting", "playing", "stalled", "error", "ended"]) {
      video.addEventListener(ev, () => log("video:", ev, ev === "error" ? video.error?.message || video.error?.code : video.currentTime.toFixed(1)));
    }
  }
  return video;
}

/** Call inside the tap that leads to playback (iOS: sound needs a user gesture on this element). */
export function unlockVideo() {
  const v = ensureVideo();
  if (!v.paused) return;
  if (!player.sb) {
    v.removeAttribute("src");
    v.load();
  }
  v.play().catch(() => {});
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const jobText = { queued: "Waiting in the queue", searching: "Looking for a copy", downloading: "Downloading", ready: "Almost ready", failed: "Couldn't get it" };

export async function watch(ctx) {
  const itemId = ctx.params.id;
  const startOver = ctx.query.get("t") === "0";
  let sourceId = ctx.query.get("source") || null;
  const v = ensureVideo();
  unlockVideo();
  document.body.classList.add("watching");

  // ── layout ──
  const titleEl = h("div.wt"), subEl = h("div.ws");
  const status = h("div.wstatus", spinner("Getting it ready…"));
  const btnAudio = h("button.iconbtn", { type: "button", "aria-label": "Audio", hidden: true, onclick: () => audioSheet() }, icon("audio"));
  const btnSubs = h("button.iconbtn", { type: "button", "aria-label": "Subtitles", hidden: true, onclick: () => subtitlesSheet() }, icon("subtitles"));
  const btnVersions = h("button.iconbtn", { type: "button", "aria-label": "Versions", onclick: () => versions() }, icon("layers"));
  const back = () => (history.state?.idx > 0 ? history.back() : navigate(`/title/${itemId.split(":")[0]}`, { replace: true }));
  const top = h("div.wtop", h("button.iconbtn", { type: "button", "aria-label": "Back", onclick: back }, icon("back")),
    h("div.wtitles", titleEl, subEl), btnAudio, btnSubs, btnVersions);
  const upnext = h("div.upnext", { hidden: true });
  const root = h("div.watch", v, top, status, upnext);
  ctx.main.replaceChildren(root);
  for (const t of [...v.querySelectorAll("track")]) t.remove();

  // Overlay: shown on touch/mouse, hidden after a few seconds while playing.
  let hideTimer;
  const poke = () => {
    root.classList.add("ui");
    clearTimeout(hideTimer);
    hideTimer = setTimeout(() => !v.paused && root.classList.remove("ui"), 3500);
  };
  root.addEventListener("pointermove", poke);
  root.addEventListener("pointerdown", poke);
  poke();

  let pb = null, alive = true, started = false, tickTimer = null, prepared = false, upState = "idle";
  const exclude = [];
  const durMs = () => Math.round((isFinite(v.duration) && v.duration > 0 ? v.duration * 1000 : pb?.durationMs) || 0);
  const report = (event, keepalive = false) => {
    if (!pb || !durMs()) return;
    apiRaw("/v1/progress", { method: "POST", keepalive, body: { itemId: pb.item.id, playSessionId: pb.playSessionId,
      positionMs: Math.round(v.currentTime * 1000), durationMs: durMs(), event } }).catch(() => {});
  };
  const on = (target, ev, fn) => {
    target.addEventListener(ev, fn);
    ctx.onLeave(() => target.removeEventListener(ev, fn));
  };
  on(v, "playing", () => {
    if (!started) {
      started = true;
      report("start");
    }
    status.replaceChildren();
    poke();
  });
  on(v, "pause", () => {
    if (!v.ended && !v.seeking && started) report("pause");
    root.classList.add("ui");
  });
  on(v, "ended", () => {
    report("end");
    if (pb?.next && upState !== "cancelled" && getSettings().autoplayNext) goNext();
    else endScreen();
  });
  on(v, "timeupdate", () => checkUpNext());
  on(document, "visibilitychange", () => document.hidden && started && report(v.paused ? "pause" : "tick", true));
  on(window, "pagehide", () => started && report("stop", true));
  on(document, "keydown", (e) => {
    if (e.target.closest("input,select,textarea") || document.querySelector(".scrim")) return;
    if (e.key === " " || e.key === "k") { e.preventDefault(); v.paused ? v.play() : v.pause(); }
    else if (e.key === "ArrowRight") v.currentTime = Math.min(v.duration || 1e9, v.currentTime + 10);
    else if (e.key === "ArrowLeft") v.currentTime = Math.max(0, v.currentTime - 10);
    else if (e.key === "f") document.fullscreenElement ? document.exitFullscreen() : root.requestFullscreen?.();
    else if (e.key === "Escape" && !document.fullscreenElement) back();
  });
  tickTimer = setInterval(() => started && !v.paused && report("tick"), 10_000);
  ctx.onLeave(() => {
    alive = false;
    clearInterval(tickTimer);
    clearTimeout(hideTimer);
    if (started) report("stop", true);
    v.pause();
    player.destroy();
    document.body.classList.remove("watching");
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
  });

  const fail = (msg, ...buttons) => {
    status.replaceChildren(h("div.wmsg", h("p", msg), h("div.btnrow", buttons, h("button.btn", { type: "button", onclick: back }, "Back"))));
    root.classList.add("ui");
  };

  // ── get a version and start ──
  async function start(attempt = 0) {
    status.replaceChildren(spinner("Getting it ready…"));
    const device = deviceProfile();
    log("play", itemId, sourceId || "", "device:", JSON.stringify({ v: device.videoCodecs, a: device.audioDecode, max: device.maxHeight }));
    let r;
    for (;;) {
      r = await apiRaw("/v1/play", { method: "POST", allow: [202, 404], body: { itemId, device, purpose: "local",
        ...(sourceId ? { sourceId } : {}), ...(exclude.length ? { excludeSourceIds: exclude } : {}) } });
      if (!alive) return;
      if (r.status !== 202) break;
      const j = r.data.job;
      if (j?.status === "failed") return fail(j.message || "Couldn't get this one ready.");
      status.replaceChildren(spinner([jobText[j?.status] || "Getting it ready", j?.status === "downloading" && j.progress != null ? ` ${Math.round(j.progress * 100)}%` : "", j?.message ? ` · ${j.message}` : ""].join("")));
      await sleep(r.data.pollAfterMs || 2000);
      if (!alive) return;
    }
    if (r.status === 404) {
      return fail(r.data?.detail || "There's no copy of this that plays here yet.",
        h("button.btn.primary", { type: "button", onclick: async (e) => {
          e.target.disabled = true;
          try {
            await post("/v1/requests", { itemId });
            fail("Requested. It'll be ready in a while: check My list.");
          } catch (err) { toast(err.message); e.target.disabled = false; }
        } }, "Request it"));
    }
    pb = r.data;
    titleEl.textContent = pb.item.kind === "episode" ? pb.item.subtitle?.split(" · ").slice(2).join(" · ") || pb.item.title : pb.item.title;
    subEl.textContent = pb.item.kind === "episode" ? `${pb.item.subtitle?.split(" · ").slice(0, 2).join(" ") || ""} · ${pb.item.title}` : pb.source.label;
    document.title = `${titleEl.textContent} · ftbtv`;
    log("source:", pb.source.label, "|", pb.source.releaseName);
    mediaSession();
    try {
      const head = await fetch(pb.streamUrl, { method: "HEAD" });
      if (!alive) return;
      if (head.status === 404 || head.status === 410) throw Object.assign(new Error("Version gone"), { retry: true });
      if (!head.ok) throw new Error(`Stream link failed (HTTP ${head.status})`);
      log("CDN host:", new URL(head.url).host);
      const startAt = startOver ? 0 : (pb.resumePositionMs || 0) / 1000;
      await player.open(head.url, { startAt, durationHint: pb.durationMs ? pb.durationMs / 1000 : null });
      if (!alive) return;
    } catch (e) {
      if (!alive) return;
      log("open failed:", e?.message || e);
      if (attempt < 2 && pb.source?.sourceId) {
        exclude.push(pb.source.sourceId);
        sourceId = null;
        status.replaceChildren(spinner("That version won't play here. Trying another…"));
        return start(attempt + 1);
      }
      return fail("This won't play in the browser. Try another version, or an app.", h("button.btn.primary", { type: "button", onclick: versions }, "Versions"));
    }
    btnAudio.hidden = (player.audioTracks?.filter((a) => a.ok).length || 0) < 2;
    btnSubs.hidden = false;
    v.play().then(() => log("play() ok"), (e) => {
      if (e.name === "NotAllowedError") status.replaceChildren(h("button.bigplay", { type: "button", "aria-label": "Play", onclick: () => v.play() }, icon("play")));
    });
    if (getSettings().subAuto) autoSubtitles();
  }

  function mediaSession() {
    if (!("mediaSession" in navigator) || !window.MediaMetadata) return;
    const art = pb.item.images?.still || pb.item.images?.backdrop || pb.item.images?.poster;
    navigator.mediaSession.metadata = new MediaMetadata({ title: titleEl.textContent, artist: subEl.textContent, album: "ftbtv",
      artwork: art ? [{ src: img(art, "w780"), sizes: "780x439", type: "image/jpeg" }] : [] });
  }

  // ── Up next ──
  function checkUpNext() {
    const next = pb?.next;
    if (!next || !durMs()) return;
    const left = durMs() / 1000 - v.currentTime;
    if (!prepared && left < 300) {
      prepared = true;
      apiRaw("/v1/prepare", { method: "POST", body: { itemId: next.id, device: deviceProfile(), purpose: "local" }, allow: [202] }).catch(() => {});
    }
    const at = pb.creditsMs ? pb.creditsMs / 1000 : 25;
    if (upState === "idle" && left <= at && left > 1 && !v.paused) showUpNext(next);
    if (upState === "shown" && left > at + 5) hideUpNext(); // seeked back
  }
  let countdown;
  function showUpNext(next) {
    upState = "shown";
    const auto = getSettings().autoplayNext;
    let n = 10;
    const label = h("span", auto ? `Playing in ${n}` : "");
    upnext.replaceChildren(
      next.images?.still ? h("img", { src: img(next.images.still, "w300"), alt: "" }) : "",
      h("div.uinfo", h("div.ul", "Up next"), h("div.ut", next.title), h("div.us", next.subtitle?.split(" · ").slice(0, 2).join(" ") || ""),
        h("div.btnrow", h("button.btn.primary.small", { type: "button", onclick: goNext }, icon("skipNext"), "Play now"),
          h("button.btn.small", { type: "button", onclick: () => { upState = "cancelled"; hideUpNext(); } }, "Cancel")), label));
    upnext.hidden = false;
    if (auto) {
      countdown = setInterval(() => {
        if (v.paused) return;
        n -= 1;
        label.textContent = `Playing in ${n}`;
        if (n <= 0) goNext();
      }, 1000);
      ctx.onLeave(() => clearInterval(countdown));
    }
  }
  function hideUpNext() {
    clearInterval(countdown);
    upnext.hidden = true;
    if (upState === "shown") upState = "idle";
  }
  function goNext() {
    clearInterval(countdown);
    if (!alive || !pb?.next) return;
    navigate(`/watch/${pb.next.id}`, { replace: true });
  }
  function endScreen() {
    const showId = pb?.item.id.split(":")[0];
    status.replaceChildren(h("div.wmsg", h("p", "Finished."), h("div.btnrow",
      pb?.next && h("button.btn.primary", { type: "button", onclick: goNext }, icon("skipNext"), "Next episode"),
      h("button.btn", { type: "button", onclick: () => navigate(`/title/${showId}`, { replace: true }) }, "Back to details"))));
    root.classList.add("ui");
  }

  // ── audio, subtitles, versions ──
  function audioSheet() {
    const s = sheet("Audio", h("div.menu", (player.audioTracks || []).map((a, i) => h("button" + (player.audio === a ? ".on" : ""), {
      type: "button", disabled: !a.ok, onclick: () => { s.close(); player.selectAudio(i); toast("Switching audio…", 1500); } },
    player.audio === a ? icon("check") : h("span.ic"), [a.track.languageCode && a.track.languageCode !== "und" ? a.track.languageCode.toUpperCase() : "Unknown",
      a.track.name, a.track.codec?.toUpperCase(), a.ok ? null : "can't play here"].filter(Boolean).join(" · ")))));
  }

  let subResults = null;
  async function findSubs() {
    if (subResults) return subResults;
    const r = await post("/v1/subtitles/search", { itemId: pb.item.id, playSessionId: pb.playSessionId, languages: [getSettings().subLang || "en"] });
    subResults = r.results;
    return subResults;
  }
  async function useSub(res) {
    const f = await post("/v1/subtitles/fetch", { subtitleId: res.subtitleId, itemId: pb.item.id });
    const srt = await (await fetch(f.url)).text();
    const vtt = "WEBVTT\n\n" + srt.replace(/^\uFEFF/, "").replace(/\r/g, "").replace(/(\d\d:\d\d:\d\d),(\d\d\d)/g, "$1.$2");
    for (const t of [...v.querySelectorAll("track")]) t.remove();
    const tr = h("track", { kind: "subtitles", label: f.label || res.label, srclang: f.language || "en",
      src: URL.createObjectURL(new Blob([vtt], { type: "text/vtt" })) });
    v.append(tr);
    tr.track.mode = "showing";
    tr.addEventListener("load", () => (tr.track.mode = "showing"));
    log("subtitles:", res.label, res.release || "");
  }
  function subsOff() {
    for (const t of [...v.querySelectorAll("track")]) t.remove();
    for (const t of v.textTracks) t.mode = "disabled";
  }
  async function autoSubtitles() {
    try {
      const list = await findSubs();
      if (alive && list[0]) await useSub(list[0]);
    } catch (e) { log("auto subtitles failed:", e.message); }
  }
  async function subtitlesSheet() {
    const s = sheet("Subtitles", spinner("Looking for subtitles…"));
    const off = h("button", { type: "button", onclick: () => { s.close(); subsOff(); } }, icon("close"), "Off");
    try {
      const list = await findSubs();
      s.el.replaceChildren(h("div.menu", off, list.slice(0, 12).map((r) => h("button", { type: "button", onclick: async () => {
        s.close();
        try { await useSub(r); toast("Subtitles on", 1500); } catch (e) { toast(e.message); }
      } }, icon("subtitles"), h("span.sublabel", r.label, r.hearingImpaired ? " · SDH" : "", r.release ? h("small", r.release) : null)))),
      list.length ? "" : h("p.muted", "No subtitles found in your language. You can change the language in Settings."));
    } catch (e) {
      s.el.replaceChildren(h("div.menu", off), h("p.muted", e.status === 503 ? "Subtitles aren't available right now." : e.message));
    }
  }
  async function versions() {
    const { versionsSheet } = await import("./pages.js");
    versionsSheet(pb?.item.id || itemId);
  }

  start().catch((e) => {
    if (alive) {
      log("start failed:", e?.stack || e);
      fail(e.message || "Something went wrong.", h("button.btn.primary", { type: "button", onclick: () => start() }, "Try again"));
    }
  });
}
