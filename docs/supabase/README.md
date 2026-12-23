# Compte et synchro par serveur (Supabase) : non utilisé

> Abandonné au profit de la sauvegarde dans le Drive de chacun (`docs/sauvegarde.md`). Supabase ne sert plus
> qu'à la liste d'attente du site. Ce qui suit sert seulement si on y revient un jour.

Sans compte, Nutkin reste **100 % local**. Avec un compte, Android, iPhone et l'extension partagent la même
bibliothèque. L'adresse du projet et sa clé **publique** sont déjà dans le code (`app/build.gradle.kts`,
`ios/Nutkin/Account.swift`, `extension/config.js`) : la sécurité vient des règles RLS du schéma.
**Jamais** de clé `sb_secret_…` / `service_role` dans le code ou le site.

## À faire dans le tableau de bord, une fois
1. Restaurer le projet s'il est en pause (l'offre gratuite met en pause après 7 jours sans activité).
   S'il a été recréé : changer l'adresse et la clé dans les trois fichiers ci-dessus et sur le site.
2. SQL Editor → coller `schema.sql` → Run (se relance sans risque).
3. Authentication → URL Configuration → Redirect URLs, ajouter :
   - `nutkin://auth`
   - `https://hkfoggiadbhonekpnnhflgjolcplinao.chromiumapp.org/`
   - `https://ea0cec2692368c3a351eea2fe5e621e9e8bca555.extensions.allizom.org/`
4. Google : Authentication → Providers → Google : identifiant client **Web** et son secret. Dans Google Cloud,
   ce client Web doit avoir l'URI de redirection `https://<projet>.supabase.co/auth/v1/callback`.
5. E-mail : brancher un SMTP à soi (Authentication → SMTP Settings). Sans lui, Supabase n'écrit qu'aux membres
   de l'équipe et le modèle du message n'est pas modifiable. Puis Email Templates → Magic Link :
   `<h2>Ton code Nutkin</h2><p>{{ .Token }}</p>`
6. Apple (compte Apple Developer nécessaire) : Services ID + clé, puis Providers → Apple. La clé secrète Apple
   expire au bout de 6 mois : la renouveler.

Les boutons Google et Apple apparaissent tout seuls dans les apps et l'extension dès que le fournisseur est
activé : pas besoin de reconstruire.

## Contrat de synchro (identique partout)
- Tables `saves` et `collections`, clé `(user_id, uid)`, dates en ms, suppression douce (`deleted_at`).
- Lire : `GET /rest/v1/saves?synced_at=gt.<curseur>&order=synced_at.asc&limit=1000`
- Écrire : `POST /rest/v1/saves?on_conflict=user_id,uid` avec `Prefer: resolution=merge-duplicates`
- Supprimer son compte : `POST /rest/v1/rpc/delete_account`

## Partager une playlist par lien (pas encore en ligne)
Héberger `web/p/index.html` avec l'adresse et la clé publique en haut du fichier, puis mettre
`SHARE_BASE_URL=https://ton-site/p` dans `local.properties`. Tant que ce réglage est vide, l'app Android ne
propose pas le lien public.
