# NOTES

## 2026-12-28 — twatch fiable

- `runtime/dispatch.c` : le moniteur de la page autour de `0x340127878` garde la page en lecture seule.
  Sur un store qui faut, l’instruction fautive est émulée (`/proc/self/mem`) et sautée (`pc += 4`) ;
  la page reste PROT_READ, donc chaque écriture suivante est vue à nouveau, sans fenêtre de réarmage.
- `runtime/platform/android.c` / `runtime/platform.h` : `rt_fault_watch` reçoit le `ucontext` pour
  l’émulation ; l’appel passe `uc`.
- `MainActivity.kt` : l’export garde toutes les lignes `[twatch]` dans une section `===== TWATCH =====`,
  même si le journal principal est coupé à 500 lignes avant le crash.
- Tests statiques : `tests/test_runtime_contracts.py` couvre l’émulation et l’export des lignes `[twatch]`.
- Test hôte page témoin : `tests/twatch_witness.c` + `tests/test_twatch_witness.py` (store sur page
  PROT_READ = SIGSEGV ; pwrite via `/proc/self/mem` acceptée, valeur écrite confirmée).
- CI (run relancé pour `44c731d`, run 52314876654) : succès des deux jobs ; exécution initiale annulée
  par priorité concurrente, relancée sans nouveau push.
- Livraison : APK release signé copié dans `/storage/emulated/0/Download/RaymanLegendsAndroid-ece412f-release.apk`
  (sha256 `3b6f39b863c38010d03c5fec22faf48e89f9dabcb21c742124d49b1862f55ca3`), issu du head de branche
  (`ece412f`). Vérifié dans l'APK : `libmain.so` contient `/proc/self/mem` (émulation) et le dex contient
  `===== TWATCH =====` (export des lignes `[twatch]`).
- Audio : non touché pour l’instant (mission séparée).

## 2026-12-28 — audio (en cours)

- La seule WAV trouvée (`/storage/emulated/0/Download/Rayman beta/raylegends-audio.wav`) est silencieuse
  (119 040 trames, toutes à 0.0) et date d’avant la capture postmix de `48053da` : elle ne peut donc
  servir d’élément de comparaison.
- Dans le code actuel, `renderer_tick` fait un seul `SDL_PutAudioStreamData(r->stream, out, frame_bytes)`
  par rendu, et `audout_thread` un seul par buffer : aucune double mise dans le flux d’un même stream.
- Le « double push » dans `renderer_tick` n’est pas confirmé : la source actuelle ne fait qu’un
  `SDL_PutAudioStreamData(r->stream, out, frame_bytes)` par rendu, et un seul par buffer dans `audout_thread`.
  Or les deux devices (audren, audout) partagent le même postmix de capture (`audio_wav_attach` sur
  `r->stream` et sur `a->stream`), donc toute frame envoyée sur les deux flux apparaîtrait deux fois dans le
  WAV. Confirmation impossible sans appareil ADB (aucun `adb devices`) : le WAV postmix récent (20 s) n’a
  pas pu être récupéré ; la correction du son est donc encore en attente.

## 2026-12-29 — vérification du brouillon agentA (#437 / #438, classe 46)

Source brute : export `rayman_logcat.txt` (lignes 28314 à 28323), pas le rapport.

### Prouvé par les lignes brutes

- **#437** (`entry #437` ligne 28314, `frames` 28315, `stack` 28316) :
  - `where=0xa0b018`, `block=0000000369201700`, `slot=0000000340127878`,
    `old_head=0000000369234a00`, `class=46`, `thread=80/101`, `tpidr=0000000340127418`,
    `double_free=1`, `dup_seq=436`, `lr=0000000100a0aff4` (site du traceur free-list),
    `sp=000000033ffffa10`, `fp=000000033ffffa20`.
  - Pile invitée : premier retour `00000001009f1e34` (après `bl 0xa09ea4` à `0x9f1e30`),
    puis `0000000100823f88` (après `bl 0x9f1c24` à `0x823f84`), puis `0000000100942548`.
  - Chaîne : `f_7000823e80` appelle `f_70009f1c24` en `0x823f84` ; dans
    `f_70009f1c24`, le nettoyage fait `mov x0, x19` en `0x9f1e2c` puis `bl 0xa09ea4`
    en `0x9f1e30` (insertion free-list `0xa0b018`, retour `0x9f1e34`).
  - Pointeur : `x19` de `f_70009f1c24` est son argument `x0` (`mov x19, x0` en
    `0x9f1c48`), écrit par l'appelant dans **`[x19_appelant + 0x88]`** (`str x20, [x19, #136]`
    en `0x823f80`), après allocation de `0x6f0` en `0x823f5c`/`0x823f64`. Le bloc libéré
    vient donc du champ **+0x88** de l'objet appelant.

