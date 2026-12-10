# Mission 0 — Initialisation et audit technique

**Projet :** RaymanLegendsAndroid
**Dépôt :** <https://github.com/XxUnkownxX387/RaymanLegendsAndroid>
**Date de l'audit :** 2026-12-10
**Rédacteur :** agent principal OpenCode (Nemotron 550B A55B)
**Nature :** audit et préparation. **Aucun développement de moteur, aucun APK, aucun port jouable.**

---

## 1. Résumé exécutif

1. Le dépôt est **sain et quasi vide** : un seul commit (`6676fc3`), un seul fichier suivi
   (`README.md`), branche `main`, aucun workflow, aucune licence, aucun `.gitignore`.
   Le remote `origin` pointe bien vers `XxUnkownxX387/RaymanLegendsAndroid`.
2. Le projet est **techniquement plausible mais non trivial**. La voie recommandée est la
   **recompilation statique du binaire Switch ARM64 possédé par l'utilisateur**, avec un
   runtime de compatibilité Horizon OS + traduction **NVN → Vulkan**, embarqué dans une
   application Android native (Kotlin + NDK).
3. Cette voie est la seule qui cible **exactement** *Rayman Legends: Definitive Edition*
   (Switch 1.0 + 1.2). Les deux alternatives (version Xbox 360 / version PC) sont mieux
   outillées mais ne fournissent **pas** le contenu de la Definitive Edition.
4. L'écosystème existe déjà et est actif : recompilations d'*Origins* (même moteur UbiArt)
   jouables sur Android, runtime Switch NVN→Vulkan, lifters AArch64→C, et un précédent
   Android complet (BOTW) construit sur cette approche.
5. **Obstacle principal :** la traduction des shaders Maxwell→SPIR-V et la couverture de
   l'API NVN ; **risque secondaire :** la maturité des runtimes Switch (souvent desktop-only)
   qu'il faudra porter sur Android, et les pilotes Mali.
6. **Décision demandée avant la mission 1 :** valider la stratégie (Switch d'abord, avec
   porte de décision après le spike), la licence du dépôt, et confirmer l'accès local au dump
   extrait (ExeFS/RomFS) du jeu possédé.

---

## 2. Audit du dépôt GitHub

Vérifications effectuées le 2026-12-10, dans `/public/RaymanLegendsAndroid`.

| Élément | Constat |
|---|---|
| Remote `origin` (fetch/push) | `https://github.com/XxUnkownxX387/RaymanLegendsAndroid.git` ✅ |
| Branche active | `main`, suit `origin/main` |
| HEAD | `6676fc3` — « Initial commit » |
| État | arbre propre, aucun fichier non suivi |
| Fichiers suivis | `README.md` uniquement (22 octets : `# RaymanLegendsAndroid`) |
| Workflows GitHub Actions | aucun (`.github/` absent) |
| Licence | aucune déclarée (`license: null`) |
| Visibilité | public, non fork, non archivé |
| Taille (API) | 0 Ko, 1 branche (`main`) |
| Config Git locale | `remote.origin.fetch` limité à `refs/heads/main` ; identité globale `XxUnkownxX387` |
| Indépendance BOTW | ✅ aucun remote, sous-module ou fichier lié à BOTWRecompAndroid |

**Conséquences :**

- L'historique doit être préservé : aucune réécriture, aucun `force push`, aucun nouveau dépôt.
- Il n'y a **rien à supprimer**. Les ajouts de la mission 0 sont purement documentaires.
- Le dépôt n'a ni licence ni CI : ce sont deux décisions à prendre (voir §14).
- Le `README` d'origine est conservé dans l'historique ; il a été enrichi, pas supprimé.

---

## 3. Cadrage

### 3.1 Appareil cible (fourni par l'utilisateur)

| Élément | Valeur |
|---|---|
| Modèle | Xiaomi 15T |
| OS | Android 16 |
| SoC | MediaTek Dimensity 8400 Ultra (8× Cortex-A725, ARMv9.2-A) |
| GPU | Mali-G720 MC7, 1,3 GHz — **Vulkan 1.3** (fiches techniques constructeur/agrégateurs) |
| Mémoire | LPDDR5X |
| ABI | ARM64 (`arm64-v8a`) |

> Le niveau Vulkan 1.3 provient de fiches techniques publiques (91mobiles, NanoReview).
> Il devra être **confirmé sur l'appareil** (`vulkaninfo`, propriétés du pilote) avant toute
> optimisation.

### 3.2 Jeu de référence (fourni par l'utilisateur)

- *Rayman Legends: Definitive Edition*, Nintendo Switch, version de base **1.0**,
  mise à jour **1.2** disponible.
- L'utilisateur possède légalement le jeu et ses fichiers.

### 3.3 Faits confirmés sur le jeu et sa version Switch

| Fait | Source |
|---|---|
| Moteur : **UbiArt Framework** | Wikipédia (Rayman Legends, UbiArt Framework) |
| Port Switch « Definitive Edition » co-développé par Pastagames, sorti le 2017-09-12 | Wikipédia |
| Switch : **1080p**, **~60 fps stable**, **≈2,9 Go** (textures compressées, chargements plus longs) | Digital Foundry (reprise NeoGAF) |
| Contenus spécifiques : tournoi Kung Foot, personnages jusque-là exclusifs, **jeu tactile** et **gyroscope**, multijoueur local sans fil jusqu'à 4 | Ubisoft (reprise Nintendo Everything) |
| Le jeu de base comporte 120+ niveaux, dont 40 niveaux *Origins* remasterisés, mode Kung Foot | Wikipédia |
| UbiArt a déjà tourné sur **Android ARM** : *Rayman Adventures* (2015), *Fiesta Run*, *Jungle Run* | Wikipédia (UbiArt Framework), Gamepressure, IBTimes |
| UbiArt PC utilise **Direct3D 9** (remplacé par DXVK/Vulkan dans les recompilations récentes) | README `BelmanteGu/RaymanOriginsPCRecomp` |
| Formats de données documentés par la communauté : `.ipk`, `.ckd`, `.isc/.tsc`, `.act`, `.frz`, `.anm/.skl/.pbk`, textures DDS, audio `RAKI`, vidéos Bink | RayDevWiki (formats UbiArt), Rayman Control Panel, ubi-canvas |

