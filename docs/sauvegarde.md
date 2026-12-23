# Sauvegarde et synchro dans le Drive de chacun

Aucun compte Nutkin, aucun serveur : rien à payer. La copie vit dans le Drive de la personne.

| | Google Drive (dossier caché) | Fichier au choix (iCloud, OneDrive, Dropbox…) |
|---|---|---|
| Android | oui | oui, pour les services qui se proposent dans le sélecteur (OneDrive et Dropbox ne permettent souvent pas d’y créer un fichier) |
| iPhone | oui, avec l'identifiant « iOS » ci-dessous | oui, via l'app Fichiers, sans réglage |
| Extension | oui | non |

## Format
Des fichiers JSON `{ "app": "nutkin", "version": 1, "collections": [...], "saves": [...] }`, mêmes champs que
`docs/supabase/schema.sql`. Google Drive : un fichier `nutkin-sync-<appareil>.json` par appareil dans
`appDataFolder`. Lire = réunir tous les fichiers ; pour chaque ligne la plus récente (`updated_at`) gagne,
une suppression est une ligne avec `deleted_at`. Un fichier illisible choisi par la personne n'est jamais écrasé.

Code : `ios/NutkinCore/Sources/NutkinCore/DocSync.swift`, `GoogleDrive.swift`, `ios/Nutkin/Backup.swift` ;
`app/src/main/java/app/nutkin/data/Backup.kt`, `data/sync/DocBackend.kt` ; `extension/common.js`.

## Réglages Google Cloud (un seul projet pour les trois, gratuit)
1. API « Google Drive » activée.
2. Android : client OAuth « Android » (paquet `app.nutkin`, empreinte SHA-1 de la clé). Ajouter plus tard
   l'empreinte de signature Google Play.
3. iPhone : créer un client OAuth « iOS », identifiant du lot `app.nutkin.ios`. L'identifiant obtenu va dans
   `GoogleIOSClientID` (`ios/project.yml`, ou ajouté au `.ipa` après compilation). Il n'est pas secret.
4. Extension : client « Web », URI de redirection (voir `extension/README.md`).
5. Écran de consentement : **publier en production**. En mode test, seuls les testeurs listés peuvent se
   connecter et la connexion iPhone expire au bout de 7 jours.

À vérifier au premier essai réel : que les trois clients d'un même projet voient bien le même dossier caché
(la documentation de Google ne le dit pas noir sur blanc).

## Supabase
Ne sert plus qu'à la liste d'attente du site. Le code de synchro par serveur d'Android reste, éteint (aucune
adresse configurée).
