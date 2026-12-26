# NOTICE — dépendances et contenus tiers

## Statut du dépôt

Ce dépôt est sous licence MIT pour son propre code : voir [`LICENSE`](LICENSE).
Le texte de licence exact est celui du dépôt source LAS Recomp ; il ne couvre
pas les composants tiers listés ci-dessous, qui conservent leurs propres licences.

## Code tiers copié dans le dépôt

| Composant | Localisation | Licence |
|---|---|---|
| Code du runtime (`runtime/`) | `runtime/` | MIT — voir [`LICENSE`](LICENSE) |
| libadrenotools | `third_party/libadrenotools/` | BSD 2-Clause — `third_party/libadrenotools/LICENSE` |
| imgui | `third_party/imgui/` | MIT — `third_party/imgui/LICENSE.txt` |
| SMAA | `third_party/smaa/` | MIT — `third_party/smaa/LICENSE.txt` |
| LZMA SDK (sources de `third_party/lzma/`) | `third_party/lzma/` | public domain |
| SDL3 | `android/deps/out/lib/libSDL3.so` ; sources dans `android/deps/src/SDL3-3.4.16.tar.gz` | MIT |
| shaderc | `android/deps/out/lib/libshaderc_shared.so` ; sources dans `android/deps/src/shaderc-2026.3.tar.gz` | MIT |
| volk | `android/deps/out/volk/` | MIT — `android/deps/out/volk/LICENSE.md` |
| DejaVu Sans | `android/deps/out/fonts/` | DejaVu License — `android/deps/out/fonts/DejaVu-LICENSE.txt` |
| Vulkan-Headers | `android/deps/out/include/vulkan/` | MIT |
| Vulkan Memory Allocator | `android/deps/out/include/vma/` | MIT |
| opus | `android/deps/out/lib/libopus.a` | MIT |

Tous ces composants conservent leurs mentions de copyright et leur texte de
licence dans les fichiers indiqués (les archives tierces de `android/deps/src/`
contiennent leur licence à l'intérieur).

## Outils de build et d'exécution (non redistribués)

Ces composants sont utilisés pour construire ou exécuter le projet, mais ne sont
pas copiés dans le dépôt :

| Composant | Usage | Licence usuelle |
|---|---|---|
| Gradle | système de build | Apache-2.0 |
| Android Gradle Plugin (AGP) | build Android | Apache-2.0 |
| Kotlin / kotlin-stdlib | langage et runtime | Apache-2.0 |
| Android NDK (r30) | compilation native ARM64 | Apache-2.0 et composants associés |
| CMake | génération de build native | BSD-3-Clause |
| Ninja | exécution de build native | Apache-2.0 |
| En-têtes et loader Vulkan | API graphique | Apache-2.0 |
| Python (bibliothèque standard) | `rlinspect`, tests | PSF-2.0 |

## Contrôle anti-jeu

Le dépôt ne doit contenir aucune donnée de jeu : ni conteneurs NSO/NCA/XCI/NSP,
ni RomFS/ExeFS, ni `.ipk`, ni `.bik`, ni clés, ni polices de jeu (Karla/Baloo),
ni artwork BOTW, ni dump extrait, ni liste `hot_functions_*.txt`, ni fichier C
généré (`gen_*.c`) ni `.so` de code jeu. Le contrôle est automatique :
[`scripts/rlcheck.py`](scripts/rlcheck.py) vérifie le dépôt et, si un APK est
présent, le contenu de l'APK.

## Données du jeu

Aucune donnée de *Rayman Legends: Definitive Edition* n'est présente dans le
dépôt : ni NSO/NRO/NCA/NSP/XCI, ni RomFS/ExeFS, ni `.ipk`, `.bik`, textures, sons,
shaders SPIR-V, clés ou firmware. `tools/rlinspect` n'écrit que des métadonnées,
et les rapports produits doivent rester locaux.

*Rayman Legends* et ses contenus sont la propriété d'Ubisoft et de leurs
détenteurs respectifs. Nintendo Switch est une marque de Nintendo. Ce projet
est indépendant et n'est affilié ni à Ubisoft ni à Nintendo.
