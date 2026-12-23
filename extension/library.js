const N = globalThis.Nutkin;
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);
const make = (tag, props, ...children) => { const e = Object.assign(document.createElement(tag), props); e.append(...children); return e; };
let saves = [], playlists = [];

$("search").placeholder = N.tr("Rechercher…", "Search…");
$("out").textContent = N.tr("Se déconnecter", "Sign out");
$("delete").textContent = N.tr("Supprimer mon compte", "Delete my account");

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
  const s = await N.session().catch((e) => { say(e.message); return null; });
  $("main").classList.toggle("hidden", !s);
  $("who").textContent = s?.email || "";
  if (!s) return showLogin($("login"), say, show);
  $("login").classList.add("hidden");
  try {
    [playlists, saves] = await Promise.all([N.playlists(), N.saves()]);
    const options = playlists.filter((p) => p.uid !== "default-inbox").map((p) => new Option(`${p.emoji} ${p.name}`, p.uid));
    $("playlist").replaceChildren(new Option(N.tr("Toutes les playlists", "All playlists"), ""), ...options, new Option(N.tr("📥 En vrac", "📥 Unsorted"), "default-inbox"));
    draw();
  } catch (e) { say(e.message); }
}

$("search").oninput = draw;
$("playlist").onchange = draw;
$("out").onclick = async () => { await N.signOut(); saves = []; $("grid").replaceChildren(); show(); };
$("delete").onclick = async () => {
  if (!confirm(N.tr("Supprimer ton compte et tout ce qui est synchronisé ? Impossible de revenir en arrière.", "Delete your account and everything synced? This can't be undone."))) return;
  try { await N.deleteAccount(); saves = []; $("grid").replaceChildren(); show(); } catch (e) { say(e.message); }
};
show();
