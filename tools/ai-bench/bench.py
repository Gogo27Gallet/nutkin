#!/usr/bin/env python3
"""Compare des modèles pour le tri des playlists, toutes langues.
Usage : OPENROUTER_API_KEY=... python3 bench.py [modèle ...]   (la clé n'est jamais écrite sur disque)
- Jev (typesafe/jev-*) : endpoint /api/alpha/decisions (distribution de probabilités native)
- Autres modèles : chat/completions, on demande un JSON de probabilités
Mesures : justesse (argmax), justesse quand le modèle est sûr (>= 0,55), taux d'abstention, latence, coût."""
import json, os, sys, time, re, concurrent.futures as cf, urllib.request, urllib.error

KEY = os.environ["OPENROUTER_API_KEY"]
BASE = "https://openrouter.ai/api"
CATS = {
    "cuisine": "À cuisiner : recettes, plats, pâtisserie, courses",
    "escapades": "Escapades : voyages, villes, destinations, itinéraires, vacances",
    "tables": "Bonnes tables : restaurants, bars, cafés, brunchs, bonnes adresses",
    "mouvement": "En mouvement : sport, fitness, musculation, yoga, bien-être",
    "inspirations": "Inspirations : déco, DIY, astuces maison, idées",
    "style": "Style : mode, beauté, coiffure, tenues",
    "culture": "À voir et à écouter : films, séries, musique, livres, humour",
    "apprendre": "À apprendre : tutos, langues, code, études, finance",
    "shopping": "Bons plans : codes promo, soldes, produits à acheter",
    "none": "Aucune ne convient vraiment",
}
DATA = json.load(open(os.path.join(os.path.dirname(__file__), "dataset.json")))

def post(path, body, timeout=60):
    req = urllib.request.Request(BASE + path, json.dumps(body).encode(), {"Authorization": "Bearer " + KEY, "Content-Type": "application/json"})
    t = time.time()
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.load(r), time.time() - t

def jev(model, text):
    body = {"model": model, "state": text, "questions": {"playlist": {"type": "choice",
            "instructions": "Cette sauvegarde (vidéo, publication ou page : légende, hashtags, titre) doit être rangée dans quelle playlist ? Comprends toutes les langues et appuie-toi sur le sens et le contexte.",
            "criteria": CATS}}}
    j, dt = post("/alpha/decisions", body)
    return j["answers"]["playlist"]["probabilities"], dt, j.get("usage", {}).get("cost", 0) or 0

PROMPT = """Tu ranges une sauvegarde (légende, hashtags, titre) dans une playlist. Playlists possibles :
{cats}
Réponds UNIQUEMENT par un JSON {{"<clé>": <probabilité 0..1>, ...}} avec TOUTES les clés ci-dessus, somme = 1. Comprends toutes les langues.
Texte :
\"\"\"{text}\"\"\""""

def chat(model, text):
    cats = "\n".join(f"- {k} : {v}" for k, v in CATS.items())
    body = {"model": model, "temperature": 0, "max_tokens": 1500, "reasoning": {"effort": "low"},
            "messages": [{"role": "user", "content": PROMPT.format(cats=cats, text=text)}]}
    j, dt = post("/v1/chat/completions", body)
    out = j["choices"][0]["message"]["content"] or ""
    m = re.search(r"\{.*\}", out, re.S)
    probs = json.loads(m.group(0)) if m else {}
    return {k: float(v) for k, v in probs.items() if k in CATS and isinstance(v, (int, float))}, dt, (j.get("usage") or {}).get("cost", 0) or 0

def run(model):
    fn = jev if model.startswith(("typesafe/", "~typesafe/")) else chat
    def one(item):
        lang, text, label = item
        try:
            p, dt, cost = fn(model, text)
            return lang, label, p, dt, cost, None
        except Exception as e:
            return lang, label, {}, 0, 0, str(e)[:80]
    with cf.ThreadPoolExecutor(6) as ex:
        return list(ex.map(one, DATA))

def report(model, rows):
    ok = sure = sure_ok = err = 0; lat = []; cost = 0; per = {}
    for lang, label, p, dt, c, e in rows:
        if e or not p: err += 1; continue
        top = max(p, key=p.get); conf = p[top]; lat.append(dt); cost += c
        hit = top == label; ok += hit
        if conf >= 0.55 and top != "none":
            sure += 1; sure_ok += hit
        d = per.setdefault(lang, [0, 0]); d[0] += hit; d[1] += 1
    n = len(rows) - err
    lat.sort()
    print(f"\n== {model}: erreurs réseau/format {err}/{len(rows)}")
    if n:
        print(f"   justesse {ok/n:.0%} | sûr (>=55%) {sure/n:.0%} des cas, dont juste {sure_ok/max(sure,1):.0%} | latence p50 {lat[len(lat)//2]*1000:.0f} ms | coût total {cost:.5f} $")
        print("   par langue :", ", ".join(f"{l} {a}/{b}" for l, (a, b) in sorted(per.items())))
        for lang, label, p, dt, c, e in rows:
            if p and max(p, key=p.get) != label:
                top = max(p, key=p.get); print(f"     ✗ [{lang}] attendu {label}, reçu {top} ({p[top]:.2f})")
    elif rows and rows[0][5]: print("   ", rows[0][5])

if __name__ == "__main__":
    models = sys.argv[1:] or ["typesafe/jev-1.14", "typesafe/jev-1.13"]
    for m in models:
        report(m, run(m))
