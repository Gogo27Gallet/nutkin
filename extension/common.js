// Le compte et la bibliothèque, vus de l'ordinateur : mêmes tables que les apps (docs/supabase/schema.sql).
(() => {
  const api = globalThis.browser ?? globalThis.chrome;
  const { url: BASE, key: KEY } = globalThis.NUTKIN;
  const fr = (globalThis.navigator?.language || "fr").toLowerCase().startsWith("fr");
  const tr = (a, b) => (fr ? a : b);

  class CloudError extends Error {
    constructor(message, status) { super(message); this.status = status; }
  }

  async function call(method, path, { body, token, prefer } = {}) {
    let r;
    try {
      r = await fetch(BASE + path, {
        method,
        headers: {
          apikey: KEY, "Content-Type": "application/json",
          ...(token ? { Authorization: "Bearer " + token } : {}), ...(prefer ? { Prefer: prefer } : {}),
        },
        body: body ? JSON.stringify(body) : undefined,
      });
    } catch {
      throw new CloudError(tr("Serveur injoignable. Vérifie ta connexion.", "Can't reach the server. Check your connection."), 0);
    }
    const text = await r.text();
    const json = text ? JSON.parse(text) : null;
    if (!r.ok) {
      const message = r.status === 429 ? tr("Trop d'essais : attends quelques minutes.", "Too many tries: wait a few minutes.")
        : json?.msg || json?.error_description || json?.message || tr("Erreur ", "Error ") + r.status;
      throw new CloudError(message, r.status);
    }
    return json;
  }

  // ---------- session ----------

  async function keep(j, email) {
    const session = {
      access: j.access_token, refresh: j.refresh_token, expiresAt: Date.now() + (j.expires_in || 3600) * 1000,
      userId: j.user?.id, email: j.user?.email || email || "",
    };
    await api.storage.local.set({ session });
    return session;
  }

  async function session() {
    const { session: s } = await api.storage.local.get("session");
    if (!s) return null;
    if (Date.now() < s.expiresAt - 60000) return s;
    try {
      return await keep(await call("POST", "/auth/v1/token?grant_type=refresh_token", { body: { refresh_token: s.refresh } }), s.email);
    } catch (e) {
      if ([400, 401, 403].includes(e.status)) { await signOut(); return null; }
      throw e;
    }
  }

  const signOut = () => api.storage.local.remove(["session", "playlist"]);

  async function providers() {
    const j = await call("GET", "/auth/v1/settings");
    return Object.entries(j.external || {}).filter(([, on]) => on === true).map(([name]) => name);
  }

  const sendCode = (email) => call("POST", "/auth/v1/otp", { body: { email, create_user: true } });

  async function verify(email, code) {
    return keep(await call("POST", "/auth/v1/verify", { body: { type: "email", email, token: code } }), email);
  }

  const base64url = (bytes) => btoa(String.fromCharCode(...bytes)).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");

  /** Google ou Apple : la fenêtre de connexion du navigateur, avec PKCE. */
  async function signInWith(provider) {
    const verifier = base64url(crypto.getRandomValues(new Uint8Array(48)));
    const challenge = base64url(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier))));
    const redirect = api.identity.getRedirectURL();
    const url = BASE + "/auth/v1/authorize?" + new URLSearchParams({
      provider, redirect_to: redirect, code_challenge: challenge, code_challenge_method: "s256",
    });
    let back;
    try { back = await api.identity.launchWebAuthFlow({ url, interactive: true }); }
    catch { throw new CloudError(tr("Connexion annulée. Si la fenêtre affiche une erreur, ajoute cette adresse dans Supabase : ", "Sign-in cancelled. If the window shows an error, add this address in Supabase: ") + redirect, 0); }
    const params = new URL(back).searchParams;
    const code = params.get("code");
    if (!code) throw new CloudError(params.get("error_description") || tr("Connexion impossible", "Couldn't sign in"), 0);
    return keep(await call("POST", "/auth/v1/token?grant_type=pkce", { body: { auth_code: code, code_verifier: verifier } }));
  }

  async function deleteAccount() {
    const s = await session();
    await call("POST", "/rest/v1/rpc/delete_account", { body: {}, token: s.access });
    await signOut();
  }

  // ---------- bibliothèque ----------

  async function authed() {
    const s = await session();
    if (!s) throw new CloudError(tr("Connecte-toi d'abord.", "Sign in first."), 401);
    return s;
  }

  async function all(table, query) {
    const s = await authed();
    const out = [];
    for (let offset = 0; ; offset += 1000) {
      const page = await call("GET", `/rest/v1/${table}?${query}&limit=1000&offset=${offset}`, { token: s.access });
      out.push(...page);
      if (page.length < 1000) return out;
    }
  }

  const playlists = () => all("collections", "select=uid,name,emoji,position&deleted_at=is.null&order=position.asc");
  const saves = () => all("saves", "select=uid,url,platform,title,author,thumbnail_url,note,collection_uid,place_name,created_at&deleted_at=is.null&order=created_at.desc");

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
    if (!/^https?:/i.test(url || "")) throw new CloudError(tr("Cette page ne peut pas être gardée.", "This page can't be saved."), 0);
    const s = await authed();
    const link = normalize(url);
    const now = Date.now();
    const found = await call("GET", `/rest/v1/saves?select=uid&deleted_at=is.null&url=eq.${encodeURIComponent(link)}`, { token: s.access });
    if (found.length) {
      const change = { updated_at: now, ...(playlist ? { collection_uid: playlist } : {}), ...(note ? { note } : {}) };
      await call("PATCH", `/rest/v1/saves?uid=eq.${encodeURIComponent(found[0].uid)}`, { token: s.access, body: change, prefer: "return=minimal" });
      return "duplicate";
    }
    const row = {
      user_id: s.userId, uid: crypto.randomUUID(), url: link, platform: platform(link),
      title: title.slice(0, 140), caption: description.slice(0, 2000), author: author.slice(0, 80), note: note.slice(0, 2000),
      thumbnail_url: /^https?:/i.test(image || "") ? image : null, collection_uid: playlist || null,
      meta_status: "PENDING", created_at: now, updated_at: now,
    };
    await call("POST", "/rest/v1/saves?on_conflict=user_id,uid", { token: s.access, body: [row], prefer: "resolution=merge-duplicates,return=minimal" });
    return "added";
  }

  /** Suppression douce : les apps la reçoivent à leur prochaine synchro. */
  async function remove(uid) {
    const s = await authed();
    const now = Date.now();
    await call("PATCH", `/rest/v1/saves?uid=eq.${encodeURIComponent(uid)}`, { token: s.access, body: { deleted_at: now, updated_at: now }, prefer: "return=minimal" });
  }

  globalThis.Nutkin = { api, tr, session, signOut, providers, sendCode, verify, signInWith, deleteAccount, playlists, saves, save, remove, normalize, platform };
})();
