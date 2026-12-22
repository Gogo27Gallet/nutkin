# Nutkin pour iPhone

SwiftUI, iOS 26 minimum (Liquid Glass). La logique est dans `NutkinCore` (testée aussi sous Linux) ;
les photos d'exemple, les mots du tri et les villes sont partagés avec Android.

## État

- `NutkinCore` : compilé et testé (`cd NutkinCore && swift test`).
- L'application et l'extension de partage : **jamais compilées** (il faut Xcode sur un Mac).
  Attendre quelques erreurs à corriger à la première compilation.

## Compiler (sur un Mac avec Xcode 26 ou plus)

    brew install xcodegen
    cd ios && xcodegen && open Nutkin.xcodeproj

## Mettre sur un iPhone

Compte Apple Developer (99 $ par an), puis dans Xcode : choisir l'équipe pour les deux cibles
(l'app et `ShareExtension`), créer le groupe d'apps `group.app.nutkin`, et envoyer sur TestFlight.

## Pas encore branché

Connexion directe TikTok / Pinterest / YouTube, synchro, sauvegarde en ligne, produits d'abonnement
(`nutkin_pro_yearly`, `nutkin_pro_monthly` à créer dans App Store Connect).
