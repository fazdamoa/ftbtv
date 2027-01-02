// The app's pages. Each takes ctx {main, params, query, alive()} and renders into ctx.main; alive() turns false
// once the user has navigated away, so late responses don't paint over the next page.
import * as API from "./api.js";
import { api, cached, del, deviceProfile, getSettings, post, put, setSetting } from "./api.js";
import {
  airsLabel, backButton, brand, card, cardHref, confirmSheet, errorBox, fmtDate, fmtRuntime, grid, h, icon, img, navigate,
  plural, progressBar, ratings, row, sheet, spinner, timeLeft, toast,
} from "./ui.js";

async function load(ctx, fn) {
  ctx.main.replaceChildren(spinner());
  try {
    await fn();
  } catch (e) {
    if (!ctx.alive()) return;
    if (e.status === 404) ctx.main.replaceChildren(h("div.page", h("h1", "Not found"), h("p.muted", "That page doesn't exist.")));
    else ctx.main.replaceChildren(h("div.page", errorBox(e, () => navigate(location.pathname + location.search, { replace: true }))));
  }
}

const kindLabel = { movie: "Film", show: "Show", episode: "Episode" };

// ── Home ────────────────────────────────────────────────────────────────────
export function home(ctx) {
  return load(ctx, async () => {
    // Without these two Home only misses some buttons
    const [d, agent, moods] = await Promise.all([cached("/v1/home", 30_000), api("/v1/agent").catch(() => null),
      cached("/v1/moods", 300_000).then((m) => m.moods).catch(() => [])]);
    if (!ctx.alive()) return;
    if (!d.rows.length && !d.hero?.length) return ctx.main.replaceChildren(h("div.page", brand(), h("div.errorbox",
      h("p", "Nothing to show: the server can't get titles from TMDB."),
      h("p.muted", "If you run this server: docker compose logs api"),
      h("button.btn", { type: "button", onclick: () => { API.invalidate(); navigate("/", { replace: true }); } }, "Try again"))));
    ctx.main.replaceChildren(h("div.home" + (d.hero?.length ? "" : ".nohero"),
      h("header.homebrand", brand(), h("a.iconbtn", { href: "/search", "aria-label": "Search" }, icon("search"))),
      d.hero?.length ? hero(d.hero, ctx) : null,
      h("div.rows", homeRows(d.rows, agent, moods, ctx))));
  });
}

// Continue watching, Next up and Coming soon: each card has a menu to take it off the row.
const TIDY_ROWS = ["continue", "nextUp", "upcoming"];
const personalRow = (r, action) => row(r, { playDirect: r.id === "continue", menu: TIDY_ROWS.includes(r.id) ? cardMenu : undefined, action });

// Above the picks: "What do you feel like watching?" (docs/api.md §Moods). On the first row of picks: a button for new
// ones, while an agent outside ftbtv is listening for that (§Agent).
function homeRows(rows, agent, moods, ctx) {
  const button = agent?.actions.includes("refresh-picks") ? picksButton(agent, ctx) : null;
  const first = rows.findIndex((r) => r.id.startsWith("picks:"));
  const els = rows.map((r, i) => personalRow(r, i === first ? button : null));
  const top = rows.filter((r) => r.id === "continue" || r.id === "nextUp").length;
  if (button && first < 0) els.splice(top, 0, h("section.row", h("div.rowhead", h("h2", "Picked for you"), button)));
  if (moods.length) els.splice(top, 0, moodButtons(moods, ctx));
  return els;
}

const latest = (agent, action) => agent.requests.find((r) => r.action === action);
const unfinished = (r) => r?.status === "queued" || r?.status === "running";

/** Waits for the request to finish, then shows the new Home. `idle` runs when it failed. `el`: stop once it's gone. */
async function follow(action, el, ctx, idle) {
  for (;;) {
    await new Promise((done) => setTimeout(done, 3000));
    if (!ctx.alive() || !el.isConnected) return;
    if (document.hidden) continue;
    const agent = await api("/v1/agent").catch(() => null);
    if (!ctx.alive() || !el.isConnected) return;
    const r = agent && latest(agent, action);
    if (!agent || unfinished(r)) continue;
    if (r?.status !== "done") {
      idle();
      return toast(r?.message || "That didn't work. Try again later.");
    }
    return showNew();
  }
}

function showNew() {
  API.invalidate();
  toast("New picks are here");
  navigate("/", { replace: true });
}

function picksButton(agent, ctx) {
  const b = h("button.seeall", { type: "button" });
  const idle = () => { b.disabled = false; b.textContent = "New picks"; };
  const wait = () => { b.disabled = true; b.textContent = "Choosing…"; follow("refresh-picks", b, ctx, idle); };
  b.addEventListener("click", async () => {
    b.disabled = true;
    try {
      const r = await post("/v1/agent/requests", { action: "refresh-picks" });
      if (r.status === "done") return showNew(); // a set was ready
      toast("Choosing new titles. This takes about a minute.");
      wait();
    } catch (e) {
      idle();
      toast(e.message);
    }
  });
  if (unfinished(latest(agent, "refresh-picks"))) wait();
  else idle();
  return b;
}

const MOOD_KEY = "ftbtv.mood"; // the open one, so it's still there on the way back from a title

