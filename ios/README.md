# Nutkin pour iPhone

SwiftUI, iOS 26 minimum (Liquid Glass). La logique est dans `NutkinCore` (testée aussi sous Linux) ;
les photos d'exemple, les mots du tri et les villes sont partagés avec Android.

## État

- Les écrans suivent ceux d'Android (accueil en listes, playlists avec ajout automatique, réglages,
  onboarding en étapes) ; le globe et la navigation sont propres à l'iPhone.
- Le tri automatique est le même qu'Android sans réseau : `NutkinCore/Playlists.swift` lit directement
  `app/src/main/java/app/nutkin/core/Keywords.kt`, et les cas de test d'Android sont rejoués.
- Application : compilée et capturée dans le simulateur par GitHub Actions (`.github/workflows/ios.yml`,
  branche `ios`), qui produit un `.ipa` **non signé**.
- Pas sur iPhone : IA en ligne, connexion Google et Drive, plusieurs lieux par vidéo.

## Ranger en premier dans la feuille de partage

C'est iOS qui ordonne les apps. Feuille de partage → « Plus » → « Modifier » → + à côté de Nutkin,
puis le faire glisser en haut.

## Essayer sans compte payant

Installer le `.ipa` avec Sideloadly (Windows) et un identifiant Apple gratuit : l'app expire au bout de 7 jours.

## Compiler (sur un Mac avec Xcode 26 ou plus)

    brew install xcodegen
    cd ios && xcodegen && open Nutkin.xcodeproj

## Mettre sur un iPhone

Compte Apple Developer (99 $ par an), puis dans Xcode : choisir l'équipe pour les deux cibles
(l'app et `ShareExtension`), créer le groupe d'apps `group.app.nutkin`, et envoyer sur TestFlight.

## Pas encore branché

Connexion directe TikTok / Pinterest / YouTube, produits d'abonnement
(`nutkin_pro_yearly`, `nutkin_pro_monthly` à créer dans App Store Connect).
