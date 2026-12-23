// La bibliothèque vue de l'ordinateur : les fichiers de synchro du Google Drive de la personne.
// Même format que les apps : { app: "nutkin", version: 1, collections: [...], saves: [...] }.
(() => {
  const api = globalThis.browser ?? globalThis.chrome;
  const CONFIG = globalThis.NUTKIN;
  const SCOPE = "https://www.googleapis.com/auth/drive.appdata";
  const fr = (globalThis.navigator?.language || "fr").toLowerCase().startsWith("fr");
  const tr = (a, b) => (fr ? a : b);

  class DriveError extends Error {
    constructor(message, status) { super(message); this.status = status; }
  }
  const reconnect = () => new DriveError(tr("Reconnecte Google Drive.", "Reconnect Google Drive."), 401);

  // ---------- connexion ----------

  /** Jeton Google d'une heure. Silencieux : sans fenêtre, si la personne est toujours connectée à Google. */
  async function authorize(interactive) {
    const { drive } = await api.storage.local.get("drive");
    const params = { client_id: CONFIG.clientId, redirect_uri: api.identity.getRedirectURL(), response_type: "token", scope: SCOPE };
    if (!interactive) { params.prompt = "none"; if (drive?.email) params.login_hint = drive.email; }
    let back;
    try { back = await api.identity.launchWebAuthFlow({ url: CONFIG.auth + "?" + new URLSearchParams(params), interactive }); }
    catch {
      if (!interactive) throw reconnect();
      throw new DriveError(tr("Connexion annulée. Si Google affiche une erreur, ajoute cette adresse au client Web dans Google Cloud : ", "Sign-in cancelled. If Google shows an error, add this address to the Web client in Google Cloud: ") + params.redirect_uri, 0);
    }
    const answer = new URLSearchParams(new URL(back).hash.slice(1));
    const token = answer.get("access_token");
    if (!token) throw interactive ? new DriveError(tr("Google Drive n'a pas été connecté.", "Google Drive wasn't connected."), 0) : reconnect();
    const next = { token, expiresAt: Date.now() + Number(answer.get("expires_in") || 3600) * 1000, email: drive?.email || "" };
    await api.storage.local.set({ drive: next });
    return next;
  }

  async function connect() {
    const session = await authorize(true);
    try {
      const about = await call("GET", "/drive/v3/about?fields=user(emailAddress)", { token: session.token });
      session.email = JSON.parse(about).user?.emailAddress || "";
      await api.storage.local.set({ drive: session });
    } catch { /* l'adresse n'est qu'un confort */ }
    return session;
  }

  const connected = async () => (await api.storage.local.get("drive")).drive ?? null;
  const disconnect = () => api.storage.local.remove(["drive", "playlist"]);

  async function token() {
    const session = await connected();
    if (!session) throw reconnect();
    if (Date.now() < session.expiresAt - 60000) return session.token;
    return (await authorize(false)).token;
  }

  async function call(method, path, { token: t, body, type } = {}) {
    const bearer = t ?? (await token());
    let r;
    try {
      r = await fetch(CONFIG.drive + path, { method, headers: { Authorization: "Bearer " + bearer, ...(type ? { "Content-Type": type } : {}) }, body });
    } catch {
      throw new DriveError(tr("Google Drive injoignable. Vérifie ta connexion.", "Can't reach Google Drive. Check your connection."), 0);
    }
    if (r.status === 401) { await api.storage.local.set({ drive: { ...(await connected()), expiresAt: 0 } }); throw reconnect(); }
    if (!r.ok) throw new DriveError(tr("Google Drive a refusé : erreur ", "Google Drive refused: error ") + r.status, r.status);
    return r.text();
  }

  // ---------- fichiers ----------

  async function deviceName() {
    let { device } = await api.storage.local.get("device");
    if (!device) { device = crypto.randomUUID(); await api.storage.local.set({ device }); }
    return `nutkin-sync-web-${device}.json`;
  }

  /** La plus récente gagne ; à égalité, la suppression. */
  function absorb(into, rows) {
    for (const row of rows || []) {
      if (!row?.uid) continue;
      const old = into.get(row.uid);
      if (!old || row.updated_at > old.updated_at || (row.updated_at === old.updated_at && row.deleted_at && !old.deleted_at)) into.set(row.uid, row);
    }
  }

  /** Tous les appareils réunis, et l'identifiant de notre fichier. */
  async function read() {
    const name = await deviceName();
    const list = JSON.parse(await call("GET", "/drive/v3/files?spaces=appDataFolder&pageSize=100&fields=files(id,name)"));
    const doc = { collections: new Map(), saves: new Map(), name, mine: null, devices: [] };
    for (const file of list.files.filter((f) => f.name.startsWith("nutkin-sync-"))) {
      const text = await call("GET", `/drive/v3/files/${file.id}?alt=media`);
      let json = null;
      try { json = JSON.parse(text); } catch { /* fichier abîmé : ignoré */ }
      if (json?.app === "nutkin") {
        absorb(doc.collections, json.collections);
        absorb(doc.saves, json.saves);
        // « nutkin-sync-<android|ios|web>-… » : qui a écrit dans ce Drive, et combien
        doc.devices.push({ kind: file.name.split("-")[2], count: (json.saves || []).filter((r) => !r.deleted_at).length, mine: file.name === name });
      }
      if (file.name === name) doc.mine = file.id;
    }
    return doc;
  }

  async function write(doc) {
    const text = JSON.stringify({ app: "nutkin", version: 1, collections: [...doc.collections.values()], saves: [...doc.saves.values()] });
    if (doc.mine) return void (await call("PATCH", `/upload/drive/v3/files/${doc.mine}?uploadType=media`, { body: text, type: "application/json" }));
    const boundary = "nutkin-" + crypto.randomUUID();
    const meta = JSON.stringify({ name: doc.name, parents: ["appDataFolder"] });
    const body = `--${boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n${meta}\r\n--${boundary}\r\nContent-Type: application/json\r\n\r\n${text}\r\n--${boundary}--`;
    await call("POST", "/upload/drive/v3/files?uploadType=multipart", { body, type: "multipart/related; boundary=" + boundary });
  }

  // ---------- bibliothèque ----------

  const alive = (map) => [...map.values()].filter((r) => !r.deleted_at);

  async function library() {
    const doc = await read();
    return {
      devices: doc.devices,
      playlists: alive(doc.collections).sort((a, b) => a.position - b.position),
      saves: alive(doc.saves).sort((a, b) => b.created_at - a.created_at),
    };
  }

  const PLATFORMS = [
    ["TikTok", ["tiktok.com"]], ["Instagram", ["instagram.com", "instagr.am"]], ["YouTube", ["youtube.com", "youtu.be"]],
    ["Pinterest", ["pinterest.com", "pinterest.fr", "pinterest.co.uk", "pin.it"]], ["Reddit", ["reddit.com", "redd.it"]],
    ["X", ["x.com", "twitter.com"]], ["Facebook", ["facebook.com", "fb.watch"]], ["Snapchat", ["snapchat.com"]],
    ["Threads", ["threads.net", "threads.com"]], ["LinkedIn", ["linkedin.com"]],
  ];

  function platform(url) {
    let host = "";
    try { host = new URL(url).hostname.replace(/^www\./, ""); } catch { return "Web"; }
    return PLATFORMS.find(([, list]) => list.some((d) => host === d || host.endsWith("." + d)))?.[0] ?? "Web";
  }

  /** Comme les apps : sans les paramètres de suivi, pour ne garder un contenu qu'une fois. */
  function normalize(url) {
    const u = new URL(url);
    u.hash = "";
    if (["TikTok", "Instagram"].includes(platform(url))) u.search = "";
    else {
      const noise = ["si", "feature", "fbclid", "gclid", "igsh", "igshid", "pp", "share_id", "mibextid", "ref_src", "ref_url"];
      for (const name of [...u.searchParams.keys()]) if (noise.includes(name) || name.startsWith("utm_")) u.searchParams.delete(name);
    }
    return u.toString().replace(/\/+$/, "");
  }

  /** Range une page ou un lien. Rend « added » ou « duplicate ». */
  async function save({ url, title = "", description = "", image = null, author = "", note = "", playlist = null }) {
    if (!/^https?:/i.test(url || "")) throw new DriveError(tr("Cette page ne peut pas être gardée.", "This page can't be saved."), 0);
    const link = normalize(url);
    const doc = await read();
    const now = Date.now();
    const found = alive(doc.saves).find((r) => r.url === link);
    if (found) {
      doc.saves.set(found.uid, { ...found, updated_at: Math.max(now, found.updated_at + 1), ...(playlist ? { collection_uid: playlist } : {}), ...(note ? { note } : {}) });
    } else {
      const uid = crypto.randomUUID();
      doc.saves.set(uid, {
        uid, url: link, platform: platform(link), title: title.slice(0, 140), caption: description.slice(0, 2000),
        author: author.slice(0, 80), note: note.slice(0, 2000), thumbnail_url: /^https?:/i.test(image || "") ? image : null,
        collection_uid: playlist || null, place_name: "", place_address: "", lat: null, lon: null, places: [],
        favorite: false, done: false, meta_status: "PENDING", created_at: now, updated_at: now, synced_at: 0, deleted_at: null,
      });
    }
    await write(doc);
    return found ? "duplicate" : "added";
  }

  /** Suppression douce : les apps la reçoivent à leur prochaine synchro. */
  async function remove(uid) {
    const doc = await read();
    const row = doc.saves.get(uid);
    if (!row) return;
    const at = Math.max(Date.now(), row.updated_at + 1);
    doc.saves.set(uid, { ...row, deleted_at: at, updated_at: at });
    await write(doc);
  }

  globalThis.Nutkin = { api, tr, connect, connected, disconnect, library, save, remove, normalize, platform };
})();