function moodButtons(moods, ctx) {
  let open = null;
  const out = h("div");
  const chips = moods.map((m) => h("button.chip", { type: "button", "aria-pressed": "false", onclick: () => choose(open === m.id ? null : m.id) }, m.name));
  const choose = async (id) => {
    open = id;
    try { id ? sessionStorage.setItem(MOOD_KEY, id) : sessionStorage.removeItem(MOOD_KEY); } catch {}
    chips.forEach((c, i) => {
      c.classList.toggle("on", moods[i].id === id);
      c.setAttribute("aria-pressed", String(moods[i].id === id));
    });
    if (!id) return out.replaceChildren();
    try {
      const d = await cached(`/v1/moods/${encodeURIComponent(id)}`, 300_000);
      if (open !== id || !ctx.alive()) return;
      out.replaceChildren(d.items.length ? row({ id: `mood:${id}`, title: d.name, style: "poster", items: d.items })
        : h("p.muted.center", "You've seen all of these. There are new ones tomorrow."));
    } catch (e) {
      if (open === id) out.replaceChildren(errorBox(e, () => choose(id)));
    }
  };
  let before = null;
  try { before = sessionStorage.getItem(MOOD_KEY); } catch {}
  if (moods.some((m) => m.id === before)) choose(before);
  return h("section.row.moods", h("div.rowhead", h("h2", "What do you feel like watching?")), h("div.chips", chips), out);
}

function cardMenu(r, c) {
  const episode = c.kind === "episode";
  const done = async (call, message) => {
    s.close();
    try {
      await call;
      API.invalidate();
      toast(message);
      navigate(location.pathname + location.search, { replace: true });
    } catch (e) { toast(e.message); }
  };
  const remove = r.id === "upcoming" ? "Remove from Coming soon" : episode ? "Stop watching this show" : "Remove from Continue watching";
  const s = sheet(c.title, h("div.menu",
    h("button", { type: "button", onclick: () => { s.close(); navigate(cardHref(c)); } }, icon("info"), episode ? "Go to the show" : "More info"),
    r.id !== "upcoming" && h("button", { type: "button", onclick: () => done(put(`/v1/watched/${c.id}`), "Marked as watched") }, icon("checkCircle"), "Mark as watched"),
    h("button", { type: "button", onclick: () => done(put(`/v1/dismissed/${c.id}`), "Removed. It comes back when you watch it again.") }, icon("hide"), remove)));
}

function hero(items, ctx) {
  const slides = items.map((c) => {
    const p = c.progress;
    const resume = p && !p.watched && p.percent > 0;
    return h("div.slide",
      h("img.bg", { src: img(c.images.backdrop, "w1280"), alt: "", decoding: "async" }),
      h("div.heroinfo",
        c.images.logo ? h("img.logo", { src: img(c.images.logo, "w500"), alt: c.title }) : h("h1", c.title),
        h("div.metaline", [kindLabel[c.kind], c.year, c.rating ? `★ ${c.rating.toFixed(1)}` : null, resume ? timeLeft(p) : null]
          .filter(Boolean).map((t) => h("span", String(t)))),
        c.overview && h("p.overview", c.overview),
        h("div.btnrow",
          h("a.btn.primary", { href: `/watch/${c.id}` }, icon("play"), resume ? "Resume" : "Play"),
          h("a.btn.glass", { href: `/title/${c.id}` }, icon("info"), "More info"))));
  });
  const track = h("div.herotrack", slides);
  const dots = h("div.dots", items.map((_, i) => h("button", { type: "button", "aria-label": `Slide ${i + 1}`, onclick: () => show(i) })));
  let cur = 0;
  const show = (i) => track.scrollTo({ left: i * track.clientWidth, behavior: "smooth" });
  const mark = () => {
    cur = Math.round(track.scrollLeft / Math.max(1, track.clientWidth));
    [...dots.children].forEach((d, i) => d.classList.toggle("on", i === cur));
  };
  track.addEventListener("scroll", () => requestAnimationFrame(mark), { passive: true });
  requestAnimationFrame(mark);
  let paused = false;
  track.addEventListener("pointerdown", () => (paused = true));
  const timer = setInterval(() => {
    if (!ctx.alive() || !track.isConnected) return clearInterval(timer);
    if (!paused && !document.hidden) show((cur + 1) % items.length);
  }, 9000);
  return h("section.hero", track, items.length > 1 && dots);
}

// ── Search ──────────────────────────────────────────────────────────────────
const RECENT_KEY = "ftbtv.recent";
function recent() {
  try {
    return JSON.parse(localStorage.getItem(RECENT_KEY) || "[]");
  } catch {
    return [];
  }
}
function remember(q) {
  const list = [q, ...recent().filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 8);
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(list));
  } catch {}
}

export function search(ctx) {
  const q0 = ctx.query.get("q") || "";
  const input = h("input.searchbox", { type: "search", placeholder: "Films and shows", value: q0, enterkeyhint: "search",
    autocapitalize: "off", autocomplete: "off", spellcheck: false, "aria-label": "Search" });
  const out = h("div");
  let timer, seq = 0;
  const run = async (q, keep) => {
    const mine = ++seq;
    history.replaceState(history.state, "", q ? `/search?q=${encodeURIComponent(q)}` : "/search");
    if (!q) return out.replaceChildren(recentList() || "");
    out.replaceChildren(spinner());
    try {
      const d = await cached(`/v1/search?q=${encodeURIComponent(q)}`, 120_000);
      if (mine !== seq || !ctx.alive()) return;
      if (keep) remember(q);
      out.replaceChildren(d.items.length ? grid(d.items) : h("p.muted.center", `Nothing found for “${q}”.`));
    } catch (e) {
      if (mine === seq) out.replaceChildren(errorBox(e));
    }
  };
  const recentList = () => {
    const r = recent();
    return r.length ? h("div.recent", h("h2", "Recent searches"), h("div.chips", r.map((q) =>
      h("button.chip", { type: "button", onclick: () => { input.value = q; run(q, true); } }, q)))) : null;
  };
  input.addEventListener("input", () => {
    clearTimeout(timer);
    timer = setTimeout(() => run(input.value.trim(), false), 350);
  });
  input.addEventListener("keydown", (e) => {
    if (e.key === "Enter") {
      clearTimeout(timer);
      input.blur();
      run(input.value.trim(), true);
    }
  });
  // Results you tap also count as a search worth remembering.
  out.addEventListener("click", (e) => e.target.closest("a.card") && input.value.trim() && remember(input.value.trim()));
  ctx.main.replaceChildren(h("div.page", h("div.searchbar", icon("search"), input), out));
  run(q0, false);
  if (!q0 && matchMedia("(hover: hover)").matches) input.focus();
}