### 3.4 Ce qui reste inconnu (à lever par la mesure)

- Identité exacte du/des NSO de *RL:DE* 1.0 et 1.2 (noms de modules, Build IDs, tailles,
  nombre de fonctions).
- Différences entre 1.0 et 1.2 (NSO remplacé ? patch RomFS ?) et gestion du patch en couche.
- Sous-ensemble exact de **NVN** utilisé par UbiArt sur Switch (types de shaders, cibles de
  rendu, compute, textures, formats de profondeur).
- Services Horizon réellement importés (audio, hid, am, account, fs, time, nifm, etc.).
- Coût réel de la traduction Maxwell→SPIR-V pour les shaders du jeu.
- Comportement du pilote Mali-G720 sur les charges UbiArt (perf, bugs, thermique).
- Format de sauvegarde et contenu exact de la mise à jour 1.2.

> **Règle de rédaction :** tout ce qui précède est une **hypothèse** tant que la mesure sur
> le dump de l'utilisateur n'a pas été faite.

---

## 4. Projets existants vérifiés

Méthode : interrogation de l'API GitHub (métadonnées, README, arborescence, releases,
licence), consultation des wikis communautaires. Aucune affirmation « ce projet fonctionne »
n'est reprise sans source ; les dépôts sans code source sont traités comme **non vérifiables**.

### 4.1 Tableau récapitulatif

| Projet | URL | Objectif | État (2026-12-10) | Architecture / langages | Plateformes | Licence | Réutilisable ? | Limites |
|---|---|---|---|---|---|---|---|---|
| **edeegg/Legends-Recomp** | github.com/edeegg/Legends-Recomp | *Rayman Legends* (Xbox 360) recompilé, Android | Dernier push 2026-10-15 ; **README + icône seulement**, APK en releases (0.1.0, 0.2.0) | ReXGlue (annoncé) ; aucun code | Android | **aucune** | **Non** : pas de source, licence absente, provenance ambiguë (renommé depuis « Origins Recomp ») | Invérifiable ; bugs Mali signalés par l'auteur ; distribution binaire de code recompilé |
| **E5N97/Rayman-legends-iOS** | github.com/E5N97/Rayman-legends-iOS | *Rayman Legends* (Xbox 360) → iOS natif | Actif (push 2026-12-08), source présente (~1 Mo) | ReXGlue + backend **Metal** ; Obj-C++ | iOS/iPadOS | **aucune** | **Non** (pas de licence) ; architecture inspirante | Cible iOS/Metal, pas Android/Vulkan |
| **XDanfr/RaymanOriginsRecomp** | github.com/XDanfr/RaymanOriginsRecomp | *Rayman Origins* (Xbox 360) → desktop + **Android** | Fonctionnel selon l'auteur : Galaxy S23, 60 fps, Vulkan natif | XenonRecomp + ReXGlue, renderer Vulkan natif ; C++ | macOS, Android (desktop annoncé) | **GPL-3.0** | **Oui, sous GPL-3.0** (code source complet) | Moteur identique mais **jeu différent** ; pas de code *Legends* |
| **BelmanteGu/RaymanOriginsPCRecomp** | github.com/BelmanteGu/RaymanOriginsPCRecomp | *Rayman Origins* PC (x86-32) → x86-64/ARM64, Android | Release 1.0 ; 45 190 fonctions levées ; Android 11+ | Lift x86→C, D3D9→DXVK/Vulkan ; C | Linux, Windows, Android | **aucune** | **Non** (pas de licence explicite) | Jeu différent ; pas de réutilisation légale sans accord |
| **Hihoffff/RaymanOriginsRecomp-Switch** | github.com/Hihoffff/RaymanOriginsRecomp-Switch | *Rayman Origins* (Xbox 360) → **Switch** | Preview source, tests matériels partiels | ReXGlue + NVK ; C++ | Switch (homebrew) | **GPL-3.0** | Oui sous GPL-3.0 | Cible Switch, pas Android ; jeu différent |
| **edeegg/origins-recomp** | github.com/edeegg/origins-recomp | *Rayman Origins* (Xbox 360) → Android | README + icône, APK 0.1.0 | ReXGlue (annoncé) ; aucun code | Android | **aucune** | **Non** | Même schéma que Legends-Recomp : binaire sans source |
| **byvar/ubi-canvas-delta** | github.com/byvar/ubi-canvas-delta | Visualiseur/éditeur de niveaux UbiArt | Actif ; supporte Legends (PC/Vita/X360), Adventures (Android), Origins | Unity/C# ; BinarySerializer | Windows (Unity) | **aucune** | Documentation et formats utilisables ; **code non réutilisable** | Outil éditeur, pas runtime |
| **BinarySerializer/BinarySerializer.UbiArt** | github.com/BinarySerializer/BinarySerializer.UbiArt | (Dé)sérialisation des formats UbiArt | Maintenu (2026-03) | C#/.NET | Multi | **MIT** | **Oui** (outillage) | Pas de rendu ni de logique de jeu |
| **RayCarrot/RaymanControlPanel** | github.com/RayCarrot/RaymanControlPanel | Launcher/outils/modding Rayman, archives UbiArt | Très actif (2026-07) | C#/WPF | Windows | **MIT** | **Oui** (outillage) | Pas de runtime de jeu |
| **wukko/ubiart-secure-fat** | github.com/wukko/ubiart-secure-fat | Génération de `secure_fat.gf` | Stable mais ancien (2022) | Python | Multi | **MIT** | Oui (outillage) | Modding uniquement |
| **loriswit/rllib** | github.com/loriswit/rllib | Bibliothèque C++ assets/scènes *Legends* | Ancien (2018-2021) | C++17 | Desktop | **MIT** | Oui (référence) | Incomplet, non maintenu |
| **SwitchRECOMP-Dev/SwitchRECOMP** | github.com/SwitchRECOMP-Dev/SwitchRECOMP | Recompilateur statique Switch ARM64 → C | ★218, push 2026-11-08 | Python (lifter) + runtime C ; OpenGL, Vulkan optionnel | Windows, Linux | **AGPL-3.0** | Oui sous AGPL-3.0 | Runtime **desktop**, pas Android ; jeune |
| **fedebuonco/nxrt** | github.com/fedebuonco/nxrt | Runtime Switch réutilisable (loader, HLE, NVN→Metal/Vulkan) | ★4, 2026-10 | C | macOS/Windows/Linux | **Unlicense** | Oui (très permissif) | Pas de cible Android ; à porter |
| **LMWorks/CradleKit** | github.com/LMWorks/CradleKit | Kit runtime Switch/Switch 2, lifter + NVN→Vulkan | Très récent (2026-12) | C++ | Windows, Linux, macOS, PS5 | **GPL-3.0** | Oui sous GPL-3.0 | Pas d'Android ; interfaces instables |
| **Cor3Duo/kirikae** | github.com/Cor3Duo/kirikae | Recompilateur Switch en Rust | ★114, actif | Rust + Cranelift ; Vulkan 1.3 | Windows/Linux x64 | **MIT/Apache-2.0** | Oui | Cible desktop x64 (pas ARM64/Android) |
| **pgdepaula/Wanderlust** | github.com/pgdepaula/Wanderlust | Toolchain de recherche Switch AArch64 | Expérimental, non jouable | Rust | Windows x64 | **MIT** | Oui (recherche) | Ne fait pas tourner un jeu complet |
| **rexglue/rexglue-sdk** | github.com/rexglue/rexglue-sdk | Recompilation Xbox 360 PPC → C++ (runtime Vulkan/Metal) | ★1405, très actif | C++ | Desktop + Android (utilisé par des ports) | Licence permissive type BSD (dérivée de Xenia) | Oui | Cible **Xbox 360**, pas Switch |
| **hedge-dev/XenonRecomp** | github.com/hedge-dev/XenonRecomp | Lift PPC Xbox 360 → C++ | Actif | C++ | Multi | **MIT** | Oui | Xbox 360 uniquement |
| **mamcjr/BOTWRecompAndroid** (précédent, hors périmètre) | github.com/mamcjr/BOTWRecompAndroid | BOTW Switch → Android, NVN→Vulkan, recompilation **sur l'appareil** | Beta jouable sur un appareil test | C/C++ + Android | Android ARM64 | à vérifier | **Précédent architectural**, pas du code à copier | Autre jeu, autre code ; **dépôt non touché** |

