# Connexion directe TikTok, Pinterest, YouTube : le guide

L'app est déjà prête. Les boutons « Connecter » s'activent dès que chaque réseau a validé Nutkin.
En attendant, l'import par fichier marche pour les 4 réseaux.

**Règle d'or** : les identifiants publics (« Client ID », « Client key ») peuvent m'être envoyés.
Les **secrets** (« Client secret », « App secret ») ne vont **que** dans Supabase (étape 1), jamais dans le chat ni dans l'app.

Adresses à utiliser partout :
- Site : `https://nutkin-login.netlify.app`
- Adresse de retour (redirect URI) : `https://nutkin-login.netlify.app/connect/` (avec le `/` final)
- Confidentialité : `https://nutkin-login.netlify.app/privacy.html`
- Conditions : `https://nutkin-login.netlify.app/terms.html`
- Nom du paquet Android : `app.nutkin`
- Empreinte SHA-1 de l'app : `B6:29:A2:9A:D3:F6:FD:30:07:43:C3:C4:1C:02:8F:0C:93:EB:8A:04`
- Empreinte SHA-256 : `E9:95:5B:61:E9:4B:00:9D:9A:37:8B:E7:F4:DE:BD:01:31:BE:ED:29:A0:B0:33:E7:67:E5:5B:A4:12:EF:1E:5A`

---

## 0. Mettre le site à jour (2 min)

