const N = globalThis.Nutkin;
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);
let page = null;

$("library").textContent = N.tr("Ma bibliothèque", "My library");
$("library").onclick = () => N.api.tabs.create({ url: N.api.runtime.getURL("library.html") });
$("go").textContent = N.tr("Ranger", "Save");
$("note").placeholder = N.tr("Une note pour toi (facultatif)", "A note for yourself (optional)");
$("why").textContent = N.tr("Nutkin range tes trouvailles dans ton Google Drive, le même que sur ton téléphone.", "Nutkin keeps your finds in your Google Drive, the same one as on your phone.");
// la fenêtre de Google fermerait cette petite fenêtre : la connexion se fait dans un onglet
$("connect").textContent = N.tr("Connecter Google Drive", "Connect Google Drive");
$("connect").onclick = $("library").onclick;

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
  const session = await N.connected();
  $("save").classList.toggle("hidden", !session);
  $("library").classList.toggle("hidden", !session);
  $("login").classList.toggle("hidden", !!session);
  if (!session) return;
  const [tab] = await N.api.tabs.query({ active: true, currentWindow: true });
  page = await read(tab);
  $("page").textContent = page.title || page.url;
  if (/^https?:/i.test(page.image || "")) {
    $("thumb").onerror = () => $("thumb").classList.add("hidden");
    $("thumb").src = page.image;
    $("thumb").classList.remove("hidden");
  }
  const inbox = new Option(N.tr("📥 En vrac", "📥 Unsorted"), "default-inbox");
  $("playlist").replaceChildren(inbox);
  try {
    const { playlists } = await N.library();
    $("playlist").replaceChildren(inbox, ...playlists.filter((p) => p.uid !== "default-inbox").map((p) => new Option(`${p.emoji} ${p.name}`, p.uid)));
    const { playlist } = await N.api.storage.local.get("playlist");
    if (playlist && playlists.some((p) => p.uid === playlist)) $("playlist").value = playlist;
  } catch (e) { say(e.message); if (e.status === 401) $("login").classList.remove("hidden"); }
}

$("go").onclick = async () => {
  $("go").disabled = true;
  say(N.tr("Envoi…", "Saving…"));
  try {
    const playlist = $("playlist").value;
    await N.api.storage.local.set({ playlist });
    const result = await N.save({ ...page, note: $("note").value.trim(), playlist: playlist === "default-inbox" ? null : playlist });
    say(result === "duplicate" ? N.tr("Déjà gardée : mise à jour.", "Already saved: updated.") : N.tr("Rangé ✓", "Saved ✓"));
  } catch (e) { say(e.message); }
  $("go").disabled = false;
};
show();
