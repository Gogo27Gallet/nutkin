"""Génère le fond de carte embarqué de Nutkin (globe instantané, hors ligne) dans app/src/main/assets/map/.

python3 tools/map-assets/build.py [--cache <dossier>] [--out app/src/main/assets/map] [--quality 72]

Produit (voir tools/map-assets/README.md pour les sources et licences) :
  basemap/{z}/{x}/{y}.webp   tuiles raster 256 px, zoom 0 à 4 (341 fichiers), la Terre vue de l'espace (satellite.py)
  basemap/borders.geojson    frontières terrestres (Natural Earth 1:50m, simplifiées)
  basemap/labels.geojson     pays et grandes villes (Natural Earth), nom français (n) et anglais s'il diffère (e)
  fonts/NotoSans-{Regular,Bold}/0-255.pbf   glyphes latins (Noto Sans, licence OFL)
Les sources sont téléchargées une fois dans --cache (~90 Mo) ; la sortie est déterministe.
"""
import argparse, json, math, os, sys, urllib.parse, urllib.request

import numpy as np
from PIL import Image, ImageDraw

Image.MAX_IMAGE_PIXELS = None
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))

NE_VECTOR = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/%s.geojson"
FONTS = "https://tiles.openfreemap.org/fonts/%s/0-255.pbf"   # Noto Sans (OFL), via openmaptiles/fonts


def fetch(url, path):
    if os.path.exists(path):
        return path
    os.makedirs(os.path.dirname(path), exist_ok=True)
    print("télécharge", url)
    req = urllib.request.Request(url, headers={"User-Agent": "nutkin-map-assets"})
    with urllib.request.urlopen(req, timeout=300) as r, open(path + ".part", "wb") as f:
        while True:
            b = r.read(1 << 20)
            if not b:
                break
            f.write(b)
    os.replace(path + ".part", path)
    return path


def load_json(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)


# ---------- outils raster (utilisés par satellite.py) ----------

def land_mask(land, w, h):
    """Masque terres/mers (1 = terre) rasterisé à partir des polygones Natural Earth 1:50m, en suréchantillonnant x2."""
    S = 2
    img = Image.new("L", (w * S, h * S), 0)
    d = ImageDraw.Draw(img)

    def px(ring):
        return [((x + 180) / 360 * w * S, (90 - y) / 180 * h * S) for x, y in ring]
    for ft in land["features"]:
        g = ft["geometry"]
        polys = g["coordinates"] if g["type"] == "MultiPolygon" else [g["coordinates"]]
        for poly in polys:
            d.polygon(px(poly[0]), fill=255)
            for hole in poly[1:]:
                d.polygon(px(hole), fill=0)
    return np.asarray(img.resize((w, h), Image.LANCZOS), dtype=np.float32) / 255.0


def mercator_mosaic(eq, size):
    """Équirectangulaire (RGB) -> carré Web Mercator `size` x `size` (±85,0511°), échantillonnage bilinéaire."""
    src = np.asarray(eq, dtype=np.float32)
    h, w, _ = src.shape
    ys = (np.arange(size) + 0.5) / size
    lat = np.degrees(np.arctan(np.sinh(math.pi * (1 - 2 * ys))))
    sy = (90 - lat) / 180 * h - 0.5
    xs = (np.arange(size) + 0.5) / size
    sx = xs * w - 0.5
    y0 = np.clip(np.floor(sy).astype(int), 0, h - 2); fy = np.clip(sy - y0, 0, 1)[:, None, None]
    x0 = np.clip(np.floor(sx).astype(int), 0, w - 2); fx = np.clip(sx - x0, 0, 1)[None, :, None]
    p00 = src[y0][:, x0]; p01 = src[y0][:, x0 + 1]; p10 = src[y0 + 1][:, x0]; p11 = src[y0 + 1][:, x0 + 1]
    out = (p00 * (1 - fx) + p01 * fx) * (1 - fy) + (p10 * (1 - fx) + p11 * fx) * fy
    return Image.fromarray(np.clip(out + 0.5, 0, 255).astype(np.uint8), "RGB")


# ---------- vecteurs : frontières, étiquettes ----------

def r2(c):
    return [round(c[0], 2), round(c[1], 2)]


