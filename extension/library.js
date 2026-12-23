const N = globalThis.Nutkin;
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);
const make = (tag, props, ...children) => { const e = Object.assign(document.createElement(tag), props); e.append(...children); return e; };
let saves = [], playlists = [], chosen = "";

$("search").placeholder = N.tr("Rechercher une vidéo, un lieu, une note…", "Search a video, a place, a note…");
$("out").textContent = N.tr("Déconnecter", "Disconnect");
$("title").textContent = N.tr("Retrouve tout, partout", "Find everything, everywhere");
$("why").textContent = N.tr("Connecte Google Drive : ce que tu gardes sur ton téléphone arrive ici, et l'inverse.", "Connect Google Drive: what you save on your phone shows up here, and the other way round.");
$("connect").textContent = N.tr("Connecter Google Drive", "Connect Google Drive");
$("same").textContent = N.tr("Choisis le même compte Google que sur ton téléphone. Nutkin ne voit que son dossier caché.", "Pick the same Google account as on your phone. Nutkin only sees its hidden folder.");

function card(s) {
  const safe = /^https?:/i.test(s.url);
  const playlist = playlists.find((p) => p.uid === s.collection_uid);
  const blank = () => make("div", { className: "blank", textContent: playlist?.emoji || "📌" });
  const image = /^https?:/i.test(s.thumbnail_url || "")
    ? make("img", { src: s.thumbnail_url, alt: "", loading: "lazy", referrerPolicy: "no-referrer" })
    : blank();
  image.onerror = () => image.replaceWith(blank());
  const remove = make("button", { className: "remove", textContent: "✕", title: N.tr("Supprimer", "Delete") });
  remove.setAttribute("aria-label", N.tr("Supprimer", "Delete"));
  remove.onclick = async () => {
    if (!confirm(N.tr("Supprimer cette trouvaille partout ?", "Delete this find everywhere?"))) return;
    try { await N.remove(s.uid); saves = saves.filter((x) => x.uid !== s.uid); draw(); } catch (e) { say(e.message); }
  };
  const details = [s.platform, playlist && `${playlist.emoji} ${playlist.name}`, s.place_name && "📍 " + s.place_name].filter(Boolean).join(" · ");
  const link = make("a", { textContent: s.title || s.url });
  if (safe) Object.assign(link, { href: s.url, target: "_blank", rel: "noreferrer" });
  return make("article", { className: "card" }, image,
    make("div", { className: "body" }, link, make("div", { className: "muted", textContent: details }),
      ...(s.note ? [make("div", { textContent: s.note })] : [])), remove);
}

function chips() {
  const list = [["", N.tr("Tout", "All")], ...playlists.filter((p) => p.uid !== "default-inbox").map((p) => [p.uid, `${p.emoji} ${p.name}`]), ["default-inbox", N.tr("📥 En vrac", "📥 Unsorted")]];
  $("chips").replaceChildren(...list.map(([uid, label]) => {
    const chip = make("button", { textContent: label });
    chip.setAttribute("aria-pressed", String(uid === chosen));
    chip.onclick = () => { chosen = uid; chips(); draw(); };
    return chip;
  }));
}

function draw() {
  const words = $("search").value.trim().toLowerCase();
  const list = saves.filter((s) =>
    (!chosen || (s.collection_uid || "default-inbox") === chosen) &&
    (!words || [s.title, s.author, s.note, s.place_name, s.url].join(" ").toLowerCase().includes(words)));
  $("grid").replaceChildren(...list.slice(0, 600).map(card));
  $("empty").classList.toggle("hidden", list.length > 0);
  say(saves.length === 0 ? N.tr("Rien pour l'instant. Range une page avec l'icône Nutkin ou un clic droit.", "Nothing yet. Save a page with the Nutkin icon or a right-click.")
    : list.length === 0 ? N.tr("Aucun résultat.", "No results.") : "");
}

async function show() {
  say("");
  const session = await N.connected();
  $("main").classList.toggle("hidden", !session);
  $("out").classList.toggle("hidden", !session);
  $("login").classList.toggle("hidden", !!session);
  $("who").textContent = session?.email || "";
  if (!session) return;
  say(N.tr("Chargement…", "Loading…"));
  try {
    ({ playlists, saves } = await N.library());
    chips();
    draw();
  } catch (e) { say(e.message); if (e.status === 401) $("login").classList.remove("hidden"); }
}

$("search").oninput = draw;
$("connect").onclick = async () => {
  $("connect").disabled = true;
  try { await N.connect(); await show(); } catch (e) { say(e.message); }
  $("connect").disabled = false;
};
$("out").onclick = async () => { await N.disconnect(); saves = []; chosen = ""; $("grid").replaceChildren(); show(); };
show();
