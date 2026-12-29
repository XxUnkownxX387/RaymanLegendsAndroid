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

