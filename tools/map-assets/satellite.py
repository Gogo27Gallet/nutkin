"""Globe satellite embarqué : Blue Marble (NASA, domaine public) recoloré pour se fondre dans l'imagerie Esri.

python3 tools/map-assets/satellite.py [--cache <dossier>] [--out app/src/main/assets/map] [--quality 78] [--zmax 4]

Produit basemap/{z}/{x}/{y}.webp (zoom 0 à 4, 341 tuiles 256 px) : la Terre vue de l'espace, affichée tout de suite et
hors ligne. L'imagerie Esri (réseau) prend le relais en zoomant. Les mers de Blue Marble (bleu nuit uniforme) prennent
les tons d'Esri : bleu canard près des côtes (plateaux continentaux), plus profond au large ; les terres sont un peu
éclaircies vers les couleurs d'Esri. Les autres fichiers du fond (frontières, étiquettes, polices) viennent de build.py.
"""
import argparse, os

import numpy as np
from PIL import Image, ImageFilter

from build import HERE, NE_VECTOR, ROOT, fetch, land_mask, load_json, mercator_mosaic

Image.MAX_IMAGE_PIXELS = None
# Blue Marble Next Generation, juillet 2004, avec relief (NASA Earth Observatory, domaine public)
# 3 x 5400 x 2700 suffit jusqu'au zoom 3 ; le zoom 4 (4096 px de large) demande la version 21600 x 10800 (22 Mo, une fois)
BLUE_MARBLE = "https://eoimages.gsfc.nasa.gov/images/imagerecords/74000/74393/world.topo.200407.3x5400x2700.jpg"
BLUE_MARBLE_HI = "https://eoimages.gsfc.nasa.gov/images/imagerecords/74000/74393/world.topo.200407.3x21600x10800.jpg"
ZMAX = 4

DEEP = np.array([6, 52, 78], np.float32)       # large (relevé sur les tuiles Esri des petites échelles)
MID = np.array([14, 78, 98], np.float32)
SHALLOW = np.array([46, 120, 132], np.float32) # plateaux continentaux, lagons


def blur(a, r):
    img = Image.fromarray(np.clip(a * 255, 0, 255).astype(np.uint8), "L")
    return np.asarray(img.filter(ImageFilter.GaussianBlur(r)), np.float32) / 255.0


def recolor(src, ne_land, ne_lakes):
    a = np.asarray(src, np.float32)
    k = a.shape[1] / 4096   # les rayons de flou ci-dessous sont réglés pour 4096 px de large
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    h = a.shape[0]
    lat = (90 - (np.arange(h) + 0.5) / h * 180)[:, None]
    # mers et lacs : le tracé Natural Earth, plus l'eau sombre et bleue de Blue Marble (≈ 2, 5, 20) le long des côtes
    # (les deux tracés diffèrent d'un pixel par endroits : sans ça, un liseré noir) ; les plates-formes de glace de
    # l'Antarctique restent blanches
    bm_water = np.clip((b - np.maximum(r, g) - 2) / 8, 0, 1) * np.clip((110 - (r + g + b)) / 40, 0, 1)
    water = np.maximum(np.maximum(1 - ne_land, ne_lakes), bm_water)
    ice = np.clip((r + g + b - 560) / 80, 0, 1) * (lat < -60)
    water = water * (1 - ice)
    land = np.clip(ne_land - ne_lakes, 0, 1)
    # « profondeur » : proximité des terres à plusieurs échelles (plateau étroit + large)
    near = np.clip(blur(land, 4 * k) * 1.8 + blur(land, 14 * k) * 1.2 + blur(land, 40 * k) * 0.6, 0, 1)
    t1 = np.clip(near * 2, 0, 1)[..., None]
    t2 = np.clip(near * 2 - 1, 0, 1)[..., None]
    ocean = DEEP * (1 - t1) + MID * t1
    ocean = ocean * (1 - t2) + SHALLOW * t2
    # léger grain du fond (les reliefs sous-marins de Blue Marble sont absents : un peu de matière évite l'aplat)
    rng = np.random.default_rng(7)
    grain = blur(rng.random((a.shape[0], a.shape[1]), dtype=np.float32), 6 * k)
    ocean = ocean * (0.94 + 0.12 * grain[..., None])
    # terres : un peu plus claires et plus vertes, comme Esri (moyennes relevées : BM 77,76,46 → Esri 82,92,50)
    earth = a * np.array([1.07, 1.17, 1.07], np.float32) + 4
    m = water[..., None]
    out = earth * (1 - m) + ocean * m
    return Image.fromarray(np.clip(out + 0.5, 0, 255).astype(np.uint8), "RGB")


def write_tiles(eq, out, quality, zmax=ZMAX):
    top = mercator_mosaic(eq, 256 << zmax)
    n = total = 0
    for z in range(zmax + 1):
        k = 1 << z
        mosaic = top if z == zmax else top.resize((256 * k, 256 * k), Image.LANCZOS)
        for x in range(k):
            for y in range(k):
                p = os.path.join(out, "basemap", str(z), str(x), f"{y}.webp")
                os.makedirs(os.path.dirname(p), exist_ok=True)
                mosaic.crop((x * 256, y * 256, (x + 1) * 256, (y + 1) * 256)).save(p, "WEBP", quality=quality, method=6)
                total += os.path.getsize(p)
                n += 1
    return n, total


def build(cache, out, quality, preview=None, zmax=ZMAX):
    # jusqu'au zoom 3 : la version 5400 px, sinon la 21600 px (plus fine) ramenée à 8192 px de large
    W = 4096 if zmax <= 3 else 8192
    if zmax <= 3:
        src = Image.open(fetch(BLUE_MARBLE, os.path.join(cache, "bluemarble-200407.jpg"))).convert("RGB")
    else:
        src = Image.open(fetch(BLUE_MARBLE_HI, os.path.join(cache, "bluemarble-200407-21600.jpg"))).convert("RGB")
    land = land_mask(load_json(fetch(NE_VECTOR % "ne_50m_land", os.path.join(cache, "ne_50m_land.geojson"))), W, W // 2)
    lakes = land_mask(load_json(fetch(NE_VECTOR % "ne_50m_lakes", os.path.join(cache, "ne_50m_lakes.geojson"))), W, W // 2)
    eq = recolor(src.resize((W, W // 2), Image.LANCZOS), land, lakes)
    if preview:
        eq.resize((2048, 1024), Image.LANCZOS).save(preview)
    return write_tiles(eq, out, quality, zmax)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--cache", default=os.path.join(HERE, ".cache"))
    ap.add_argument("--out", default=os.path.join(ROOT, "app", "src", "main", "assets", "map"))
    ap.add_argument("--quality", type=int, default=78)
    ap.add_argument("--zmax", type=int, default=ZMAX, help="dernier zoom embarqué (3 = 85 tuiles, 4 = 341 tuiles)")
    ap.add_argument("--preview", help="enregistre aussi l'équirectangulaire recoloré (PNG)")
    args = ap.parse_args()
    n, size = build(args.cache, args.out, args.quality, args.preview, args.zmax)
    print(f"{n} tuiles, {size / 1024:.0f} Ko")


if __name__ == "__main__":
    main()
