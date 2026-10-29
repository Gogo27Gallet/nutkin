"""Détails vectoriels du globe du site (zoom 3 à 8) : villes, routes principales, zones urbaines, rivières, lacs.
Données Natural Earth (domaine public), simplifiées et arrondies pour rester légères.
Usage : python3 build_detail.py <dossier des geojson Natural Earth> <sortie.json>
Sources : https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/<nom>.geojson"""
import json, sys
from shapely.geometry import shape, mapping

src, out = sys.argv[1], sys.argv[2]
def load(n): return json.load(open(f"{src}/{n}.geojson"))["features"]

def rnd(geom, nd):
    def r(c):
        if isinstance(c[0], (int, float)): return [round(c[0], nd), round(c[1], nd)]
        return [r(x) for x in c]
    g = mapping(geom); return {"type": g["type"], "coordinates": r(g["coordinates"])}

def simp(feats, keep, tol, nd, props):
    res = []
    for f in feats:
        p = f["properties"]
        if not keep(p) or not f.get("geometry"): continue
        g = shape(f["geometry"]).simplify(tol, preserve_topology=False)
        if g.is_empty: continue
        res.append({"type": "Feature", "geometry": rnd(g, nd), "properties": props(p)})
    return {"type": "FeatureCollection", "features": res}

pack = {}
pack["places"] = {"type": "FeatureCollection", "features": [
    {"type": "Feature", "geometry": {"type": "Point", "coordinates": [round(p["longitude"], 3), round(p["latitude"], 3)]},
     "properties": {"n": p["name"], "r": p["scalerank"], "cap": 1 if p["adm0cap"] else 0}}
    for p in (f["properties"] for f in load("ne_10m_populated_places_simple")) if p["scalerank"] <= 6]}
pack["roads"] = simp(load("ne_10m_roads"), lambda p: p["scalerank"] <= 5 and p["featurecla"] != "Ferry", 0.025, 2,
                     lambda p: {"m": 1 if p.get("expressway") == 1 or p["type"] == "Major Highway" else 0})
pack["urban"] = simp(load("ne_10m_urban_areas"), lambda p: p["area_sqkm"] >= 60, 0.012, 2, lambda p: {})
pack["rivers"] = simp(load("ne_10m_rivers_lake_centerlines"), lambda p: p["scalerank"] <= 6, 0.02, 2, lambda p: {})
pack["lakes"] = simp(load("ne_10m_lakes"), lambda p: p["scalerank"] <= 5, 0.015, 2, lambda p: {})
pack["land"] = simp(json.load(open(f"{src}/ne_50m_land.geojson"))["features"], lambda p: True, 0.03, 2, lambda p: {})
json.dump(pack, open(out, "w"), separators=(",", ":"), ensure_ascii=False)
for k, v in pack.items(): print(k, len(v["features"]))