Glisse le dossier du nouveau `Nutkin-site.zip` (dézippé) sur Netlify, comme la première fois.
Il ajoute 3 pages : `/connect/` (le retour vers l'app après connexion), `/terms.html`, et une `/privacy.html` complétée.
TikTok et Pinterest vérifient ces pages pendant la validation.

## 1. Supabase : la fonction « connect » (5 min, sans rien installer)

Elle échange le code de connexion contre un jeton. Elle garde les secrets côté serveur et n'enregistre rien.

1. Supabase → ton projet → **Edge Functions** → **Deploy a new function** → **Via Editor**.
2. Nom : `connect`. Colle tout le contenu de `supabase/functions/connect/index.ts` (dans le zip du projet). Clique **Deploy**.
3. Dans les réglages de la fonction, **désactive « Verify JWT »**. Les gens n'ont pas besoin d'être connectés à Nutkin pour importer.
4. **Edge Functions → Secrets** : ajoute les clés au fur et à mesure que tu les obtiens (étapes 2 et 4) :
   - `PINTEREST_CLIENT_ID`, `PINTEREST_CLIENT_SECRET`
   - `TIKTOK_CLIENT_KEY`, `TIKTOK_CLIENT_SECRET`
   - `CONNECT_REDIRECT` = `https://nutkin-login.netlify.app/connect/`

## 2. Pinterest (le plus rapide)

1. Passe ton compte Pinterest en **compte professionnel** (gratuit, dans les paramètres). Pinterest l'exige pour créer une app.
2. https://developers.pinterest.com/apps/ → **Connect app**. Remplis : nom « Nutkin », description (texte ci-dessous), site, confidentialité.
3. Dans l'app créée → **Redirect URIs** → ajoute `https://nutkin-login.netlify.app/connect/`.
4. Récupère :
   - l'**App ID** → envoie-le moi ;
   - l'**App secret key** → seulement dans Supabase (`PINTEREST_CLIENT_SECRET`).
5. Au début, l'accès est en **« Trial »** : ça marche pour toi et pour tester. Pour tout le monde, demande l'accès **« Standard »** depuis la page de l'app, avec une courte vidéo de démo (voir la partie TikTok, même vidéo).

Description à coller :
> Nutkin helps people organise the posts they saved across apps. With the user's permission, Nutkin reads their own pins (read-only: boards:read, pins:read) once, to add links to those pins to the user's private Nutkin library on their phone, where they are sorted into playlists. Nutkin never creates, edits or deletes pins, and stores no Pinterest data on a server.

## 3. YouTube (Google Cloud, 10 min)

1. https://console.cloud.google.com → nouveau projet « Nutkin ».
2. **APIs & Services → Library** → active **YouTube Data API v3**.
3. **OAuth consent screen** :
   - type External ; nom Nutkin, ton e-mail, logo ;
   - liens : confidentialité, conditions, site (adresses en haut) ;
   - scope : `.../auth/youtube.readonly` ;
   - **Test users** : ajoute ton Gmail et ceux de tes testeurs (100 maximum).
4. **Credentials → Create credentials → OAuth client ID → Android** :
   - nom du paquet : `app.nutkin` ;
   - SHA-1 : celui en haut de cette page.
5. Il n'y a rien à m'envoyer : Google reconnaît l'app à sa signature. Le bouton « Connecter » YouTube marche aussitôt pour les comptes testeurs.
6. Pour l'ouvrir à tout le monde, il faudra plus tard la **vérification Google**, car `youtube.readonly` est une autorisation « sensible ». Il faut une vidéo de démo et le domaine vérifié. On fera ça au lancement.

À savoir : « À regarder plus tard » n'est plus accessible par l'API depuis 2016. Il reste importable par le fichier Takeout, et l'écran d'import le dit.

## 3 bis. Connexion Google et sauvegarde Google Drive (10 min, même projet Google Cloud)

1. **APIs & Services → Library** → active **Google Drive API**.
2. **OAuth consent screen → Scopes** → ajoute `.../auth/drive.appdata`. C'est le dossier caché de Nutkin : l'app ne voit rien d'autre de ton Drive.
3. Le client **Android** de l'étape 3 (`app.nutkin` + SHA-1) sert aussi pour Drive. Il n'y a rien à refaire.
4. **Credentials → Create credentials → OAuth client ID → Web application**, nom « Nutkin (Supabase) ».
   - Récupère son **Client ID** (il finit par `.apps.googleusercontent.com`) → envoie-le-moi. Il est public.
   - Récupère aussi son **Client secret** → il va **seulement** dans Supabase (point suivant).
5. Supabase → **Authentication → Sign In / Providers → Google** → active-le, puis colle le Client ID et le Client secret du client Web.
   Dans **Authorized Client IDs**, ajoute le Client ID Web.
6. C'est tout :
   - « Continuer avec Google » apparaît dans Moi → Synchronisation dès que je mets le Client ID dans l'app ;
   - la sauvegarde Drive marche aussitôt pour les comptes testeurs.

## 4. TikTok (API de portabilité des données)

C'est la plus longue : TikTok valide **Login Kit + Data Portability API**, en général 3 à 4 semaines.
Elle ne concerne que les comptes **UE et Royaume-Uni**, ce qui colle avec ton marché UK.

1. https://developers.tiktok.com → inscription (compte développeur, au nom de Nutkin).
2. **Manage apps → Connect an app** :
   - icône, nom « Nutkin », catégorie Lifestyle (ou Productivity) ;
   - description (ci-dessous) ;
   - liens : conditions et confidentialité ;
   - plateformes : **Web** (`https://nutkin-login.netlify.app`) et **Android** (`app.nutkin`).
3. **Add products** :
   - **Login Kit** : redirect URI web = `https://nutkin-login.netlify.app/connect/` ;
   - **Data Portability API**.
4. **Scopes** : `user.info.basic` et `portability.all.single`.
5. Si TikTok demande de **vérifier le domaine** (« URL properties ») :
   - il te donne un petit fichier ou un texte → envoie-le moi ;
   - je l'ajoute au site, et tu redéploies sur Netlify.
6. Remplis le **formulaire de candidature Data Portability** avec les textes ci-dessous, joins la vidéo, puis **Submit for review**.
7. Récupère :
   - la **Client key** → envoie-la moi ;
   - le **Client secret** → seulement dans Supabase (`TIKTOK_CLIENT_SECRET`).

### Pourquoi « portability.all » et pas « activity »
D'après la doc TikTok, la liste « Favourite Videos » n'existe que dans l'**archive complète** (« Full Archive »), pas dans « Activity ».
Nutkin demande donc l'archive complète, mais **n'en lit que la liste des favoris** et **efface le fichier** juste après.
C'est écrit dans la page de confidentialité. Il faut le dire clairement dans la candidature (texte ci-dessous) : c'est ce qui rassure l'équipe de validation.

L'écran d'autorisation TikTok dira « toutes tes données ». Certains utilisateurs peuvent hésiter. L'écran Nutkin précise juste avant qu'on ne lit que les favoris.

### Description de l'app (à coller)
> Nutkin is a personal library for the videos and posts people save on social apps. Users share or import their saved TikTok videos, and Nutkin sorts them into playlists (recipes, trips, restaurants…) and pins the places mentioned on a map, so they can actually find and use what they saved.

### Justification Data Portability (à coller)
> **Use case.** Nutkin lets EEA/UK users move their own TikTok "Favourite Videos" into their Nutkin library, on request, in one tap, instead of downloading their data manually.
>
> **Why portability.all.single.** In the Data Portability data types, "Favourite Videos" is only part of the Full Archive, so we request `all_data` once (single request, json format). Nutkin reads only the "Favourite Videos" list (date and video link) from the downloaded archive. All other files (watch history, messages, profile, etc.) are ignored, never stored, never sent anywhere, and the archive is deleted from the device immediately after the favourites are read.
>
> **Data handling.** The download happens on the user's phone. The access and refresh tokens are kept only on the device until the single export is downloaded, then deleted. Our server only exchanges the authorization code for a token (it holds the client secret) and stores nothing. No data is sold, shared, or used for advertising or profiling. Privacy policy: https://nutkin-login.netlify.app/privacy.html
>
> **User flow.** In Nutkin → Import → "Connect TikTok" → TikTok consent screen → TikTok prepares the export → Nutkin checks the status in the background, downloads it when ready, adds the favourite videos to the user's library, and notifies the user.

### Vidéo de démo (1 minute, écran du tél enregistré)
1. Ouvre Nutkin → Moi → **Importer mes enregistrés**.
2. Touche **Connecter** à côté de TikTok → l'écran d'autorisation TikTok (montre bien le nom Nutkin et les autorisations) → **Autoriser**.
3. Retour dans Nutkin : « TikTok prépare tes favoris… ».
4. Quand l'export est prêt : la notification, puis l'import qui range les vidéos et les playlists qui se remplissent.

En mode « sandbox », avant validation, tu peux te mettre comme utilisateur test pour filmer.

## 5. Et ensuite

Envoie-moi :
- le **Pinterest App ID** ;
- la **TikTok Client key** ;
- le **Client ID Web Google** (étape 3 bis).

Je les mets dans l'app, je refais l'APK, et les boutons « Connecter » apparaissent.
YouTube marche dès l'étape 3.