def write_borders(path_in, path_out):
    from shapely.geometry import shape, mapping
    d = load_json(path_in)
    feats = []
    for ft in d["features"]:
        g = shape(ft["geometry"]).simplify(0.04, preserve_topology=False)
        if g.is_empty:
            continue
        geoms = list(g.geoms) if g.geom_type == "MultiLineString" else [g]
        for ls in geoms:
            if ls.length < 0.15:
                continue
            feats.append({"type": "Feature", "properties": {}, "geometry": {"type": "LineString", "coordinates": [r2(c) for c in ls.coords]}})
    # une seule entité MultiLineString : fichier plus petit, une seule tuile GeoJSON à découper
    multi = {"type": "FeatureCollection", "features": [{"type": "Feature", "properties": {}, "geometry": {"type": "MultiLineString", "coordinates": [f["geometry"]["coordinates"] for f in feats]}}]}
    write_json(path_out, multi)


def clean(name):
    # le sous-ensemble de glyphes embarqué est le latin 0-255 : œ/Œ n'y sont pas
    return (name or "").replace("œ", "oe").replace("Œ", "Oe")


# noms anglais trop longs pour une étiquette de globe
SHORT_EN = {"United States of America": "United States", "Democratic Republic of the Congo": "DR Congo",
            "Republic of the Congo": "Congo", "People's Republic of China": "China", "The Bahamas": "Bahamas"}


def with_en(props, p):
    """Ajoute le nom anglais (« e ») quand il diffère du français : la carte l'affiche si l'app est en anglais."""
    en = clean(p.get("NAME_EN") or p.get("NAME"))
    en = SHORT_EN.get(en, en)
    if en and en != props["n"]:
        props["e"] = en
    return props


def write_labels(countries, places, path_out):
    feats = []
    for ft in load_json(countries)["features"]:
        p = ft["properties"]
        name = clean(p.get("NAME_FR") or p.get("NAME"))
        rank = p.get("LABELRANK") or 6
        if not name or p.get("LABEL_X") is None or rank > 5 or (p.get("POP_EST") or 0) < 1_500_000 and rank > 3:
            continue
        mz = {1: 1.5, 2: 2.0, 3: 2.5, 4: 3.0}.get(rank, 3.4)
        feats.append({"type": "Feature", "properties": with_en({"k": "c", "n": name, "z": mz}, p), "geometry": {"type": "Point", "coordinates": r2([p["LABEL_X"], p["LABEL_Y"]])}})
    pl = sorted(load_json(places)["features"], key=lambda f: -(f["properties"].get("POP_MAX") or 0))[:90]
    for i, ft in enumerate(pl):
        p = ft["properties"]
        name = clean(p.get("NAME_FR") or p.get("NAME"))
        feats.append({"type": "Feature", "properties": with_en({"k": "p", "n": name, "z": 2.8 if i < 20 else 3.3}, p), "geometry": {"type": "Point", "coordinates": r2(ft["geometry"]["coordinates"])}})
    write_json(path_out, {"type": "FeatureCollection", "features": feats})
    return len(feats)


def write_json(path, d):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, separators=(",", ":"))


def dir_size(root):
    return sum(os.path.getsize(os.path.join(a, f)) for a, _, fs in os.walk(root) for f in fs)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.path.join(HERE, ".cache"))
    ap.add_argument("--out", default=os.path.join(ROOT, "app", "src", "main", "assets", "map"))
    ap.add_argument("--quality", type=int, default=78)
    args = ap.parse_args()
    c = args.cache

    import satellite   # tuiles du globe (Blue Marble), voir satellite.py
    n, size = satellite.build(c, args.out, args.quality)
    print(f"tuiles : {n} fichiers, {size/1024:.0f} Ko")

    b = fetch(NE_VECTOR % "ne_50m_admin_0_boundary_lines_land", os.path.join(c, "borders.geojson"))
    write_borders(b, os.path.join(args.out, "basemap", "borders.geojson"))
    k = write_labels(fetch(NE_VECTOR % "ne_50m_admin_0_countries", os.path.join(c, "countries.geojson")),
                     fetch(NE_VECTOR % "ne_50m_populated_places", os.path.join(c, "places.geojson")),
                     os.path.join(args.out, "basemap", "labels.geojson"))
    print(f"étiquettes : {k}")
    for stack in ("Regular", "Bold"):
        data = open(fetch(FONTS % urllib.parse.quote(f"Noto Sans {stack}"), os.path.join(c, f"NotoSans-{stack}-0-255.pbf")), "rb").read()
        p = os.path.join(args.out, "fonts", f"NotoSans-{stack}", "0-255.pbf")
        os.makedirs(os.path.dirname(p), exist_ok=True)
        open(p, "wb").write(data)
    print(f"total basemap + fonts : {(dir_size(os.path.join(args.out, 'basemap')) + dir_size(os.path.join(args.out, 'fonts')))/1024:.0f} Ko")


if __name__ == "__main__":
    sys.exit(main())
