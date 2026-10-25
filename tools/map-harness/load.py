"""Temps de chargement de la carte (Chromium sans écran, même map.js que la WebView).

python3 tools/map-harness/load.py [--assets <dossier map>] [--runs 3] [--throttle 1] [--disk-cache <dossier>] [--label avant] [--offline]
Mesure, en ms depuis le début de la navigation : `loaded` (map.js prêt), `style` (événement `ready` = style de départ chargé),
`idle` (événement du pont : première image complète, globe et épingles dessinés ; `pins_at_idle` = épingles vues à cet instant)
et `detail` (style détaillé ajouté), plus :
`ext_req_idle` / `ext_kb_idle` : requêtes et Ko venus d'ailleurs que du dossier de l'app (réseau) avant la première image
(le fond embarqué, servi par l'APK, n'est pas du réseau) ; `ext_kb` : total réseau au bout de la mesure (+ 4 s après `idle`).
--shot <png> : capture de la première passe. --light : thème clair. --relief : style Relief (celui de l'app par défaut).
Avant/après : `--assets <ancien dossier map>` (copie des assets d'avant) comparé à celui du dépôt.
--latency <ms> : latence ajoutée à chaque requête externe (4G ≈ 150). --offline : toute requête externe est refusée et navigator.onLine est faux (le globe doit quand même s'afficher).
--disk-cache : simule le cache HTTP de l'app (OkHttp, `MapHttpCache`) : une requête fraîche est servie du disque sans réseau.
Avec --disk-cache, le premier passage est « à froid » (réseau) et les suivants « à chaud » (2e lancement).
Le rendu est logiciel (SwiftShader) : les chiffres comparent deux versions entre elles.
"""
import argparse, asyncio, hashlib, json, os, re, statistics, sys, time

sys.path.insert(0, os.path.dirname(__file__))
from harness import PINS, DARK, LIGHT, SATELLITE, DEM, BRIDGE, ASSETS  # noqa: E402
from perf import serve  # noqa: E402

MAX_AGE = re.compile(r"max-age=(\d+)")


class DiskCache:
    """Cache HTTP minimal : respecte Cache-Control: max-age, 24 h à défaut (comme MapHttpCache)."""

    def __init__(self, root):
        self.root = root
        os.makedirs(root, exist_ok=True)
        self.hits = 0

    def path(self, url):
        return os.path.join(self.root, hashlib.sha1(url.encode()).hexdigest())

    def get(self, url):
        p = self.path(url)
        if not os.path.exists(p + ".json"):
            return None
        meta = json.load(open(p + ".json"))
        if time.time() > meta["expires"]:
            return None
        return meta, open(p + ".bin", "rb").read()

    def put(self, url, status, headers, body):
        cc = headers.get("cache-control", "")
        if "no-store" in cc or status != 200:
            return
        m = MAX_AGE.search(cc)
        ttl = int(m.group(1)) if m else 86400
        p = self.path(url)
        open(p + ".bin", "wb").write(body)
        json.dump({"expires": time.time() + ttl, "headers": {k: v for k, v in headers.items() if k in ("content-type", "access-control-allow-origin")}}, open(p + ".json", "w"))


