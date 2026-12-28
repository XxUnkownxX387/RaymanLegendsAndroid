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
- Livraison : APK release signé copié dans `/storage/emulated/0/Download/RaymanLegendsAndroid-1d781db-release.apk`
  (sha256 `a1e26dff963bafde035bb2f16e2de5ceab1c26e9da77773690e1c167ace9e0ee`), issu du head de branche
  (`1d781db`). Vérifié dans l'APK : `libmain.so` contient `/proc/self/mem` (émulation) et le dex contient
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
