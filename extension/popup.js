const { url: BASE, anonKey: KEY } = self.NUTKIN || {};
const $ = (id) => document.getElementById(id);
const say = (t) => ($("msg").textContent = t);

const store = {
  get: (k) => new Promise((r) => chrome.storage.local.get(k, (v) => r(v[k]))),
  set: (k, v) => new Promise((r) => chrome.storage.local.set({ [k]: v }, r)),
};

async function auth(path, body) {
  const r = await fetch(BASE + "/auth/v1" + path, { method: "POST", headers: { apikey: KEY, "Content-Type": "application/json" }, body: JSON.stringify(body) });
  const j = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(j.msg || j.error_description || "Erreur " + r.status);
  return j;
}

async function session() {
  let s = await store.get("session");
  if (!s) return null;
  if (Date.now() > s.expiresAt - 60000) {
    const j = await auth("/token?grant_type=refresh_token", { refresh_token: s.refresh_token });
    s = { ...s, access_token: j.access_token, refresh_token: j.refresh_token, expiresAt: Date.now() + j.expires_in * 1000 };
    await store.set("session", s);
  }
  return s;
}

async function rest(s, method, path, body, prefer) {
  const r = await fetch(BASE + "/rest/v1/" + path, {
    method,
    headers: { apikey: KEY, Authorization: "Bearer " + s.access_token, "Content-Type": "application/json", ...(prefer ? { Prefer: prefer } : {}) },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!r.ok) throw new Error("Erreur " + r.status);
  return method === "GET" ? r.json() : null;
}

async function show() {
  const s = await session().catch(() => null);
  $("login").classList.toggle("hidden", !!s);
  $("save").classList.toggle("hidden", !s);
  if (!s) return;
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  $("page").textContent = tab?.title || tab?.url || "";
  const cols = await rest(s, "GET", "collections?select=uid,name,emoji,position&deleted_at=is.null&order=position.asc");
  $("playlist").innerHTML = cols.map((c) => `<option value="${c.uid}">${c.emoji} ${c.name}</option>`).join("");
}

$("send").onclick = async () => {
  try {
    await auth("/otp", { email: $("email").value.trim(), create_user: true });
    $("code").classList.remove("hidden"); $("verify").classList.remove("hidden"); say("Code envoyé. Regarde tes mails.");
  } catch (e) { say(e.message); }
};
$("verify").onclick = async () => {
  try {
    const j = await auth("/verify", { type: "email", email: $("email").value.trim(), token: $("code").value.trim() });
    await store.set("session", { access_token: j.access_token, refresh_token: j.refresh_token, expiresAt: Date.now() + j.expires_in * 1000, userId: j.user.id });
    say(""); show();
  } catch (e) { say("Code incorrect ou expiré"); }
};
$("go").onclick = async () => {
  try {
    const s = await session();
    const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
    const now = Date.now();
    const row = { user_id: s.userId, uid: crypto.randomUUID(), url: tab.url, platform: "Web", title: tab.title || "", collection_uid: $("playlist").value, meta_status: "PENDING", created_at: now, updated_at: now };
    await rest(s, "POST", "saves?on_conflict=user_id,uid", [row], "resolution=merge-duplicates,return=minimal");
    say("Rangé.");
  } catch (e) { say(e.message); }
};
show();