async def one(browser, port, throttle, cache, quality, relief, offline, dark=True, shot=None, settle=4000, latency=0):
    pg = await browser.new_page(viewport={"width": 393, "height": 852}, device_scale_factor=2)
    cdp = await pg.context.new_cdp_session(pg)
    await cdp.send("Network.enable")
    if throttle > 1:
        await cdp.send("Emulation.setCPUThrottlingRate", {"rate": throttle})
    stats = {"bytes": 0, "requests": 0, "cached": 0}
    ext = {"req": 0, "kb": 0.0, "req_idle": None, "kb_idle": None}
    sizes = {}
    cdp.on("Network.loadingFinished", lambda e: stats.__setitem__("bytes", stats["bytes"] + int(e.get("encodedDataLength", 0))))
    urls = {}
    cdp.on("Network.requestWillBeSent", lambda e: urls.__setitem__(e["requestId"], e["request"]["url"]))

    def fin(e):
        u = urls.get(e["requestId"], "")
        if u and not u.startswith(f"http://127.0.0.1:{port}") and not u.startswith("data:") and not u.startswith("blob:"):
            ext["req"] += 1
            ext["kb"] += e.get("encodedDataLength", 0) / 1024
    cdp.on("Network.loadingFinished", fin)

    async def route(r):
        url = r.request.url
        if url.startswith(f"http://127.0.0.1:{port}"):
            return await r.continue_()
        if offline:
            return await r.abort()
        if cache is not None:
            hit = cache.get(url)
            if hit:
                stats["cached"] += 1
                meta, body = hit
                return await r.fulfill(status=200, body=body, headers={**meta["headers"], "access-control-allow-origin": "*"})
        try:
            if latency:
                await asyncio.sleep(latency / 1000)       # réseau mobile : une latence par requête externe
            resp = await r.fetch()
            body = await resp.body()
            if cache is not None:
                cache.put(url, resp.status, {k.lower(): v for k, v in resp.headers.items()}, body)
            stats["bytes"] += len(body)
            await r.fulfill(response=resp, body=body)
        except Exception:
            pass  # page fermée pendant la requête

    if cache is not None or offline or latency:
        await pg.route("**/*", route)
    if offline:
        await pg.add_init_script("Object.defineProperty(navigator, 'onLine', { get: function () { return false; } });")
    pg.on("request", lambda r: stats.__setitem__("requests", stats["requests"] + 1))
    await pg.add_init_script(BRIDGE + """
window.__t = {};
window.__events.push = (function(push){ return function(e){ var t = performance.now(); (window.__t[e.type] = window.__t[e.type] || t); return push.call(this, e); }; })(window.__events.push);
""")
    await pg.goto(f"http://127.0.0.1:{port}/map.html")
    init = {"styles": {"dark": DARK, "light": LIGHT}, "satellite": SATELLITE, "dem": DEM, "dark": dark, "mode": "plan",
            "relief": relief, "quality": quality, "spin": False, "center": [30, 10], "zoom": 1.75, "pitch": 20}
    await pg.evaluate("o => NutkinMap.init(o)", init)
    await pg.evaluate("p => NutkinMap.setPins(p)", PINS)
    await pg.evaluate("window.__map.once('idle', function(){ window.__t.map_idle = performance.now(); })")
    for _ in range(240):
        if await pg.evaluate("window.__t.idle != null"):   # événement `idle` du pont : première image complète, épingles comprises
            break
        await pg.wait_for_timeout(250)
    ext["req_idle"], ext["kb_idle"] = ext["req"], round(ext["kb"], 1)
    await pg.wait_for_timeout(settle)
    if shot:
        await pg.screenshot(path=shot)
    st = await pg.evaluate("window.NutkinMap.state()")
    t = await pg.evaluate("window.__t")
    idle_ev = await pg.evaluate("window.__events.filter(e => e.type === 'idle')[0] || {}")
    if "swap" not in t:
        t["swap"] = None
    pins = await pg.evaluate("window.__map.queryRenderedFeatures({layers:['nk-pins']}).length")
    await pg.wait_for_timeout(300)
    await pg.unroute_all(behavior="ignoreErrors")
    await pg.close()
    return {"loaded": t.get("loaded"), "style": t.get("ready"), "pins_at_idle": idle_ev.get("pins"), "idle": t.get("idle"),
            "detail": t.get("detail"), "ext_req_idle": ext["req_idle"], "ext_kb_idle": ext["kb_idle"], "ext_kb": round(ext["kb"], 1),
            "projection": (st.get("projection") or {}).get("type") if isinstance(st.get("projection"), dict) else st.get("projection"),
            "pins_rendered": pins, **stats}


async def run(assets, runs, throttle, disk_cache, label, quality, port, relief, offline, light, shot, latency):
    from playwright.async_api import async_playwright
    httpd = serve(assets, port)
    cache = DiskCache(disk_cache) if disk_cache else None
    rows = []
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path="/opt/pw-browsers/chromium", args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist", "--disk-cache-size=1", "--aggressive-cache-discard"])
        for i in range(runs):
            r = await one(b, port, throttle, cache, quality, relief, offline, not light, shot if i == 0 else None, latency=latency)
            r["run"] = i + 1
            rows.append(r)
            print(label, json.dumps({k: (round(v) if isinstance(v, float) else v) for k, v in r.items()}))
        await b.close()
    httpd.shutdown()
    def med(k): 
        v = [r[k] for r in rows if r.get(k) is not None]
        return round(statistics.median(v)) if v else None
    print(label, "MEDIANE", {k: med(k) for k in ("loaded", "style", "idle", "detail", "ext_req_idle", "ext_kb_idle", "ext_kb")})


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--assets", default=ASSETS)
    a.add_argument("--runs", type=int, default=3)
    a.add_argument("--throttle", type=float, default=1)
    a.add_argument("--disk-cache", default=None)
    a.add_argument("--label", default="")
    a.add_argument("--quality", default="auto")
    a.add_argument("--relief", action="store_true", help="style Relief (ombrage), le réglage par défaut de l'app")
    a.add_argument("--port", type=int, default=8767)
    a.add_argument("--offline", action="store_true")
    a.add_argument("--latency", type=int, default=0, help="ms ajoutées à chaque requête externe (4G : ~150)")
    a.add_argument("--light", action="store_true", help="thème clair")
    a.add_argument("--shot", default=None, help="capture PNG de la première passe, 4 s après la première image")
    args = a.parse_args()
    asyncio.run(run(args.assets, args.runs, args.throttle, args.disk_cache, args.label, args.quality, args.port, args.relief, args.offline, args.light, args.shot, args.latency))