// ── Browse & see-all lists (paged grids) ────────────────────────────────────
function pagedGrid(ctx, pathFor) {
  const g = h("div.grid");
  const sentinel = h("div.sentinel");
  const wrap = h("div", g, sentinel);
  let page = 0, total = 1, busy = false;
  const more = async () => {
    if (busy || page >= total || !ctx.alive()) return;
    busy = true;
    sentinel.replaceChildren(spinner());
    try {
      const d = await cached(pathFor(page + 1), 120_000);
      if (!ctx.alive()) return;
      page = d.page;
      total = d.totalPages;
      g.append(...d.items.map((c) => card(c)));
      if (!g.children.length) wrap.replaceChildren(h("p.muted.center", "Nothing here yet."));
      sentinel.replaceChildren();
    } catch (e) {
      sentinel.replaceChildren(errorBox(e, () => { busy = false; more(); }));
      return;
    } finally {
      busy = false;
    }
    if (sentinel.getBoundingClientRect().top < innerHeight * 2) more();
  };
  new IntersectionObserver((es) => es.some((e) => e.isIntersecting) && more(), { rootMargin: "800px" }).observe(sentinel);
  more();
  return wrap;
}

export async function browse(ctx) {
  const kind = ctx.query.get("kind") === "show" ? "show" : "movie";
  const sort = ctx.query.get("sort") || "popular";
  const genre = ctx.query.get("genre") || "";
  const link = (k, s, g) => `/browse?kind=${k}&sort=${s}${g ? "&genre=" + g : ""}`;
  const sorts = [["popular", "Popular"], ["trending", "Trending"], ["topRated", "Top rated"], ["new", "New"]];
  const genreSel = h("select.select", { "aria-label": "Genre", onchange: (e) => navigate(link(kind, sort, e.target.value), { replace: true }) },
    h("option", { value: "" }, "All genres"));
  ctx.main.replaceChildren(h("div.page",
    h("div.pagehead", h("h1", "Browse"),
      h("div.seg", [["movie", "Films"], ["show", "Shows"]].map(([k, l]) =>
        h("a" + (k === kind ? ".on" : ""), { href: link(k, sort, "") }, l)))),
    h("div.filters", h("div.chips", sorts.map(([s, l]) => h("a.chip" + (s === sort ? ".on" : ""), { href: link(kind, s, genre) }, l))), genreSel),
    pagedGrid(ctx, (p) => `/v1/browse/${kind}?sort=${sort}${genre ? "&genre=" + genre : ""}&page=${p}`)));
  try {
    const g = await cached("/v1/genres", 3600_000);
    for (const x of g[kind] || []) genreSel.append(h("option", { value: String(x.id), selected: String(x.id) === genre }, x.name));
  } catch {}
}

export function list(ctx) {
  const path = ctx.query.get("path") || "";
  const title = ctx.query.get("title") || "List";
  if (!path.startsWith("/v1/") || path.includes("..")) return ctx.main.replaceChildren(h("div.page", h("h1", "Not found")));
  const sep = path.includes("?") ? "&" : "?";
  ctx.main.replaceChildren(h("div.page", h("div.pagehead", h("div.titlerow", backButton(), h("h1", title))), pagedGrid(ctx, (p) => `${path}${sep}page=${p}`)));
}

// ── My list ─────────────────────────────────────────────────────────────────
export function mylist(ctx) {
  return load(ctx, async () => {
    const [d, jobs] = await Promise.all([api("/v1/mylist"), api("/v1/requests").catch(() => [])]);
    if (!ctx.alive()) return;
    const rows = d.rows.map((r) => personalRow(r));
    ctx.main.replaceChildren(h("div.page.flush", h("div.pagehead.padded", h("h1", "My list")),
      rows.length ? h("div.rows", rows) : h("p.muted.center", "Add films and shows with the + button and they'll show up here."),
      requestsSection(jobs.slice(0, 8), ctx)));
  });
}

function requestsSection(jobs, ctx) {
  if (!jobs.length) return null;
  const list = h("div.jobs");
  const label = { queued: "Waiting", searching: "Looking for a copy", downloading: "Downloading", ready: "Ready", failed: "Couldn't get it" };
  for (const j of jobs) {
    const el = h("a.job", { href: cardHref({ id: j.itemId, kind: j.itemId.includes(":") ? "episode" : j.itemId[0] === "s" ? "show" : "movie" }) },
      h("div.t", j.itemId), h("div.s", [label[j.status] || j.status, j.status === "downloading" && j.progress != null ? Math.round(j.progress * 100) + "%" : null, j.message].filter(Boolean).join(" · ")));
    list.append(el);
    cached(`/v1/items/${j.itemId}`, 300_000).then((it) => {
      if (ctx.alive()) el.querySelector(".t").textContent = it.kind === "episode" ? `${it.subtitle || ""} · ${it.title}` : it.title;
    }).catch(() => {});
  }
  return h("section.row.padded", h("div.rowhead", h("h2", "Your requests")), list);
}

