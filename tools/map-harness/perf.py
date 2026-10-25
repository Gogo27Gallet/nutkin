"""Mesure de performance de la carte (Chromium sans écran, CPU ralenti comme un téléphone moyen).

python3 tools/map-harness/perf.py [--throttle 5] [--assets <dossier map>] [--quality auto|lite|full] [--shots <dossier>]
Scénario : init (globe, rotation d'accueil) 8 s, puis vol vers l'Europe, Rome (rue), retour au globe.
Mesure : images de plus de 33 ms et de plus de 50 ms (via requestAnimationFrame), moyenne, tas JS (CDP), nombre de
couches du style, événements du pont. Le rendu est logiciel (SwiftShader) : les chiffres comparent deux versions entre
elles, ils ne prédisent pas les ms d'un vrai GPU.
"""
import argparse, asyncio, functools, http.server, json, os, socketserver, threading, sys

sys.path.insert(0, os.path.dirname(__file__))
from harness import PINS, DARK, LIGHT, SATELLITE, DEM, BRIDGE, Quiet, Server  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))

PROBE = """
window.__frames = []; window.__probe = true;
(function loop(t0){ requestAnimationFrame(function(t){ if (window.__probe) { window.__frames.push(t - t0); loop(t); } }); })(performance.now());
"""


def serve(directory, port):
    h = functools.partial(Quiet, directory=directory)
    httpd = Server(("127.0.0.1", port), h)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    return httpd


async def run(assets, throttle, quality, port, shots):
    from playwright.async_api import async_playwright
    httpd = serve(assets, port)
    async with async_playwright() as p:
        b = await p.chromium.launch(executable_path="/opt/pw-browsers/chromium",
                                    args=["--use-gl=angle", "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--ignore-gpu-blocklist", "--enable-precise-memory-info"])
        pg = await b.new_page(viewport={"width": 393, "height": 852}, device_scale_factor=3)
        cdp = await pg.context.new_cdp_session(pg)
        await cdp.send("Performance.enable")
        await cdp.send("Emulation.setCPUThrottlingRate", {"rate": throttle})
        await pg.add_init_script(BRIDGE)
        await pg.goto(f"http://127.0.0.1:{port}/map.html")
        init = {"styles": {"dark": DARK, "light": LIGHT}, "satellite": SATELLITE, "dem": DEM, "dark": True, "mode": "plan",
                "spin": True, "center": [42, 12], "zoom": 1.75, "pitch": 22, "quality": quality, "pixelRatio": 3}
        # compte les vraies images dessinées par MapLibre (pas seulement les rappels du navigateur)
        await pg.evaluate("""() => { const R = maplibregl.Map.prototype._render; window.__renders = 0;
            maplibregl.Map.prototype._render = function () { window.__renders++; return R.apply(this, arguments); }; }""")
        await pg.evaluate("o => NutkinMap.init(o)", init)
        await pg.evaluate("p => NutkinMap.setPins(p)", PINS)
        await pg.evaluate(PROBE)
        await pg.wait_for_timeout(8000)
        if shots:
            await pg.screenshot(path=os.path.join(shots, f"perf_globe_{quality}.png"))
        f_spin = await pg.evaluate("window.__frames.splice(0)")
        for js, ms in (("NutkinMap.flyTo(46, 9, 4.3)", 6000), ("NutkinMap.flyTo(41.8893, 12.4699, 15.5)", 7000), ("NutkinMap.flyTo(30, 10, 1.75)", 6000)):
            await pg.evaluate(js)
            await pg.wait_for_timeout(ms)
        if shots:
            await pg.screenshot(path=os.path.join(shots, f"perf_end_{quality}.png"))
        f_fly = await pg.evaluate("window.__frames.splice(0)")
        await pg.evaluate("window.__probe = false")
        await pg.wait_for_timeout(4000)
        await pg.evaluate("window.__probe = true; (function loop(t0){ requestAnimationFrame(function(t){ if (window.__probe) { window.__frames.push(t - t0); loop(t); } }); })(performance.now())")
        r0 = await pg.evaluate("window.__renders")
        await pg.wait_for_timeout(3000)
        f_idle = await pg.evaluate("window.__frames.splice(0)")
        idle_renders = (await pg.evaluate("window.__renders")) - r0
        m = {x["name"]: x["value"] for x in (await cdp.send("Performance.getMetrics"))["metrics"]}
        st = await pg.evaluate("NutkinMap.state && NutkinMap.state()")
        layers = await pg.evaluate("window.__map ? window.__map.getStyle().layers.length : null")
        evs = await pg.evaluate("window.__events.map(e => e.type)")
        await b.close()
    httpd.shutdown()

    def stats(fr):
        if not fr:
            return {"frames": 0}
        return {"frames": len(fr), "avg_ms": round(sum(fr) / len(fr), 1), "over33": sum(1 for x in fr if x > 33),
                "over50": sum(1 for x in fr if x > 50), "max_ms": round(max(fr))}
    return {
        "quality": quality, "throttle": throttle,
        "spin_8s": stats(f_spin), "flights_19s": stats(f_fly),
        # au repos, une carte « à la demande » ne demande plus d'image : peu d'images = bien
        "idle_3s_browser_frames": len(f_idle),
        # images dessinées par la carte pendant 3 s sans rien toucher : 0 = rendu à la demande
        "idle_3s_map_renders": idle_renders,
        "js_heap_mb": round(m.get("JSHeapUsedSize", 0) / 1e6, 1), "dom_nodes": m.get("Nodes"),
        "style_layers": layers, "state": st, "bridge_events": {e: evs.count(e) for e in set(evs)},
    }


if __name__ == "__main__":
    a = argparse.ArgumentParser()
    a.add_argument("--assets", default=os.path.join(ROOT, "app", "src", "main", "assets", "map"))
    a.add_argument("--throttle", type=float, default=5)
    a.add_argument("--quality", default="auto")
    a.add_argument("--port", type=int, default=8767)
    a.add_argument("--shots", default="")
    args = a.parse_args()
    print(json.dumps(asyncio.run(run(args.assets, args.throttle, args.quality, args.port, args.shots)), indent=1, ensure_ascii=False))
