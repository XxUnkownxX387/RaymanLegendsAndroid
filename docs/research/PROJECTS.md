# Veille — projets existants

Synthèse maintenue de la veille réalisée pour l'audit de la mission 0. **Aucun nouveau
projet n'a été vérifié après le 2026-12-10.** Les états et licences ci-dessous reprennent
les constats sourcés de [`docs/audit/MISSION-0.md`](../audit/MISSION-0.md) §4, sans
extrapolation.

## Méthode

- API GitHub : métadonnées, README, arborescence, releases, fichier de licence.
- Wikis communautaires pour les formats et services.
- Un dépôt sans code source est classé **non vérifiable**, même s'il publie des APK.

## Projets *Rayman Legends*

| Projet | Cible | Constat | Licence | Utilisable ? |
|---|---|---|---|---|
| `edeegg/Legends-Recomp` | Xbox 360 → Android | README + icône, APK en releases, **aucun code** | Aucune | Non : non vérifiable, distribution binaire |
| `E5N97/Rayman-legends-iOS` | Xbox 360 → iOS/Metal | Source présente, architecture inspirante | Aucune | Non (pas de licence) |

> Aucun dépôt public vérifié ne fournit un port **Switch → Android** de *Legends* avec
> code source. Le port iOS ne prouve rien pour le binaire Switch.

## Projets *Rayman Origins* (même moteur UbiArt)

| Projet | Cible | Constat | Licence | Utilisable ? |
|---|---|---|---|---|
| `XDanfr/RaymanOriginsRecomp` | Xbox 360 → desktop/Android | Fonctionnel selon l'auteur, Vulkan natif | GPL-3.0 | Oui sous GPL-3.0 |
| `BelmanteGu/RaymanOriginsPCRecomp` | PC x86 → ARM64/Android | Release 1.0, lift x86→C, D3D9→Vulkan | Aucune | Non |
| `Hihoffff/RaymanOriginsRecomp-Switch` | Xbox 360 → Switch | Preview source | GPL-3.0 | Oui sous GPL-3.0 (cible Switch) |

## Runtimes et recompilateurs Switch

| Projet | Rôle | Constat | Licence | Utilisable ? |
|---|---|---|---|---|
| `SwitchRECOMP-Dev/SwitchRECOMP` | AArch64 → C | Runtime desktop, OpenGL/Vulkan optionnel | AGPL-3.0 | Oui sous AGPL-3.0 |
| `fedebuonco/nxrt` | Loader + HLE + NVN→Metal/Vulkan | Jeune, desktop-first, pas d'Android | Unlicense | Oui (à porter) |
| `LMWorks/CradleKit` | Kit runtime Switch/Switch 2 | Très récent, interfaces instables | GPL-3.0 | Oui sous GPL-3.0 |
| `Cor3Duo/kirikae` | Recompilateur Rust | Cible desktop x64 | MIT/Apache-2.0 | Oui (référence) |
| `pgdepaula/Wanderlust` | Toolchain de recherche | Expérimental, non jouable | MIT | Oui (recherche) |

## Outils de données UbiArt

| Projet | Rôle | Licence | Utilisable ? |
|---|---|---|---|
| `BinarySerializer/BinarySerializer.UbiArt` | (Dé)sérialisation des formats | MIT | Oui (outillage) |
| `RayCarrot/RaymanControlPanel` | Archives, modding | MIT | Oui (outillage) |
| `wukko/ubiart-secure-fat` | Génération de `secure_fat.gf` | MIT | Oui (outillage) |
| `loriswit/rllib` | Bibliothèque C++ assets/scènes | MIT | Oui (référence, non maintenu) |
| `byvar/ubi-canvas-delta` | Éditeur/visualiseur de niveaux | Aucune | Documentation seulement |

## Voie de repli Xbox 360

| Projet | Rôle | Licence | Remarque |
|---|---|---|---|
| `rexglue/rexglue-sdk` | Recompilation PPC → C++ | Permissive type BSD (dérivée de Xenia) | Cible Xbox 360, pas Switch |
| `hedge-dev/XenonRecomp` | Lift PPC → C++ | MIT | Xbox 360 uniquement |

La voie Xbox 360 reste un **repli**, pas la cible : le contenu de *Definitive Edition*
(Switch) diffère de la version Xbox 360.

## Conséquences pour ce dépôt

1. La stratégie retenue est la **recompilation statique du binaire Switch de
   l'utilisateur + HLE Horizon + NVN→Vulkan**, pas la réutilisation d'un port existant.
2. Toute intégration de code tiers devra être précédée d'une vérification de licence et
   d'une entrée dans `NOTICE.md`.
3. Le dépôt reste **sans licence** tant que l'utilisateur n'a pas tranché ; l'intégration
   de code GPL/AGPL serait incompatible avec un choix permissif ultérieur.
4. Aucun code de ces projets n'est copié à ce jour.