// ── Title page (movie / show; season and episode ids open their show) ─────────
export function title(ctx) {
  let id = ctx.params.id;
  const parts = id.split(":");
  if (parts.length > 1) {
    return navigate(`/title/${parts[0]}?${parts.length === 3 ? "ep=" + encodeURIComponent(id) : "season=" + parts[1]}`, { replace: true });
  }
  return load(ctx, async () => {
    const d = await api(`/v1/items/${id}`);
    if (!ctx.alive()) return;
    document.title = `${d.title} · ftbtv`;
    const isShow = d.kind === "show";
    const page = h("div.titlepage", backButton(".float"),
      h("div.backdrop", d.images.backdrop && h("img", { src: img(d.images.backdrop, "w1280"), alt: "" })),
      h("div.titlebody",
        h("div.titlemain",
          d.images.logo ? h("img.logo", { src: img(d.images.logo, "w500"), alt: d.title }) : null,
          h("h1" + (d.images.logo ? ".sr" : ""), d.title),
          metaLine(d),
          ratings(d.ratings, d.rating),
          d.genres?.length ? h("div.genres", d.genres.join(" · ")) : null,
          playButtons(d),
          actions(d, ctx),
          d.pickReason && h("p.pickreason", d.pickReason),
          d.tagline && h("p.tagline", d.tagline),
          d.overview && clamp(d.overview)),
        isShow ? seasonsSection(d, ctx) : null,
        d.cast?.length ? castRow(d.cast) : null,
        d.similar?.length ? row({ id: "similar", title: "More like this", style: "poster", items: d.similar }) : null,
        d.reviews?.length ? reviewsSection(d.reviews, d.ratings) : null));
    ctx.main.replaceChildren(page);
  });
}

function metaLine(d) {
  const bits = [d.year, fmtRuntime(d.runtimeMin), d.kind === "show" && d.seasons ? plural(d.seasons.filter((s) => s.number > 0).length, "season") : null,
    d.kind === "show" ? d.status : null].filter(Boolean).map((t) => h("span", String(t)));
  if (d.contentRating) bits.push(h("span.rating", d.contentRating));
  if (d.inLibrary) bits.push(h("span.lib", "IN LIBRARY"));
  return h("div.metaline", bits);
}

function clamp(text, cls = "") {
  const p = h("p.clamp" + cls, text);
  const more = h("button.linkbtn", { type: "button", onclick: () => { p.classList.toggle("open"); more.textContent = p.classList.contains("open") ? "Less" : "More"; } }, "More");
  requestAnimationFrame(() => { if (p.scrollHeight <= p.clientHeight + 2) more.remove(); });
  return h("div.clampwrap", p, more);
}

const aired = (iso) => !iso || new Date(iso + "T00:00:00") <= new Date();

function playButtons(d) {
  if (d.kind === "show") {
    const n = d.nextUp;
    if (!n) return null;
    const label = n.subtitle?.split(" · ").slice(0, 2).join(" ") || "";
    if (n.airDate && !aired(n.airDate)) return h("div.btnrow", h("span.btn.disabled", airsLabel(n.airDate), " · ", label));
    const resume = n.progress && !n.progress.watched && n.progress.percent > 0;
    return h("div.playwrap",
      h("div.btnrow", h("a.btn.primary.big", { href: `/watch/${n.id}` }, icon("play"), `${resume ? "Resume" : "Play"} ${label}`)),
      resume && h("div.progresswrap", progressBar(n.progress), h("span", timeLeft(n.progress))));
  }
  const p = d.progress;
  const resume = p && !p.watched && p.percent > 0;
  return h("div.playwrap",
    h("div.btnrow",
      h("a.btn.primary.big", { href: `/watch/${d.id}` }, icon("play"), resume ? "Resume" : "Play"),
      resume && h("a.btn.big", { href: `/watch/${d.id}?t=0` }, icon("replay"), "Start over")),
    resume && h("div.progresswrap", progressBar(p), h("span", timeLeft(p))));
}

function actionBtn(ic, label, onclick, on = false) {
  const b = h("button.action" + (on ? ".on" : ""), { type: "button", onclick: () => onclick(b) }, icon(ic), h("span", label));
  return b;
}
function setAction(b, ic, label, on) {
  b.replaceChildren(icon(ic), h("span", label));
  b.classList.toggle("on", on);
}

function actions(d, ctx) {
  const out = [];
  let onList = d.onWatchlist;
  out.push(actionBtn(onList ? "check" : "add", "My list", async (b) => {
    try {
      onList ? await del(`/v1/watchlist/${d.id}`) : await put(`/v1/watchlist/${d.id}`);
      onList = !onList;
      setAction(b, onList ? "check" : "add", "My list", onList);
      toast(onList ? "Added to My list" : "Removed from My list");
    } catch (e) { toast(e.message); }
  }, onList));
  if (d.kind === "movie") {
    let watched = !!d.progress?.watched;
    out.push(actionBtn(watched ? "checkCircle" : "check", watched ? "Watched" : "Mark watched", async (b) => {
      try {
        watched ? await del(`/v1/watched/${d.id}`) : await put(`/v1/watched/${d.id}`);
        watched = !watched;
        setAction(b, watched ? "checkCircle" : "check", watched ? "Watched" : "Mark watched", watched);
      } catch (e) { toast(e.message); }
    }, watched));
    out.push(actionBtn("layers", "Versions", () => versionsSheet(d.id)));
  } else {
    let followed = !!d.followed;
    out.push(actionBtn(followed ? "bell" : "bellOff", followed ? "Following" : "Follow", async (b) => {
      try {
        followed ? await del(`/v1/follows/${d.id}`) : await put(`/v1/follows/${d.id}`);
        followed = !followed;
        setAction(b, followed ? "bell" : "bellOff", followed ? "Following" : "Follow", followed);
        toast(followed ? "Following: new episodes are fetched as they air" : "Stopped following");
      } catch (e) { toast(e.message); }
    }, followed));
    const all = !!d.progress?.watched; // every aired episode
    out.push(actionBtn("checkCircle", all ? "Mark all unwatched" : "Mark all watched", () => confirmSheet(all ? "Mark all unwatched?" : "Mark all watched?",
      all ? `${d.title} starts again from the beginning.` : `Every aired episode of ${d.title} will be marked as watched.`, all ? "Mark unwatched" : "Mark watched", async () => {
        try {
          all ? await del(`/v1/watched/${d.id}`) : await put(`/v1/watched/${d.id}`);
          toast(all ? "Marked as unwatched" : "Marked as watched");
          navigate(location.pathname + location.search, { replace: true });
        } catch (e) { toast(e.message); }
      }), all));
  }
  const inProgress = d.kind === "movie" ? d.progress && !d.progress.watched && d.progress.percent > 0
    : d.seasons?.some((s) => s.watchedCount > 0);
  if (inProgress) {
    out.push(actionBtn("hide", "Stop watching", async () => {
      try {
        await put(`/v1/dismissed/${d.id}`);
        toast("Removed from Continue watching, Next up and Coming soon");
      } catch (e) { toast(e.message); }
    }));
  }
  if (d.trailerYoutubeKey) {
    out.push(h("a.action", { href: `https://www.youtube.com/watch?v=${encodeURIComponent(d.trailerYoutubeKey)}`, target: "_blank", rel: "noopener" },
      icon("movie"), h("span", "Trailer")));
  }
  return h("div.actions", out);
}

