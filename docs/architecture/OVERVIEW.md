# Architecture — vue d'ensemble

> **État : mission 1 (socle technique).** Ce document décrit ce qui existe réellement
> dans le dépôt à ce stade. Aucun moteur de jeu, aucun code recompilé et aucune donnée
> propriétaire n'y figurent.

## 1. Objet du dépôt

Le dépôt porte deux choses distinctes :

1. **le socle Android** (`app/`, `runtime/`) : une application ARM64 minimale qui
   initialise Vulkan et affiche une couleur unie, servant de preuve de bout en bout ;
2. **l'outillage local** (`tools/rlinspect`, `tests/`) : inspection en métadonnées d'un
   ExeFS/RomFS déjà extrait par l'utilisateur.

Le futur runtime (loader, CPU, Horizon HLE, NVN→Vulkan, audio, entrées) et le lifter
AArch64→C sont **prévus** mais pas encore implémentés (voir
[`docs/plan/ROADMAP.md`](../plan/ROADMAP.md)).

## 2. Arborescence actuelle

```text
RaymanLegendsAndroid/
├─ app/                         # module Android (Kotlin, Activity + SurfaceView)
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/.../MainActivity.kt
│     ├─ cpp/CMakeLists.txt     # point d'entrée CMake -> runtime/
│     └─ res/values/strings.xml
├─ runtime/                     # natif C++20 (NDK, Vulkan)
│  ├─ CMakeLists.txt
│  ├─ vulkan/hello_vulkan.{h,cpp}
│  └─ jni/android_bridge.cpp
├─ lifter/                      # emplacement réservé (README seulement)
├─ tools/
│  ├─ rlinspect/                # inspecteur Python 3 (stdlib uniquement)
│  └─ README.md
├─ tests/                       # tests unitaires Python + fixtures synthétiques
├─ third_party/                 # emplacement réservé (aucune dépendance vendorisée)
├─ docs/                        # audit, architecture, plan, recherche, build
├─ .github/workflows/ci.yml     # build + tests + artefacts
├─ NOTICE.md
└─ README.md
```

## 3. Composants

| Composant | Rôle | État |
|---|---|---|
| `app/` | Activité Android plein écran, `SurfaceView`, pont JNI | Implémenté |
| `runtime/vulkan/` | Instance, surface, device, swapchain, render pass, boucle de présentation | Implémenté |
| `runtime/jni/` | `nativeStart(surface)` / `nativeStop()` | Implémenté |
| `runtime/loader`, `cpu`, `horizon`, `gpu`, `audio`, `input` | Modules cibles du port | Non commencés |
| `lifter/` | AArch64 → C, analyse, tables de sauts | Non commencé |
| `tools/rlinspect` | NSO0/NPDM/romfs : métadonnées seulement ; scan NVN best-effort | Implémenté, testé sur fixtures synthétiques |
| `tests/` | Tests Python (`unittest`) + garde-fou anti-données de jeu | Implémenté |

## 4. Chaîne « hello Vulkan »

```text
MainActivity (Kotlin)
  └─ SurfaceHolder.Callback.surfaceCreated
       └─ nativeStart(Surface)                [JNI]
            └─ ANativeWindow_fromSurface
                 └─ rl::HelloVulkan::start(window)
                      └─ thread de rendu
                           ├─ vkCreateInstance (+ extensions Android surface)
                           ├─ vkCreateAndroidSurfaceKHR
                           ├─ sélection GPU / file d'attente (graphics + present)
                           ├─ vkCreateDevice (+ VK_KHR_swapchain)
                           ├─ swapchain + image views + render pass + framebuffers
                           └─ boucle acquire → clear → submit → present
```

- Couleur de validation : `#FF7A1A` (R=1.0, G=0.4784, B=0.10196, A=1.0).
- Mode de présentation : `VK_PRESENT_MODE_FIFO_KHR`.
- Recréation de swapchain sur `VK_ERROR_OUT_OF_DATE_KHR` / `VK_SUBOPTIMAL_KHR`.
- `nativeStop()` est appelé depuis `surfaceDestroyed()` et `onDestroy()` ; le thread de
  rendu est joint avant la destruction de la surface.
- Aucun pipeline graphique ni shader n'est créé à ce stade : seul le `vkCmdClear`
  implicite du render pass est utilisé. C'est volontaire : la mission 1 ne fournit
  aucun shader, donc aucun SPIR-V n'est présent dans le dépôt.

## 5. Configuration de build épinglée

| Élément | Valeur |
|---|---|
| Gradle | 8.14.3 (wrapper) |
| AGP | 8.13.0 |
| Kotlin | 2.2.20 |
| compileSdk / targetSdk | 36 |
| minSdk | 26 |
| ABI | `arm64-v8a` uniquement |
| NDK | `30.0.16248370` (r30) |
| CMake | `3.30.4` |
| C++ | C++20, STL `c++_shared` |

Aucune dépendance AndroidX : l'application utilise `android.app.Activity` et
`SurfaceView`, ce qui réduit la surface de dépendances au strict nécessaire.

## 6. Frontière des données

- Le dépôt ne contient **aucun** NSO/NCA/XCI/NSP/IPK/Bink/clé/firmware.
- `tools/rlinspect` ne lit que des fichiers **déjà accessibles** localement ; il ne
  déchiffre rien, n'extrait aucune clé et n'écrit que des métadonnées (noms, tailles,
  en-têtes, services déclarés).
- `.gitignore` bloque les extensions de jeu ; `tests/test_repo_hygiene.py` vérifie
  qu'aucun fichier interdit n'est suivi par Git.
- La CI ne reçoit jamais de données de jeu : elle ne construit que le socle et les
  outils.

## 7. Ce qui a été exécuté, et ce qui reste à l'utilisateur

| Vérification | État |
|---|---|
| `python3 -m unittest discover -s tests` | Exécuté, 18 tests OK |
| `./gradlew assembleDebug` | Exécuté, APK produit |
| APK : package `com.raylegends.beta`, activité, `minSdk`, signature debug, ABI unique | Vérifié statiquement (`aapt2`, `apksigner`, `llvm-readelf`) |
| Signature release avec un keystore jetable hors dépôt | Vérifiée (`apksigner`), certificat contrôlé, keystore supprimé |
| Release sans variables de signature | Non signée, aucune clé debug de repli (`signingReport`) |
| Installation et affichage sur le Xiaomi 15T | **Non exécuté ici** (session sans privilèges d'installation) — procédure dans [`docs/build/BUILD.md`](../build/BUILD.md) |
| CI GitHub Actions au vert (socle, run `48542759057`) | **Oui** ; release permanente à valider après ajout des secrets |

Détail de l'environnement de build local et de la procédure de test appareil :
[`docs/build/BUILD.md`](../build/BUILD.md).
