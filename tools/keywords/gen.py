#!/usr/bin/env python3
"""Génère app/src/main/java/app/nutkin/core/Keywords.kt à partir de tools/keywords/lang/*.txt.

    python3 tools/keywords/gen.py          # régénère Keywords.kt et affiche les statistiques
    python3 tools/keywords/gen.py --check  # n'écrit rien, signale seulement (code 1 si Keywords.kt n'est pas à jour)

Format d'un fichier de langue (UTF-8) :
    # commentaire
    [cuisine]
    receta, recetas, cocina casera, #comida, ...
- une section par catégorie (clé de DefaultCollections), mots séparés par des virgules ou des retours à la ligne ;
- « deux mots » = expression (vaut plus qu'un mot seul) ;
- « !mot » = gardé malgré la blocklist (« !jalan jalan ») ;
- « #mot » = ne compte que s'il est un hashtag (mot trop ambigu dans une phrase : #mode, #auto, #comida) ;
- les mots sont écrits normalement (accents, majuscules, écritures non latines) : Kotlin les replie comme les légendes.

Étapes de qualité :
- blocklist.txt : mots courants de toutes les langues (et, the, de, que, mit, bir, для, の…) jamais retenus seuls,
  sauf en « #mot » (les expressions restent : « bien être », « things to do ») ;
- mots latins de moins de 3 lettres et caractères CJK isolés retirés (sauf en « #mot ») ;
- un même mot seul dans 3 catégories ou plus est trop vague : retiré partout (affiché) ;
- allemand (de.txt) : chaque ä/ö/ü/ß produit aussi la variante ae/oe/ue/ss (#brötchen et #broetchen).
"""
import os
import re
import sys
import unicodedata

ROOT = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.abspath(os.path.join(ROOT, "..", ".."))
OUT = os.path.join(REPO, "app/src/main/java/app/nutkin/core/Keywords.kt")

# même ordre que DefaultCollections : seededKeys puis onDemand
CATEGORIES = [
    "cuisine", "escapades", "tables", "mouvement", "inspirations", "style", "culture", "apprendre", "shopping",
    "musique", "cinema", "gaming", "humour", "animaux", "famille", "auto", "tech", "argent", "sante", "nature",
    "danse", "art", "actu", "spiritualite", "evenements",
]
# fr_en d'abord : le premier mot de chaque catégorie sert d'exemple dans l'app
LANG_ORDER = ["fr_en", "es", "pt", "it", "de", "nl", "tr", "ar", "ru", "ja", "ko", "zh", "hi", "id", "pl", "sv"]
CHUNK_BYTES = 60000  # limite JVM : 65 535 octets par constante

SPACELESS = re.compile(r"[぀-ヿ㐀-䶿一-鿿豈-﫿가-힯ᄀ-ᇿ฀-๿]")
LATIN_SPECIAL = {"ß": "ss", "æ": "ae", "œ": "oe", "ø": "o", "ł": "l", "đ": "d", "ð": "d", "þ": "th", "ı": "i", "ŀ": "l", "ħ": "h", "ŧ": "t"}


def fold(s: str) -> str:
    """Miroir (approché) de TextFold.fold côté Kotlin, pour les doublons et la blocklist."""
    s = s.replace("İ", "i").replace("ı", "i")
    s = unicodedata.normalize("NFKC", s).lower()
    out = []
    prev_latin = False
    for ch in s:
        cat = unicodedata.category(ch)
        if cat.startswith("M"):
            cp = ord(ch)
            arabic = 0x064B <= cp <= 0x065F or cp == 0x0670 or 0x06D6 <= cp <= 0x06ED
            if not prev_latin and not arabic and out and out[-1] != " ":
                out.append(ch)
            continue
        if ord(ch) < 0x80:
            if ch.isalnum():
                out.append(ch); prev_latin = True
            else:
                out.append(" "); prev_latin = False
            continue
        if not (cat.startswith("L") or cat.startswith("N")):
            out.append(" "); prev_latin = False; continue
        if "LATIN" in unicodedata.name(ch, ""):
            prev_latin = True
            if ch in LATIN_SPECIAL:
                out.append(LATIN_SPECIAL[ch]); continue
            out.append("".join(c for c in unicodedata.normalize("NFD", ch) if c.isascii() and c.isalnum()))
            continue
        prev_latin = False
        cp = ord(ch)
        if cp == 0x0640:
            continue
        out.append({0x0623: "ا", 0x0625: "ا", 0x0622: "ا", 0x0671: "ا", 0x0649: "ي", 0x0629: "ه", 0x0451: "е"}.get(cp, ch))
    return re.sub(r" +", " ", "".join(out)).strip()


def umlaut_variants(w: str):
    alt = w.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss")
    return [w] if alt == w else [w, alt]


def parse(path):
    sections = {}
    cur = None
    for n, line in enumerate(open(path, encoding="utf-8"), 1):
        line = line.strip()
        if not line or line.startswith("# ") or line == "#":
            continue
        m = re.fullmatch(r"\[(\w+)\]", line)
        if m:
            cur = m.group(1)
            if cur not in CATEGORIES:
                sys.exit(f"{path}:{n}: catégorie inconnue [{cur}]")
            sections.setdefault(cur, [])
            continue
        if cur is None:
            sys.exit(f"{path}:{n}: mot hors section")
        for w in line.split(","):
            w = unicodedata.normalize("NFC", w.strip()).lower()
            if w:
                sections[cur].append(w)
    return sections