export function versionsSheet(itemId) {
  const s = sheet("Versions", spinner("Looking for versions…"));
  post(`/v1/items/${itemId}/sources`, { device: deviceProfile(), purpose: "local" }).then((d) => {
    if (!d.sources.length) return s.el.replaceChildren(h("p.muted", "No versions found."));
    s.el.replaceChildren(h("div.versions", d.sources.slice(0, 30).map((v) => {
      const gb = v.sizeBytes ? (v.sizeBytes / 1e9).toFixed(1) + " GB" : null;
      const note = !v.playable ? v.reason || "Can't play on this device" : !v.cached ? "Needs downloading first" : v.inLibrary ? "In library" : "Ready";
      return h("button.version" + (v.playable ? "" : ".no"), { type: "button", disabled: !v.playable,
        onclick: () => { s.close(); navigate(`/watch/${itemId}?source=${encodeURIComponent(v.sourceId)}`); } },
      h("div.vl", v.label), h("div.vr", v.releaseName), h("div.vs", [gb, note].filter(Boolean).join(" · ")));
    })));
  }).catch((e) => s.el.replaceChildren(errorBox(e)));
}

// Seasons + episodes
function seasonsSection(d, ctx) {
  const seasons = (d.seasons || []).filter((s) => s.episodeCount > 0);
  if (!seasons.length) return null;
  const wantEp = ctx.query.get("ep") || (d.nextUp?.id ?? "");
  const wantSeason = Number(ctx.query.get("season") || wantEp.split(":")[1] || seasons.find((s) => s.number > 0)?.number || seasons[0].number);
  const list = h("div.episodes");
  const chips = h("div.chips.seasons");
  const score = h("span.muted.seasonscore");
  const pick = async (n, scrollTo) => {
    [...chips.children].forEach((c) => c.classList.toggle("on", Number(c.dataset.n) === n));
    const s = seasons.find((x) => x.number === n);
    score.textContent = s?.rating ? `${n === 0 ? "Specials" : `Season ${n}`} · TMDB ${s.rating.toFixed(1)}` : "";
    list.replaceChildren(spinner());
    try {
      const r = await cached(`/v1/items/${d.id}/seasons/${n}`, 30_000);
      if (!ctx.alive()) return;
      list.replaceChildren(...r.episodes.map((ep) => episodeRow(ep, d, ep.id === scrollTo)));
      const hit = scrollTo && list.querySelector(".ep.focus");
      if (hit) requestAnimationFrame(() => hit.scrollIntoView({ block: "center", behavior: "smooth" }));
    } catch (e) {
      list.replaceChildren(errorBox(e, () => pick(n, scrollTo)));
    }
  };
  for (const s of seasons) {
    const done = s.watchedCount >= s.episodeCount && s.episodeCount > 0;
    chips.append(h("button.chip", { type: "button", "data-n": String(s.number), onclick: () => pick(s.number) },
      s.number === 0 ? "Specials" : `Season ${s.number}`, done ? h("span.tick", icon("check")) : null));
  }
  pick(wantSeason, ctx.query.get("ep") ? wantEp : null);
  return h("section.seasonsec", h("h2", "Episodes ", score), chips, list);
}

function episodeRow(ep, show, focus) {
  const ok = ep.aired !== false;
  const p = ep.progress;
  const thumb = h(ok ? "a.epthumb" : "div.epthumb", ok ? { href: `/watch/${ep.id}` } : {},
    ep.images?.still ? h("img", { src: img(ep.images.still, "w300"), alt: "", loading: "lazy" }) : h("div.noimg"),
    ok && h("span.playover", icon("play")), p?.watched && h("span.badge.done", icon("check")), progressBar(p));
  const sub = [ok ? fmtDate(ep.airDate) : airsLabel(ep.airDate), fmtRuntime(ep.runtimeMin), p && !p.watched && p.percent > 0 ? timeLeft(p) : null,
    ep.rating ? `TMDB ${ep.rating.toFixed(1)}` : null].filter(Boolean).join(" · ");
  return h("div.ep" + (focus ? ".focus" : "") + (ok ? "" : ".unaired"), thumb,
    h("div.epinfo", h("div.ept", `${ep.number}. ${ep.title}`), h("div.eps", sub), ep.overview && h("p.epo", ep.overview)),
    ok && h("button.iconbtn", { type: "button", "aria-label": "More", onclick: () => episodeMenu(ep, show) }, icon("more")));
}

