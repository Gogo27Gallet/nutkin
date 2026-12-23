const N = globalThis.Nutkin;
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);
const make = (tag, props, ...children) => { const e = Object.assign(document.createElement(tag), props); e.append(...children); return e; };
let saves = [], playlists = [];

$("search").placeholder = N.tr("Rechercher…", "Search…");
$("out").textContent = N.tr("Déconnecter Google Drive", "Disconnect Google Drive");
$("why").textContent = N.tr("Nutkin range tes trouvailles dans ton Google Drive, le même que sur ton téléphone. Il ne voit rien d'autre.", "Nutkin keeps your finds in your Google Drive, the same one as on your phone. It sees nothing else.");
$("connect").textContent = N.tr("Connecter Google Drive", "Connect Google Drive");

function card(s) {
  const safe = /^https?:/i.test(s.url);
  const image = /^https?:/i.test(s.thumbnail_url || "")
    ? make("img", { src: s.thumbnail_url, alt: "", loading: "lazy", referrerPolicy: "no-referrer" })
    : make("div", { className: "blank" });
  image.onerror = () => image.replaceWith(make("div", { className: "blank" }));
  const playlist = playlists.find((p) => p.uid === s.collection_uid);
  const remove = make("button", { className: "plain", textContent: N.tr("Supprimer", "Delete") });
  remove.onclick = async () => {
    if (!confirm(N.tr("Supprimer cette trouvaille partout ?", "Delete this find everywhere?"))) return;
    try { await N.remove(s.uid); saves = saves.filter((x) => x.uid !== s.uid); draw(); } catch (e) { say(e.message); }
  };
  const details = [s.platform, playlist && `${playlist.emoji} ${playlist.name}`, s.place_name && "📍 " + s.place_name].filter(Boolean).join(" · ");
  const link = make("a", { textContent: s.title || s.url });
  if (safe) Object.assign(link, { href: s.url, target: "_blank", rel: "noreferrer" });
  return make("article", { className: "card" }, image,
    make("div", { className: "body" }, link, make("div", { className: "muted", textContent: details }),
      ...(s.note ? [make("div", { textContent: s.note })] : []), make("div", {}, remove)));
}

function draw() {
  const words = $("search").value.trim().toLowerCase();
  const chosen = $("playlist").value;
  const list = saves.filter((s) =>
    (!chosen || (s.collection_uid || "default-inbox") === chosen) &&
    (!words || [s.title, s.author, s.note, s.place_name, s.url].join(" ").toLowerCase().includes(words)));
  $("grid").replaceChildren(...list.slice(0, 600).map(card));
  say(saves.length === 0 ? N.tr("Rien pour l'instant. Range une page avec l'icône Nutkin ou un clic droit.", "Nothing yet. Save a page with the Nutkin icon or a right-click.")
    : list.length === 0 ? N.tr("Aucun résultat.", "No results.") : "");
}

async function show() {
  say("");
  const session = await N.connected();
  $("main").classList.toggle("hidden", !session);
  $("login").classList.toggle("hidden", !!session);
  $("who").textContent = session?.email || "";
  if (!session) return;
  say(N.tr("Chargement…", "Loading…"));
  try {
    ({ playlists, saves } = await N.library());
    const options = playlists.filter((p) => p.uid !== "default-inbox").map((p) => new Option(`${p.emoji} ${p.name}`, p.uid));
    $("playlist").replaceChildren(new Option(N.tr("Toutes les playlists", "All playlists"), ""), ...options, new Option(N.tr("📥 En vrac", "📥 Unsorted"), "default-inbox"));
    draw();
  } catch (e) { say(e.message); if (e.status === 401) $("login").classList.remove("hidden"); }
}

$("search").oninput = draw;
$("playlist").onchange = draw;
$("connect").onclick = async () => {
  $("connect").disabled = true;
  try { await N.connect(); await show(); } catch (e) { say(e.message); }
  $("connect").disabled = false;
};
$("out").onclick = async () => { await N.disconnect(); saves = []; $("grid").replaceChildren(); show(); };
show();
