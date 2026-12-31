// API client for the /v1 endpoints (docs/api.md): tokens, refresh, a small GET cache, settings, device profile.
import { sup } from "./repack.js";

const AUTH_KEY = "ftbtv.auth";
const SETTINGS_KEY = "ftbtv.settings";

export class ApiError extends Error {
  constructor(status, body) {
    super(body?.detail || body?.title || `Something went wrong (HTTP ${status})`);
    this.status = status;
    this.type = body?.type || "";
    this.title = body?.title || "";
    this.detail = body?.detail || "";
  }
}

// ── storage (localStorage can be unavailable or throw: private mode, blocked site data) ─────────────────────────
function load(key, fallback) {
  try {
    return JSON.parse(localStorage.getItem(key) || "null") ?? fallback;
  } catch {
    return fallback;
  }
}
function save(key, value) {
  try {
    value == null ? localStorage.removeItem(key) : localStorage.setItem(key, JSON.stringify(value));
  } catch {}
}

let auth = load(AUTH_KEY, null);
const listeners = new Set();
export const onAuthChange = (fn) => listeners.add(fn);
export const currentUser = () => auth?.user || null;
export const accessToken = () => auth?.accessToken || null;

function setAuth(a) {
  auth = a;
  save(AUTH_KEY, a);
  cache.clear();
  for (const fn of listeners) fn(a?.user || null);
}

// ── settings ────────────────────────────────────────────────────────────────
const DEFAULTS = {
  quality: "balanced", // "balanced" (≤1080p) | "best" (4K allowed)
  audioLang: (navigator.language || "en").slice(0, 2).toLowerCase(),
  subLang: (navigator.language || "en").slice(0, 2).toLowerCase(),
  subAuto: false, // turn subtitles on automatically
  autoplayNext: true,
};
let settings = { ...DEFAULTS, ...load(SETTINGS_KEY, {}) };
export const getSettings = () => settings;
export function setSetting(k, v) {
  settings = { ...settings, [k]: v };
  save(SETTINGS_KEY, settings);
}

// ── requests ────────────────────────────────────────────────────────────────
function deviceName() {
  const ua = navigator.userAgent;
  const dev = /iPad|Macintosh/.test(ua) && navigator.maxTouchPoints > 1 ? "iPad" : /iPhone/.test(ua) ? "iPhone"
    : /Android/.test(ua) ? "Android" : /Windows/.test(ua) ? "Windows" : /Mac/.test(ua) ? "Mac" : "Browser";
  const br = /CriOS|Chrome/.test(ua) ? "Chrome" : /FxiOS|Firefox/.test(ua) ? "Firefox" : /Edg/.test(ua) ? "Edge"
    : /Safari/.test(ua) ? "Safari" : "";
  const standalone = matchMedia("(display-mode: standalone)").matches || navigator.standalone;
  return `Web app · ${dev}${standalone ? "" : br ? " " + br : ""}`;
}

async function rawFetch(path, { method = "GET", body, token = auth?.accessToken, keepalive = false, signal } = {}) {
  const headers = {};
  if (body !== undefined) headers["content-type"] = "application/json";
  if (token) headers.authorization = "Bearer " + token;
  const r = await fetch(path, { method, headers, body: body !== undefined ? JSON.stringify(body) : undefined, keepalive, signal });
  const data = r.status === 204 ? null : await r.json().catch(() => null);
  return { status: r.status, ok: r.ok, data };
}

// One refresh at a time, across tabs too: refresh tokens rotate, and the server revokes the session when an old one
// is reused, so two concurrent refreshes would sign the user out.
let refreshing = null;
async function refresh() {
  if (!refreshing) {
    const held = auth?.refreshToken;
    const run = async () => {
      const stored = load(AUTH_KEY, null);
      if (stored?.refreshToken && stored.refreshToken !== held) {
        auth = stored; // another tab already refreshed
        return true;
      }
      if (!held) return false;
      const r = await rawFetch("/v1/auth/refresh", { method: "POST", body: { refreshToken: held }, token: null });
      if (r.ok) {
        setAuth(r.data);
        return true;
      }
      if (r.status === 401 || r.status === 403 || r.status === 400) setAuth(null);
      return false;
    };
    refreshing = (navigator.locks ? navigator.locks.request("ftbtv-refresh", run) : run()).finally(() => {
      refreshing = null;
    });
  }
  return refreshing;
}

