const N = globalThis.Nutkin;
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);
let page = null;

$("library").textContent = N.tr("Ma bibliothèque", "My library");
$("library").onclick = () => N.api.tabs.create({ url: N.api.runtime.getURL("library.html") });
$("go").textContent = N.tr("Ranger", "Save");
$("note").placeholder = N.tr("Une note pour toi (facultatif)", "A note for yourself (optional)");

/** Titre, description et image de la page ouverte, lus seulement quand on ouvre l'extension. */
async function read(tab) {
  const fallback = { url: tab?.url || "", title: tab?.title || "" };
  try {
    const [r] = await N.api.scripting.executeScript({
      target: { tabId: tab.id },
      func: () => {
        const meta = (name) => document.querySelector(`meta[property="${name}"],meta[name="${name}"]`)?.content || "";
        return { title: meta("og:title"), description: meta("og:description") || meta("description"), image: meta("og:image"), author: meta("author") };
      },
    });
    const m = r.result || {};
    return { ...fallback, ...m, title: m.title || fallback.title };
  } catch {
    return fallback;
  }
}

async function show() {
  say("");
  const s = await N.session().catch((e) => { say(e.message); return null; });
  $("save").classList.toggle("hidden", !s);
  $("library").classList.toggle("hidden", !s);
  if (!s) return showLogin($("login"), say, show);
  $("login").classList.add("hidden");
  const [tab] = await N.api.tabs.query({ active: true, currentWindow: true });
  page = await read(tab);
  $("page").textContent = page.title || page.url;
  try {
    const list = await N.playlists();
    const options = list.filter((p) => p.uid !== "default-inbox").map((p) => new Option(`${p.emoji} ${p.name}`, p.uid));
    $("playlist").replaceChildren(new Option(N.tr("📥 En vrac", "📥 Unsorted"), "default-inbox"), ...options);
    const { playlist } = await N.api.storage.local.get("playlist");
    if (playlist && list.some((p) => p.uid === playlist)) $("playlist").value = playlist;
  } catch (e) { say(e.message); }
}

$("go").onclick = async () => {
  $("go").disabled = true;
  try {
    const playlist = $("playlist").value;
    await N.api.storage.local.set({ playlist });
    const result = await N.save({ ...page, note: $("note").value.trim(), playlist: playlist === "default-inbox" ? null : playlist });
    say(result === "duplicate" ? N.tr("Déjà gardée : mise à jour.", "Already saved: updated.") : N.tr("Rangé ✓", "Saved ✓"));
  } catch (e) { say(e.message); }
  $("go").disabled = false;
};
show();
