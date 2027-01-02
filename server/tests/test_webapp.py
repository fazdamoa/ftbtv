"""The web app shell at / (app/webapp.py): client routes, versioned assets, manifest, CSP."""

import re

from app import webapp


async def test_shell_on_app_routes(client):
    for path in (
        "/",
        "/search",
        "/browse",
        "/mylist",
        "/settings",
        "/signin",
        "/list",
        "/title/m603",
        "/title/s1399:1:3",
        "/person/p6384",
        "/watch/m603",
    ):
        r = await client.get(path)  # no auth: the app signs in client-side
        assert r.status_code == 200, path
        assert r.headers["content-type"].startswith("text/html")
        assert f"/assets/{webapp.VERSION}/app.js" in r.text
        csp = r.headers["content-security-policy"]
        assert "script-src 'self'" in csp and "'unsafe-inline'" not in csp.split("script-src")[1].split(";")[0]
        assert "frame-ancestors 'none'" in csp
        assert "apple-mobile-web-app-capable" in r.text and "/manifest.webmanifest" in r.text
    assert (await client.head("/")).status_code == 200


async def test_other_paths_unaffected(client):
    assert (await client.get("/title")).status_code == 404
    assert (await client.get("/nope/m603")).status_code == 404
    assert (await client.get("/static/brand/emblem.png")).status_code == 200
    assert (await client.get("/get")).status_code == 200
    assert (await client.get("/v1/me")).status_code == 401


async def test_assets_versioned_and_immutable(client):
    r = await client.get(f"/assets/{webapp.VERSION}/app.js")
    assert r.status_code == 200 and r.headers["content-type"].startswith("text/javascript")
    assert "immutable" in r.headers["cache-control"]
    old = await client.get("/assets/000000000000/app.js")  # a tab left open across an update
    assert old.status_code == 200 and "immutable" not in old.headers["cache-control"]
    assert (await client.get(f"/assets/{webapp.VERSION}/app.css")).headers["content-type"].startswith("text/css")
    for bad in ("../webapp.py", "nope.js", "%2e%2e%2fwebapp.py"):
        assert (await client.get(f"/assets/{webapp.VERSION}/{bad}")).status_code == 404
    # every module the app imports is served
    for name in ("api.js", "ui.js", "pages.js", "watch.js", "repack.js", "mediabunny.js"):
        assert (await client.get(f"/assets/{webapp.VERSION}/{name}")).status_code == 200, name
    imports = set()
    for name in webapp._FILES:
        if name.endswith(".js") and name != "mediabunny.js":
            imports |= set(re.findall(r"""from "\./([\w.]+)\"""", webapp._FILES[name].read_text()))
            imports |= set(re.findall(r"""import\("\./([\w.]+)"\)""", webapp._FILES[name].read_text()))
    assert imports and imports <= set(webapp._FILES), imports - set(webapp._FILES)


async def test_font(client):
    css = (await client.get(f"/assets/{webapp.VERSION}/app.css")).text
    assert 'url("figtree.ttf")' in css  # next to the stylesheet
    r = await client.get(f"/assets/{webapp.VERSION}/figtree.ttf")
    assert r.status_code == 200 and r.headers["content-type"] == "font/ttf"


async def test_manifest(client):
    r = await client.get("/manifest.webmanifest")
    assert r.headers["content-type"].startswith("application/manifest+json")
    m = r.json()
    assert m["display"] == "standalone" and m["start_url"] == "/" and m["icons"]


async def test_owner_name_reaches_the_app_escaped(client, set_env):
    assert "name=ftbtv-owner content='the person who runs this server'" in (await client.get("/")).text
    set_env(SERVER_OWNER="Alex' onload='x <b>")
    page = (await client.get("/settings")).text
    assert "content='Alex&#x27; onload=&#x27;x &lt;b&gt;'" in page and "<b>" not in page
    pages_js = webapp._FILES["pages.js"].read_text()
    assert 'meta[name="ftbtv-owner"]' in pages_js and "/v1/client-log" in pages_js
    assert "Nothing to show: the server can't get titles from TMDB." in pages_js and "/v1/me/password" in pages_js
    assert "This product uses the TMDB API but is not endorsed or certified by TMDB." in pages_js
