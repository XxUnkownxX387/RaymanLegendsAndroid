# Feuille de route

Cette feuille de route reprend les étapes de l'audit
([`docs/audit/MISSION-0.md`](../audit/MISSION-0.md) §9) et indique, pour chacune, ce qui
est **réellement** fait. Aucune étape n'est déclarée terminée sans preuve exécutée.

## Vue d'ensemble

| Étape | Contenu | État |
|---|---|---|
| 0 | Audit technique, état de l'art, choix d'architecture | **Terminée** (commit `078d269`) |
| 1 | Socle du dépôt, application Vulkan minimale, inspecteur, CI à blanc | **Livrée localement** — CI non poussée, test appareil à faire |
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
- [x] Tests `unittest` sur fixtures synthétiques + garde-fou Git
- [x] Workflow CI (build APK debug, tests, artefacts APK + symboles, sans secret)
- [x] Documentation architecture / roadmap / veille / build / notices

### Vérifications exécutées

| Critère | Résultat |
|---|---|
| `./gradlew assembleDebug` produit un APK | **Oui**, APK signé debug, `arm64-v8a` seul |
| Tests unitaires | **12/12 OK** |
| APK cohérent (package, activité, `minSdk` 26, `targetSdk` 36, Vulkan requis) | **Oui**, vérifié avec `aapt2` |
| Signature debug valide | **Oui**, vérifiée avec `apksigner` |
| Aucun fichier ignoré suivi par Git | **Oui**, test dédié |
| `rlinspect` sur fixtures synthétiques | **Oui** |
| CI au vert | **À vérifier après push autorisé** |
| Ouverture de l'APK et couleur unie sur Xiaomi 15T | **À exécuter par l'utilisateur** (procédure fournie) |

### Pourquoi la CI et le test appareil ne sont pas cochés ici

- La CI ne peut être validée qu'après un `push` sur GitHub, qui exige l'accord explicite
  de l'utilisateur. Le YAML est écrit et buildé localement, mais un workflow non poussé
  n'est pas un workflow vérifié.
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

- **validation CI retardée** tant qu'aucun push n'est autorisé ;
- **validation appareil manuelle** : elle dépend de l'utilisateur et ne peut pas être
  automatisée depuis cette session.
