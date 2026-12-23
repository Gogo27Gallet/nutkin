# Nutkin : état du projet et feuille de route

À jour au 23 décembre 2026. Ce fichier ne contient **aucune clé ni mot de passe**, et ne doit jamais en contenir.

## 1. Le produit

Nutkin range les vidéos enregistrées sur TikTok, Instagram et ailleurs : on partage une vidéo vers Nutkin,
elle est classée dans une playlist, et les lieux repérés vont sur une carte en forme de globe.
30 trouvailles gratuites, puis Nutkin Pro (39,99 € par an avec 3 jours d'essai, ou 4,99 € par mois).
Marché visé : France et pays anglophones (dont le Royaume-Uni).

Code : app Android (`app/`, Kotlin, Compose), app iPhone (`ios/`, SwiftUI, iOS 26), extension Chrome et Firefox
(`extension/`), site (`web/`), fonctions serveur (`supabase/`). Détails techniques : `README.md`, `ios/README.md`, `docs/`.

## 2. La personne qui porte le projet

- Écrit en français, souvent à la dictée. Veut des réponses courtes, directes, une étape à la fois.
- PC Windows, Samsung Galaxy S22, iPhone 14 (identifiant Apple gratuit : le `.ipa` s'installe avec
  Sideloadly et expire au bout de 7 jours).
- Ne code pas : le code est fait par Claude dans une session de développement.
- S'occupe seule des carrousels TikTok.

## 3. Où en est l'app

Fait :
- Sauvegarde et synchro dans le **Drive de chacun** (Google Drive, ou un fichier iCloud / OneDrive /
  Dropbox) sur Android, iPhone et extension : pas de compte Nutkin, pas de serveur, pas de frais. Voir
  `docs/sauvegarde.md`. Testé avec un faux Drive, **pas encore en vrai**.
- Extension Chrome et Firefox (`extension/`, testée dans Chromium avec un faux serveur, pas encore dans Firefox).
- Version 1.0.0 « production » : mode démo absent des installations Play Store, Android 16, fichier `.aab`
  signé avec la clé d'envoi (`app/signing/nutkin-upload.keystore` + `UPLOAD_PASSWORD`, à garder précieusement).
- Android et iPhone : partage, playlists, tri automatique, globe, import de fichier, sauvegarde,
  statistiques avec accord, codes d'affiliation, notifications restos et films, paywall, CGU et
  confidentialité dans l'app, protection du code (masquage, R8).
- iPhone : dernière version envoyée = v7 (lit le titre et l'image des vidéos TikTok). **Pas encore confirmée.**
- Android : dernier APK envoyé = v7, avec le globe Mapbox. **Pas encore confirmé sur le téléphone.**
- Site en ligne : `https://nutkin-login.netlify.app` (liste d'attente). **La version en ligne est plus
  récente que `web/waitlist/index.html` : ne jamais l'écraser avec celle du dépôt.**

Pas fait ou pas branché :
- Statistiques : aucune n'est envoyée tant que la clé de projet PostHog n'est pas fournie.
- Connexion directe TikTok / Pinterest / YouTube (voir `docs/connexions.md`).
- Abonnements : RevenueCat et produits Google Play à créer ; côté iPhone, produits
  `nutkin_pro_yearly` et `nutkin_pro_monthly` à créer dans App Store Connect.
- IA : la clé est embarquée dans les apps. La seule vraie protection est un petit serveur entre l'app et l'IA.
- Extraction des recettes par IA : hors de la première version.

Changement de direction artistique : abandonné, on garde la DA actuelle.

## 4. Feuille de route, dans l'ordre

Cocher au fur et à mesure.

### Étape 1 : vérifier et sécuriser (tout de suite)
- [ ] Tester la v7 sur l'iPhone : en partageant une vidéo TikTok, le titre et l'image s'affichent-ils ?
- [ ] **Restaurer (ou recréer) le projet Supabase** (offre gratuite) : sans lui, plus d'inscriptions sur le site.
- [x] Google Cloud : projet `nutkin-515520`, identifiants et mise en production (`docs/sauvegarde.md`).
- [ ] Essayer la sauvegarde Google Drive en vrai (Android, iPhone, ordinateur).
- [ ] Changer la clé secrète Supabase (`sb_secret_…`) : elle a été collée dans un chat.
- [ ] Supprimer le client Web de l'ancien projet Google (200640511143), inutilisé : son secret a été collé
      dans un chat.
- [x] Jeton public Mapbox reçu (gardé dans `local.properties`).
- [ ] Tester la v7 Android : le globe s'affiche-t-il, est-il fluide ?

### Étape 2 : fondations (lancer tôt, les délais sont longs)
- [ ] Micro-entreprise (donne le SIRET).
- [ ] Nom de domaine (environ 10 à 15 € par an) et adresse e-mail dessus. Vérifier si `contact@nutkin.app`
      est bien à nous ; sinon, donner la bonne adresse pour l'app et les CGU.
- [ ] Remplir les `[...]` de `web/waitlist/privacy.html` et `terms.html` (nom, adresse, SIRET, médiateur).
- [ ] Mettre en ligne `privacy.html` (la nouvelle version parle de la sauvegarde dans le Drive).
- [ ] Redéployer ces deux pages sur Netlify, sans toucher au reste du site.
- [ ] Étoffer le site (présentation, fonctions, liens CGU et confidentialité visibles sans menu) :
      à demander à la session de développement, en partant de la version en ligne.

### Étape 3 : comptes
- [ ] PostHog (eu.posthog.com) : envoyer la clé de projet `phc_…` (publique).
- [ ] Google Play Console (25 $ une fois). À vérifier : un compte personnel récent doit faire un test fermé
      avec une douzaine de testeurs pendant 14 jours avant de publier.
- [ ] Apple Developer (99 $ par an), nécessaire pour TestFlight et l'App Store.
- [ ] RevenueCat et produits d'abonnement (voir `README.md`).

### Étape 4 : connexion TikTok (en parallèle, ne bloque pas le lancement)
- [ ] Suivre `docs/connexions.md` : fonction `connect` dans Supabase, app sur developers.tiktok.com,
      Login Kit + Data Portability API, `portability.all.single`, vidéo de démo.
- Ne concerne que les comptes de l'UE et du Royaume-Uni. Compter 3 à 4 semaines pour l'accès, et 1 à 2 mois
  au total avec la validation de l'app (estimation).
- Un domaine à soi n'est pas exigé noir sur blanc, mais conseillé. Aucune information officielle trouvée
  sur l'acceptation d'une adresse `netlify.app`.

### Étape 5 : avant de publier
- [ ] Serveur pour l'IA (`supabase/functions/classify`, déjà écrit : à déployer, puis brancher les apps).
- [ ] Publier l'extension : Chrome Web Store (5 $ une fois) et addons.mozilla.org (gratuit).
- [ ] Tests avec des amis, puis correction des bugs.
- [ ] Fiches des stores (textes, captures), puis envoi en validation.

### Étape 6 : lancement
- [ ] Sortir avec le partage et l'import de fichier.
- [ ] Affiliation : un code par influenceur, qui doit indiquer « collaboration commerciale ».
- [ ] Suivre les statistiques (ce qui sert, où l'on paie, d'où viennent les gens, langues).

## 5. Pour la session de développement

- Branches : `ios` déclenche la compilation iPhone (`.github/workflows/ios.yml`) ; `main` suit `ios`.
  Minutes macOS gratuites limitées : environ 20 restaient au 23 décembre.
- Clés locales dans `local.properties` (jamais versionné). Après la compilation iPhone, la clé IA est
  ajoutée voilée dans le `.ipa`.
- Le `.ipa` ou l'APK est envoyé à la personne après chaque changement.