- **#438** (`entry #438` ligne 28319, `frames` 28320, `stack` 28321) :
  - `where=0xa0b018`, `block=0000000369201700` (même bloc que #437),
    `slot=0000000340127878`, `old_head=0000000369201700` (le bloc vient d'être mis en tête
    par #437), `class=46`, `thread=80/101`, `tpidr=0000000340127418`, `double_free=1`,
    `dup_seq=437`, `lr=0000000100a0aff4`, `sp=000000033ffffa60`, `fp=000000033ffffa70`.
  - Pile invitée : premier retour **`0000000100824054`** (après `bl 0xa09ea4` à `0x824050`),
    puis `0000000100942548`. **Pas `0xa002cc`** : le retour `0x824054` appartient à
    `f_7000823e80`, pas au wrapper `f_7000a002cc` (appelé seulement plus loin en `0x824074`,
    retour `0x824078`).
  - Chaîne : `f_7000823e80` recharge `x20 = [x19, #136]` en `0x823f88` (ou `0x823fa0`,
    `0x823fb8`, `0x823fd4`), passe par le nettoyage `0x823fdc`, puis `mov x0, x20` en
    `0x82404c` et `bl 0xa09ea4` en `0x824050` (retour `0x824054`).
  - Pointeur : **`[x19_appelant + 0x88]`**, le même champ que #437, et non `c+0x58`.
    Le rapport qui donne `LR=a002cc` pour #438 et fait venir son pointeur de `c+0x58`
    est donc contredit par les lignes brutes et le désassemblage.

### Non prouvé par les logs actuels / ajout d’un seul log

- Les lignes brutes ne contiennent pas les valeurs dynamiques de `x19`,
  `[x19+0x88]`, `[x19+0x58]` ni `w0` au retour de `0x9f1c24` ; l’origine exacte des
  pointeurs ci-dessus vient du désassemblage et des retours de pile, pas d’une lecture
  mémoire journalisée à ce point.
- Un seul log d’observation est ajouté via `tools/patches.py` (patch `0x7000823f88`,
  qui préserve le `ldr x20, [x19, #136]` d’origine) : `rt_tls_9f1c24_post` dans
  `runtime/kernel.c` émet `[tls-post] 9f1c24` avec `w0`, `x19`, `[x19+0x88]`,
  `[x19+0x58]`, le dernier pointeur libre classe 46 (`freed`, `seq`) et le précédent.
  Aucune modification du comportement du jeu.
- **En attente** : exécuter l’APK sur appareil et relire `[tls-post]` pour confirmer
  `[x19+0x88] == 0x369201700`, la valeur de `[x19+0x58]` et le `w0` qui mène à
  `0x823fdc`. Le mécanisme racine (double free du même objet entre le nettoyage de
  `f_70009f1c24` et celui de `f_7000823e80`) est constaté, mais aucune correction du jeu
  n’est faite ici.
- Tests locaux : `python3 -m unittest discover -s tests -v` passe (108 tests, 1 skip).

## 2026-12-29 — implémentation réelle de `nn::fs::OpenFile` et journal des échecs

- **Ce n'est pas `movie.c` dans ce build** : `runtime/hle/movie.c` reste hors de `RT_HLE_C`
  (`runtime/CMakeLists.txt`). `main` importe `_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci`
  en symbole non défini (`sym 227`, `shndx 0`) ; `sdk` l'exporte (`sym 520`, `shndx 1`,
  `value 0x4a5d8`, `size 412`). `runtime/loader.c` le résout donc vers l'implémentation SDK.
- **Chaîne SDK réelle** : `sdk+0x4a5d8` appelle `detail::FileSystemAccessor::OpenFile`
  (`0x4875c`), qui appelle la méthode virtuelle `+0x60` du système monté. Pour `rom:/`,
  c'est le `RomFsFileSystem` local du SDK (`DoOpenFile` à `0x47600`) : il n'utilise que le
  `HierarchicalRomFileTable` et les lectures `IStorage` déjà servies par
  `runtime/services/fs.c` (`OpenDataStorageByCurrentProcess` cmd 200). Un `rom:/` absent
  échoue donc dans le SDK, **sans passer par `IFileSystem cmd 8`** de `fs.c` — ce qui
  explique l'absence de ligne `[fs] IFileSystem` dans l'ancien export. Les mounts hôtes
  (`save:`, `sdmc:`, ...) passent, eux, par `FileSystemServiceObjectAdapter::DoOpenFile`
  (`0x574d0`) puis `fsp-srv` `IFileSystem cmd 8`.
- **Chaîne du chemin dans `9f20b8`** : `f_7000823e80` prépare la chaîne à `sp+0` et la
  passe en `x3` à `f_70009f1c24` ; celui-ci la garde en `x21` puis l'appelle avec
  `x1=x21` ; `f_70009f20b8` la copie en `x23` (`mov x23, x1`) et appelle `OpenFile` à
  `0x9f2120` avec `x1=x23` et `x2=1`. Le wrapper lit donc exactement le chemin et le mode
  demandés par le jeu ; il lit aussi le Result SDK brut **avant** que `9f2128` ne le
  remplace par `0x1008`.
- **Journalisation** : `runtime/hle/fs_open.c` (ajouté à `RT_HLE_C`) est un wrapper
  d'observation uniquement : il appelle `guest_call(c, guest_sym(...))` puis, si le Result
  SDK est non nul, émet `[fs-open] sdk requested="..." mode=... android="..." result=...`.
  Pour `rom:/`, `android=` est le chemin Android réel sous `g_romfs_link` (ou l'image
  `g_romfs_dir.bin`). `loader.c` ajoute aussi `OpenFile` à `override_defined` pour couvrir
  les appels du SDK lui-même. `runtime/services/fs.c` (`case 8 OpenFile(mode)`) journalise
  de même un échec hôte (`[fs-open] host requested=... mode=... android=... result=...
  errno=...`). Aucun changement à l'allocateur ni aux `free`.
- **Export** : `MainActivity.kt` conserve toutes les lignes `[fs-open]` dans une section
  dédiée `===== FS OPEN =====`, en plus du crash et de `===== TWATCH =====`, pour qu'elles
  ne soient pas perdues si le journal dépasse 500 lignes avant le crash.
- **Tests locaux** : `python3 -m unittest discover -s tests -v` passe (112 tests, 1 skip) ;
  `clang -fsyntax-only` OK sur `runtime/hle/fs_open.c` et `runtime/services/fs.c`. Le run
  appareil reste à faire (pas d'ADB ici) : le prochain export doit contenir la ligne
  `[fs-open]` avec le chemin exact et le Result SDK brut.

## 2026-12-30 — choix libre du dossier du jeu

- **Le chemin codé en dur** était dans `GameActivity.java` (`public static final String GAME_DIR
  = "/storage/emulated/0/MASU/EXTRACTED/01005FF002E2A000"`), utilisé pour `LARECOMP_GAME_DIR`
  à la lancement et par `BuildService` pour la construction. Il est remplacé par `GameDir`
  (nouveau `app/src/main/java/com/raylegends/beta/GameDir.java`) :
  - `DEFAULT` conserve l'ancien chemin (repli si aucun choix) ;
  - `get(Context)` renvoie le dossier choisi, mémorisé dans les mêmes SharedPreferences que
    SettingsStore (`rl_ui_settings`, clé `game_dir`), ou `DEFAULT` ;
  - `set(Context, String)` enregistre le choix ;
  - `problems(String)` renvoie la liste des éléments manquants : le dossier doit exister et
    contenir `exefs/main` (fichier lisible, le main choisi est donc vérifié) et `romfs/`
    (répertoire). Le chemin est utilisé tel quel (`new File(dirPath)`) : espaces et crochets
    dans le chemin sont gérés, jamais découpé. Aucun `delete` : aucun fichier du jeu
    n'est supprimé ni modifié.
- **Utilisation partout** : `GameActivity` pose `LARECOMP_GAME_DIR` depuis
  `GameDir.get(this)` (lancement + lecture du romfs via le runtime) ; `BuildService` utilise
  `new File(GameDir.get(ctx))` (construction). Le dump est lu sur place, inchangé.
- **Bouton « Choisir le dossier du jeu »** (`Copy.GameDirChoose`, dans `Screens.Copy`) :
  - dans les réglages (`Screens.settings(..., onChooseGameDir)` affiche le dossier courant
    via `GameDir.get(activity)` et le bouton) ;
  - dans l'écran d'échec de construction (`BuildView.chooseGameDirButton`, visible en
    `BuildService.STATE_ERROR`).
  - Le dialogue (`MainActivity.chooseGameDir`) préremplit le champ avec le dossier courant ;
    à la validation, `GameDir.problems(path)` est évalué : si des éléments manquent, un
    dialogue « Dossier incomplet » liste chaque manquant ; sinon le dossier est enregistré
    (`GameDir.set`) et un Toast confirme.
- **Tests** : `tests/test_game_dir_choice.py` (contrats statiques des nouveaux fichiers,
  du retrait du chemin codé en dur, de l'utilisation de `GameDir` partout, du bouton et du
  dialogue).
- **SHA-256 du main du dump (maj 1.2)** : le SHA-256
  `a5a029597be2ab398e93d28de79867ffdf5cae1713953e8759fad05e21d44064` correspond bien au
  `exefs/main` du dump local (`/storage/emulated/0/MASU/EXTRACTED/01005FF002E2A000/exefs/main`,
  NSO, ~10,5 Mo). **tools/patches.py ne le prend pas en charge** : son gate est le build id
  `c45906eca35a95e6a260b2f369cf07a3`, alors que le build id NSO du dump est
  `f466da1d713533c2e75f8d19d31909b6` ; `patches_for()` renvoie donc `{}` pour ce dump,
  les patchs de traduction TLS (free-list) ne s'appliquent pas. Le port (gen.py) sélectionne
  les patchs par `patches_for(nso.build_id)` : aucun patch n'est inséré pour ce dump.

## 2026-12-30 — qualification des 7 patchs `c45906` et stub `movie::` 1.2

### Les 7 patchs de `c45906eca35a95e6a260b2f369cf07a3` : diagnostics uniquement

Tous les patchs de `tools/patches.py` sont des patches de **diagnostic** (observation seule),
gate sur le build `c45906...` ; aucun n'est un correctif et aucun n'est nécessaire ni porté
sur le main 1.2 (`f466da1d...`) sans preuve :

1. `0x7000a0a150` `_tls_check_slot` : appelle `kernel_tls_check_slot(c, "0xa0a150")` avant
   le `ldr x8, [x19]` d'origine, conservé. Signale un slot TLS suspect ; ne change pas le
   comportement.
2. `0x7000a0a158` `_tls_check_head` : appelle `kernel_tls_check_head(c, "0xa0a158")` et
   `rt_tls_write_watch(c)` avant le `ldr x9, [x8]` d'origine, conservé. Observation.
3. `0x7000a0adf4` `_tls_free_adf4` : `rt_tls_free_pre(..., "0xa0adf4", ...)` avant le
   `ldr x8, [x21]` d'origine (journalisation free-list classe 46).
4. `0x7000a0b018` `_tls_free_b018` : même journalisation avant `ldr x8, [x20]` à `0xa0b018`.
5. `0x7000a0b0a8` `_tls_free_b0a8` : même journalisation avant `ldr x8, [x20]` à `0xa0b0a8`.
6. `0x7000a0b1a0` `_tls_free_b1a0` : même journalisation avant `ldr x8, [x21]` à `0xa0b1a0`.
7. `0x7000823f88` `_tls_post_9f1c24` : `rt_tls_9f1c24_post(c)` puis `ldr x20, [x19, #136]`
   d'origine, conservé. Journalise l'état au retour de `9f1c24`.

Aucune de ces adresses n'a été reportée sur 1.2 : `patches_for("f466da1d713533c2e75f8d19d31909b6")`
renvoie `{}` et `tools/gen.py` n'insère rien. Le crash à corriger ici est différent : le
main 1.2 importe `movie::` depuis `subsdk3` absent du chargement (`runtime/loader.c` ne charge
que `exefs/main` et `exefs/sdk`). Les 22 imports `movie::` du main 1.2 sont couverts par le
nouveau stub ; aucun allocateur ni `free` n'est modifié.

### Stub `runtime/hle/movie_stub.c` (sans FFmpeg)

- **Cause du crash** : `f_1009f08fc` (`lr=1009f09c8`) appelle le slot 3 (SetDataSource) de
  l'extracteur `movie::` après `ExtractorCtor` ; l'import manquant menait à l'adresse 0.
- **Compilation** : `runtime/hle/movie_stub.c` est ajouté à `RT_HLE_C` dans
  `runtime/CMakeLists.txt` ; `runtime/hle/movie.c` reste exclu (FFmpeg absent, `LARECOMP_NO_FFMPEG`).
- **API couverte** : les 22 imports `movie::` du main 1.2 (ExtractorCtor, DecoderCtor,
  MediaData/Buffer + méthodes, CreateVp8/Vp9/H264, SetAllocator, helpers H264). Vtable
  Extractor 16 slots et Decoder 19 slots conformes aux SDK 2017 utilisés par le main.
- **Contrat du chemin film** : une piste vidéo synthétique `video/avc` 1280x720 / 30 fps
  (`stride` aligné 256, `crop` pleine image) ; `Extractor::Read` échoue immédiatement
  (`size=0`), ce que le jeu convertit en `flags=4` (`MOVIE_EOS`) dans
  `SendInputBufferForDecode`. Une fois l'EOS vidéo traité par `AcquireOutputBufferIndex`
  (`flags=4`), `f_9f1e38` libère le buffer, pose `[player+0x6e1]=1` ; `f_9f1558` voit
  l'EOS audio (déjà à 1 sans piste audio) et vidéo, puis `f_9f1258` arrête et détruit
  proprement extracteur/décodeur.
- **Événements** : `Start` signale l'événement 2 (format de sortie) pour la vidéo ; le
  handler `f_9f1ee4` appelle `GetOutputFormat` (largeur/hauteur/stride/crop), ce qui alloue
  les 4 textures NVN via `f_9f2554`/`f_9f23a8`. Pour que `Stop` (`f_9f28c8`) ne déréférence
  jamais des textures NULL, l'événement 0 (entrée disponible) est différé et n'est signalé
  qu'à la fin de `GetOutputFormat`, une fois le handler 2 en cours : l'event thread traite
  donc ev2 avant ev0, puis la chaîne EOS → ev1. L'événement 3 (erreur) n'est jamais signalé
  et ev0 ne l'est plus après l'EOS. `Stop` efface les 4 événements et n'émet plus de signal.
- **Durée de vie** : les `StubDecoder` ne sont pas libérés par le destructeur (l'event thread
  du jeu n'est pas joint par `Stop`) ; ils restent dans une liste libérée à `RT_ON_RESET`.
  Les buffers/MediaData suivent le modèle « handle 8 octets » de `movie.c` (état hôte
  pointé par le premier mot de l'objet invité).
- **Journalisation** : préfixe `[movie]` (SetDataSource, création/config/start/EOS/stop,
  budget atomique de 16 lignes détaillées pour éviter la boucle du film au titre). L'export
  de `MainActivity.kt` conserve toutes les lignes `[movie]` dans une section
  `===== MOVIE =====` (en plus de crash, `[twatch]` et `[fs-open]`).
- **Appli** : `GameDir.java` lit l'en-tête NSO `exefs/main` (`0x60` octets, `NSO0`) et expose
  `inspectMain`/`inspectMainFile` avec `MainInfo` : `buildId` (8 octets, 0x40..0x47),
  `fullBuildId` (32 octets, 0x40..0x5f), `version`, `versionLabel`, `known`,
  `detectedLine` et `warning`. La table `KNOWN_BUILDS` reprend exactement `k_builds` de
  `runtime/loader.c` : `2094f152836683a3`=1.0.0, `8e9978d50bdd20b4`=1.6.0,
  `de0b6ac4efc1dda7`=1.8.2, `cd57b23fa4bbad65`=1.9.0. Le build 1.2
  `f466da1d713533c2` donne « Version du main détectée : inconnue (build f466da1d713533c2) »
  et un avertissement explicite. L'écran Réglages affiche cette ligne sous le dossier du jeu
  et, si le build est inconnu (ou le main illisible), l'avertissement en `Palette.Danger`.
- **Tests** : `tests/test_game_dir_choice.py` (lecture NSO/build id/table alignée sur
  `loader.c`, affichage version + avertissement), `tests/test_patches.py` (7 patchs
  diagnostics, `{}` pour le build 1.2), `tests/test_runtime_contracts.py` (stub compilé sans
  FFmpeg, 22 imports, vtables 16/19, EOS flags=4, ev2 avant ev0, jamais ev3, rétention
  jusqu'au reset, logs bornés, export `[movie]`).
- **Reste à vérifier sur appareil** : pas d'ADB ici ; le prochain lancement doit montrer
  les lignes `[movie]` et l'absence du crash `f_1009f08fc`, puis passer l'écran titre sans
  erreur NVN/Stop.

## 2026-12-30 — jeu 1.2 jouable, analyse audio et instrumentation des saccades

### Jalon « jeu 1.2 jouable » : `95b6830`

- Commit `95b6830` sur `test/tls-suspect` (`feat(runtime): stub movie:: 1.2 (EOS propre) et
  version du main affichée`), poussé ; CI GitHub Actions `52698574518` en succès
  (build/tests, garde-fous anti-jeu, APK release signé).
- Validation locale : 133 tests Python OK (1 skip), `:app:compileDebugKotlin` /
  `:app:compileDebugJavaWithJavac` OK, `clang -fsyntax-only` OK.
- Le dossier du jeu (`exefs/main` + `romfs/`) reste lu sur place et persistant ; aucun
  fichier supprimé, allocateur et `free` inchangés. Les 7 patchs `c45906` restent des
  diagnostics non portés sur 1.2 : `patches_for("f466da1d713533c2e75f8d19d31909b6") == {}`.

### Analyse du WAV postmix actuel (sans conclusion sur l'étape fautive)

- Fichier `/storage/emulated/0/Download/raylegends-audio.wav` : 7 680 044 octets, 20 s,
  960 000 trames stéréo, float32, 48 kHz. Le WAV postmix SDL représente la sortie finale
  après conversion/gain SDL et inclut le zéro-remplissage des fins de buffers SDL
  (underflow) : il ne localise pas à lui seul l'étape fautive.
- Premier échantillon non nul à la trame 245. 464 blocs de zéros ≥ 50 trames :
  459×480, 2×1440, 1×960, 1×1920, plus 245 au début. 462/464 débuts sont alignés sur
  240 modulo 480 (tous multiples de 240).
- Périodicité dominante : 30 ms de son puis 10 ms de zéros toutes les 40 ms (débuts à
  720 + 1920·k), avec interruptions irrégulières (écarts 2880/3840/8640/2400/1680/720).
  Environ 23,7 % des blocs de 240 trames sont totalement nuls après la première seconde ;
  le signal avant/après les trous est compatible avec un mute/répétition de 10 ms plus
  qu'avec un silence aléatoire.
- Ancien WAV `/storage/emulated/0/Download/Rayman beta/raylegends-audio.wav` entièrement
  nul (119 040 trames), antérieur à `48053da` : inutilisable comme référence.

### Instrumentation audio bornée (`runtime/audio_tap.c`, `runtime/audio_tap.h`)

- Taps d'observation seule, activés par `LARECOMP_AUDIO_TAPS=1` ou un
  `LARECOMP_AUDIO_TAPS_DIR` non vide, sans modifier le chemin audio :
  1. PCM Opus après `HardwareOpusDecoder::DecodeInterleaved` réussi (s16 entrelacé,
     par décodeur enregistré au `Initialize` réussi) ;
  2. sortie mix `render_frame` juste avant `SDL_PutAudioStreamData` (f32 stéréo) ;
  3. buffer postmix SDL (f32, canaux du device).
- Chaque flux tient des compteurs bornés : blocs nuls ≥ 50, longueur exacte 480, alignement
  du début modulo 480 (`align0`, `align240`, `alignOther`), périodicité 1920 trames
  (40 ms à 48 kHz), run nul maximal. Lignes `[audio-tap]` toutes les ~2 s.
- Registre borné à 32 décodeurs, 8 flux Opus avec stats ; captures sidecar limitées aux
  4 premiers décodeurs Opus (`raylegends-audio-opus-N.s16le`), au mix
  (`raylegends-audio-mix.f32le`) et au postmix (`raylegends-audio-postmix.f32le`),
  plafonnées à 20 s par flux. Le postmix est aussi attaché quand seul le tap est actif,
  sans `LARECOMP_AUDIO_WAV`.
- Prochaine étape sur appareil : comparer les trois taps pour identifier l'étape qui
  introduit les blocs de zéros de 480 trames, puis corriger à partir de cette preuve.

### Diagnostic voix audren et correction du rythme de rendu (`runtime/services/audio.c`)

- Analyse réelle du mix 1.2 : 277 blocs nuls ≥ 200 trames après le début (265 de 480 trames),
  ~23,7 % de silence, débuts alignés sur 240, source Opus qui n'avance pas pendant les trous
  → famine des wavebuffers (`!cs->valid[idx]`) et non cause Opus/SDL (taps Opus propres,
  underflows SDL/AAudio faibles, postmix décalé par la file SDL).
- Instrumentation voix par trame (préfixe `[audio-tap]`) : compteurs `diag_updates`,
  `diag_new`, `diag_flush_req` dans `Voice`/`update_voice` ; ligne bornée `[audio-tap] voice=...`
  (wavebuffer index/valid/sent/adresse/taille/plage, offset/played/consumed/freed/fraction,
  got/need, famine, ratio/pitch, événements RequestUpdate), seulement pour les voix
  effectivement rendues (`play == 1`, `play_state == 0`). Budget 4096 lignes par trame et
  budget séparé 512 lignes de famine, suppressions journalisées.
- Captures sidecar voix mono f32le `raylegends-audio-voice-<voice>-<ch>.f32le` après
  décodage/filtres, limitées à 8 flux et 20 s chacun.
- Correction de cadence dans `renderer_tick` : préremplissage de la file jusqu'à la cible
  existante (`target`, inchangée), puis une seule trame de `sample_count` (240) par période
  `period_ns` (~5 ms) avec `next_render`/`primed`, au lieu de rendre en rafale dès que la file
  repasse sous la cible (4 trames de 240 toutes les ~20 ms). En mode `drain.stalled`,
  `drain_wait` continue d'assurer seul le rythme ; pas de rattrapage en rafale.

### Instrumentation des saccades (`runtime/frame_diag.c`, `runtime/frame_diag.h`)

- Compteurs par image toujours actifs (atomiques, remis à zéro par `frame_diag_take()` à
  chaque image présentée) : fichier (`fs.c` lectures `storage` et `file`), shader
  (construction dans `compile_program_from_spirv`, `compile_program`,
  `translate_program`, `prog_fast_or_translate`, `build_pipeline_ex`, `build_compute` ;
  attente dans `account_build_wait`), texture (décodage ASTC/BC et upload dans
  `textures.c`).
- Cause dominante classée parmi `gpu`, `shader`, `file`, `texture`, `game-cpu`,
  `render-cpu`, `cadence` (cette dernière tient compte de l'intervalle `g_present_interval`
  et de la période vsync via `vk_display_vsync_ns()` dans `device.c`).
- Ligne `[hitch]` fixe ≤ 512 octets pour chaque image > 25 ms, y compris les images
  > 100 ms avant le retour anticipé de `vk_pace_frame` ; plafond 512 lignes puis une ligne
  de suppression. Aucune optimisation des saccades sans ces mesures préalables.
- Attentes instrumentées par `frame_diag_wait(FrameDiagWait, ns)` et compteurs
  `wait_ns[]`/`wait_n[]` remis à zéro par `frame_diag_take()` : `FENCE` (`vk_wait_seq`),
  `PRESENT` (`vkQueuePresentKHR`, `late.*`, sommeil de présentation), `ACQUIRE`
  (`vkAcquireNextImageKHR`), `MUTEX` (`seq_lock`/`cq_lock` et verrou `late.m`),
  `GAME` (attentes de file async : `q_more`, `q_less`, `vk_async_wait_id`,
  `vk_async_drain`), `PACE` (lecture de progression GPU dans `vk_pace_frame`).
- Suffixe ` wait[fence=... present=... acq=... mutex=... game=... pace=...]` (ms + nombre)
  ajouté à la ligne `[hitch]` uniquement quand `cause == "render-cpu"` et
  `blocked >= 2 ms`.

### Application et tests

- `MainActivity.applyAudioExportEnv()` crée `Download/raylegends-audio-taps` et pose
  `LARECOMP_AUDIO_TAPS=1` + `LARECOMP_AUDIO_TAPS_DIR` quand l'export audio est actif ;
  l'export ajoute les sections `===== AUDIO TAP =====` et `===== HITCH =====`.
- `runtime/CMakeLists.txt` compile `audio_tap.c` et `frame_diag.c` dans `RT_C`.
- Tests : 141 tests Python OK (1 skip), incluant les contrats des taps audio/voix, la
  cadence de `renderer_tick`, les compteurs d'attente et le suffixe `[hitch]`, les
  plafonds et les nouvelles sections d'export. Kotlin/Java et `clang -fsyntax-only` OK.
- **Reste à vérifier sur appareil** : pas d'ADB ici ; au prochain lancement, vérifier
  l'absence des blocs nuls de 480 trames dans le mix, lire les lignes `[audio-tap] voice=`
  et le suffixe `wait[...]` des lignes `[hitch]` `render-cpu`.


## 2026-12-30 — 6 points : cadence audio absolue, captures, activité du thread jeu, rotations

### Point 1 : cadence audio sur échéance absolue (`runtime/audio_pace.h`)

- Nouveau planificateur pur `runtime/audio_pace.h` (`static inline`) : `AudioPace` avec `period_ns` et
  `next` (échéance absolue), `audio_pace_init/start/advance/resync/owed`. `advance` fait `next += period_ns`
  (une trame par période); `resync` repasse à `next = now + period_ns`. Un réveil tardif est rattrapé
  (`owed = (now - next) / period_ns`) mais le rattrapage est borné à `AUDIO_PACE_MISS_LIMIT` (2 trames) :
  au-delà, la période est resynchronisée (pas de rafale).
- `runtime/services/audio.c` `renderer_tick` : `next_render` (remis à `mono_ns() + period_ns` après
  chaque trame, perdant le retard) est remplacé par `AudioPace pace` ; le sommeil d'attente se fait sur
  l'échéance absolue, et la resynchronisation se fait quand `audio_pace_owed(...) > AUDIO_PACE_MISS_LIMIT`.
  En mode `drain.stalled`, `drain_wait` reste le seul pilote du rythme (inchangé).
- Simulation des réveils tardifs : `tests/audio_pace_sim.c` (compile avec clang/gcc via
  `tests/test_audio_pace.py`) : trames dues à `k*period` en régime stable, rattrapage borné (2 périodes
  au maximum) après un dépassement de 2 périodes, resynchronisation après un dépassement de 4 périodes.

### Point 2 : captures à partir du premier échantillon non nul + écritures complètes

- Nouveau helper pur `runtime/audio_capture.h` : `audio_first_nonzero_frame_s16/f32` (premier échantillon
  non nul) et `audio_write_all` (boucle sur `fwrite` court).
- `runtime/audio_tap.c` : les flux TapStream (Opus/mix/postmix) et les flux voix (`audio_tap_voice_capture`)
  ignorent les échantillon non nuls avant le premier non nul pour l'ouverture de la capture et l'écriture ;
  les écritures passent par `audio_write_all`. Le WAV postmix (`runtime/services/audio.c` `audio_wav_postmix`)
  fait de même (le premier buffer avec un échantillon non nul définit le début du fichier).
- `wav_close_session_locked` vérifie `fflush`/`ferror`; les writes du WAV et des sidecars passent par
  `audio_write_all`.
- Nouvelle API `audio_tap_stop()` (audio_tap.c/.h), appelée par `audio_stop()` (`audio.c`) : flush +
  `fclose` des fichiers sidecar (opus/mix/postmix/voix) avec log final `capture stopped reason=stop`,
  et reset de l'état de démarrage pour un boot ultérieur.

### Point 3 : activité du thread jeu quand le rendu attend "game" > 25 ms

- `runtime/kernel.h/.c` : `KThread` gagne `wait_since` (posé dans `block_current` et autour du sommeil
  `SleepThread`, effacé à la sortie), `file_path`/`file_since`/`file_op` ; hooks `kernel_file_begin(path, op)`
  / `kernel_file_end()` ; `g_game_thread` (le thread principal, posé dans `kernel_create_main_thread`) et
  `kernel_game_activity(char *buf, size_t size)` qui décrit l'activité : "cpu", "sleep" (attente),
  "mutex", "condvar", "svc", "fichier <path>".
- `runtime/services/fs.c` : les lectures (cmd 0) et écritures (cmd 1) des fichiers hôtes passent par
  `kernel_file_begin(f->path, 1/2)` / `kernel_file_end()`.
- `runtime/frame_diag.c/.h` : `frame_diag_game_wait(wait_ns)` émet une ligne `[hitch]` bornée (limite 512)
  quand le wait dépasse 25 ms ; appelée depuis `render_main` (async.c) après l'attente `q_more`.

### Point 4 : le jeu est forcé en paysage

- `app/src/main/AndroidManifest.xml` : `.GameActivity` a `android:screenOrientation="sensorLandscape"`
  et `android:configChanges="orientation|screenSize|screenLayout|keyboardHidden|uiMode"` (comme
  `.MainActivity`).
- `GameActivity.java` : override `onConfigurationChanged(Configuration)` qui appelle `super` puis propage
  la rotation courante (`SDLActivity.getCurrentRotation()` → `SDLActivity.onNativeRotationChanged(rotation)`).

### Point 5 : crash après rotations / écran verrouillé / changement d'appli

- Cause (statique) : sans `configChanges`, une rotation recrée l'activité `GameActivity` ; `SDLActivity.onCreate`
  voit `mActivityCreated` et fait `System.exit(0)` an activity re-created. Les deux activités ont donc
  `sensorLandscape` + `configChanges` (le menu déjà, le jeu maintenant).
- `GameActivity` propage la rotation à SDL dans `onConfigurationChanged`.
- `runtime/nvn/vulkan/device.c` : `surface_lost` devient atomique ; un nouveau watch SDL
  (`surface_dirty_watch`) observe `WINDOW_RESIZED`, `WINDOW_PIXEL_SIZE_CHANGED`, `WINDOW_DISPLAY_CHANGED`,
  `DISPLAY_ORIENTATION`, `DID_ENTER_BACKGROUND`, `WILL_ENTER_FOREGROUND` et pose `g_surface_dirty` ;
  `android_surface_ready()` consomme ce flag (log `[vk] window surface invalidated ...`) et force la
  recréation de la surface Vulkan et du swapchain pour la fenêtre courante (même pointeur).

### Tests

- `tests/test_audio_pace.py` (planificateur pur + `tests/audio_pace_sim.c` avec réveils tardifs) et
  `tests/test_audio_capture.py` (`tests/audio_capture_sim.c`) ; `tests/test_runtime_contracts.py`
  (tokens du nouveau code) et `tests/test_home_ui.py` (manifest GameActivity, override rotation) ; les
  tests C sont compilés seulement s'il y a un compilateur hôte (sinon skip).

## 2026-12-30 — kilomètre 2 : son confirmé, captures désactivées par défaut, orientation forcée, simulation à 60

### Jalon 1 : le son est confirmé parfait sur l'appareil

- Le WAV `raylegends-audio.wav` (20 s) et les sidecars `[audio-tap]` (opus/mix/postmix/voix) sont valides sur l'appareil.

### Point 1 (suite) : captures désactivées par défaut

- `runtime/audio_tap.c` `tap_init_once` : `g_enabled` exige désormais les deux variables (`LARECOMP_AUDIO_TAPS=1` **et** un `LARECOMP_AUDIO_TAPS_DIR` non vide) :
  `g_enabled = (e && atoi(e) != 0) && (d && *d);`. Aucune capture tant que l'option n'est pas activée.
- L'option reste dans les paramètres (réglage `audioExport`), désactivée par défaut (`store.audioExport` vaut false) : aucun env, aucun fichier.

### Point 2 (suite) : options de compilation du runtime et du code du jeu

- Runtime (targets `rl_runtime` et `main` de `runtime/CMakeLists.txt`) : `-O2 -g -fno-strict-aliasing -Wall -Wno-unused-function -Wno-format`
  (+ `-std=c++17` pour les .cpp via `target_compile_options`; le cppFlags Gradle ajoute `-std=c++20 -Wall -Wextra`).
- Code du jeu (`runtime/gamebuild.c`) : `-O1 -fno-strict-aliasing -Wno-return-type -Wno-unused-label -fvisibility=hidden ...`,
  avec `-O0` pour les fichiers de fonctions géantes (`add(&a, "-O0")`).
- Le APK release (`./gradlew assembleRelease`) utilise ces mêmes options (aucun `CMAKE_BUILD_TYPE` spécifique dans `runtime/CMakeLists.txt`).

### Point 3 (suite) : orientation forcée en paysage pour le jeu

- SDL demande la orientation à la création de la fenêtre via `setOrientationBis` (`Android_CreateWindow` → `Android_JNI_SetOrientation`).
- Sans hint, il choisit `SENSOR_PORTRAIT` si la taille initiale est portrait, ce qui écrase le manifest. La surcharge
  `GameActivity.setOrientationBis` impose donc le hint `"LandscapeLeft LandscapeRight"` :
  `super.setOrientationBis(w, h, resizable, "LandscapeLeft LandscapeRight")`.
- Le manifest garde `sensorLandscape` + `configChanges` sur `.GameActivity`.

### Point 4 : audit des réglages du menu (le bouton "Paramètres" existe déjà sur l'écran d'accueil)

| Réglage | Lu ? | Effet ? |
| --- | --- | --- |
| `keepScreenOn` | oui (`SettingsStore`) | oui : `FLAG_KEEP_SCREEN_ON` via `MainActivity.applySettings()` |
| `animations` | oui | oui : `background.animationsEnabled` + transitions (`MainActivity`) |
| `audioExport` | oui | oui (désactivé par défaut) : pose `LARECOMP_AUDIO_WAV`, `LARECOMP_AUDIO_TAPS=1`, `LARECOMP_AUDIO_TAPS_DIR` |
| Dossier du jeu | oui (`GameDir`) | oui : `LARECOMP_GAME_DIR` |

Aucun réglage retiré : tous sont lus et ont un effet. Le bouton "Paramètres" est déjà présent sur l'écran d'accueil (`addMenuButtons` → `Copy.Settings`).

### Point 5 (suite) : simulation à 60 fps, seule l'affichage suit le réglage

- `runtime/framepace.c` : nouvelles fonctions `framepace_sim_target()` (retourne 60) et `framepace_sim_period_ns()` (1/60 s),
  déclarées dans `runtime/framepace.h`.
- `rt_vfr_update` et `framepace_presented` utilisent la période/cible de la simulation (60 fps) au lieu de
  `framepace_period_ns()` / `framepace_target()` : la vitesse du jeu est identique à 30 et à 60.
- L'affichage (nvn/objects.c) continue de suivre le réglage (`framepace_target()` / `framepace_period_ns()` / le cap
  de vsyncs) : à 30 fps, la sortie est limitée à 30.

### Tests

- `tests/test_runtime_contracts.py` : `AudioTapDefaultOffTests`, `FramePaceSimulationTests`, `ReleaseBuildOptionsTests`.
- `tests/test_home_ui.py` : `test_game_activity_forces_landscape_orientation`.

## 2026-12-30 (2) — 30 i/s = simulation 60 + affichage 30, log [pace], réglages à l'accueil

### Point 1 : le blocage 30 i/s venait de la grille de présentation (nvn/objects.c)

- Cause réelle : `NVN(nvnQueuePresentTexture)` dormait sur la grille à la période d'affichage
  (`framepace_period_ns()` = 33 ms en mode 30), **sur le thread du jeu**. Le jeu produisait donc
  ~30 images/s ; avec le ratio d'horloge désormais calé sur 60 (change précédent), le temps de jeu
  avançait à ~0,5× → course ~2× plus lente. `vk_pace_frame` (exec.c) ne dort pas : le seul blocage
  était bien ce sleep.
- Nouvelle architecture :
  - la grille du thread jeu utilise `framepace_sim_period_ns()` (**16,67 ms, simulation 60 i/s**) ;
  - `runtime/pace_display.h` (pur, testable) décide quelles images sont montrées selon le ratio
    `fps_mode_fps() / 60` (Bresenham : 1 image sur 2 à 30, 1 sur 3 à 20, 3/4 à 45, tout à 60/120) ;
  - les images non montrées appellent quand même `backend_present` (comptage `g_game_frames`,
    `present_game_half`, requête PRESENT async), avec un drapeau `vk_display_skip_next()` consommé
    dans `vk_present_now` (device.c) : l'image sautée prend le chemin existant « pas d'image de
    swapchain » (`have=false` → `renderer_submit()`), **sans** `vkAcquireNextImageKHR`, blit ni
    `vkQueuePresentKHR`.
- Buffers/fences : les listes de commandes du jeu (EXEC) et leurs fences sont indépendantes de la
  présentation ; `nvnWindowAcquireTexture` signale déjà sa fence immédiatement et les textures
  tournent en anneau. Une image sautée conserve donc ses soumissions GPU et la signalisation de ses
  fences ; seule la présentation fenêtre est omise. Aucune attente supplémentaire à 30 vs 60.

### Point 2 : log une fois par seconde `[pace] sim=N/s present=N/s target=N`

- `PaceRateLog` (pace_display.h) compte les images de simulation et les images montrées sur une
  fenêtre d'une seconde (horloge injectable) ; `nvnQueuePresentTexture` émet
  `[pace] sim=60/s present=30/s target=30` en mode 30.
- Export : `MainActivity.kt` collecte les lignes `[pace]` dans une section `===== PACE =====`.
- Test de comportement (pas seulement du texte) : `tests/pace_display_sim.c` compilé/exécuté par
  `tests/test_pace_display.py` : ratios 30/20/45/60/illimité, alternance régulière, et la ligne
  exacte `[pace] sim=60/s present=30/s target=30` avec une fausse horloge.

### Point 3 : tous les réglages du menu en jeu dans l'écran Paramètres de l'accueil

- Nouveau `app/src/main/java/com/raylegends/beta/ui/GameSettingsSection.kt` :
  - `GameIni` localise le **même** `raylegends.ini` que `runtime/settings.c` (bases
    `getExternalFilesDir(null)` / `filesDir`, sous-dossiers `v160/v182/v190`, fichier le plus
    récent), parse/écrit les lignes `clé = valeur` en conservant les autres ;
  - `GameSettingsSchema` liste les réglages persistants des onglets Vidéo, Effets, Rendu, Système,
    Audio, Contrôles, Tactile et Coop (~75) avec les mêmes clés/valeurs que le C ;
  - l'UI est data-driven (switchs, cycles de choix, champs texte) et écrit l'INI immédiatement.
    `Screens.settings` appelle `GameSettingsSection.add(...)`.
- Les réglages non scalaires restent dans le menu en jeu (éditeur visuel de disposition tactile,
  bindings manette/clavier, liste/ordre/import des mods, salons/code coop, cheats) : ils dépendent
  du runtime, de la manette, du réseau ou d'un éditeur graphique.
- Test de parité `tests/test_game_settings_ini.py` : chaque clé Kotlin est une clé acceptée par
  `settings_load`, présence de tous les réglages principaux, options `frame_rate`/`resolution`
  conformes, écran branché, section PACE export.

#### Tableau d'audit (réglage → effet → redémarrage)

Légende redémarrage : **Non** = pris en compte à chaud ; **Jeu** = relancer le jeu ; **App** =
relancer l'application ; **Salon** = à la création/rejointe d'un salon coop.

| Réglage (clé ini) | Effet | Redémarrage |
| --- | --- | --- |
| aspect | Format/cadrage caméra + HUD (widescreen) | Jeu (recommandé) |
| center_world_map | Carte du monde recentrée 16:9 | Non |
| show_fps | Overlay de performance | Non |
| overlay | Style overlay (full/compact/fps) | Non |
| overlay_scale / overlay_opacity / overlay_bg | Taille/opacité/fond de l'overlay | Non |
| overlay_fps_color | Coloration du FPS | Non |
| overlay_items (8 bits) | Lignes FPS/thermal/GPU/CPU/batterie/mémoire/1%bas/conso | Non |
| touch_controls | Affiche/active les commandes tactiles | Non |
| frame_rate | Cible d'**affichage** (la sim reste à 60) | Non |
| thermal_cap | Bascule 30 en cas de chauffe | Non |
| gpu_floor | Plancher de fréquence GPU (Turnip) | Non |
| cutscenes_60 | Cinématiques à 60 (expérimental) | Non |
| shadows / bloom / depth_of_field / ambient_occlusion / local_lights / light_shafts / grass | Effets graphiques correspondants | Non |
| resolution | Échelle de rendu interne | Non |
| dynamic_min | Plancher de résolution dynamique | Non |
| upscaler | Upscale (bilinéaire/FSR1/SGSR1/bicubique) | Non |
| output | Lignes de l'image de sortie | Non |
| output_scaling | Mise à l'échelle GPU vs compositeur | Jeu (swapchain) |
| scaling_filter | Filtre de mise à l'échelle | Non |
| antialias | SMAA/FXAA/off | Non |
| color_saturation / contrast / brightness | Post-traitement couleur | Non |
| sync_lag | Compensation de latence | Non |
| native_code | Code natif du jeu (expérimental) | Jeu |
| pipe_prewarm | Préchauffage des pipelines | Jeu (prochain chargement) |
| core_turns | Ordonnancement des cœurs façon Switch | Jeu |
| shader_int32 | Calculs shader 32 bits | Jeu (tous les shaders) |
| low_ram | Stratégie mémoire (auto/on/off) | App |
| volume | Gain audio général | Non |
| music_volume / effects_volume | Volumes par groupe audio (patchés au boot) | Jeu |
| reverb | Réverbération | Non |
| movie_audio | Pistes audio des cinématiques | Prochaine vidéo |
| language | Langue du jeu | Jeu |
| motion / motion_source / motion_flat | Gyroscope et source | Non |
| pad_gyro_axes | Axes du gyro manette | Non |
| vibration / vibration_phone | Rumble manette / vibreur téléphone | Non |
| stick_deadzone / stick_anti_deadzone | Zones mortes des sticks | Non |
| touch_scale / touch_opacity | Taille/opacité des boutons tactiles | Non |
| touch_scheme | Disposition classique/icônes | Non |
| touch_aim_sens / touch_cam_sens / touch_cam_sens_y / touch_drag_sens | Sensibilités caméra/visée | Non |
| touch_talk / touch_lock_toggle / touch_run_toggle / touch_auto_run / touch_dpad / touch_ride / touch_hide_events / touch_minimap_top / touch_drag_camera / touch_cam_direct / touch_sticks_hidden / touch_half_areas | Comportements tactiles | Non |
| coop_enabled | Construit l'overlay/stack coop au boot | Jeu |
| coop_name / coop_room | Pseudo / nom de salle | Non / Salon |
| coop_tint | Couleur du marqueur | Non |
| coop_map_off | Masque les joueurs sur la carte | Non |
| coop_enemyhp | Vie des ennemis (hôte) | Salon |
| coop_port | Port réseau | Salon |

## Lanceur WebView embarqué (maquette intégrée)

La maquette HTML du lanceur est intégrée en trois étapes sur `test/tls-suspect` :

1. **Affichage** (`f97d2a2`) : `app/src/main/assets/launcher/index.html` embarqué dans une
   WebView (`LauncherWebView.kt`), polices Saira locales (`fonts/*.woff2`, licence OFL dans
   `assets/licenses/`), aucune ressource distante. L'ancien écran natif reste accessible via
   « Ancien écran » (`Screen.LEGACY_HOME`) et conserve ses écrans (`Screens.home`, réglages,
   construction, diagnostic).
2. **Branchements réels** : pont JavaScript `window.RayLegends` (`LauncherHost`) branché sur
   Android : `Jouer` lance `GameActivity` ou démarre `BuildService`, version réelle, dossier du
   jeu (`exefs/main` + `romfs/`), journal de diagnostic avec export, bascule plein écran
   immersive, sélecteur de fichiers Android pour galerie/musique. Thèmes, galerie, personnage,
   musique et son sont conservés localement (`localStorage`/IndexedDB). L'avertissement
   « main non reconnu » est retiré : un build inconnu affiche seulement son identifiant.
3. **Réglages complets et construction** :
   - `GameSettingsSection.schemaJson` / `writeSetting` exposent tout `GameSettingsSchema.GROUPS`
     (mêmes clés/valeurs `raylegends.ini` que le menu en jeu) et `SettingsStore`
     (`keepScreenOn`, `animations`, `audioExport`) via `getSettings` / `setSetting` ;
   - page Réglages dynamique par catégories avec champ de recherche, thème/musique conservés ;
   - écran de construction dans le lanceur (progression, étape, erreur, Réessayer, Copier le
     journal, Retour, Lancer le jeu à la fin) relié à `BuildService` (`getBuildState`,
     `startBuild`, `copyBuildLog`) ;
   - `TEST_MANETTES`, boutons de test clavier, fausses données et simulation de lancement
     retirés ; `audioExport` désactivé efface `LARECOMP_AUDIO_*` pour ne créer aucune capture.

Validation locale : `python3 -m unittest discover -s tests` (180 tests OK, 1 skip),
`python3 scripts/rlcheck.py` OK, `./gradlew :app:compileDebugKotlin` OK. Validation matérielle
restante (pas d'ADB ici) : parcours tactile réel, sélecteur de fichiers, manettes, plein écran,
construction puis lancement du jeu.

## Lanceur natif en cours (portage Canvas -> Compose)

Étape 1 du portage du lanceur sur Android natif (Jetpack Compose) :

- Configuration Compose ajoutée (`app/build.gradle.kts`, `build.gradle.kts`,
  `gradle/libs.versions.toml`, `gradle.properties`) : BOM `2025.10.01`,
  `activity-compose 1.11.0`, plugin `org.jetbrains.kotlin.plugin.compose`,
  `android.useAndroidX=true`, `compose = true`.
- Nouveau paquet `ui/launcher/` (`LauncherTheme`, `LauncherMedia`, `LauncherLayout`,
  `LauncherHomeSession`, `LauncherHomeRenderer`) : rendu Canvas en coordonnées logiques
  915×412, machine à gestes, cinématiques GACHA / THEMED_G (trou, abysse, lune, grille,
  orage) / BASED / WORLD (v1..v3, b1..b3) / MORPH, polices Saira embarquées
  (`app/src/main/res/font/`).
- Garde-fou `tests/test_home_ui.py` adapté : seuls le BOM Compose, `activity-compose`
  et les bibliothèques Compose (ui, ui-graphics, foundation) sont autorisés.
- Validation locale : `python3 -m unittest discover -s tests` (OK), `python3 scripts/rlcheck.py`
  OK, `./gradlew :app:compileDebugKotlin` OK. Validation matérielle (ADB) restante.

### Étape 2 : accueil Compose, plein écran permanent et migration

- **Accueil natif Compose** : `NativeLauncherHome.kt` affiche le renderer Canvas dans un
  `Canvas` Compose ; l'état n'est lu qu'en phase de dessin, la boucle `withFrameNanos` est
  annulée quand l'écran est caché ou en pause (`session.paused`), et les images/musique
  personnelles sont chargées via `Dispatchers.IO` (`LauncherMediaLoader.load`).
- **Boutons retirés** : plus de bouton « Quitter le plein écran » ni « Ancien écran » dans
  l'accueil natif ni dans la maquette HTML ; l'ancien écran natif (`Screen.LEGACY_HOME`) reste
  joignable par le pont (`launcherOpenLegacy`) comme repli.
- **Plein écran permanent** : `LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS` (API 30+) /
  `SHORT_EDGES`, `setDecorFitsSystemWindows(false)`, barres masquées en boucle (`onCreate`,
  `onResume`, `onWindowFocusChanged`). `LauncherViewport.cover` remplit tout l'écran pour le
  fond (aucune bande noire), `LauncherViewport.fit` tient la scène et les textes dans la zone
  sûre hors encoche ; le tactile est reconverti par `toLogical`. Côté HTML, `#backdrop` est
  plein écran et `#app` est positionnée/redimensionnée dans la zone sûre via `getInsets`.
- **Musique** : la nappe synthétisée par défaut est supprimée ; sans fichier choisi, aucun
  son n'est joué. L'option Musique on/off et « Ma musique » restent disponibles (fichier
  utilisateur conservé dans IndexedDB `ownMusic`). Les bruitages d'interface restent actifs.
- **Migration WebView → natif** : une WebView cachée 1×1 est chargée une seule fois tant que
  `migratedFromWebView` est faux ; `collectState()` envoie `values`/`pics`/`hero`/`fx` via
  `importState`, `MainActivity` les applique dans `LauncherStore` puis détruit la WebView.
  `RL.exportState` synchronise ensuite l'état à chaque fermeture de page.
- **Pages de repli** : Galerie, Réglages, Dossier, Journal et construction restent dans la
  WebView (`openLauncherPage`/`closeLauncherPage` en overlay) ; la session native est mise en
  pause pendant l'overlay (`LauncherHomeActions`, `RL.show`, `closePage`).
- Tests : `tests/test_launcher_ui.py` couvre le pont, le plein écran/zone sûre, l'accueil
  Compose, la migration/export et l'absence de musique par défaut.
- Validation locale : `python3 -m unittest discover -s tests` (OK),
  `python3 scripts/rlcheck.py` OK, `./gradlew :app:compileDebugKotlin` OK. Validation
  matérielle (ADB) restante : tactile, encoche, plein écran réel, audio et sélecteurs.

## 2027-01-01 — télémétrie de performance et audits (Xiaomi 15T, Mali-G720)

### Mesuré (ancien export, avant ce commit)

Seul export disponible : `/storage/emulated/0/Download/raylegends-export.txt` (30 déc. 14:31, 512 lignes).
- 75 lignes `[vk] t=`, FPS min 57,0 / médiane 60,0 / max 60,2 ; `maxms` médian 19–20 ms, max 121 ms.
- 17 lignes `[hitch] frame=` + 2 `[hitch] game wait` (frames 3593–6597, 11934) ; `shader_build=0`,
  `shader_wait=0`, `file=0`, `tex=0` sur ces hitches ; GPU 12–15 ms ; `vsync=8.32–8.33 ms`, `interval=1`.
- Gros pics ~107–113 ms pendant des pics `upload=1564,9 MB` (chargement). Attentes `game=` dans
  `wait[...]` jusqu'à 98 ms (frame 5795 : `game=53,2` + `game wait 49,7 ms: the game thread is svc` ;
  frame 5847 : `game=33,2` + `29,0 ms: ... cpu`).
- Aucune ligne `[power]`, aucune ligne `[frame]`, aucun `[pace]` : `plat_device_stats` restait à -1
  (le report Java n'existait pas), donc pas de télémétrie thermique/fréquence/batterie et cap
  thermique inactif.

### Ajouté par ce commit (à mesurer sur appareil)

- `runtime/frame_diag.{c,h}` : distinction `FRAME_DIAG_WAIT_GAME` (thread render attendant le jeu)
  / `FRAME_DIAG_WAIT_RENDER` (thread jeu attendant le render : file pleine, wait_id, drain).
  Attribution des causes `[hitch]` corrigée : `game-blocked`, `wait-game`, `wait-render` séparés de
  `game-cpu` / `render-cpu` ; le suffixe `wait[...]` donne maintenant `game=` et `render=`.
- Résumé périodique borné `[frame]` toutes ~2 s (lignes limitées à 1800, ligne fixe 768 octets) :
  FPS et percentiles période (p50/p95/p99/max), moyenne/p95 jeu/render/GPU, bloqué moyen, cumul des
  attentes par type, fichiers/shaders/textures, mode FPS, intervalle, vsync, phase
  (`title`/`event`/`menu`/`world`/`load/other`), activité du thread jeu, et état appareil
  (température batterie/SoC, %, watts, branché, statut thermique, headroom, CPU %, MHz des clusters,
  RSS/mémoire disponible). Coût : accumulation en RAM par image, tri et lecture `plat_device_stats`
  une fois par fenêtre de 2 s.
- `MainActivity.kt` : export des lignes `[frame]` dans `===== FRAME =====` (400 dernières conservées).
- `GameActivity.java` : report 1×/s via `BatteryManager` (température, %, tension/courant → watts,
  branché) et `PowerManager` (statut thermique API 29+, headroom API 30+) vers
  `nativeDeviceStats` ; `maxRefreshRate()` lit les modes de l'écran au lieu de renvoyer 60.
  Cela active `g_ds`, le cap thermique `framepace_thermal_sample` et la télémétrie du résumé.
- Tests statiques : `tests/test_runtime_contracts.py` (nouvelles causes, split d'attentes, résumé,
  export `[frame]`, report Java).

### Audit compilation release (vérifié dans les sources, pas encore re-mesuré sur appareil)

- Runtime `main` / `rl_runtime` (`runtime/CMakeLists.txt`) : `-O2 -g -fno-strict-aliasing` quelle que
  soit la variante Gradle ; C++17 (UI) / C++20 (app). Pas de `assert()` runtime dans les chemins
  chauds (seulement des `_Static_assert` à la compilation) ; `-DNDEBUG` sans effet ici.
- Code jeu recompilé sur l'appareil (`runtime/gamebuild.c`) : `-O1 -fno-strict-aliasing
  -fno-sanitize=undefined -fno-stack-protector -g0 -fvisibility=hidden -fPIC`, cible
  `aarch64-linux-musl` ; fonctions froides `optnone,noinline` et fichiers géants (`>15000` labels ou
  `>60000` lignes) en `-O0`. Aucune liste `hot_functions_<version>.txt` embarquée aujourd'hui :
  tout le code est à `-O1`. Le build Android développeur (`android/gamelib_id.cmake`) garde `-O2`
  pour `raymangame.so`, mais l'APK release reconstruit le code jeu sur l'appareil avec les flags
  ci-dessus.
- Chemins chauds : `FN_ENTER` est gardé par `if (__builtin_expect(g_fnprof, 0))` (profilage off par
  défaut) ; logs par image absents hors flags d'environnement (`LARECOMP_LOG_PACE`) ou événements
  bornés (`[hitch]` 512 lignes, `[frame]` 1800 lignes, 1/2 s). `frame_diag_wait` ne fait que deux
  additions atomiques relâchées par attente. Coût du résumé : ~0,01 % CPU (lecture sysfs/proc
  toutes les 2 s).
- Aucun écart d'optimisation Mali évident face à BOTWRecompAndroid : les mécanismes présents chez
  BOTW (waiter/fence sequencé, AHB/import mémoire, tuiles Mali, cache de pipelines borné, ASTC/BC1,
  précompilation shaders) le sont déjà ici ; BOTW a en plus `framegen.c/.h`, `address_space.c`,
  `heaps.c` et quelques variantes, sans rapport direct avec les hitches observés.

### Prochaine mesure à faire (scénario à jouer puis exporter)

1. Lancer le jeu, laisser l'accueil/le menu se charger ~10 s, entrer dans un niveau.
2. Jouer 60 s en mouvement continu (course, caméra), puis déclencher une zone chargée (plusieurs
   ennemis/effets) ~20 s, ouvrir/fermer le menu pause et faire une sauvegarde.
3. Revenir à l'accueil/au menu et utiliser l'export du diagnostic (`raylegends-export.txt`).
4. Analyser en priorité `===== FRAME =====` (FPS/percentiles, `phase`, `game_thread`, `mode`,
   thermique/fréquence) et `===== HITCH =====` (nouvelles causes `wait-game`/`wait-render`/
   `game-blocked` vs `game-cpu`/`render-cpu` vs `gpu`), puis corriger la cause dominante démontrée,
   un commit par correction. Aucun nouvel export appareil n'a encore été mesuré à ce stade.

### Export `b09abcf` analysé et diagnostic complété (2027-01-01)

Export : `raylegends-export.txt` du 1er janv. 10:28:00→10:29:32 (~92 s, frames 16885→22217),
516 lignes. Seules les 500 dernières lignes du journal principal + sections d’export étaient
présentes ; `===== FRAME =====`, `HITCH`, `PACE`, `TWATCH`, `FS OPEN`, `MOVIE`, `AUDIO TAP`
étaient vides.
- **Cause mesurée** : le journal natif préfixe chaque ligne par `HH:MM:SS.mmm `
  (`runtime/platform/android.c` `log_file_line`), or `MainActivity.kt` testait
  `line.trim().startsWith("[frame]")` etc. → aucun tag ne correspondait. Les 46 résumés
  `[frame]` et 139 lignes `[hitch]` étaient pourtant bien dans le corps du journal.
- **Correction (export)** : `logTagLine()` retire le préfixe `HH:MM:SS.mmm ` avant de tester les
  tags ; les sections `FRAME`/`HITCH`/`PACE`/`TWATCH`/`FS OPEN`/`MOVIE`/`AUDIO TAP` sont
  désormais réellement remplies (mêmes plafonds : 400 lignes `FRAME`, 500 lignes avant crash).
  `isCrashMarker` reste inchangé (les marqueurs de crash ne portent pas d’horodatage).

Télémétrie appareil mesurée dans le corps du journal (46 résumés `[frame]`) :
- Batterie 35,6 °C constante, `plug=0`, charge 25 %, puissance 5,2–8,1 W sans tendance ;
  `therm=0`, headroom 0,32–0,36, CPU 11–23 % ; fréquences variables (`400/2200/1000`,
  `500/2200/2300`, `400/2000/1000` MHz) sans chute thermique corrélée. RSS ~4,1–4,3 GB,
  disponible 1,65–1,85 GB. **`soc=-1.0C`** : aucune zone thermique SoC lisible sur cet appareil
  (limite de l’API, pas un bug de report). `phase=unknown` (détection de phase indisponible) et
  `mode=5` (120 fps demandé) alors que le jeu tourne à ~60 fps effectifs (grille vsync 8,32 ms).
- FPS : min 40,0 / médiane 59,75 / max 61,0 ; moyenne pondérée ~58,15 fps ; ~186,6 frames
  perdues équivalentes sur 92 s (~3,4 %). 109 hitches `[hitch] frame=` + 30 `[hitch] game wait`.
  Excédent total sur 16,67 ms : 3 109,7 ms.
  - `cadence` : n=24, 1 654,0 ms (53 %), médiane 88,2 ms, max 100,3 ms, 23/24 > 50 ms.
    `blocked` de 64–83 ms (sauf 37,8 ms à 10:29:08), `game` 14–21 ms, render/GPU normaux,
    `wait[]` quasi nul (present ≤ 7 ms). Les `[hitch] game wait` (73–96 ms) montrent le thread
    render attendant le thread jeu. **Source exacte des 64–83 ms non ventilée** par les
    compteurs `wait[]` (qui ne couvrent ni `kwait`, ni `SleepThread`, ni `core0_acquire`, ni
    les attentes `kernel_blocking`, ni le sommeil de grille present).
  - `wait-render` : n=70, 1 158,1 ms (37 %), médiane 30,9 ms, max 138,2 ms, 1 > 50 ms.
    Rafales 10:28:39,7–42,9 et 10:28:48–53 : render 19–20 ms (p95 24–42 ms) contre GPU 6–8 ms ;
    coïncide avec des pics `tex` (18,7 ms/102 ops ; 104,3 ms/188 ops) et `file` (104,3 ms/188 ;
    75,9 ms/81) → chargement/streaming probable mais **non prouvé** comme cause du coût render.
  - Autres : `game-cpu` 3 (87,2 ms), `gpu` 5 (81,7 ms), `texture` 3 (81,0 ms), `file` 2
    (21,8 ms), `render-cpu` 1 (13,5 ms), `game-blocked` 1 (12,4 ms).
- `[kernel] core 0` : 58 059–73 000 prises/30 s, longest 15,0/59,8/21,7 ms ; la fenêtre
  10:28:38–10:29:08 a longest 21,7 ms alors que des blocs de 65–83 ms y surviennent → core 0
  n’explique pas tout. `core_locks` par défaut = 1. `kernel_game_activity` échantillonné après
  réveil affiche surtout `cpu` (souvent `svc #24 …`), donc inutilisable pour identifier le
  blocage a posteriori.

**Conclusion** : les données `b09abcf` ne permettent pas de corriger une cause de performance
sans deviner (deux classes dominantes non attribuées : blocage de 64–83 ms du thread jeu et
coût render de 19–20 ms). Aucun réglage qualité n’est modifié, aucun correctif perf n’est
inventé dans ce commit. Instrumentation ajoutée pour trancher au prochain export :
- `frame_diag_block(FrameDiagBlock, ns)` : ventilation du temps `blocked` du thread qui
  présente (`g_blocked_ns`) par source — `sync` (WaitSynchronization), `mutex`, `condvar`,
  `arbiter`, `sleep` (SleepThread), `core` (attente du tour core 0), `host`
  (`kernel_blocking_begin/end` : GPU, file render, drains), `grid` (limiteur de présent /
  vsync). Compteurs TLS par thread, relevés par `frame_diag_take()` sur le thread présentateur
  (aucun atomique sur le chemin chaud), exposés en suffixe `blk[...]` dans `[frame]` et dans
  `[hitch]` quand `blocked ≥ 2 ms`. La somme des catégories doit correspondre au `blocked`
  affiché.
- `kernel_game_last_block()` : instantané (seqlock) du dernier blocage terminé du thread jeu
  (raison, durée, n° de SVC, LR), ajouté à `[hitch] game wait … ; last block …` pour savoir
  pourquoi le thread jeu était en retard au lieu de l’échantillonner après réveil.
- Tests statiques mis à jour/ajoutés (`tests/test_runtime_contracts.py`,
  `tests/test_game_settings_ini.py`) ; 186 tests OK (1 skip), `scripts/rlcheck.py` OK,
  `clang -fsyntax-only` OK sur `frame_diag.c`, `kernel.c`, `objects.c`, `exec.c`, `async.c`.

**Prochain export attendu** : même scénario que ci-dessus ; lire `blk[...]` dans `FRAME`/`HITCH`
pour attribuer les blocs de 64–83 ms (ex. `grid` = attente de cadence, `host` = GPU/queue
render, `sync`/`sleep` = attentes jeu), et `last block` des `[hitch] game wait`. Corriger
ensuite la source dominante démontrée, en un commit séparé.

### Diagnostic d'attente `[waitdiag]` : dump unique de 12:53:40 et analyse des 4 sites (2027-01-01)

**Pourquoi 493 lignes `[waitdiag]` n'apparaissent qu'à 12:53:40** (export du 1er janv.,
12:48:23→12:53:41, 5 548 lignes, ~142 hitches > 50 ms) :
- `MainActivity.kt` `exportDiagnosticLogImpl()` ne garde que les **500 dernières lignes brutes**
  avant le marqueur de crash (`before`, plafond 500) et n'avait aucune section dédiée à
  `[waitdiag]`. Les sections `TWATCH`, `FS OPEN`, `MOVIE`, `AUDIO TAP`, `FRAME`, `HITCH`, `PACE`
  étaient les seules à conserver leurs lignes sur tout le journal.
- Côté noyau, chaque hitch > 50 ms appelle `kernel_wait_diag_dump()` puis **vide** les buffers
  (256 événements `SleepThread` + 256 `WaitSynchronization` maximum, soit 513 lignes avec
  l'en-tête). Les dumps des ~142 hitches précédents ont donc bien été émis dans le journal, mais
  évincés du fichier d'export par la fenêtre de 500 lignes ; seul le dernier dump est resté.
- Le dump survivant (timé 12:53:40.747→12:53:40.764, frame `18273`, période `85.5 ms`) est le seul
  conservé : la fenêtre de 500 lignes coupe l'en-tête et `sleep[0..18]` (20 lignes), laissant
  `sleep[19..255]` (237 lignes) et `sync[0..255]` (256 lignes) = **493 lignes** `[waitdiag]`.
- Le dump couvre les événements accumulés depuis le vidage précédent (~12:53:34, soit ~6 s), pas
  seulement les 85 ms du hitch : les compteurs de lignes ne sont pas une ventilation du blocage
  de la frame.

**Contenu mesuré du dump survivant** :
- 237 `sleep[...]` : 105 × `lr=100a52d5c` (72 avec `lr2=100a97594`, 33 avec `lr2=100a97b5c`),
  63 × `lr=1008581f8` (57 `lr2=100855df0`, 6 `lr2=100855e70`), 36 × `lr=100dac974`
  (`lr2=100dac9dc`), 33 × `lr=100a1534c` (`lr2=100a0ce9c`).
- 256 `sync[...]` : 160 × `lr=1040865a8` (`lr2=100da5f04`, 48 `signaled_by=118` etc.), 48 + 48 ×
  `lr=10408666c` ; le dernier `sync[255]` a `waited=0.00ms signaled_by=0` (attente encore en cours).
- Lignes `[hitch]` voisines : 12:53:34.712 `game wait 85.3 ms … last block core0 0.0 ms
  (svc #11 lr=1008581f8)` ; 12:53:40.748 `game wait 82.4 ms … last block sleep 1.2 ms
  (svc #11 lr=1008581f8)` ; 12:53:40.764 `frame=18273 period=85.5ms … blocked=74.6
  blk[sleep=74.2(68) …]`. Ces lignes sont mesurées par `kernel_game_last_block` (qui ne note que
  les blocs du thread jeu) : le thread jeu a donc bien exécuté des `SleepThread`, dont un de
  1.2 ms au site `1008581f8` juste avant l'attente render de 82.4 ms. Cela **suggère** une boucle
  de sleep 1 ms sur le thread jeu, mais ne prouve pas que les 68 sleeps (74.2 ms) de la frame
  viennent tous de `1008581f8` plutôt que de `100a52d5c` (également 1 ms) : sans numéro de
  thread/frame sur chaque événement, la répartition par thread reste supposée.

**Analyse statique des 4 sites** (NSO courant build_id
`f466da1d713533c2e75f8d19d31909b600000000000000000000000000000000`, segment texte
décompressé ; `nn::os::SleepThread` = `0xdb8e50`, `YieldThread` = `0xdb8e40`) :
- `0x1008581f8` (req 1 ms) : helper de fonction `0x85815c` ; appelle 8 × `YieldThread` puis attend
  un objet/masque (`[x19+0x1f0]`, `0xa0cc68`) et dort 1 ms sinon ; rappelé depuis `0x855dbc`
  (gestion de pool/file de slots, retours `0x855df0` et `0x855e70`, `lr2` observés). Le contexte
  `last block` ci-dessus montre que ce site s'exécute au moins parfois sur le thread jeu.
- `0x100a52d5c` (req 1 ms) : wrapper `0xa52d30(ms)` → `0xa52d68` → `SleepThread` ; appelé par
  `0xa97590` (`lr2=0xa97594`, boucle d'attente avec timeout `0xa974f8`, flag `[obj+40]`, horloge
  `0xa4853c`) et `0xa97b58` (`lr2=0xa97b5c`, boucle `0xa97b10` attendant `[obj+56]==0`, appel
  virtuel `[vtable+16]`). Le code voisin référence la source
  `ubiservices/core/tasks/threadEventPlatform.cpp` : boucle d'événements de tâches Ubiservices ;
  thread (worker, service ou appelant synchrone) non prouvé.
- `0x100dac974` (req 15 ms) : boucle de `0xdac648` tant que `[obj+0x4840]==0`, appelle le virtuel
  vtable+40 (`has_work`), traite jusqu'à 256 entrées (`[obj+0x4840/0x4848/0x18480]`), sinon
  `sleep_ms(15)` (`0x9e870c`). `0xdac648` est le slot +24 du vtable `0x195e770` ; `lr2=0xdac9dc`
  correspond au retour de l'appel `blr` dans le wrapper `0xdac9a4` (flag `[x19+8]`, appels
  vtable+16/+24/+32, effacement), lui-même appelé depuis `0x9e8688`. Boucle de service/polling
  de jobs, thread non prouvé.
- `0x100a1534c` (req 16 ms) : fonction `0xa152f4`, boucle jusqu'au flag `[x19+0x340]` ; verrouille
  le mutex `[x19+0x320]`, appelle le callback global `0xcf109c`, déverrouille, `SleepThread(16 ms)` ;
  appelée via le pointeur `[task+0x30]` depuis `0xa0cdf0` (`lr2=0xa0ce9c`). La chaîne voisine
  `0xa15148` référence `SyncManagerDispatchThread` : thread dédié de dispatch SyncManager
  (arrière-plan), a priori pas le thread jeu — non prouvé par la mesure actuelle.

**Conclusion (mesuré vs supposé)** : aucune des 4 boucles n'est démontrée comme la cause dominante
du blocage de 74–85 ms ; les données actuelles ne portent ni thread ni frame par événement. Aucun
sleep n'est donc raccourci/supprimé à l'aveugle dans ce commit. Mesure ajoutée (opt-in, sans
ralentir le jeu quand l'interrupteur est off) :
- `frame_diag_set_frame()` / `frame_diag_current_frame()` (atome relâché) : `vk_pace_frame` pose le
  numéro de la frame en cours de construction avant les rapports `[frame]`/`[hitch]`.
- `WaitDiagSleepEvent` / `WaitDiagSyncEvent` portent `tid` (`KThread.id`), `frame` et `game`
  (1 si `t_cur == g_game_thread`), journalisés `f=… t=… game=…` ; l'en-tête du dump donne
  `game_tid=…`. La frame d'un `SleepThread` est capturée au **début** du sleep (avant `nanosleep`)
  pour rester attribuée à la frame où il a commencé. `WaitSynchronization` reçoit un jeton
  `(génération << 32 | slot)` : le résultat met à jour son propre slot sous verrou (plus de scan
  en arrière qui pouvait attribuer le résultat au mauvais thread), et un dump survenu pendant
  l'attente invalide le jeton par changement de génération. Le dump copie les buffers sous verrou,
  les vide, publie la nouvelle génération puis journalise hors verrou. Toujours aucun log par
  appel `SleepThread`/`WaitSynchronization`, toujours un dump uniquement pour les hitches > 50 ms,
  réglage « Diagnostic d'attente » inchangé (off par défaut).
- `MainActivity.kt` : section `===== WAITDIAG =====` dans l'export, bornée aux **6 000 dernières**
  lignes `[waitdiag]` (plusieurs dumps complets au lieu de la seule fenêtre brute de 500 lignes).
- Tests statiques ajoutés (`WaitDiagInstrumentationTests`) : frame exposée, champs `tid/frame/game`,
  jeton/génération, absence de log par appel, bornage de l'export, réglage off par défaut.

**Scénario de reproduction et export attendu** : activer « Diagnostic d'attente » dans les
Réglages, relancer le jeu, jouer le même parcours (menu/accueil ~10 s, niveau 60 s en mouvement,
zone chargée ~20 s, pause/sauvegarde), puis exporter `raylegends-export.txt`. Dans
`===== WAITDIAG =====`, retenir les événements `f=<frame du hitch>` et `game=1` (`t=game_tid`),
additionner `actual` des sleeps et `waited` des syncs, comparer à `[hitch]` `frame=…`, `blocked`,
`blk[sleep=…]` et `last block`. Si le thread jeu passe l'essentiel de son blocage dans une boucle
`SleepThread` identifiée (`lr/lr2` mesurés sur plusieurs hitches), corriger cette boucle dans un
commit séparé ; sinon corriger la source dominante démontrée par `blk[...]`/`last block`.

### Mesure ajoutée : état de la file de travail du thread jeu à chaque sleep (da4851b → this commit)

Nouveau champ `qempty` dans les événements `[waitdiag] sleep[...]` : pour `game=1` (thread jeu),
indique si la file de travail du thread jeu (pointeur à `x19+504`, file `nn::os::MessageQueue`)
était vide au début du `SleepThread(1 ms)`.

- Capturé dans `kernel.c` `case 0x0B` (SleepThread) via `t_cur->cpu.x[19]` (contexte jeu `x19`).
- Lecture : `queue_ptr = *(uint64_t*)(game_ctx + 504)` ; `qempty=1` si `queue_ptr==0` ou `*queue_ptr==0` (tête de file nulle).
- Journalisé : `qempty=%u` sur chaque ligne `sleep[...]`.
- But : distinguer les sleeps où le thread jeu n'avait **vraiment rien à faire** (`qempty=1`) de ceux où du travail était en file mais non traité (`qempty=0` — indiquerait un bug de réveil ou de priorité).

Cette mesure permettra, au prochain export avec « Diagnostic d'attente » activé, de confirmer ou d'infirmer que les 309 sleeps `lr=1008581f8` `lr2=100855e70` (342 ms sur 523 ms bloqués) correspondent à une file vide (cause : producteur lent) ou non vide (cause : réveil manqué).

### Fix : lecture sécurisée de qempty (commit 6549f1f → this commit)

Le commit précédent crashait au démarrage (SIGSEGV à 0x207, x19=0xf) car la lecture
de `x19+504` était tentée sur **tout** `SleepThread` avec `wait_diag_on`, sans vérifier :
- que le thread est bien le thread jeu (`wait_diag_ctx.game`)
- que le LR correspond au site ciblé (`0x1008581f8`)
- que les pointeurs guest sont dans `[GUEST_LO, GUEST_HI)` avant déréférencement

Correction dans `case 0x0B` (SleepThread) :
```c
if (wait_diag_on) {
    wait_diag_ctx = wait_diag_context();
    if (wait_diag_ctx.game && t_cur && lr == 0x1008581f8) {
        uint64_t game_ctx = t_cur->cpu.x[19];
        if (game_ctx >= GUEST_LO && game_ctx < GUEST_HI) {
            uint64_t queue_ptr_addr = game_ctx + 504;
            if (queue_ptr_addr + 8 <= GUEST_HI) {
                uint64_t queue_ptr = *(uint64_t *)(uintptr_t)queue_ptr_addr;
                if (queue_ptr == 0 || (queue_ptr >= GUEST_LO && queue_ptr < GUEST_HI && *(uint64_t *)(uintptr_t)queue_ptr == 0)) {
                    game_queue_empty = 1;
                }
            } else { game_queue_empty = 1; }
        } else { game_queue_empty = 1; }
    }
}
```
- `wait_diag` désactivé → rien n'est lu (coût nul)
- `lr != 0x1008581f8` → rien n'est lu (autres sites de sleep non affectés)
- Pointeurs validés avant chaque déréférencement
- Test statique mis à jour (`test_wait_events_carry_thread_game_flag_and_frame`)

### Fix : qempty signé (-1/0/1) et lecture validée (commit 37b57bc → this commit)

Le champ `game_queue_empty` passe de `uint32_t` à `int32_t` avec sémantique claire :
- `-1` = inconnu (non mesuré : `wait_diag` off, mauvais LR, thread non-jeu, ou pointeur invalide)
- `0` = file **réellement lue non-vide** (travail disponible mais non traité)
- `1` = file **réellement lue vide** (pointeur null ou tête nulle)

Logique dans `case 0x0B` (SleepThread) pour `lr=0x1008581f8` (site confirmé par désassemblage) :
```
0x85815c: ldr x0, [x19, #504]   ; charge la file depuis x19+504
0x8581a0: bl 0xa0cc68           ; nn::os::ReceiveMessageQueue(x0)
```

Validation pointeurs guest avant chaque déréférencement :
1. `game_ctx` (x19) dans `[GUEST_LO, GUEST_HI)`
2. `queue_ptr_addr = game_ctx + 504` dans range
3. `queue_ptr = *queue_ptr_addr` : si 0 → empty (1) ; sinon si dans `[GUEST_LO, GUEST_HI)` → lit `*queue_ptr` : 0=empty(1), ≠0=non-empty(0) ; sinon → unknown(-1)

`wait_diag` désactivé ou site non ciblé → `game_queue_empty` reste -1 (coût nul, pas de lecture).

Export `qempty=%d` (signé) dans `[waitdiag] sleep[...]`.

Test statique mis à jour (`test_wait_events_carry_thread_game_flag_and_frame`).

### Export analysis: qempty confirms queue genuinely empty (commit b7d076a)

**4 major hitch frames in WAITDIAG** (matching main log hitches > 50ms, cause=cadence wait[fence=0]):

| Frame | Hitch | Sleeps | qempty=1 | qempty=0 | Sleep time |
|-------|-------|--------|----------|----------|------------|
| 20221 | 80.7ms | 57 | 57 | 0 | 62.0ms |
| 20480 | 87.9ms | 61 | 60 | 1 | 66.1ms |
| 23287 | 78.9ms | 60 | 60 | 0 | 65.4ms |
| 23890 | 83.7ms | 58 | 57 | 1 | 63.1ms |
| **Total** | **331ms** | **236** | **234** | **2** | **256ms** |

**Interpretation**: 234/236 sleeps (99%) have `qempty=1` → the message queue at `x19+504` is **genuinely empty** when the game thread calls `ReceiveMessageQueue`. The producer is not delivering work fast enough.

**Pipeline stall confirmed**: Hitch cause = "cadence wait[fence=0]" → render thread waits on fence for game thread, but game thread sleeps because queue is empty.

**Producer identification**: The queue at `x19+504` is loaded in `0x85815c` (`ldr x0, [x19, #504]`). The producer must call `SendMessageQueue` on this same queue. Callers of `SendMessageQueue` (0xdb9f00) found at:
- `0xcf2880`: general sender, uses queue at `[x19+8]` (different queue)
- `0xd3da50`: uses global at `0x24da000+0x508` 
- `0xd48030`: takes queue as argument

None conclusively match the game thread's queue at `x19+504`. The producer is likely the render thread or job workers, but the exact code path is not identified in the current analysis.

**Honest assessment**: No serious fix possible without identifying the producer. Replacing `SleepThread` with an event wait won't help (queue is genuinely empty). Shortening the 1ms sleep blindly violates the "corriger seulement la cause prouvée" rule.

**Recommended next step**: Add targeted instrumentation on `SendMessageQueue` call sites to identify which thread/context produces to the game thread's queue (x19+504), then optimize that producer.

**Current state**: Measurement `qempty` (-1/0/1) is in place and working. CI green.

### New structured WAITDIAG v2 export format (this commit)

Replaces raw `[waitdiag] sleep[]`/`sync[]` dumps with structured analysis answering:
- A) Main cause of freezes/lags
- B) Who fills game thread's queue (x19+504) and why late

**New export sections:**
1. `[EXPORT_CONTROL]` - hitches_seen, hitches_summarized, sends_captured
2. `[HITCH_SUMMARY]` - one line per hitch >50ms: frame, period, game_sleep, qempty, queue_addr, sends, sender_tid, sender_lr, latency, sender_blocked, cause
3. `[CAUSE_TOTALS]` - aggregated by cause (queue_empty, queue_not_woken, sync_wait, other)
4. `[SENDER_TABLE]` - per sender (tid+lr): sends, avg_interval, max_wait, blocked_on

**Implementation:**
- `kernel_wait_diag_dump()` now analyzes buffered data per hitch and logs structured summary
- `kernel_waitdiag_export_summary()` called from Java export, produces full session analysis
- New JNI: `Java_com_raylegends_beta_GameActivity_nativeWaitDiagExport()`
- Java export writes `===== WAITDIAG v2 =====` section

**Data structures added:**
- `WaitDiagSendEvent` - tracks sends to game thread's queue (when queue_addr matches)
- `WaitDiagReceiveEvent` - tracks receives, correlates with sends for latency
- `WaitDiagHitchSummary` - per-hitch analysis
- `WaitDiagCauseTotal` - cause aggregation

**Send tracking limitation:** `wait_diag_record_send()` only triggers when sender's queue_addr matches `g_game_thread_queue_addr`. Currently `sends_captured=0` because SendMessageQueue (game function at 0xdb9f00) is not hooked. Hooking it would require trampoline patching or SVC interception.

**Current measurement:** qempty confirms queue genuinely empty (99% of sleeps during hitches). Producer starvation is the proven cause.

**Next step for producer identification:** Hook SendMessageQueue trampoline (0xdb9f00) to capture sender thread/LR when targeting game thread's queue.


### SendMessageQueue hook + full cause classification (this commit)

**Hook on SendMessageQueue trampoline (0xdb9f00):**
- Installed lazily on first wait_diag sleep (when `settings_wait_diag()` is true)
- Verifies trampoline matches expected pattern before patching
- Uses `mprotect` to make trampoline page writable, patches with `ldr x17, =hook_addr; br x17`
- Hook captures: queue address, sender LR/LR2, sender thread ID, sender blocked state
- Only records sends targeting game thread's queue (`g_game_thread_queue_addr`)
- Restored on `kernel_reset()` (reboot)
- No crash at startup (lazy init, pointer validation, wait_diag gated)

**Cause classification for ALL hitches > 50ms (5 categories):**

| Category | French | Sources |
|----------|--------|---------|
| `cette file` | cette file | frame_cause="queue_empty" OR wait_diag qempty=1 dominant |
| `GPU` | GPU | frame_cause="gpu"/"shader"/"texture" |
| `calcul` | calcul | frame_cause="render-cpu"/"game-cpu" |
| `autre attente` | autre attente | frame_cause="file"/"wait-render"/"wait-game"/"game-blocked"/"cadence"/"sync_wait", OR wait_diag qempty=0, OR game_sleep < 50% period |
| `inconnu` | inconnu | fallback |

**Export format (`===== WAITDIAG v2 =====`):**
- `[EXPORT_CONTROL] hitches_seen=X hitches_summarized=Y sends_captured=Z`
- `[HITCH_SUMMARY]` per hitch: frame, period, game_sleep, qempty, queue_addr, sends, sender_tid, sender_lr, latency, sender_blocked, cause, frame_cause
- `[CAUSE_TOTALS]` by category: count and total time
- `[SENDER_TABLE]` by sender (tid+lr): sends, avg_interval, blocked_on

**What the export CAN show:**
- Which hitches are caused by game thread's queue being empty (producteur lent)
- Which hitches are caused by GPU, render CPU, game CPU
- Which hitches are caused by other waits (sync, file I/O, cadence)
- Who sends to the game thread's queue (sender thread, LR, blocked state)
- Send/receive latency, send intervals during hitches

**What the export CANNOT show:**
- Exact producer code path (only LR, not full call stack)
- Why producer is slow (would need producer-side instrumentation)
- GPU driver internals (would need GPU profiling)
- Memory pressure / thermal throttling (separate metrics)

---

### Job system decoding & hitch mechanism (2027-01-02)

**Static analysis of NSO `main` (`/tmp/main_image.bin`):**

- `0x1960260` = GOT entry for global `G` (singleton job system pointer)
- `0x8576f4`/`0x857734` = alloc/init of job system singleton
- `0x857c6c` (called from `0x2898`) = job system init:
  - Creates 2 worker threads `JobThread0`/`JobThread1` (descriptors at `singleton+8`, contexts at `singleton+16`)
  - Queues: `singleton+504` (idle worker notification queue), `singleton+512` (pending jobs queue)
  - Per-worker context (0x70 bytes): `+0`=current job, `+8`=EventType, `+64`=generation counter, `+72`=mask `1<<i`, `+80`=idle notification node
  - Pushes initial idle node per worker to `singleton+504` via `0xa0cbf8` (LR `0x8576c4`), sets bit in `singleton+0x1f0`

- `0x8575c0` (entry `0x857c54`) = `JobThread0`/`JobThread1` loop:
  - `WaitEvent(ctx+8)`, `ClearEvent(ctx+8)`
  - Executes jobs from local queue (`ctx`), decrements `singleton+0x70+8*idx` and `singleton+0x50`
  - `pop(singleton+512)`: if node with ctx != 0, executes it; else pushes own idle node to `singleton+504` via `0xa0cbf8` (LR `0x8576c4`), ORs mask into `singleton+0x1f0`, loops

- `0x85815c` = helper, called from `0x855dbc` (LR `0x855df0`/`0x855e70`):
  - 8 × `YieldThread`
  - If `singleton+0x1f0 == 0` (no idle worker notified) OR `singleton+0x50 == 0` (no pending jobs) → `SleepThread(1ms)` at `0x8581ec`
  - Else `pop(singleton+504)`, clears worker mask bit, resets `ctx`, increments `ctx+64`, `SignalEvent(ctx+8)`
  - If `pop` returns NULL → `SleepThread(1ms)` at `0x8581f8` (LR `MAIN_BASE+0x8581f8`)

- `0x855bc4` = job submission: increments `singleton+0x50` and per-type counter, tries `pop(singleton+504)` for idle worker, else queues to `singleton+512`

- `0x855dbc` = synchronous wait/execute by type/index: if counter != 0, calls helper (which does the 1ms polls), loops popping `singleton+512` and executing jobs

**Measured hitch mechanism (from WAITDIAG v2 export):**
- TIDs 95/96 = the 2 `JobThread0`/`JobThread1` workers
- LR `0x1008576c4` = their push of idle notification node to `singleton+504` (after draining local queue and `singleton+512`)
- 93 hitches of ~109ms with `game_sleep ~84ms` and ~108 sends from TIDs 95/96
- Game thread in `0x855dbc` calls helper `0x85815c` which pays `SleepThread(1ms)` polls while waiting for idle workers to be notified
- ~108 jobs/handoffs × ~0.8ms per poll ≈ 84ms of `game_sleep` inside ~109ms hitch
- Recurrence every 3–6s = periodic job batches submitted by game (source not yet named statically)
- 15/93 hitches have last sender blocked >50ms on core 0 (likely consequence/contention, not root cause)

**LARECOMP_CORE_LOCKS / LARECOMP_TURN_PRIO analysis:**
- `core_locks=1` default (core 0 only); `LARECOMP_CORE_LOCKS=<mask>` override; else `settings_core_turns()` → mask 7
- `turn_prio` enabled by `LARECOMP_TURN_PRIO` else `(core_locks & ~1u) != 0` (off by default)
- `core0_release/acquire` around blocking SVCs (includes `SleepThread` svc #0x0B)
- No evidence these cause the ~109ms hitches; 15/93 senders blocked >50ms on core 0 is likely effect not cause

---

### WAITDIAG v2 export persistence & `wait_diag disabled` fix (this commit)

**Problem:** `kernel_waitdiag_export_summary()` returned `wait_diag disabled` when called from `MainActivity` after game exit, because:
- `MainActivity` recreated in new process → `settings_load()` not run → `g_settings.wait_diag = false`
- But session data was captured in previous process (memory lost on process death)

**Fixes:**
1. `kernel_waitdiag_export_summary()`: exports captured session even if `wait_diag` currently disabled; distinguishes "no session" vs "disabled"
2. `waitdiag_persist_export_locked()`: writes `waitdiag-v2.txt` atomically to data root after each hitch finalization
3. `MainActivity.readPersistedWaitDiagV2()`: scans `diagnosticLogPaths()` + `GameIni.candidates()` locations for `waitdiag-v2.txt` as fallback
4. Export now shows captured data even after process recreation

---

### Job polling fix trial (this commit)

**New setting:** `job_poll_fix` (Settings > Système expérimental > "Correctif polling jobs")
- **Default: OFF** (disabled by default)
- **Description:** Replaces the 1ms `SleepThread` at job helper LR `0x8581f8` with a short `sched_yield` loop (~200µs budget, max 50 iterations) before falling back to `nanosleep`
- **Target:** Game thread in `0x855dbc` → helper `0x85815c` → `SleepThread(1ms)` at `0x8581f8`
- **Goal:** Reduce handoff latency when job workers finish (currently ~108 polls × 0.8ms = 84ms per hitch)

**Documented crash risks (explicit in setting description):**
- Busy-spin if job queue never drains (yield loop consumes CPU)
- Race with job workers if yield doesn't reach safe point
- Deadlock if core 0 turns (`core_locks`) interact badly with yield
- Crash if guest pointers (x19, queue) become invalid during yield

**Validation:** Pointer checks at target LR (`MAIN_BASE + 0x8581f8`, game thread only, ns ≤ 2ms). No change to default behavior.

---

### Futex-based job polling fix — REVERTED (this commit)

**Failure analysis (from device export `raylegends-export.txt`):**
- Game dropped to ~1 FPS: `game_sleep ~2000–3000 ms` per frame, `job_wakeups_signal=0`, `job_wakeups_timeout=0`, `job_total_wait_ms=0.00`
- Only 3–5 `sends` per hitch (vs ~100 previously) → job workers not pushing idle notifications
- Root cause: **timeout calculation bug** in `pthread_cond_timedwait`:
  ```c
  ts.tv_sec += 1;  // BUG: adds 1 SECOND, not 1ms
  ts.tv_nsec += 1000000;  // adds 1ms
  ```
  This made the timeout ~1 second + 1ms instead of 1ms. Each futex wait blocked ~1s, and with 2–3 iterations per SleepThread call (for 2ms requested), total sleep became 2–3 seconds per frame.
- The atomic counters remained at 0 because the stats were copied from `job_futex_*` variables that were never declared correctly for `__atomic` builtins (the `_Atomic` qualifier was removed but plain variables need explicit address handling).

**Why the fix didn't work even if timeout were correct:**
- Job workers (TIDs 95/96) push their idle node to `singleton+504` **after** draining their local queue and `singleton+512`
- The game thread in `0x855dbc` calls helper `0x85815c` which checks `singleton+0x1f0` (idle mask) and `singleton+0x50` (job counter)
- If no idle worker notified (`singleton+0x1f0 == 0`) OR no pending jobs (`singleton+0x50 == 0`), it does `SleepThread(1ms)`
- The futex signal from push hook (`0xa0cbf8`) would only arrive **after** a worker finishes a job and pushes its idle node
- But the game thread enters the futex wait **while jobs are still pending** (`singleton+0x50 > 0`), so workers are busy executing jobs, not pushing idle nodes
- Result: futex wait times out (1ms or 1s with bug), game thread re-checks, workers still busy → repeated timeouts, no speedup

**Conclusion:** The futex approach cannot work because the game thread waits for workers that are already busy; the signal arrives too late (after job completion). The 1ms `SleepThread` polling is actually the correct pattern for this synchronization design. Reverting to original `nanosleep(1ms)` loop.

**Reverted changes:**
- Removed `job_poll_fix` setting from `settings.c`, `settings.h`, `GameSettingsSection.kt`
- Removed futex variables (`job_futex_m`, `job_futex_cv`, `job_futex_wakeups_*`, `job_futex_total_wait_ns`) from `kernel.c`
- Removed futex wait from `SleepThread` case 0x0B (LR `0x8581f8`) → restored original `nanosleep` loop
- Removed futex signal from `wait_diag_push_hook`
- Removed `job_wakeups_*` fields from `WaitDiagSession` in `waitdiag.h`
- Removed `job_wakeups_*` from `[EXPORT_CONTROL]` line in `waitdiag.h`
- Removed `settings_job_poll_fix()` weak function and getter

**Kept (from previous commit):**
- WAITDIAG v2 export persistence (`waitdiag-persist_export_locked`, `kernel_waitdiag_export_summary` session export even when disabled)
- `MainActivity.readPersistedWaitDiagV2()` fallback to `waitdiag-v2.txt`
- `wait_diag disabled` message now distinguishes "no session" vs "disabled"


---

### Experimental game sleep shortening (`game_sleep_50us`, off by default)

- Independent Android setting `game_sleep_50us` (default `false`): only the game thread's
  `SleepThread` at `LR = MAIN_BASE + 0x8581f8` uses a 50 µs (`50000 ns`) effective duration via
  the existing single `nanosleep` slice.  Same core 0 release/acquire in `rt_svc`, no futex,
  no condvar, no polling loop; the game rechecks its own queue.
- Shorter duration only changes the sleep deadline; the original 50 ms slice cap and
  `wait_diag` mechanics are untouched.  `wait_diag` off stays hook-free/cost-free.
- WAITDIAG v2 export always includes `[SLEEP_SHORT] shortened=<n> total_real_ms=<ms>
  max_ms=<ms>` (also when `wait_diag` is off, via a minimal v2 text), and the persisted
  `waitdiag-v2.txt`/Java fallback preserves that line.  Counters reset in `kernel_reset`.
- Tests: `tests/game_sleep_sim.c` simulates the SleepThread loop with up to 2 ms scheduler
  oversleep and checks each shortened call lasts at most a few ms (one slice), plus the target
  decision and export counters.

### JobThreads measurement (WAITDIAG v2, active only with wait_diag)

- `rt_dispatch` (runtime/dispatch.c) intercepts the job execute indirect calls when
  `g_wait_diag_job_active` is set: worker `blr` return address `MAIN_BASE+0x857628` and game-thread
  synchronous executor `MAIN_BASE+0x855e28`. Off path: one predictable branch, no hook, no guest read.
- `wait_diag_job_call` wraps the called job function and records its guest function address (`pc`),
  actual wall duration, execution time (`actual - blocked`) and blocked time attributed by
  `frame_diag_block` (sync/mutex/condvar/arbiter/sleep/core0/host/grid). Block attribution happens in
  `kernel_wait_diag_job_block`, gated by the active flag, through per-thread job frames.
- Raw job events are buffered per frame; normal frames (<= 50 ms) discard them. A hitch > 50 ms keeps
  only `[JOB_SUMMARY]` and `[JOB_TOP]` for the 10 costliest functions by total wall time (rank,
  function address, job count, total/avg/max duration, exec, blocked, per-cause breakdown incl.
  core0). Persisted atomically in `waitdiag-v2.txt` like the rest of v2.
- The job hook does not patch guest code (no mprotect/trampoline), does not alter SleepThread, and
  is installed/removed with the existing push/pop hooks.
