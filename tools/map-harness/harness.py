"""Captures de la carte (MapLibre GL JS, globe) dans Chromium sans écran, avec le même code que la WebView.

python3 tools/map-harness/harness.py [--out docs/captures] [--chromium /opt/pw-browsers/chromium]
Sert app/src/main/assets/map en local, simule window.NutkinBridge, appelle NutkinMap.* et prend des captures.
Deux séries : en ligne (globe_*, europe_*, rome_* : globe puis détail CARTO / OpenFreeMap, relief, satellite) et hors ligne
(offline_* : réseau coupé, seul le fond embarqué : globe, Europe avec étiquettes ; prouve que le globe s'affiche sans réseau).
"""
import argparse, asyncio, functools, http.server, json, os, socketserver, threading

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets", "map")
DARK = "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json"
LIGHT = "https://tiles.openfreemap.org/styles/positron"
SATELLITE = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
DEM = "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png"

PINS = [
    {"id": "p1", "lat": 41.8986, "lon": 12.4707, "emoji": "🥐", "title": "Two Sizes", "subtitle": "Boulangerie-pâtisserie"},
    {"id": "p2", "lat": 41.8893, "lon": 12.4699, "emoji": "🍽️", "title": "Tonnarello", "subtitle": "Restaurant"},
    {"id": "p3", "lat": 41.8977, "lon": 12.4726, "emoji": "🍔", "title": "All'Antico Vinaio", "subtitle": "Fast-food"},
    {"id": "p4", "lat": 41.8902, "lon": 12.4922, "emoji": "🏛️", "title": "Colisée", "subtitle": "Monument"},
    {"id": "p5", "lat": 38.7139, "lon": -9.1334, "emoji": "🌄", "title": "Miradouro de Santa Luzia", "subtitle": "Point de vue"},
    {"id": "p6", "lat": 38.6975, "lon": -9.2063, "emoji": "🥐", "title": "Pastéis de Belém", "subtitle": "Boulangerie-pâtisserie"},
    {"id": "p7", "lat": 35.6595, "lon": 139.7005, "emoji": "🍜", "title": "Ichiran Shibuya", "subtitle": "Restaurant"},
    {"id": "p8", "lat": -8.5069, "lon": 115.2625, "emoji": "🌳", "title": "Monkey Forest Ubud", "subtitle": "Parc"},
    {"id": "p9", "lat": 40.7484, "lon": -73.9857, "emoji": "🗼", "title": "Empire State Building", "subtitle": "Monument"},
    {"id": "p10", "lat": 48.8826, "lon": 2.3817, "emoji": "🍷", "title": "Bonneville", "subtitle": "Bar"},
]

BRIDGE = """
window.__events = [];
window.NutkinBridge = { onEvent: function (s) { window.__events.push(JSON.parse(s)); } };
"""


class Server(socketserver.ThreadingMixIn, socketserver.TCPServer):
    # plusieurs connexions à la fois : Chromium en ouvre d'avance, un serveur à un seul fil les ferait attendre
    allow_reuse_address = True
    daemon_threads = True


class Quiet(http.server.SimpleHTTPRequestHandler):
    def log_message(self, *a):
        pass