### 4.2 Points saillants

- **« Legends-Recomp » existe bien**, mais c'est un dépôt **sans code** : README + icône,
  plus des APK publiés en releases. Son historique montre un renommage
  « Origins Recomp → Legends Recomp » et un « Add files via upload ». On ne peut donc pas
  vérifier ce qu'il contient, ni sa conformité, ni sa licence. **À ne pas considérer comme
  une base réutilisable ni comme une preuve de faisabilité.**
- **Aucun dépôt public vérifié ne fournit un port *Legends* Android avec code source.**
  Les seuls projets *Legends* sont : l'APK sans source ci-dessus et le port iOS (sans licence).
- Les recompilations d'*Origins* sont, elles, **réelles, documentées et sous licence libre**
  (GPL-3.0) pour les deux projets majeurs. C'est la **meilleure référence d'architecture**
  disponible, car *Origins* et *Legends* partagent UbiArt.
- Les outils de données UbiArt réutilisables sont **MIT** (`BinarySerializer.UbiArt`,
  `RaymanControlPanel`, générateur de `secure_fat`).
- Les runtimes Switch sont **jeunes** (novembre-décembre 2026) et **desktop-first** ;
  aucun ne cible Android nativement à ce jour, sauf le précédent BOTW.
- Le portage iOS de *Legends* prouve (si l'on accepte les affirmations du dépôt) que le
  binaire **Xbox 360** de *Legends* se laisse recompiler ; il ne prouve rien pour la
  version **Switch**.

### 4.3 Ce qu'on peut réutiliser, et sous quelles conditions

| Besoin | Composant | Licence | Condition |
|---|---|---|---|
| Lecture/écriture de formats UbiArt (outils) | BinarySerializer.UbiArt | MIT | Conserver le copyright |
| Inspection d'archives / modding | RaymanControlPanel (MIT), ubiart-secure-fat (MIT) | MIT | Conserver le copyright |
| Runtime Switch / HLE / NVN→Vulkan | nxrt (Unlicense), CradleKit (GPL-3.0), SwitchRECOMP (AGPL-3.0) | selon projet | **Choix de licence du dépôt à faire** ; AGPL/GPL contaminent le projet |
| Référence d'architecture Android + Vulkan | XDanfr/RaymanOriginsRecomp | GPL-3.0 | Ne copier que si le projet est GPL-3.0 |
| Recompilation Xbox 360 (voie de repli) | ReXGlue, XenonRecomp | permissives | OK avec notices |

> **Aucun code ne sera copié avant vérification de licence et conservation des notices.**

---

## 5. Analyse du moteur UbiArt

### 5.1 Ce qui est établi

- Moteur **2.5D** propriétaire, C++, développé par Ubisoft Montpellier, orienté production
  artistique (scènes, acteurs, animations, frises).
- **Scènes** (`.isc`, `.tsc`) contenant des acteurs (`.act`), des frises (`.frz`, `mrz`) et
  des sous-scènes ; les données « cuites » sont binaires (`.ckd`, `.isg`).
- **Animation** : squelettes (`.skl`), pistes (`.anm`), banques de patches UV (`.pbk`),
  meshes 3D (`.m3d/.a3d/.s3d`) pour les boss et éléments 3D.
- **Rendu** : sprites/textures cuites en DDS (`.tga/.png` portant un en-tête UbiArt),
  shaders matériels (`.msh`), éclairage dynamique introduit avec *Legends*.
- **Ressources** : archives `.ipk` + `secure_fat.gf` (index global), `atlascontainer`,
  `sgscontainer`, `localisation.loc8`.
- **Audio** : moteur **RAKI** à partir de *Legends* (les `.wav` sont convertis au format du
  moteur audio) ; vidéos **Bink** (`.bik`).
- **Plateformes** : PC (D3D9), Xbox 360 (D3D9/Xenos), PS3, Wii U (GX2), Vita, PS4/Xbox One,
  Switch (**NVN**), Android/iOS (*Adventures*, *Fiesta Run*, *Jungle Run*).

### 5.2 Ce qui est propre à la Switch

- CPU **ARM64** (ARMv8-A), donc **même architecture d'instruction** qu'Android ARM64 :
  la recompilation ne change pas de jeu d'instructions, ce qui supprime la surcouche
  d'émulation CPU.
- API graphique **NVN** (API explicite, proche de Vulkan/Metal dans l'esprit) ; les jeux
  embarquent des shaders **Maxwell** qu'il faut traduire vers SPIR-V.
- Services **Horizon OS** (fs, hid, am, account, time, audio, nv/nvdrv…), à réimplémenter
  en HLE.
- **Inconnu** : le sous-ensemble exact de NVN et de services utilisé par *RL:DE*. C'est
  précisément ce que la mission 1 doit mesurer.

### 5.3 Conséquences pour le portage

UbiArt est un moteur **léger** en charge GPU (2D, quads, peu de shaders) : les
recompilations d'*Origins* atteignent 60 fps sur des GPU mobiles modestes. Le risque n'est
donc **pas** la puissance du Mali-G720, mais la **fidélité de la couche NVN** et la
**traduction des shaders**.

---

## 6. Technologies Android : comparatif et choix

| Sujet | Option A | Option B | Recommandation |
|---|---|---|---|
| Langage natif | C++17/20 + NDK | Rust | **C++20 + NDK** : écosystème des runtimes existants, Vulkan, FFmpeg, SDL |
| Interface | Kotlin + Jetpack | Java | **Kotlin** (UI, SAF, réglages, cycle de vie) |
| Graphique | **Vulkan 1.3** | OpenGL ES 3.2 | **Vulkan** : NVN est une API explicite → correspondance directe (command buffers, descriptors, barrières) ; GLES imposerait un traducteur d'état lourd et fragile. Mali-G720 annonce Vulkan 1.3. GLES seulement en secours d'urgence. |
| Surface / entrée | **GameActivity** (AndroidX) | NativeActivity, SDL3 | **GameActivity** pour l'intégration JNI/UI ; **SDL3** optionnel pour manettes/audio si le portage le justifie |
| Build | **CMake + Ninja** | ndk-build | **CMake** (standard NDK, CI) |
| Audio | **AAudio** (min API 26) | OpenSL ES, Oboe | **AAudio**, éventuellement via **Oboe** pour la latence et la compatibilité |
| Stockage | **SAF** (import du dump) | accès direct | **SAF** : l'utilisateur choisit le dossier de son dump, copie ou lecture en place |
| Entrées | Android `InputDevice` + tactile | SDL3 | **Android natif** + couche tactile maison (manettes BT/USB, gyro) |
| ABI | **arm64-v8a** | x86_64 | **arm64-v8a** uniquement (appareil cible) |
| Résolution | rendu interne adaptatif | natif | **rendu interne 720p/1080p + upscale** ; cible 60 fps |

**Justification de Vulkan, sans argument « parce que c'est plus récent » :**

1. NVN et Vulkan partagent le même modèle (tampons de commandes, ensembles de descripteurs,
   ressources persistantes, barrières explicites). La traduction est **structurelle**, pas
   une émulation d'état.
2. Les runtimes Switch existants (nxrt, CradleKit, SwitchRECOMP) exposent déjà NVN→Vulkan.
3. UbiArt dessine surtout des quads : le jeu de fonctionnalités Vulkan réellement nécessaire
   est réduit.
4. Repli GLES possible pour certaines puces, mais cela doublerait le travail de backend.

---

## 7. Comparatif des architectures

### A. Portage natif avec réimplémentation des composants

- **Faisabilité : très faible.** La logique de jeu (gameplay, collisions, scripts, UI,
  progression, audio) est dans le binaire propriétaire ; le code source d'UbiArt n'est pas
  public ; réécrire *Legends* niveau par niveau est un projet de plusieurs années.
- **Complexité : maximale.**
- **Performances : excellentes** (code natif sur mesure).
- **Android : excellent.**
- **Risques :** fidélité impossible, charge de travail rédhibitoire, risque juridique accru
  (recréation d'assets).
- **Verdict : rejeté.**

### B. Couche de compatibilité réutilisant des composants autorisés

- **Faisabilité : partielle.** Excellente pour le **runtime** (loader, HLE Horizon, NVN→Vulkan,
  audio, entrées), insuffisante seule pour la **logique du jeu** (qui reste dans le binaire).
- **Complexité : élevée** (services, synchronisation, GPU), mais bornée.
- **Performances : bonnes** si les appels chauds sont traduits finement.
- **Android : bonne**, avec un travail de portage (les runtimes existants sont desktop).
- **Risques :** couverture HLE incomplète, bugs de pilote, maintenance.
- **Verdict : indispensable, mais **combiné** à C.**

### C. Recompilation à partir de composants source légalement disponibles

- **Faisabilité : la plus crédible.** Le binaire Switch ARM64 est levé en C, compilé pour
  Android ARM64, et exécuté sur un runtime HLE avec NVN→Vulkan.
- **Complexité : élevée mais outillée** (lifters et runtimes existent).
- **Performances : proches du natif** (pas d'émulation CPU ; surcoût limité à la couche
  mémoire/GPU).
- **Android :** c'est la voie déjà utilisée par les ports Switch→Android (précédent BOTW).
- **Risques :** jeunesse des outils Switch, shaders Maxwell, services Horizon, droit de
  distribution (voir §13).
- **Dépendances :** lifter (CradleKit/nxrt/SwitchRECOMP ou développement interne), Vulkan,
  NDK, FFmpeg (Bink), Oboe/AAudio.
- **Temps :** voir §10 (ordre de grandeur : plusieurs mois, fortement dépendant du spike).

### Recommandation argumentée

> **C + B.** Recompilation statique du binaire Switch de l'utilisateur, exécutée par un
> runtime Android qui réimplémente Horizon OS et traduit NVN en Vulkan.
>
> **Pourquoi la Switch et pas la Xbox 360 ?** Parce que la cible fonctionnelle est la
> **Definitive Edition** (contenus, tactile, gyro, Kung Foot), que la Switch est déjà ARM64
> (donc pas de surcoût PPC→ARM), et que l'utilisateur possède cette version. La voie Xbox 360
> est **mieux outillée** (ReXGlue, deux projets *Origins* aboutis) mais donnerait la version
> 2013, pas la DE. Elle reste un **plan de repli** si le spike Switch échoue.
>
> **Porte de décision obligatoire** à la fin de la mission 1 : si le dump ne se laisse pas
> lever proprement, ou si l'inventaire NVN/shaders est trop complexe, on réévalue.

---

## 8. Architecture logicielle recommandée

```text
┌────────────────────────── Application Android (Kotlin) ──────────────────────────┐
│  Launcher · Import du dump (SAF) · Réglages · Manette/tactile · Overlay · Saves  │
└───────────────────────────────────┬──────────────────────────────────────────────┘
                                    │ JNI (GameActivity)
┌───────────────────────────────────▼──────────────────────────────────────────────┐
│                 Runtime natif — C++20 / NDK / Vulkan 1.3                          │
│                                                                                  │
│  loader      NSO/NPDM, segments, relocations, ExeFS/RomFS, patch 1.2 en couche    │
│  cpu         mémoire invitée (VA invité = VA hôte), threads, dispatch AOT        │
│  horizon     SVC kernel, IPC, services : fs, hid, am, account, time, audio, nv    │
│  gpu         NVN → Vulkan : commandes, textures, render targets, Maxwell→SPIR-V  │
│  audio       nn::audio → AAudio (faible latence, resampling)                     │
│  input       hid → manettes Android, tactile, gyroscope                          │
│  fs          lecture RomFS, écriture saves, import/export                        │
│  debug       logs, captures, overlay perf, symboles                              │
└───────────────────────────────────┬──────────────────────────────────────────────┘
                                    │ code invité recompilé (C), lié statiquement
┌───────────────────────────────────▼──────────────────────────────────────────────┐
│        Code du jeu recompilé AOT — généré localement, JAMAIS commité             │
└──────────────────────────────────────────────────────────────────────────────────┘

Outils hors appareil : lifter AArch64→C, générateur de shaders SPIR-V, analyse de dump,
packaging. Exécutables sur PC ; option « build sur l'appareil » étudiée plus tard.
```

### 8.1 Choix structurants

1. **Mémoire invitée = mémoire hôte.** Réserver une plage d'adresses (VA 39 bits) et y
   mapper les segments invités ; les accès mémoire du code levé deviennent des accès directs
   (pas de traduction par instruction).
2. **Dispatch direct** des fonctions (adresse invitée = adresse hôte) ; sauts indirects via
   table de correspondance.
3. **Threads** invités → threads hôtes, avec primitives de synchronisation compatibles
   Horizon (mutex, events, waitables).
4. **GPU** : traduction des shaders **à l'avance** (les shaders sont dans les données du jeu),
   mise en cache locale des SPIR-V. Aucun shader du jeu dans le dépôt.
5. **Audio** : le mixage RAKI reste dans le code recompilé ; la couche HLE fournit des
   tampons PCM à AAudio.
6. **Données** : lecture directe du RomFS de l'utilisateur ; la mise à jour 1.2 est appliquée
   comme une couche de fichiers prioritaire (layered FS).
7. **Aucune donnée propriétaire dans le dépôt ni dans la CI.**

### 8.2 Découpage en modules (cible)

| Module | Responsabilité | Langage |
|---|---|---|
| `app/` | UI, import, réglages, permissions, overlay | Kotlin |
| `runtime/loader` | NSO/NPDM, ExeFS/RomFS, patch | C++ |
| `runtime/cpu` | mémoire, threads, dispatch | C++ |
| `runtime/horizon` | SVC/IPC/services HLE | C++ |
| `runtime/gpu` | NVN→Vulkan, shaders, textures | C++ |
| `runtime/audio` | nn::audio→AAudio | C++ |
| `runtime/input` | hid→Android | C++ |
| `lifter/` | AArch64→C, analyse, tables de sauts | C++/Python/Rust |
| `tools/` | inspecteur de dump, shader tool, packaging | Python/C++ |
| `tests/` | tests unitaires, fixtures synthétiques | C++ |

---

## 9. Plan de développement

Chaque étape a un **critère de validation mesurable**. Aucune étape ne dépend de données
propriétaires versionnées.

### Étape 0 — Audit (terminée)
- **Livrable :** ce document.
- **Validation :** remote/branche/historique conformes ; état de l'art sourcé.

### Étape 1 — Socle du dépôt et CI à blanc
- **Contenu :** choix de licence, structure de dossiers, CMake + Gradle minimal, APK vide
  « hello Vulkan » (sans jeu), workflow CI.
- **Validation :** la CI produit un APK `arm64-v8a` installable ; tests unitaires verts ;
  aucun fichier de jeu dans le dépôt.

### Étape 2 — Outil d'inspection du dump (local)
- **Contenu :** CLI qui lit ExeFS/RomFS de l'utilisateur, liste NSO, Build ID, imports,
  services, taille, shaders détectés ; sortie **métadonnées uniquement**.
- **Validation :** l'utilisateur exécute l'outil sur son dump ; on obtient un inventaire
  (noms de modules, nombres de fonctions, imports NVN/Horizon) sans jamais transférer le jeu.

### Étape 3 — Lifter et exécution « hello world »
- **Contenu :** intégration/adaptation d'un lifter AArch64→C ; exécution d'un **homebrew**
  ARM64 légal (NRO de test) sur desktop.
- **Validation :** le homebrew s'exécute, les sauts indirects et la mémoire invitée sont
  corrects ; tests de régression.

### Étape 4 — Boot du jeu sur desktop (titre)
- **Contenu :** loader NSO + HLE minimal (fs, hid, am, time, account) + NVN→Vulkan minimal.
- **Validation :** écran-titre affiché sur GPU desktop avec le dump de l'utilisateur ;
  aucune donnée du jeu dans le dépôt.

### Étape 5 — Audio et vidéo
- **Contenu :** nn::audio→AAudio (desktop d'abord), décodage Bink via FFmpeg, synchro A/V.
- **Validation :** musique et effets synchrones ; cinématique lisible.

### Étape 6 — Entrées
- **Contenu :** hid HLE, manette Bluetooth/USB, tactile, gyroscope, remapping.
- **Validation :** un niveau se termine avec manette **et** avec commandes tactiles.

### Étape 7 — Portage Android
- **Contenu :** GameActivity, SAF, cycle de vie, thermique, cache shaders, profilage Mali.
- **Validation :** niveau jouable sur Xiaomi 15T ; pas de crash 30 min ; fps cible documenté.

### Étape 8 — Complétude et stabilité
- **Contenu :** passe sur tous les mondes, boss, Kung Foot, défis, sauvegardes, mise à jour 1.2.
- **Validation :** parcours complet documenté ; sauvegarde/reprise ; liste de bugs connus.

### Étape 9 — Optimisation et publication technique
- **Contenu :** perf, mémoire, batterie, réglages, notices, build reproductible.
- **Validation :** budget thermique/fps sur l'appareil ; documentation de build.

> Les durées sont volontairement absentes : elles dépendront de l'inventaire de l'étape 2.
> Fournir un chiffre avant la mesure serait une hypothèse déguisée en plan.

---

## 10. Structure GitHub proposée

```text
RaymanLegendsAndroid/
├─ README.md
├─ LICENSE                      # à choisir (voir §14)
├─ NOTICE.md                    # notices tierces (obligatoire si MIT/BSD/GPL)
├─ .gitignore
├─ .github/
│  └─ workflows/
│     └─ ci.yml                 # à créer à l'étape 1, pas avant
├─ docs/
│  ├─ audit/MISSION-0.md
│  ├─ research/PROJECTS.md      # veille maintenue
│  ├─ research/UBIART.md        # formats et moteur
│  ├─ architecture/OVERVIEW.md
│  └─ plan/ROADMAP.md
├─ app/                         # module Android (Kotlin)
│  ├─ build.gradle.kts
│  └─ src/main/...
├─ runtime/                     # natif C++ (loader, cpu, horizon, gpu, audio, input)
│  └─ CMakeLists.txt
├─ lifter/                      # AArch64→C
├─ tools/                       # inspecteur de dump, shaders, packaging
├─ third_party/                 # dépendances épinglées, notices
└─ tests/
```

**Règles :**

- `private/`, `game/`, `romfs/`, `exefs/`, `*.nso`, `*.nca`, `*.xci`, `*.ipk`, `*.bik`,
  clés et shaders générés : **ignorés** (voir `.gitignore`).
- Pas de sous-module vers BOTWRecompAndroid ni vers un autre dépôt du projet.
- Un fichier = une responsabilité ; pas de binaires dans Git.

---

## 11. GitHub Actions : besoins et limites

### 11.1 Contrainte fondamentale

La CI **ne peut pas** compiler le jeu : elle n'a pas — et ne doit jamais recevoir — le
binaire de l'utilisateur, les clés ou les données. Le workflow décrit dans la mission
(« OpenCode modifie → GitHub Actions compile → APK ») ne peut donc produire que :

1. **l'APK du runtime** (sans code de jeu), et
2. **les outils** (lifter, inspecteur, générateur de shaders).

Le **code recompilé** est généré **localement** (PC de l'utilisateur, ou sur l'appareil
comme le fait le précédent BOTW Android), puis chargé par l'application. C'est la seule
architecture compatible avec l'absence de données propriétaires dans la CI.

### 11.2 Besoins techniques d'un workflow NDK

| Besoin | Détail |
|---|---|
| Runner | `ubuntu-latest` (gratuit pour un dépôt public) |
| JDK | 17 ou 21 (AGP récent) |
| SDK/NDK | Android SDK + **NDK épinglé** (r27/r28), CMake ≥ 3.22, Ninja |
| Cible | `arm64-v8a` uniquement (réduit le temps de build) |
| Cache | Gradle, `~/.cache/ccache`, NDK/SDK, dépendances CMake |
| Vulkan | en-têtes + loader ; tests hors appareil via **lavapipe** (Vulkan logiciel) |
| Tests | unitaires C++ (mémoire, loader, tables de sauts), tests de traduction de shaders sur fixtures synthétiques |
| Artefacts | APK debug, symboles natifs (`*.so` + `*.sym`), rapports de tests |
| Signature | keystore de **release local** ; en CI, debug uniquement ou secret GitHub |
| Interdits | pas de données de jeu, pas de secrets en clair, pas de déchiffrement |

### 11.3 Découpage CI proposé (à implémenter à l'étape 1)

1. **`build`** (push/PR) : lint + build natif + APK debug + tests.
2. **`host-tests`** : runtime sur Linux, fixtures, lavapipe.
3. **`release`** (tag) : APK signé (secret), notes, artefacts.

> Aucun workflow n'est créé maintenant : il n'y a ni structure de build ni dépendances
> connues. Créer un YAML fictif serait une fausse promesse.

---

## 12. Risques

| Risque | Probabilité | Impact | Mitigation |
|---|---|---|---|
| Traduction Maxwell→SPIR-V incomplète | Moyenne-élevée | Bloquant visuel | Inventaire des shaders dès l'étape 2 ; tests par shader ; repli sur rendu natif par interception des draws |
| Couverture NVN insuffisante | Moyenne | Bloquant | Implémenter par « ce que le jeu appelle », mesuré, pas par spec complète |
| Runtime Switch desktop-only | Élevée | Retard | Porter nxrt/CradleKit sur Android (NDK/Vulkan/AAudio) ; s'appuyer sur le précédent BOTW |
| Bugs pilote Mali | Moyenne | Perf/crash | Tests précoces sur l'appareil ; chemins de repli ; suivi des rapports d'autres ports |
| Performance insuffisante | Faible | Qualité | UbiArt est léger ; rendu interne adaptatif ; 30/60 fps configurables |
| Chaîne de build lourde | Moyenne | Vélocité | CI cache, build arm64 seul, builds incrémentaux |
| Droit de distribution | **Élevée** | **Blocage** | Aucun code/données dérivés publiés ; génération locale ; notice légale |
| Perte de l'historique Git | Faible | Élevée | Interdiction de `force push`, pas de réécriture |

---

## 13. Cadre légal et éthique

- **Aucune protection technique contournée** : pas de clés, pas de déchiffrement, pas
  d'outil d'extraction fourni. L'utilisateur part de fichiers déjà extraits de sa propre copie.
- **Aucune ressource du jeu dans le dépôt** ni dans les artefacts CI : ni modèle, ni texture,
  ni audio, ni vidéo, ni code recompilé, ni shader du jeu.
- La recompilation statique produit une **œuvre dérivée** du logiciel original. Sa
  **distribution** est juridiquement risquée et n'est pas l'objet du dépôt. Le dépôt ne
  contient que des **outils** et du **code original**.
- Les composants tiers sont utilisés **conformément à leur licence** (MIT/BSD : notices ;
  GPL/AGPL : le projet deviendrait lui-même GPL/AGPL — décision à assumer).
- Projet **non affilié** à Ubisoft ou Nintendo ; les marques appartiennent à leurs détenteurs.
- Ce document n'est **pas un avis juridique**.

---

## 14. Décisions à prendre avant la mission 1

1. **Licence du dépôt** :
   - **GPL-3.0** : permet de réutiliser `XDanfr/RaymanOriginsRecomp` et `CradleKit` ;
     impose la réciprocité.
   - **MIT/Apache-2.0** : compatible avec `nxrt` (Unlicense), `BinarySerializer.UbiArt` (MIT),
     `ReXGlue` ; interdit de copier du code GPL/AGPL.
   - **Pas de licence** : équivaut à « tous droits réservés » et bloque toute réutilisation.
2. **Stratégie** : Switch d'abord (recommandé) ou Xbox 360 d'abord (plus rapide, mauvais
   contenu) — ou les deux en parallèle avec un socle commun.
3. **Accès au dump** : confirmer que l'utilisateur peut exécuter localement l'inspecteur sur
   un dossier ExeFS/RomFS extrait (1.0 et 1.2).
4. **Périmètre matériel** : Xiaomi 15T seul, ou objectif de compatibilité élargie ARM64 ?
5. **Interaction** : manette obligatoire, tactile seul, ou les deux dès le MVP ?

---

## 15. Sources consultées (2026-12-10)

**Dépôt et API GitHub**

- `XxUnkownxX387/RaymanLegendsAndroid` (API repos/branches/contents/actions).
- `edeegg/Legends-Recomp`, `edeegg/origins-recomp`, `E5N97/Rayman-legends-iOS`.
- `XDanfr/RaymanOriginsRecomp`, `BelmanteGu/RaymanOriginsPCRecomp`,
  `Hihoffff/RaymanOriginsRecomp-Switch`.
- `byvar/ubi-canvas-delta`, `BinarySerializer/BinarySerializer.UbiArt`,
  `RayCarrot/RaymanControlPanel`, `wukko/ubiart-secure-fat`, `loriswit/rllib`.
- `SwitchRECOMP-Dev/SwitchRECOMP`, `fedebuonco/nxrt`, `LMWorks/CradleKit`,
  `Cor3Duo/kirikae`, `pgdepaula/Wanderlust`, `rexglue/rexglue-sdk`,
  `hedge-dev/XenonRecomp`.
- `mamcjr/BOTWRecompAndroid` (lecture seule, précédent Android).

**Documentation moteur / formats**

- RayDevWiki — UbiArt Framework, formats : <https://raydev.wiki/ubiart:fileformats>
- RayDevWiki — vue d'ensemble : <https://raydev.wiki/ubiart:overview>
- Wiki `byvar/ubi-canvas` (types de fichiers) : <https://github.com/byvar/ubi-canvas/wiki/File-types>
- Rayman Control Panel (archives `.ipk`, modding) : <https://github.com/RayCarrot/RaymanControlPanel>

**Jeu / version Switch**

- Wikipédia — *Rayman Legends* : <https://en.wikipedia.org/wiki/Rayman_Legends>
- Wikipédia — *UbiArt Framework* : <https://en.wikipedia.org/wiki/UbiArt_Framework>
- Digital Foundry (analyse Switch, reprise NeoGAF) :
  <https://www.neogaf.com/threads/digital-foundry-rayman-legends-on-switch-isnt-really-definitive.1431947>
- Nintendo Everything (contenus DE, tactile/gyro/4 joueurs) :
  <https://nintendoeverything.com/rayman-legends-definitive-edition-4-players-wirelessly-new-kung-foot-features-touch-screen-gyroscope-features>
- Gamepressure — *Rayman Adventures* (UbiArt sur Android, 60 fps) :
  <https://www.gamepressure.com/games/rayman-adventures/z1436d>
- IBTimes — annonce *Rayman Adventures* (UbiArt sur mobile) :
  <https://www.ibtimes.co.uk/ubisoft-announces-rayman-adventures-mobile-1509848>

**Matériel**

- 91mobiles — Dimensity 8400 Ultra (Mali-G720 MC7, Vulkan 1.3) :
  <https://www.91mobiles.com/processor/mediatek-dimensity-8400-ultra-pdp>
- NanoReview — Dimensity 8400 (Vulkan 1.3) : <https://nanoreview.net/en/soc/mediatek-dimensity-8400>

---

## 16. Prompt de la mission 1

À utiliser tel quel pour démarrer l'étape suivante.

```text
MISSION 1 — SOCLE TECHNIQUE ET INSPECTION DU DUMP

Contexte : le dépôt XxUnkownxX387/RaymanLegendsAndroid contient l'audit de la mission 0
(docs/audit/MISSION-0.md). Lis-le intégralement avant d'agir. Travaille uniquement sur
la branche main de CE dépôt, préserve l'historique, ne crée aucun autre dépôt, ne touche
à aucun autre projet (notamment pas BOTWRecompAndroid).

Objectif : mettre en place le socle technique minimal et l'outil d'inspection du dump,
SANS développer de moteur et SANS commiter de données de jeu.

Livrables :
1. Structure de dépôt conforme à docs/audit/MISSION-0.md §10 :
   app/ (Kotlin), runtime/ (C++20/NDK), lifter/, tools/, tests/, third_party/, docs/.
2. Application Android minimale ("hello Vulkan") :
   - Gradle + CMake + NDK épinglé, ABI arm64-v8a uniquement ;
   - une surface Vulkan qui s'initialise et affiche une couleur unie ;
   - aucun code ni asset de jeu.
3. Outil `tools/rlinspect` (Python ou C++) qui, exécuté LOCALEMENT par l'utilisateur :
   - lit un dossier ExeFS/RomFS extrait (1.0 et 1.2) ;
   - liste les NSO, leurs Build IDs, tailles, segments, imports ;
   - inventorie les services Horizon et les symboles NVN utilisés ;
   - liste les shaders/candidates SPIR-V et les fichiers .ipk présents ;
   - n'écrit que des MÉTADONNÉES (jamais le contenu du jeu).
4. Workflow CI (.github/workflows/ci.yml) :
   - build reproductible de l'APK (sans jeu) ;
   - tests unitaires ;
   - artefacts APK + symboles ;
   - aucun secret, aucune donnée propriétaire.
5. Documentation : docs/architecture/OVERVIEW.md, docs/plan/ROADMAP.md,
   docs/research/PROJECTS.md (veille reprise de l'audit), NOTICE.md (dépendances).
6. Décision de licence : applique celle validée par l'utilisateur ; sinon demande.

Contraintes :
- Ne pas fournir d'outil de déchiffrement, de clé ou de firmware.
- Ne pas copier de code tiers sans vérifier sa licence et conserver les notices.
- Ne pas prétendre qu'une fonctionnalité marche sans l'avoir exécutée.
- Ne pas inventer de mesures : si un test dépend de l'appareil ou du dump, le documenter
  comme "à exécuter par l'utilisateur".

Critères de validation :
- `./gradlew assembleDebug` produit un APK arm64-v8a installable ;
- la CI passe au vert ;
- `rlinspect` s'exécute sur un jeu de test synthétique fourni dans tests/ ;
- aucun fichier ignoré par .gitignore n'est suivi ;
- l'APK s'ouvre sur le Xiaomi 15T et affiche la surface Vulkan (test utilisateur).

Commence par vérifier le remote et la branche, puis présente un plan court avant d'écrire.
```
