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