function episodeMenu(ep, show) {
  const p = ep.progress;
  const s = sheet(`${ep.number}. ${ep.title}`,
    h("div.menu",
      h("button", { type: "button", onclick: () => { s.close(); navigate(`/watch/${ep.id}`); } }, icon("play"), p && !p.watched && p.percent > 0 ? "Resume" : "Play"),
      p && !p.watched && p.percent > 0 && h("button", { type: "button", onclick: () => { s.close(); navigate(`/watch/${ep.id}?t=0`); } }, icon("replay"), "Start over"),
      h("button", { type: "button", onclick: async () => {
        s.close();
        try {
          p?.watched ? await del(`/v1/watched/${ep.id}`) : await put(`/v1/watched/${ep.id}`);
          navigate(`/title/${show.id}?ep=${encodeURIComponent(ep.id)}`, { replace: true });
        } catch (e) { toast(e.message); }
      } }, icon("checkCircle"), p?.watched ? "Mark unwatched" : "Mark watched"),
      h("button", { type: "button", onclick: () => { s.close(); versionsSheet(ep.id); } }, icon("layers"), "Versions")));
}

function castRow(cast) {
  return h("section.row", h("div.rowhead", h("h2", "Cast")),
    h("div.trackwrap", h("div.track.cast", cast.map((p) =>
      h(p.id ? "a.person" : "div.person", p.id ? { href: `/person/${p.id}` } : {},
        p.image ? h("img", { src: img(p.image, "w185"), alt: "", loading: "lazy" }) : h("div.noface", icon("person")),
        h("div.t", p.name), p.character && h("div.s", p.character))))));
}

/** "Rotten Tomatoes: 92% from 467 critics · 95% from 5,000+ viewers", null when no count is known. */
function tomatoCounts(r) {
  const parts = [
    r?.tomatometer != null && r.criticCount && `${r.tomatometer}% from ${r.criticCount.toLocaleString("en")} critic${r.criticCount === 1 ? "" : "s"}`,
    r?.audienceScore != null && r.audienceCount && `${r.audienceScore}% from ${r.audienceCount.toLocaleString("en")}+ viewers`,
  ].filter(Boolean);
  return parts.length ? `Rotten Tomatoes: ${parts.join(" · ")}` : null;
}

function reviewsSection(reviews, ratings) {
  const counts = tomatoCounts(ratings);
  return h("section.row.padded", h("div.rowhead", h("h2", "Reviews")), counts && h("p.muted", counts),
    h("div.reviews", reviews.slice(0, 6).map((r) => h("article.review",
      h("div.rh", h("b", r.author), r.rating != null && h("span.star", `★ ${r.rating.toFixed(0)}/10`), h("span.muted", fmtDate(r.createdAt))),
      clamp(r.content, ".small")))));
}

// ── Person ──────────────────────────────────────────────────────────────────
export function person(ctx) {
  return load(ctx, async () => {
    const p = await cached(`/v1/people/${ctx.params.id}`, 600_000);
    if (!ctx.alive()) return;
    document.title = `${p.name} · ftbtv`;
    const facts = [p.knownFor, p.birthday && `Born ${fmtDate(p.birthday)}${p.age && !p.deathday ? ` (age ${p.age})` : ""}`,
      p.deathday && `Died ${fmtDate(p.deathday)}${p.age ? ` (age ${p.age})` : ""}`, p.placeOfBirth].filter(Boolean);
    ctx.main.replaceChildren(h("div.page", backButton(".inline"),
      h("div.personhead", p.image ? h("img", { src: p.image, alt: "" }) : h("div.noface.big", icon("person")),
        h("div", h("h1", p.name), facts.map((f) => h("div.muted", f)), p.biography && clamp(p.biography))),
      h("h2", "Known for"), grid(p.credits)));
  });
}

