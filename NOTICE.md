# NOTICE — dépendances et contenus tiers

## Statut du dépôt

Ce dépôt **n'a pas de licence** : aucun fichier `LICENSE` n'est présent. Le choix de
licence est suspendu à une décision explicite de l'utilisateur. En l'absence de licence,
le code de ce dépôt ne peut pas être réutilisé, modifié ni redistribué sans accord.

## Code tiers copié dans le dépôt

**Aucun.** À ce jour, le dépôt ne contient aucun code source tiers copié, aucun
sous-module et aucune dépendance vendorisée. `third_party/` ne contient qu'un README
d'emplacement réservé.

Toute intégration future devra :

1. vérifier la licence du composant ;
2. conserver ses mentions de copyright et son texte de licence ;
3. être documentée dans ce fichier ;
4. être compatible avec la licence du dépôt (non choisie à ce jour).

## Outils de build et d'exécution (non redistribués)

Ces composants sont utilisés pour construire ou exécuter le projet, mais ne sont pas
copiés dans le dépôt :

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

Les textes de licence exacts sont fournis par les paquets installés sur la machine de
build ; ils ne sont pas reproduits ici.

## Données du jeu

Aucune donnée de *Rayman Legends: Definitive Edition* n'est présente dans le dépôt :
ni NSO/NRO/NCA/NSP/XCI, ni RomFS/ExeFS, ni `.ipk`, `.bik`, textures, sons, shaders
SPIR-V, clés ou firmware. `tools/rlinspect` n'écrit que des métadonnées, et les rapports
produits doivent rester locaux.

*Rayman Legends* et ses contenus sont la propriété d'Ubisoft et de leurs détenteurs
respectifs. Nintendo Switch est une marque de Nintendo. Ce projet est indépendant et
n'est affilié ni à Ubisoft ni à Nintendo.
