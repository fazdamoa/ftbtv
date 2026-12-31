// ftbtv web app entry: app shell (nav rail on wide screens, tab bar on phones), client-side router, sign-in gate.
import * as API from "./api.js";
import * as P from "./pages.js";
import { h, icon, setNavigator } from "./ui.js";
import { watch } from "./watch.js";

const ROUTES = [
  ["/", P.home],
  ["/search", P.search],
  ["/browse", P.browse],
  ["/mylist", P.mylist],
  ["/settings", P.settings],
  ["/list", P.list],
  ["/signin", P.signin, { public: true }],
  [/^\/title\/([^/]+)$/, P.title],
  [/^\/person\/([^/]+)$/, P.person],
  [/^\/watch\/([^/]+)$/, watch],
];

function match(path) {
  for (const [pat, view, opts = {}] of ROUTES) {
    if (typeof pat === "string" ? pat === path : pat.test(path)) {
      const m = typeof pat === "string" ? null : pat.exec(path);
      return { view, params: m ? { id: decodeURIComponent(m[1]) } : {}, ...opts };
    }
  }
  return null;
}

// ── shell ───────────────────────────────────────────────────────────────────
const TABS = [["/", "home", "Home"], ["/search", "search", "Search"], ["/browse", "browse", "Browse"], ["/mylist", "list", "My list"], ["/settings", "settings", "Settings"]];
const nav = h("nav.nav", { "aria-label": "Main" },
  h("a.navlogo", { href: "/", "aria-label": "ftbtv home" }, h("img", { src: "/static/brand/emblem.png", alt: "", width: 34, height: 34 })),
  TABS.map(([href, ic, label]) => h("a.navi", { href, "data-tab": href }, icon(ic), h("span", label))));
const main = h("main#main");
document.getElementById("app").replaceChildren(h("div.shell", nav, main));

// ── router ──────────────────────────────────────────────────────────────────
history.scrollRestoration = "manual";
let token = 0;
let cleanups = [];
let idx = history.state?.idx ?? 0;
if (!history.state) history.replaceState({ idx }, "");

function render(restoreScroll = false) {
  for (const fn of cleanups.splice(0)) {
    try {
      fn();
    } catch {}
  }
  const url = new URL(location.href);
  const m = match(url.pathname);
  const user = API.currentUser();
  if (m && !m.public && !user) {
    const next = url.pathname === "/" ? "" : `?next=${encodeURIComponent(url.pathname + url.search)}`;
    history.replaceState({ idx }, "", "/signin" + next);
    return render();
  }
  if (url.pathname === "/signin" && user) {
    history.replaceState({ idx }, "", "/");
    return render();
  }
  const my = ++token;
  document.title = "ftbtv";
  document.body.classList.toggle("signedout", !user);
  const tab = "/" + (url.pathname.split("/")[1] || "");
  for (const a of nav.querySelectorAll(".navi")) a.classList.toggle("on", a.dataset.tab === tab || (tab === "/list" && a.dataset.tab === "/mylist"));
  const ctx = { main, params: m?.params || {}, query: url.searchParams, alive: () => my === token, onLeave: (fn) => cleanups.push(fn) };
  if (!m) main.replaceChildren(h("div.page", h("h1", "Not found")));
  else m.view(ctx);
  const y = restoreScroll ? history.state?.scroll || 0 : 0;
  if (!y) return scrollTo(0, 0);
  // Content arrives asynchronously (from the cache on Back, so quickly): wait until the page is tall enough.
  const t0 = performance.now();
  const tryScroll = () => {
    if (my !== token) return;
    if (document.documentElement.scrollHeight >= y + innerHeight || performance.now() - t0 > 1500) scrollTo(0, y);
    else requestAnimationFrame(tryScroll);
  };
  tryScroll();
}

function navigate(to, { replace = false } = {}) {
  history.replaceState({ ...history.state, scroll: scrollY }, "");
  if (replace) history.replaceState({ idx }, "", to);
  else history.pushState({ idx: ++idx }, "", to);
  render();
}
setNavigator(navigate);

addEventListener("popstate", () => {
  idx = history.state?.idx ?? 0;
  render(true);
});

document.addEventListener("click", (e) => {
  const a = e.target.closest("a[href]");
  if (!a || a.target || a.hasAttribute("data-ext") || e.defaultPrevented || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey || e.button) return;
  const u = new URL(a.href, location.href);
  if (u.origin !== location.origin || !match(u.pathname)) return;
  e.preventDefault();
  if (u.pathname === location.pathname && u.search === location.search && !u.pathname.startsWith("/watch/")) {
    return scrollTo({ top: 0, behavior: "smooth" }); // tapping the current tab again
  }
  navigate(u.pathname + u.search);
});

API.onAuthChange((user) => {
  if (!user && location.pathname !== "/signin") navigate("/signin", { replace: true });
});

render(true);