def serve(port):
    handler = functools.partial(Quiet, directory=ASSETS)
    httpd = Server(("127.0.0.1", port), handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    return httpd


async def wait_ready(pg, ms=15000):
    for _ in range(ms // 250):
        ev = await pg.evaluate("window.__events.map(e => e.type)")
        if "ready" in ev:
            return True
        await pg.wait_for_timeout(250)
    return False


async def idle(pg, ms):
    await pg.wait_for_timeout(ms)


async def offline_shots(b, out, port):
    """Réseau coupé (requêtes externes refusées, navigator.onLine faux) : le globe embarqué, clair et sombre, et un zoom Europe."""
    rep = {}
    for name, dark in (("sombre", True), ("clair", False)):
        ctx = await b.new_context(viewport={"width": 393, "height": 852}, device_scale_factor=2)
        pg = await ctx.new_page()

        async def block(r):
            if r.request.url.startswith(f"http://127.0.0.1:{port}"):
                return await r.continue_()
            await r.abort()
        await pg.route("**/*", block)
        await pg.add_init_script(BRIDGE + "Object.defineProperty(navigator, 'onLine', { get: function () { return false; } });")
        await pg.goto(f"http://127.0.0.1:{port}/map.html")
        init = {"styles": {"dark": DARK, "light": LIGHT}, "satellite": SATELLITE, "dem": DEM, "dark": dark, "mode": "plan", "relief": True,
                "spin": False, "center": [42, 12], "zoom": 1.9, "pitch": 22}
        await pg.evaluate("o => NutkinMap.init(o)", init)
        await pg.evaluate("p => NutkinMap.setPins(p)", PINS)
        await pg.evaluate("NutkinMap.setUserLocation(45.76, 4.84, 30)")
        await pg.evaluate("NutkinMap.flyTo(42, 12, 1.9)")
        ok = await wait_ready(pg)
        await idle(pg, 3000)
        await pg.screenshot(path=os.path.join(out, f"offline_globe_{name}.png"))
        await pg.evaluate("NutkinMap.flyTo(46, 9, 4.0)")
        await idle(pg, 4000)
        await pg.screenshot(path=os.path.join(out, f"offline_europe_{name}.png"))
        st = await pg.evaluate("NutkinMap.state()")
        evs = await pg.evaluate("window.__events.map(e => e.type)")
        rep[name] = {"ready": ok, "projection": (st.get("projection") or {}).get("type"), "detail": st.get("detail"), "events": sorted(set(evs))}
        await ctx.close()
    return rep


async def run(out, chromium, port):
    from playwright.async_api import async_playwright
    os.makedirs(out, exist_ok=True)
    httpd = serve(port)
    report = {}
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path=chromium, args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist"])
        looks = (("sombre", True, "plan"), ("clair", False, "plan"), ("satellite", True, "satellite"))
        for name, dark, mode in looks:
            pg = await b.new_page(viewport={"width": 393, "height": 852}, device_scale_factor=2)
            pg.on("console", lambda m: None if "performance warning" in m.text else print("console:", m.text[:200]))
            await pg.add_init_script(BRIDGE)
            await pg.goto(f"http://127.0.0.1:{port}/map.html")
            init = {"styles": {"dark": DARK, "light": LIGHT}, "satellite": SATELLITE, "dem": DEM, "dark": dark, "mode": mode,
                    "spin": False, "center": [42, 12], "zoom": 1.9, "pitch": 22}
            await pg.evaluate("o => NutkinMap.init(o)", init)
            await pg.evaluate("p => NutkinMap.setPins(p)", PINS)
            await pg.evaluate("NutkinMap.setUserLocation(45.76, 4.84, 30)")
            await pg.evaluate("NutkinMap.flyTo(42, 12, 1.9)")
            ok = await wait_ready(pg)
            await idle(pg, 4000)
            for _ in range(20):      # le style détaillé est ajouté après la première image : on attend qu'il ait remplacé les étiquettes embarquées
                if await pg.evaluate("(window.NutkinMap.state() || {}).swapped"):
                    break
                await pg.wait_for_timeout(500)
            await idle(pg, 2500)
            await pg.screenshot(path=os.path.join(out, f"globe_{name}.png"))
            st1 = await pg.evaluate("NutkinMap.state()")
            await pg.evaluate("NutkinMap.flyTo(46, 9, 4.3)")
            await idle(pg, 9000)
            await pg.screenshot(path=os.path.join(out, f"europe_{name}.png"))
            await pg.evaluate("NutkinMap.setPadding(300)")
            await pg.evaluate("NutkinMap.setSelected('p2')")
            await pg.evaluate("NutkinMap.flyTo(41.8893, 12.4699, 15.5)")
            await idle(pg, 10000)
            await pg.screenshot(path=os.path.join(out, f"rome_{name}.png"))
            evs = await pg.evaluate("window.__events")
            report[name] = {
                "ready": ok, "projection": st1 and st1.get("projection"), "mode": st1 and st1.get("mode"),
                "errors": [e for e in evs if e["type"] in ("styleError", "tilesError")][:5],
                "events": sorted({e["type"] for e in evs}), "detail": st1 and st1.get("detail"),
            }
            await pg.close()
        report["offline"] = await offline_shots(b, out, port)
        await b.close()
    httpd.shutdown()
    print(json.dumps(report, indent=1, ensure_ascii=False))


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--out", default=os.path.join(ROOT, "docs", "captures", "map"))
    a.add_argument("--chromium", default="/opt/pw-browsers/chromium")
    a.add_argument("--port", type=int, default=8766)
    args = a.parse_args()
    asyncio.run(run(args.out, args.chromium, args.port))
