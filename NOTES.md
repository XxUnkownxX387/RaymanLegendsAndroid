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
- Audio : non touché pour l’instant (mission séparée).

## 2026-12-28 — audio (en cours)

- La seule WAV trouvée (`/storage/emulated/0/Download/Rayman beta/raylegends-audio.wav`) est silencieuse
  (119 040 trames, toutes à 0.0) et date d’avant la capture postmix de `48053da` : elle ne peut donc
  servir d’élément de comparaison.
- Dans le code actuel, `renderer_tick` fait un seul `SDL_PutAudioStreamData(r->stream, out, frame_bytes)`
  par rendu, et `audout_thread` un seul par buffer : aucune double mise dans le flux d’un même stream.
- Le « double push » signalé n’est donc pas confirmé dans la source actuelle ; il faudrait un WAV postmix
  récent (20 s) pour trancher.
