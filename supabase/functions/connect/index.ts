// Edge Function Supabase : échange le code de connexion Pinterest / TikTok contre un jeton d'accès.
// Les secrets des applications ne doivent JAMAIS être dans l'APK : ils vivent ici, côté serveur.
//
// Déploiement (une fois) :
//   supabase functions deploy connect --no-verify-jwt
//   supabase secrets set PINTEREST_CLIENT_ID=... PINTEREST_CLIENT_SECRET=...
//   supabase secrets set TIKTOK_CLIENT_KEY=... TIKTOK_CLIENT_SECRET=...
//   supabase secrets set CONNECT_REDIRECT=https://nutkin-login.netlify.app/connect/
//
// Corps (POST JSON) : { provider: "pinterest" | "tiktok", action: "exchange" | "refresh", code?, refresh_token? }
// Réponse : la réponse du réseau telle quelle (access_token, refresh_token, expires_in…), ou { error }.
const CORS = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
};
const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, "Content-Type": "application/json" } });
const env = (k: string) => Deno.env.get(k) ?? "";

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: CORS });
  if (req.method !== "POST") return json({ error: "method" }, 405);
  let b: any;
  try { b = await req.json(); } catch { return json({ error: "body" }, 400); }
  const redirect = env("CONNECT_REDIRECT") || "https://nutkin-login.netlify.app/connect/";
  const action = b.action === "refresh" ? "refresh" : "exchange";
  if (action === "exchange" && typeof b.code !== "string") return json({ error: "code" }, 400);
  if (action === "refresh" && typeof b.refresh_token !== "string") return json({ error: "refresh_token" }, 400);

  if (b.provider === "pinterest") {
    const form = new URLSearchParams(action === "exchange"
      ? { grant_type: "authorization_code", code: b.code, redirect_uri: redirect }
      : { grant_type: "refresh_token", refresh_token: b.refresh_token });
    const r = await fetch("https://api.pinterest.com/v5/oauth/token", {
      method: "POST",
      headers: {
        Authorization: "Basic " + btoa(`${env("PINTEREST_CLIENT_ID")}:${env("PINTEREST_CLIENT_SECRET")}`),
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: form,
    });
    return json(await r.json().catch(() => ({ error: "pinterest" })), r.status);
  }

  if (b.provider === "tiktok") {
    const base = { client_key: env("TIKTOK_CLIENT_KEY"), client_secret: env("TIKTOK_CLIENT_SECRET") };
    const form = new URLSearchParams(action === "exchange"
      ? { ...base, grant_type: "authorization_code", code: b.code, redirect_uri: redirect }
      : { ...base, grant_type: "refresh_token", refresh_token: b.refresh_token });
    const r = await fetch("https://open.tiktokapis.com/v2/oauth/token/", {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: form,
    });
    return json(await r.json().catch(() => ({ error: "tiktok" })), r.status);
  }

  return json({ error: "provider" }, 400);
});