// ── Settings ────────────────────────────────────────────────────────────────
export function settings(ctx) {
  const s = getSettings();
  const user = API.currentUser();
  const radio = (key, opts) => h("div.seg.wide", opts.map(([v, l]) => h("button" + (s[key] === v ? ".on" : ""), { type: "button",
    onclick: (e) => { setSetting(key, v); [...e.target.parentNode.children].forEach((b) => b.classList.toggle("on", b === e.target)); } }, l)));
  const langs = [["en", "English"], ["fr", "French"], ["de", "German"], ["es", "Spanish"], ["it", "Italian"], ["pt", "Portuguese"], ["nl", "Dutch"], ["ja", "Japanese"], ["ko", "Korean"]];
  const langSel = (key) => h("select.select", { onchange: (e) => setSetting(key, e.target.value) },
    langs.map(([v, l]) => h("option", { value: v, selected: s[key] === v }, l)));
  const toggle = (key, label) => h("label.switch", h("input", { type: "checkbox", checked: !!s[key], onchange: (e) => setSetting(key, e.target.checked) }), h("span", label));

  const codeIn = h("input.code", { placeholder: "ABCD-2345", maxlength: 12, autocapitalize: "characters", autocomplete: "off", "aria-label": "TV code" });
  const sessions = h("div.sessions", spinner());
  const loadSessions = () => api("/v1/me/sessions").then((list) => {
    sessions.replaceChildren(...list.map((x) => h("div.session",
      h("div", h("div.t", x.deviceName, x.current ? h("span.lib", "THIS DEVICE") : null), h("div.s", `Last used ${fmtDate(x.lastSeenAt)}`)),
      !x.current && h("button.btn.small", { type: "button", onclick: () => confirmSheet("Sign out this device?", x.deviceName, "Sign out", async () => {
        try { await del(`/v1/me/sessions/${x.sessionId}`); loadSessions(); } catch (e) { toast(e.message); }
      }) }, "Sign out"))));
  }).catch((e) => sessions.replaceChildren(errorBox(e)));
  loadSessions();

  const standalone = matchMedia("(display-mode: standalone)").matches || navigator.standalone;
  const ios = /iPad|iPhone|Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1;

  ctx.main.replaceChildren(h("div.page.narrow",
    h("h1", "Settings"),
    h("section.panel", h("h2", "Account"), h("p", "Signed in as ", h("b", user?.username || "?")),
      h("div.btnrow",
        h("button.btn", { type: "button", onclick: async () => { await API.logout(); navigate("/signin", { replace: true }); } }, "Sign out"),
        h("button.btn", { type: "button", onclick: () => passwordSheet(user, loadSessions) }, "Change password")),
      user?.isAdmin && h("p.adminlink", h("a.link", { href: "/admin", "data-ext": "" }, "Admin portal"), ": invites, people and what's being watched.")),
    !standalone && ios && h("section.panel", h("h2", "Put ftbtv on your Home Screen"),
      h("p.muted", "In Safari, tap the Share button, then Add to Home Screen. It opens full screen like an app.")),
    h("section.panel", h("h2", "Playback"),
      h("div.field", h("span", "Quality"), radio("quality", [["balanced", "Up to 1080p"], ["best", "Best (4K)"]])),
      h("p.muted.small", "Up to 1080p starts faster and uses less data. 4K needs a fast connection."),
      h("div.field", h("span", "Audio language"), langSel("audioLang")),
      h("div.field", h("span", "Subtitle language"), langSel("subLang")),
      toggle("subAuto", "Turn subtitles on automatically"),
      toggle("autoplayNext", "Play the next episode automatically")),
    listsPanel(ctx),
    h("section.panel", h("h2", "Sign in a TV"), h("p.muted", "Open ftbtv on the TV and type the code it shows."),
      h("form.inline", { onsubmit: async (e) => {
        e.preventDefault();
        try {
          await post("/v1/auth/device/approve", { userCode: codeIn.value.trim().toUpperCase() });
          codeIn.value = "";
          toast("Done: the TV will sign in in a few seconds");
        } catch (err) { toast(err.status === 404 ? "That code is unknown or expired. Check the TV." : err.message); }
      } }, codeIn, h("button.btn.primary", { type: "submit" }, "Sign in TV"))),
    h("section.panel", h("h2", "Your devices"), sessions),
    h("section.panel", h("h2", "Other devices"), h("p.muted", "Apps for Android phones, Google TV, Fire TV and Windows: ",
      h("a.link", { href: "/get", "data-ext": "" }, "get ftbtv"), ".")),
    h("section.panel", h("h2", "Help"), h("p.muted", `If a video misbehaves, send the player's log to ${serverOwner()}.`),
      h("div.btnrow", h("button.btn", { type: "button", onclick: sendLog }, "Send player log"))),
    h("p.muted.small", "This product uses the TMDB API but is not endorsed or certified by TMDB.")));
}

// ── Lists from MDBList (rows on Home) ───────────────────────────────────────
const listSummary = (l) => [{ movie: "Movies", show: "Shows" }[l.mediaType] || "Movies and shows", plural(l.items, "title"), l.owner && `by ${l.owner}`].filter(Boolean).join(" · ");
const isListLink = (q) => /mdblist\.com\//i.test(q) || (/^[1-9]\d{3,9}$/.test(q) && !/^(19|20)\d\d$/.test(q));

function listsPanel(ctx) {
  const mine = h("div.sessions", spinner());
  const found = h("div.sessions");
  const input = h("input", { id: "list-search", type: "search", placeholder: "Search, or paste a list's address", autocomplete: "off", "aria-label": "Search lists", maxlength: 400 });
  const addButton = h("button.btn.primary", { type: "submit" }, "Search");
  const form = h("form.inline", input, addButton);
  const body = h("div", mine, h("p.muted.small", "Add a list"), form, found);
  let lists = [], max = 10, turn = 0;

  const item = (l, ...buttons) => h("div.session", h("div", h("div.t", l.name), h("div.s", listSummary(l))), h("div.btnrow", buttons));
  const small = (label, name, onclick, disabled) => h("button.btn.small", { type: "button", "aria-label": label, title: label, disabled: !!disabled, onclick }, name ? icon(name) : label);
  const act = async (e, work) => { // one press, one request
    e.currentTarget.disabled = true;
    try { await work(); } catch (x) { toast(x.message); }
    await reload();
  };
  const move = (i, by) => (e) => act(e, () => {
    const ids = lists.map((l) => l.id);
    ids.splice(i + by, 0, ids.splice(i, 1)[0]);
    return api("/v1/lists/order", { method: "PUT", body: { ids } });
  });
  const paint = () => mine.replaceChildren(...(lists.length ? lists.map((l, i) => item(l,
    lists.length > 1 && small(`Move ${l.name} up`, "up", move(i, -1), i === 0),
    lists.length > 1 && small(`Move ${l.name} down`, "down", move(i, 1), i === lists.length - 1),
    small(`Remove ${l.name}`, "close", (e) => act(e, async () => { await del(`/v1/lists/${l.id}`); await search(); }))))
    : [h("p.muted", "None yet. Add one below.")]));
  const reload = async () => {
    try {
      const d = await api("/v1/lists");
      if (!ctx.alive()) return;
      if (!d.available) return body.replaceChildren(h("p.muted", "Lists aren't set up on this server. They need a free MDBList key (MDBLIST_API_KEY)."));
      ({ lists, max } = d);
      paint();
      return true;
    } catch (e) { mine.replaceChildren(errorBox(e, reload)); }
  };
  const add = (ref) => async () => {
    const l = await post("/v1/lists", { list: ref });
    toast(`${l.name} is on your Home`);
    await search();
  };
  const search = async () => {
    const q = input.value.trim(), mineTurn = ++turn;
    if (isListLink(q)) return found.replaceChildren();
    try {
      const d = await api(`/v1/lists/search?q=${encodeURIComponent(q.slice(0, 100))}`);
      if (mineTurn !== turn || !ctx.alive()) return;
      found.replaceChildren(h("p.muted.small", q ? (d.items.length ? "Results" : `No lists found for “${q}”`) : "Popular lists"),
        ...d.items.slice(0, q ? 30 : 8).map((l) => item(l, l.added ? h("span.muted", "Added")
          : h("button.btn.small", { type: "button", disabled: lists.length >= max, onclick: (e) => act(e, add(String(l.id))) }, "Add"))));
    } catch (e) { if (mineTurn === turn) found.replaceChildren(errorBox(e, search)); }
  };
  input.addEventListener("input", () => {
    const link = isListLink(input.value.trim());
    addButton.textContent = link ? "Add" : "Search";
    if (link || !input.value) search();
  });
  form.addEventListener("submit", async (e) => {
    e.preventDefault();
    const q = input.value.trim();
    if (!isListLink(q)) return search();
    addButton.disabled = true;
    try {
      const l = await post("/v1/lists", { list: q });
      toast(`${l.name} is on your Home`);
      input.value = "";
      addButton.textContent = "Search";
      await reload();
      await search();
    } catch (x) { toast(x.message); }
    addButton.disabled = false;
  });
  reload().then((ok) => ok && search());
  return h("section.panel.lists", h("h2", "Lists on your Home"),
    h("p.muted", "Public lists from ", h("a.link", { href: "https://mdblist.com", target: "_blank", rel: "noopener noreferrer", "data-ext": "" }, "mdblist.com"), ", as rows."), body);
}

