#!/usr/bin/env python3
"""Fabrique dist/nutkin-chrome.zip (à charger à la main), dist/nutkin-chrome-boutique.zip et dist/nutkin-firefox.zip."""
import json, pathlib, zipfile

here = pathlib.Path(__file__).parent
files = [p for p in sorted(here.rglob("*")) if p.is_file() and p.suffix in {".js", ".html", ".css", ".png"} and "dist" not in p.parts]
base = json.loads((here / "manifest.json").read_text())

# « key » fixe l'identifiant, donc l'adresse de retour déclarée à Google : indispensable chargée à la main,
# mais refusée par la boutique Chrome, qui attribue la sienne
store = {k: v for k, v in base.items() if k != "key"}
firefox = dict(store)
firefox["background"] = {"scripts": ["config.js", "common.js", "background.js"]}
firefox["browser_specific_settings"] = {"gecko": {
    "id": "nutkin@nutkin.app",
    "strict_min_version": "128.0",
    "data_collection_permissions": {"required": ["browsingActivity", "websiteContent"]},
}}

(here / "dist").mkdir(exist_ok=True)
for name, manifest in (("chrome", base), ("chrome-boutique", store), ("firefox", firefox)):
    with zipfile.ZipFile(here / "dist" / f"nutkin-{name}.zip", "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", json.dumps(manifest, indent=2))
        for f in files:
            z.write(f, f.relative_to(here).as_posix())
    print(f"dist/nutkin-{name}.zip")
