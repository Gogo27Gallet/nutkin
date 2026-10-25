# Brancher Supabase (5 minutes)

Sans configuration, Nutkin reste **100 % local** (base Room sur le téléphone). Supabase ajoute la synchro entre appareils.

1. Crée un projet sur supabase.com (région UE conseillée).
2. SQL Editor → colle `docs/supabase/schema.sql` → Run.
3. Authentication → Providers → Email : active, **désactive « Confirm email » seulement si tu veux** ; la connexion se fait par code.
4. Authentication → Email Templates → **Magic Link** : remplace le lien par le code :
   `<h2>Ton code Nutkin</h2><p>{{ .Token }}</p>`
   (Un code à 6 chiffres marche sur mobile, extension et ordinateur, sans deep link.)
5. Project Settings → API : copie **Project URL** et **anon public key**.
6. Dans `local.properties` (jamais commité) :
   ```
   SUPABASE_URL=https://xxxx.supabase.co
   SUPABASE_ANON_KEY=eyJ...
   ```
   puis `./gradlew :app:assembleDebug`. L'app affiche alors « Synchroniser mes appareils » dans Profil.

La clé *anon* est publique par conception : la sécurité vient des règles RLS du schéma (chacun ne lit que ses lignes). N'utilise jamais la clé `service_role` dans une app.

## Contrat de synchro (identique partout)
- Tables `saves` et `collections`, clé `(user_id, uid)`, dates en ms, suppression douce (`deleted_at`).
- Lire : `GET /rest/v1/saves?synced_at=gt.<curseur>&order=synced_at.asc&limit=1000`
- Écrire : `POST /rest/v1/saves?on_conflict=user_id,uid` avec `Prefer: resolution=merge-duplicates`
- Supprimer : `PATCH /rest/v1/saves?uid=in.(...)` avec `{deleted_at, updated_at}`
- Conflits : la plus grande `updated_at` gagne ; une suppression gagne contre une modification plus ancienne.
- Auth : `POST /auth/v1/otp {email}` puis `POST /auth/v1/verify {type:"email", email, token}` → `access_token`, `refresh_token`.

## Partager une playlist par lien
Le schéma crée `playlist_shares` + la fonction `get_playlist_share(token)` (lecture publique d'un instantané, sans compte).
1. Héberge `web/p/index.html` (Netlify, Vercel, Cloudflare Pages ou Supabase Storage) et renseigne `SUPABASE_URL` / `ANON_KEY` en haut du fichier.
2. Dans `local.properties` : `SHARE_BASE_URL=https://ton-site.app/p` (par défaut `https://nutkin.app/p`).
3. Dans l'app : playlist → Partager → Lien public (connecté + synchro configurée). Sans serveur, « Envoyer la liste » (texte), Markdown et CSV marchent toujours.
