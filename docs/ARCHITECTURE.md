# Nutkin : architecture multi-plateforme

```
 Android (Room, source de vérité locale) ─┐
 Extension web (Chrome/Firefox, MV3)      ├─ Supabase (Postgres + Auth + RLS) ─ même contrat REST
 Appli ordinateur (Tauri, plus tard)      ┘
```

**Principe : local d'abord.** Chaque client marche seul, hors ligne ; la synchro est optionnelle et se fait en arrière-plan.

| Brique | État |
|---|---|
| Android : Room + `SyncEngine` (fusion « le plus récent gagne », suppressions douces, curseur serveur) | fait, testé (`SyncEngineTest`) |
| Lieux multiples par sauvegarde (`save_places`, synchro dans `saves.places jsonb`), favoris, « fait » | fait, testé (`PlacesRepositoryTest`, `SyncEngineTest`, `MigrationTest`) ; contrat dans `docs/PLACES_API.md` |
| Backend `LocalOnlyBackend` (« base temporaire », aucun serveur) | par défaut |
| Backend `SupabaseBackend` + connexion par code e-mail | fait, à brancher (`docs/supabase/README.md`) ; non testé contre un vrai projet |
| Extension web (`extension/`) | squelette : enregistre l'onglet courant |
| Appli ordinateur | à faire : Tauri + SQLite, même contrat REST ; ou simple PWA |

Prochaines étapes conseillées : (1) créer le projet Supabase et tester la synchro entre deux téléphones ; (2) extension : liste + recherche + playlists ; (3) appli ordinateur ; (4) Realtime Supabase pour une synchro instantanée ; (5) vignettes dans Supabase Storage.
Les lieux voyagent avec leur sauvegarde : le plus récent gagne pour la liste entière (pas de fusion lieu par lieu). Limites connues : une modification se synchronise avec l'horloge de l'appareil (écart d'horloge important = mauvais gagnant) ; les jetons sont stockés dans les préférences de l'app (à chiffrer avant diffusion large).
