"""Génère le fond de carte embarqué de Nutkin (globe instantané, hors ligne) dans app/src/main/assets/map/.

python3 tools/map-assets/build.py [--cache <dossier>] [--out app/src/main/assets/map] [--quality 72]

Produit (voir tools/map-assets/README.md pour les sources et licences) :
  basemap/{z}/{x}/{y}.webp   tuiles raster 256 px, zoom 0 à 3 (85 fichiers), relief ombré Natural Earth II recoloré en bleu
  basemap/borders.geojson    frontières terrestres (Natural Earth 1:50m, simplifiées)
  basemap/labels.geojson     pays (noms français) et grandes villes (Natural Earth)
  fonts/NotoSans-{Regular,Bold}/0-255.pbf   glyphes latins (Noto Sans, licence OFL)
Les sources sont téléchargées une fois dans --cache (~90 Mo) ; la sortie est déterministe.
"""
import argparse, io, json, math, os, sys, urllib.parse, urllib.request, zipfile

import numpy as np
from PIL import Image, ImageDraw

Image.MAX_IMAGE_PIXELS = None
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))

NE_RASTER = "https://naciscdn.org/naturalearth/50m/raster/NE2_50M_SR_W.zip"
NE_VECTOR = "https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/%s.geojson"
FONTS = "https://tiles.openfreemap.org/fonts/%s/0-255.pbf"   # Noto Sans (OFL), via openmaptiles/fonts
WORK_W = 4096                       # équirectangulaire de travail (2048 px de monde au zoom 3, suréchantillonné x2)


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


# ---------- raster : relief ombré recoloré, reprojeté en Mercator, tuilé ----------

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


def ramp(t, stops):
    """Rampe de couleurs : t dans [0,1] -> RGB (tableaux numpy), interpolation linéaire entre `stops` [(t, (r,g,b)), ...]."""
    xs = [s[0] for s in stops]
    out = np.empty(t.shape + (3,), dtype=np.float32)
    for c in range(3):
        out[..., c] = np.interp(t, xs, [s[1][c] for s in stops])
    return out


# Palette « nuit bleue » : milieu de gamme, le thème sombre l'assombrit un peu, le thème clair l'éclaircit (voir map.js).
OCEAN = [(0.0, (14, 36, 82)), (0.5, (30, 66, 128)), (1.0, (66, 118, 186))]
LAND = [(0.0, (44, 68, 116)), (0.5, (76, 108, 164)), (1.0, (124, 156, 210))]


def recolor(src, mask):
    a = np.asarray(src, dtype=np.float32) / 255.0
    lum = a @ np.array([0.30, 0.59, 0.11], dtype=np.float32)
    # luminosité relative : océan (profondeur) et terre (altitude / ombrage) normalisés séparément
    def norm(v, m):
        sel = m > 0.5
        lo, hi = np.percentile(v[sel], [2, 98])
        return np.clip((v - lo) / (hi - lo + 1e-6), 0, 1)
    o = ramp(norm(lum, 1 - mask), OCEAN)
    # terre : sec = plus clair, végétation = plus sombre, glace/neige tout en haut
    sat = a.max(axis=2) - a.min(axis=2)
    t = np.clip(norm(lum, mask) * 0.8 + 0.1 * (a[..., 0] - a[..., 1] + 0.1) * 4, 0, 1)
    l = ramp(t, LAND)
    ice = ramp(np.clip(norm(lum, mask), 0, 1), [(0.0, (128, 152, 200)), (1.0, (206, 220, 244))])
    # glace et neige : très clair ET peu saturé (les déserts sont clairs mais jaunes)
    h, w = lum.shape
    lat = (90 - (np.arange(h) + 0.5) / h * 180)[:, None]
    lon = ((np.arange(w) + 0.5) / w * 360 - 180)[None, :]
    # la neige n'existe qu'aux hautes latitudes et sur les grands massifs (Himalaya, Tibet) : pas dans le Sahara
    cold = np.clip((np.abs(lat) - 42) / 6, 0, 1)
    himalaya = ((lat > 26) & (lat < 40) & (lon > 70) & (lon < 105)).astype(np.float32)
    ice_amt = (np.maximum(cold, himalaya) * np.clip((lum - 0.74) / 0.10, 0, 1) * np.clip((0.13 - sat) / 0.06, 0, 1))[..., None]
    l = l * (1 - ice_amt) + ice * ice_amt
    m = mask[..., None]
    out = l * m + o * (1 - m)
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8), "RGB")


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


def write_tiles(eq, out, quality):
    z3 = mercator_mosaic(eq, 2048)
    total = 0
    n = 0
    for z in range(4):
        n_tiles = 1 << z
        mosaic = z3 if z == 3 else z3.resize((256 * n_tiles, 256 * n_tiles), Image.BOX)
        for x in range(n_tiles):
            for y in range(n_tiles):
                tile = mosaic.crop((x * 256, y * 256, (x + 1) * 256, (y + 1) * 256))
                p = os.path.join(out, "basemap", str(z), str(x), f"{y}.webp")
                os.makedirs(os.path.dirname(p), exist_ok=True)
                tile.save(p, "WEBP", quality=quality, method=6)
                total += os.path.getsize(p)
                n += 1
    return n, total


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


def write_labels(countries, places, path_out):
    feats = []
    for ft in load_json(countries)["features"]:
        p = ft["properties"]
        name = clean(p.get("NAME_FR") or p.get("NAME"))
        rank = p.get("LABELRANK") or 6
        if not name or p.get("LABEL_X") is None or rank > 5 or (p.get("POP_EST") or 0) < 1_500_000 and rank > 3:
            continue
        mz = {1: 1.5, 2: 2.0, 3: 2.5, 4: 3.0}.get(rank, 3.4)
        feats.append({"type": "Feature", "properties": {"k": "c", "n": name, "z": mz}, "geometry": {"type": "Point", "coordinates": r2([p["LABEL_X"], p["LABEL_Y"]])}})
    pl = sorted(load_json(places)["features"], key=lambda f: -(f["properties"].get("POP_MAX") or 0))[:90]
    for i, ft in enumerate(pl):
        p = ft["properties"]
        name = clean(p.get("NAME_FR") or p.get("NAME"))
        feats.append({"type": "Feature", "properties": {"k": "p", "n": name, "z": 2.8 if i < 20 else 3.3}, "geometry": {"type": "Point", "coordinates": r2(ft["geometry"]["coordinates"])}})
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
    ap.add_argument("--quality", type=int, default=80)
    args = ap.parse_args()
    c = args.cache

    zpath = fetch(NE_RASTER, os.path.join(c, "NE2_50M_SR_W.zip"))
    with zipfile.ZipFile(zpath) as z:
        with z.open("NE2_50M_SR_W/NE2_50M_SR_W.tif") as f:
            src = Image.open(io.BytesIO(f.read())).convert("RGB")
    eq = src.resize((WORK_W, WORK_W // 2), Image.BOX)
    land = load_json(fetch(NE_VECTOR % "ne_50m_land", os.path.join(c, "ne_50m_land.geojson")))
    mask = land_mask(land, WORK_W, WORK_W // 2)
    eq = recolor(eq, mask)
    n, size = write_tiles(eq, args.out, args.quality)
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