/** → {status, data}. Throws ApiError for 4xx/5xx except the statuses in `allow`. */
export async function apiRaw(path, { method = "GET", body, allow = [], keepalive, signal } = {}) {
  let r = await rawFetch(path, { method, body, keepalive, signal });
  if (r.status === 401 && auth) {
    if (await refresh()) r = await rawFetch(path, { method, body, keepalive, signal });
  }
  if (!r.ok && !allow.includes(r.status)) throw new ApiError(r.status, r.data);
  if (method !== "GET") cache.clear();
  return r;
}

export const api = async (path, opts) => (await apiRaw(path, opts)).data;
export const post = (path, body, opts = {}) => api(path, { ...opts, method: "POST", body: body ?? {} });
export const put = (path) => api(path, { method: "PUT" });
export const del = (path) => api(path, { method: "DELETE" });

// Short-lived GET cache: makes Back instant; any write clears it.
const cache = new Map();
export async function cached(path, ttlMs = 60_000) {
  const hit = cache.get(path);
  if (hit && Date.now() - hit.at < ttlMs) return hit.data;
  const data = await api(path);
  cache.set(path, { at: Date.now(), data });
  return data;
}
export const invalidate = () => cache.clear();

// ── auth ────────────────────────────────────────────────────────────────────
export async function login(username, password) {
  const r = await rawFetch("/v1/auth/login", {
    method: "POST",
    body: { username, password, deviceName: deviceName(), deviceKind: "web" },
    token: null,
  });
  if (!r.ok) throw new ApiError(r.status, r.data);
  setAuth(r.data);
}

export async function register(inviteCode, username, password) {
  const r = await rawFetch("/v1/auth/register", {
    method: "POST",
    body: { inviteCode, username, password, deviceName: deviceName(), deviceKind: "web" },
    token: null,
  });
  if (!r.ok) throw new ApiError(r.status, r.data);
  setAuth(r.data);
}

export async function logout() {
  try {
    await rawFetch("/v1/auth/logout", { method: "POST" });
  } catch {}
  setAuth(null);
}

// ── what this browser can play (through MSE after repacking) ────────────────
export function deviceProfile() {
  const v = [];
  if (sup('video/mp4; codecs="avc1.640028"')) v.push("h264");
  if (sup('video/mp4; codecs="hvc1.2.4.L150.B0"') || sup('video/mp4; codecs="hvc1.1.6.L120.90"')) v.push("hevc");
  if (sup('video/mp4; codecs="av01.0.08M.10"')) v.push("av1");
  if (sup('video/mp4; codecs="vp09.00.40.08"')) v.push("vp9");
  const a = [];
  for (const [name, c] of [["aac", "mp4a.40.2"], ["ac3", "ac-3"], ["eac3", "ec-3"], ["opus", "opus"], ["mp3", "mp4a.6B"], ["flac", "flac"]]) {
    if (sup(`audio/mp4; codecs="${c}"`)) a.push(name);
  }
  const best = settings.quality === "best";
  const tablet = navigator.maxTouchPoints > 1 && Math.min(screen.width, screen.height) >= 700;
  return {
    model: deviceName(),
    formFactor: tablet || navigator.maxTouchPoints <= 1 ? "tablet" : "phone",
    maxWidth: best ? 3840 : 1920,
    maxHeight: best ? 2160 : 1080,
    videoCodecs: v,
    hdr: matchMedia("(dynamic-range: high)").matches ? ["hdr10", "hlg"] : [],
    dolbyVisionProfiles: [],
    audioDecode: a,
    audioPassthrough: [],
    containers: ["mkv", "mp4", "webm"],
    quality: best ? "best" : "balanced",
  };
}