def load_blocklist():
    words = set()
    for line in open(os.path.join(ROOT, "blocklist.txt"), encoding="utf-8"):
        line = line.split("# ", 1)[0] if line.startswith("# ") else line
        for w in re.split(r"[,\s]+", line.strip()):
            if w:
                words.add(fold(w))
    return words


def main():
    check = "--check" in sys.argv
    block = load_blocklist()
    files = {os.path.splitext(f)[0]: os.path.join(ROOT, "lang", f) for f in os.listdir(os.path.join(ROOT, "lang")) if f.endswith(".txt")}
    unknown = set(files) - set(LANG_ORDER)
    if unknown:
        sys.exit(f"langue non déclarée dans LANG_ORDER : {sorted(unknown)}")
    per_cat = {c: [] for c in CATEGORIES}       # (lang, entry)
    stats = {}
    dropped = []
    for lang in LANG_ORDER:
        if lang not in files:
            continue
        for cat, words in parse(files[lang]).items():
            for w in words:
                force = w.startswith("!")
                if force:
                    w = w[1:].strip()
                tag_only = w.startswith("#")
                body = w[1:].strip() if tag_only else w
                variants = umlaut_variants(body) if lang == "de" else [body]
                for v in variants:
                    f = fold(v)
                    if not f:
                        dropped.append((lang, cat, w, "vide")); continue
                    parts = f.split(" ")
                    spaceless = bool(SPACELESS.search(f))
                    if not tag_only and not force:
                        if len(parts) == 1 and f in block:
                            dropped.append((lang, cat, w, "blocklist")); continue
                        if spaceless and len(f.replace(" ", "")) < 2:
                            dropped.append((lang, cat, w, "trop court")); continue
                        if len(parts) == 1 and f.isascii() and len(f) < 3:
                            dropped.append((lang, cat, w, "trop court")); continue
                    per_cat[cat].append((lang, ("#" if tag_only else "") + v, f, tag_only))

    # mots seuls présents dans 3 catégories ou plus : trop vagues
    where = {}
    for cat, items in per_cat.items():
        for lang, e, f, tag_only in items:
            if not tag_only and " " not in f:
                where.setdefault(f, set()).add(cat)
    vague = {f for f, cs in where.items() if len(cs) >= 3}
    for f in sorted(vague):
        dropped.append(("*", ",".join(sorted(where[f])), f, "3+ catégories"))

    final = {}
    for cat in CATEGORIES:
        seen = set()
        out = []
        for lang, e, f, tag_only in per_cat[cat]:
            if not tag_only and f in vague:
                continue
            key = ("#" if tag_only else "") + f
            if key in seen or (tag_only and f in seen):
                continue
            seen.add(key)
            out.append(e)
            stats.setdefault(lang, {}).setdefault(cat, 0)
            stats[lang][cat] += 1
        final[cat] = out

    kt = render(final)
    if check:
        current = open(OUT, encoding="utf-8").read() if os.path.exists(OUT) else ""
        report(stats, dropped, final, verbose=False)
        sys.exit(0 if current == kt else 1)
    with open(OUT, "w", encoding="utf-8") as fh:
        fh.write(kt)
    report(stats, dropped, final, verbose="-v" in sys.argv)


def chunks(entries):
    cur, size, out = [], 0, []
    for e in entries:
        b = len(e.encode("utf-8")) + 1
        if size + b > CHUNK_BYTES and cur:
            out.append(cur); cur, size = [], 0
        cur.append(e); size += b
    if cur:
        out.append(cur)
    return out


def render(final):
    lines = [
        "package app.nutkin.core",
        "",
        "// FICHIER GÉNÉRÉ par tools/keywords/gen.py à partir de tools/keywords/lang/*.txt : ne pas modifier à la main.",
        "",
        "/** Vocabulaire du tri automatique, une entrée par ligne (« #mot » : hashtag seulement). Découpé en blocs de moins de 64 Ko (limite JVM). */",
        "internal object Keywords {",
        "    val chunks: Map<String, List<String>> = linkedMapOf(",
    ]
    for cat in CATEGORIES:
        lines.append(f'        "{cat}" to listOf(')
        for ch in chunks(final[cat]):
            body = "\n".join(e.replace("$", "${'$'}") for e in ch)
            lines.append('            """')
            lines.append(body)
            lines.append('""",')
        lines.append("        ),")
    lines.append("    )")
    lines.append("}")
    return "\n".join(lines) + "\n"


def report(stats, dropped, final, verbose):
    langs = [l for l in LANG_ORDER if l in stats]
    print("cat".ljust(13) + "".join(l.rjust(7) for l in langs) + "  total")
    for cat in CATEGORIES:
        print(cat.ljust(13) + "".join(str(stats[l].get(cat, 0)).rjust(7) for l in langs) + str(len(final[cat])).rjust(7))
    print("total".ljust(13) + "".join(str(sum(stats[l].values())).rjust(7) for l in langs) + str(sum(len(v) for v in final.values())).rjust(7))
    print(f"retirés : {len(dropped)}")
    if verbose:
        for d in dropped:
            print("  ", *d)


if __name__ == "__main__":
    main()
