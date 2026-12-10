# RaymanLegendsAndroid

Projet de port **Android natif ARM64** de *Rayman Legends: Definitive Edition* (Nintendo
Switch), à partir des fichiers du jeu fournis par l'utilisateur.

> **Statut : mission 1 — socle technique.**
> Le dépôt contient une application Android minimale qui initialise Vulkan et affiche une
> couleur unie, l'outil d'inspection `rlinspect`, des tests et une CI.
> **Aucun moteur de jeu, aucun code recompilé, aucune donnée de jeu, aucun APK dans Git.**

- Audit et choix d'architecture : [`docs/audit/MISSION-0.md`](docs/audit/MISSION-0.md)
- Architecture actuelle : [`docs/architecture/OVERVIEW.md`](docs/architecture/OVERVIEW.md)
- Feuille de route : [`docs/plan/ROADMAP.md`](docs/plan/ROADMAP.md)
- Build et test appareil : [`docs/build/BUILD.md`](docs/build/BUILD.md)
- Signature permanente et migration d'identité : [`docs/build/SIGNING.md`](docs/build/SIGNING.md)
- Veille projets : [`docs/research/PROJECTS.md`](docs/research/PROJECTS.md)

## Cible

| Élément | Valeur |
|---|---|
| Appareil de test | Xiaomi 15T |
| Système | Android 16 (ARM64) |
| SoC | MediaTek Dimensity 8400 Ultra |
| GPU | ARM Mali-G720 MC7 (Vulkan 1.3) |
| Jeu de référence | Rayman Legends: Definitive Edition (Switch), base 1.0 + mise à jour 1.2 |

## Contenu actuel

| Élément | État |
|---|---|
| `app/` — activité Kotlin plein écran + `SurfaceView` | Implémenté |
| `runtime/` — Vulkan C++20 : instance, surface, swapchain, couleur unie `#FF7A1A` | Implémenté |
| `tools/rlinspect` — métadonnées NSO0/NPDM/RomFS | Implémenté, testé sur fixtures |
| `tests/` — 18 tests `unittest` + garde-fous Git/identité | OK |
| Identité Android `com.raylegends.beta` | Figée, test anti-régression |
| Signature release permanente | Configurée par secrets, en attente du keystore utilisateur |
| `.github/workflows/ci.yml` — tests, APK debug temporaire, APK release conditionnel | CI socle verte (run `48542759057`) ; release à valider après secrets |
| Moteur, lifter, audio, entrées | Non commencés |

## Quick start

```bash
# Tests (fixtures synthétiques uniquement)
python3 -m unittest discover -s tests -v

# APK debug arm64-v8a (temporaire, jamais pour une release conservée)
./gradlew assembleDebug

# APK release signé (nécessite le keystore permanent, voir SIGNING.md)
./gradlew assembleRelease

# Inspection locale d'un ExeFS/RomFS déjà extrait (métadonnées seulement)
python3 -m tools.rlinspect --exefs ./exefs --romfs ./romfs --pretty --out report.json
```

Le build nécessite JDK 17, Android SDK 36, build-tools 35, **NDK 30.0.16248370** et
**CMake 3.30.4**. Voir [`docs/build/BUILD.md`](docs/build/BUILD.md).

## Principe

Le projet ne contient **aucun fichier de jeu, aucune clé, aucun firmware**.
Le code du jeu est traité localement, à partir d'une copie légalement possédée par
l'utilisateur ; les données dérivées (code recompilé, shaders traduits, archives)
restent sur sa machine ou son téléphone et ne sont jamais publiées.

`rlinspect` ne déchiffre rien, n'extrait aucune clé et n'écrit que des métadonnées. Les
conteneurs chiffrés sont signalés et ignorés.

## Licence

**Aucune licence n'est encore choisie** ; le dépôt reste sans `LICENSE` jusqu'à décision
explicite de l'utilisateur. Aucun code tiers n'est copié à ce jour. Voir
[`NOTICE.md`](NOTICE.md).

## Avertissement

Projet de recherche et d'ingénierie indépendant, non affilié à Ubisoft ni à Nintendo.
*Rayman Legends* et ses contenus sont la propriété de leurs détenteurs respectifs.