function passwordSheet(user, onDone) {
  const err = h("p.err", { role: "alert" });
  const field = (label, name, autocomplete) => h("label.f", h("span", label),
    h("input", { name, type: "password", autocomplete, required: true, minlength: name === "current" ? null : 10, maxlength: 1024 }));
  const s = sheet("Change password", h("form.pwform", { onsubmit: async (e) => {
    e.preventDefault();
    err.textContent = "";
    const f = e.target;
    if (f.fresh.value !== f.fresh2.value) return (err.textContent = "The two new passwords don't match.");
    try {
      await post("/v1/me/password", { currentPassword: f.current.value, newPassword: f.fresh.value });
      s.close();
      toast("Password changed. Your other devices are signed out.");
      onDone();
    } catch (x) { err.textContent = x.message; }
  } },
  h("input.sr", { name: "username", autocomplete: "username", value: user?.username || "", tabindex: "-1", "aria-hidden": "true" }), // for password managers
  field("Current password", "current", "current-password"),
  field("New password (10+ characters)", "fresh", "new-password"),
  field("New password again", "fresh2", "new-password"),
  h("p.muted.small", "This signs out all your other devices."), err,
  h("button.btn.primary", { type: "submit" }, "Change password")));
}

/** Who to ask for help: set by the server in the page's head (SERVER_OWNER). */
const serverOwner = () => document.querySelector('meta[name="ftbtv-owner"]')?.content || "the person who runs this server";

async function sendLog() {
  const { playerLog } = await import("./watch.js");
  try {
    await post("/v1/client-log", { log: playerLog().slice(-20000) || "(empty)" });
    toast("Sent. Thanks!");
  } catch (e) {
    toast(e.message);
  }
}

// ── Sign in / create account ────────────────────────────────────────────────
export function signin(ctx) {
  const mode = ctx.query.get("code") ? "register" : "login";
  const err = h("p.err", { role: "alert" });
  const field = (label, attrs) => h("label.f", h("span", label), h("input", attrs));
  const loginForm = h("form.card.auth", { onsubmit: async (e) => {
    e.preventDefault();
    err.textContent = "";
    const f = e.target;
    try {
      await API.login(f.username.value.trim(), f.password.value);
      navigate(ctx.query.get("next")?.startsWith("/") ? ctx.query.get("next") : "/", { replace: true });
    } catch (x) { err.textContent = x.type === "invalid_credentials" ? "Wrong username or password." : x.message; }
  } },
  field("Username", { name: "username", autocomplete: "username", autocapitalize: "none", autocorrect: "off", spellcheck: false, required: true }),
  field("Password", { name: "password", type: "password", autocomplete: "current-password", required: true }),
  h("button.btn.primary.big", { type: "submit" }, "Sign in"));
  const regForm = h("form.card.auth", { onsubmit: async (e) => {
    e.preventDefault();
    err.textContent = "";
    const f = e.target;
    if (f.password.value !== f.password2.value) return (err.textContent = "The two passwords don't match.");
    try {
      await API.register(f.code.value.trim(), f.username.value.trim(), f.password.value);
      navigate("/", { replace: true });
    } catch (x) { err.textContent = x.type === "invite_invalid" ? "That invite code is unknown, already used or expired." : x.message; }
  } },
  field("Invite code", { name: "code", value: ctx.query.get("code") || "", autocapitalize: "characters", autocomplete: "off", required: true, class: "code" }),
  field("Username", { name: "username", autocomplete: "username", autocapitalize: "none", autocorrect: "off", spellcheck: false, required: true, minlength: 3, maxlength: 32 }),
  field("Password (10+ characters; a few random words works well)", { name: "password", type: "password", autocomplete: "new-password", required: true, minlength: 10 }),
  field("Password again", { name: "password2", type: "password", autocomplete: "new-password", required: true, minlength: 10 }),
  h("button.btn.primary.big", { type: "submit" }, "Create account"));
  const swap = h("button.linkbtn", { type: "button" });
  const body = h("div");
  const set = (m) => {
    body.replaceChildren(m === "login" ? loginForm : regForm);
    swap.textContent = m === "login" ? "Have an invite code? Create an account" : "Already have an account? Sign in";
    swap.onclick = () => { err.textContent = ""; set(m === "login" ? "register" : "login"); };
  };
  set(mode);
  ctx.main.replaceChildren(h("div.signin", h("div.signinbox", brand(), h("p.muted", "Your films and shows, on every screen."), err, body, swap,
    h("p.muted.small", "Want ftbtv on a phone, TV or PC? ", h("a", { href: "/get", "data-ext": "" }, "Get the apps"), "."))));
}
