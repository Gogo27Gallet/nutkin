# Extension Nutkin (Chrome et Firefox)

Enregistrer une vidéo ou une page depuis l'ordinateur, voir et chercher sa bibliothèque. Elle lit et écrit les
fichiers de synchro dans le **Google Drive** de la personne (dossier caché de Nutkin) : aucun serveur à nous.

- **Icône** : range la page ouverte (titre et image lus sur la page), avec une playlist et une note.
- **Clic droit** sur un lien ou une page : « Ranger dans Nutkin ».
- **Ma bibliothèque** : recherche, filtre par playlist, suppression, connexion au Drive.

## À faire dans Google Cloud (même projet que les apps)
Client OAuth **Web** → « URI de redirection autorisés », ajouter :
- `https://hkfoggiadbhonekpnnhflgjolcplinao.chromiumapp.org/` (Chrome, installation à la main)
- `https://ea0cec2692368c3a351eea2fe5e621e9e8bca555.extensions.allizom.org/` (Firefox)

Après publication sur le Chrome Web Store, l'identifiant change : ajouter aussi la nouvelle adresse (elle
s'affiche dans le message d'erreur si elle manque).

## Essayer
- Chrome / Edge : `chrome://extensions` → Mode développeur → « Charger l'extension non empaquetée » → ce dossier.
- Firefox : `about:debugging#/runtime/this-firefox` → « Charger un module temporaire » → `manifest.json` du
  contenu de `dist/nutkin-firefox.zip` (dézippé). Disparaît à la fermeture de Firefox.

## Publier
`python3 package.py`, puis envoyer `dist/nutkin-chrome-boutique.zip` au Chrome Web Store (5 $ une fois) et
`dist/nutkin-firefox.zip` sur addons.mozilla.org (gratuit).
