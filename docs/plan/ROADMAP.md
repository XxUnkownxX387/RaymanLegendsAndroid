# Feuille de route

Cette feuille de route reprend les étapes de l'audit
([`docs/audit/MISSION-0.md`](../audit/MISSION-0.md) §9) et indique, pour chacune, ce qui
est **réellement** fait. Aucune étape n'est déclarée terminée sans preuve exécutée.

## Vue d'ensemble

| Étape | Contenu | État |
|---|---|---|
| 0 | Audit technique, état de l'art, choix d'architecture | **Terminée** (commit `078d269`) |
| 1 | Socle du dépôt, application Vulkan minimale, inspecteur, CI, identité et signature | **Livrée et CI verte** — test appareil à faire ; release permanente en attente des secrets |
| 2 | Inspection du dump réel (ExeFS/RomFS 1.0 et 1.2) | En attente des fichiers de l'utilisateur |
| 3 | Lifter + exécution « hello world » du code invité | Non commencée |
| 4 | Boot du jeu sur desktop (titre) | Non commencée |
| 5 | Audio et vidéo | Non commencée |
| 6 | Entrées | Non commencée |
| 7 | Portage Android du runtime | Non commencée |
| 8 | Complétude et stabilité | Non commencée |
| 9 | Optimisation et publication technique | Non commencée |

## Étape 1 — détails et critères

### Livré dans le dépôt

- [x] Arborescence `app/ runtime/ lifter/ tools/ tests/ third_party/ docs/`
- [x] Gradle 8.14.3, AGP 8.13.0, Kotlin 2.2.20, wrapper versionné
- [x] `compileSdk`/`targetSdk` 36, `minSdk` 26, ABI `arm64-v8a` uniquement
- [x] NDK `30.0.16248370`, CMake `3.30.4` épinglés
- [x] Activité plein écran + `SurfaceView`, sans AndroidX
- [x] Runtime Vulkan qui initialise instance/surface/device/swapchain et présente
      une couleur unie `#FF7A1A`
- [x] `tools/rlinspect` : NSO0, NPDM, inventaire RomFS, rapport JSON de métadonnées
- [x] Tests `unittest` sur fixtures synthétiques + garde-fous Git et identité
- [x] Identité Android stable `com.raylegends.beta` (Kotlin, manifeste, symboles JNI)
- [x] Signature release conditionnelle par secrets, sans clé debug de repli
- [x] Workflow CI (tests, APK debug temporaire, APK release signé conditionnel, artefacts)
- [x] Documentation architecture / roadmap / veille / build / signature / notices

### Vérifications exécutées

| Critère | Résultat |
|---|---|
| `./gradlew assembleDebug` produit un APK | **Oui**, APK signé debug, `arm64-v8a` seul |
| Tests unitaires | **18/18 OK** |
| APK cohérent (package `com.raylegends.beta`, activité, `minSdk` 26, `targetSdk` 36) | **Oui**, vérifié avec `aapt2` |
| Signature debug valide | **Oui**, vérifiée avec `apksigner` |
| Signature release avec un keystore jetable hors dépôt | **Oui**, `apksigner verify` OK, certificat contrôlé, keystore supprimé |
| Release sans variables de signature | **Oui**, `signingReport` confirme `release` non signé (aucune clé debug de repli) |
| Aucun fichier ignoré suivi par Git | **Oui**, test dédié |
| `rlinspect` sur fixtures synthétiques | **Oui** |
| CI au vert (socle, run `48542759057`) | **Oui** ; workflow release à valider après ajout des secrets |
| Release signée permanente en CI | **En attente** du keystore et des quatre secrets |
| Ouverture de l'APK et couleur unie sur Xiaomi 15T | **À exécuter par l'utilisateur** (procédure fournie) |

### Ce qui reste à vérifier

- La CI du socle est verte (run `48542759057`, tests + APK debug). Le job release
  permanent ne pourra être validé qu'après création, sauvegarde hors dépôt et ajout des
  quatre secrets GitHub. Tant qu'ils manquent, il est ignoré avec un avertissement et la
  CI reste verte.
- La session de développement tourne dans un bac à sable sans privilèges d'installation :
  `pm install`, `am start` et `screencap` y sont refusés par le système. Le test
  d'affichage est donc documenté comme **test utilisateur**, avec la couleur attendue et
  la commande de capture.

## Étape 2 — inspection du dump réel

Objectifs :

1. exécuter `rlinspect` sur l'ExeFS/RomFS extraits de la base 1.0 et de la mise à jour 1.2 ;
2. comparer les Build IDs, tailles de segments, services Horizon et inventaires de
   fichiers entre les deux versions ;
3. identifier les shaders candidats, les `.ipk` et les vidéos `.bik` sans en extraire le
   contenu ;
4. figer un rapport de référence (métadonnées uniquement) hors du dépôt.

Aucun fichier du jeu ne doit être ajouté au dépôt.

## Étape 3 — lifter et « hello world »

- Charger un NSO légalement fourni, sans le versionner.
- Lever un point d'entrée minimal, exécuter un `svc` de sortie, journaliser.
- Mesurer la couverture du lifter sur les fonctions réellement appelées.

## Jalons de validation

1. **Jalon A (mission 1)** : APK installable, couleur unie, tests verts, aucun fichier
   interdit suivi.
2. **Jalon B (mission 2)** : rapport `rlinspect` 1.0 vs 1.2 fourni par l'utilisateur,
   sans données brutes.
3. **Jalon C (mission 3)** : « hello world » invité exécuté, journalisé, reproductible.
4. **Jalon D** : écran-titre du jeu sur desktop, puis Android.

## Risques de calendrier

Les risques techniques restent ceux de l'audit (§12). Les deux risques de processus sont :

- **validation de la release permanente** : elle dépend de la création et de la
  sauvegarde du keystore par l'utilisateur, puis de l'ajout des secrets GitHub ;
- **validation appareil manuelle** : elle dépend de l'utilisateur et ne peut pas être
  automatisée depuis cette session.
