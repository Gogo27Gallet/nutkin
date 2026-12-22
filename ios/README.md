# Nutkin pour iPhone

SwiftUI, iOS 26 minimum (Liquid Glass). La logique est dans `NutkinCore` (testée aussi sous Linux) ;
les photos d'exemple, les mots du tri et les villes sont partagés avec Android.

## État

- `NutkinCore` : testé sous Linux (`cd NutkinCore && swift test`).
- Application : compilée et lancée dans le simulateur iPhone par GitHub Actions (`.github/workflows/ios.yml`,
  branche `ios`), qui produit des captures et un `.ipa` **non signé**. Pas encore essayée sur un vrai iPhone.
- Partage vers Nutkin : non essayé. Il a besoin du groupe d'apps, donc d'une signature qui le conserve.

## Essayer sans compte payant

Installer le `.ipa` avec Sideloadly (Windows) et un identifiant Apple gratuit : l'app expire au bout de 7 jours.

## Compiler (sur un Mac avec Xcode 26 ou plus)

    brew install xcodegen
    cd ios && xcodegen && open Nutkin.xcodeproj

## Mettre sur un iPhone

Compte Apple Developer (99 $ par an), puis dans Xcode : choisir l'équipe pour les deux cibles
(l'app et `ShareExtension`), créer le groupe d'apps `group.app.nutkin`, et envoyer sur TestFlight.

## Pas encore branché

Connexion directe TikTok / Pinterest / YouTube, synchro, sauvegarde en ligne, produits d'abonnement
(`nutkin_pro_yearly`, `nutkin_pro_monthly` à créer dans App Store Connect).
