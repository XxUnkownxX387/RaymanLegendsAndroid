// A small Horizon kernel: handles, threads, synchronization, memory, and the SVC dispatcher.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

#include "frame_diag.h"
#include "game_sleep.h"
#include "hle.h"
#include "kernel.h"
#include "waitdiag.h"
#include "paths.h"

// ------------------------------------------------------------------ results
#undef R_OK
#define R_OK 0
#define R_TIMEOUT 0xEA01
#define R_CANCELLED 0xEC01
#define R_INVALID_HANDLE 0xE401
#define R_INVALID_STATE 0xFA01
#define R_INVALID_ADDRESS 0xCC01
#define R_NOT_FOUND 0xF201
#define R_INVALID_ENUM 0xF001
#define R_OUT_OF_RESOURCE 0xD001
#define R_INVALID_CORE 0xE801
#define R_INVALID_COMBINATION 0xF001

#define PSEUDO_THREAD 0xFFFF8000u
#define PSEUDO_PROCESS 0xFFFF8001u
#define WAITERS_BIT 0x40000000u

pthread_mutex_t g_klock = PTHREAD_MUTEX_INITIALIZER;
static __thread KThread *t_cur;

// Weak functions from settings.c (absent in tests).
extern __attribute__((weak)) bool settings_core_turns(void);
extern __attribute__((weak)) bool settings_wait_diag(void);
extern __attribute__((weak)) bool settings_game_sleep_50us(void);

// The main (game) thread: what it is currently doing (kernel_game_activity).
static KThread *g_game_thread;

// Game-sleep shortening experiment counters (exported in WAITDIAG v2 even with wait_diag off).
static uint64_t g_game_sleep_short_count, g_game_sleep_short_total_ns, g_game_sleep_short_max_ns;

static void game_sleep_note_shortened(uint64_t actual_ns) {
    __atomic_fetch_add(&g_game_sleep_short_count, 1ull, __ATOMIC_RELAXED);
    __atomic_fetch_add(&g_game_sleep_short_total_ns, actual_ns, __ATOMIC_RELAXED);
    uint64_t prev = __atomic_load_n(&g_game_sleep_short_max_ns, __ATOMIC_RELAXED);
    while (actual_ns > prev &&
           !__atomic_compare_exchange_n(&g_game_sleep_short_max_ns, &prev, actual_ns, true,
                                        __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {}
}

// The main (game) thread's last completed block: reason, duration, svc and lr. Written by the
// game thread when a block ends, read by the render thread when it waits for the game
// (kernel_game_last_block -> [hitch] game wait): the activity sampled after the wait is often
// just "cpu" again. Seqlock: seq odd while a record is being written.
static struct {
    uint32_t seq, kind, svc;
    uint64_t ns, lr;
} g_game_last_block;

static void thread_last_block_note(KThread *t, FrameDiagBlock kind, uint64_t ns) {
    if (!t || !ns) return;
    t->last_block_kind = (uint32_t)kind + 1;
    t->last_block_ns = ns;
    t->last_block_end_ns = plat_now_ns();
}

static void game_block_note(FrameDiagBlock kind, uint64_t ns) {
    KThread *t = t_cur;
    if (!t || !ns) return;
    thread_last_block_note(t, kind, ns);
    if (t != g_game_thread) return;
    uint32_t s = __atomic_load_n(&g_game_last_block.seq, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.seq, s + 1, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.kind, (uint32_t)kind, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.svc, (uint32_t)__atomic_load_n(&t->svc_now, __ATOMIC_RELAXED), __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.ns, ns, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.lr, t->cpu.x[30], __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_last_block.seq, s + 2, __ATOMIC_RELEASE);
}

void kernel_game_block_note(int kind, uint64_t ns) {
    if (kind >= 0 && kind < FRAME_DIAG_BLOCK_COUNT) game_block_note((FrameDiagBlock)kind, ns);
}

void kernel_game_last_block(char *buf, size_t size) {
    uint32_t kind = 0, svc = 0;
    uint64_t ns = 0, lr = 0;
    bool ok = false;
    for (int tries = 0; tries < 8; tries++) {
        uint32_t s0 = __atomic_load_n(&g_game_last_block.seq, __ATOMIC_ACQUIRE);
        if (!s0) break;
        if (s0 & 1u) continue;
        kind = __atomic_load_n(&g_game_last_block.kind, __ATOMIC_RELAXED);
        svc = __atomic_load_n(&g_game_last_block.svc, __ATOMIC_RELAXED);
        ns = __atomic_load_n(&g_game_last_block.ns, __ATOMIC_RELAXED);
        lr = __atomic_load_n(&g_game_last_block.lr, __ATOMIC_RELAXED);
        if (__atomic_load_n(&g_game_last_block.seq, __ATOMIC_ACQUIRE) == s0) { ok = true; break; }
    }
    if (!ok) { snprintf(buf, size, "unknown"); return; }
    static const char *names[FRAME_DIAG_BLOCK_COUNT] = {
        "sync", "mutex", "condvar", "arbiter", "sleep", "core0", "host", "grid"
    };
    const char *name = kind < FRAME_DIAG_BLOCK_COUNT ? names[kind] : "?";
    if (svc) snprintf(buf, size, "%s %.1f ms (svc #%u lr=%llx)", name, (double)ns / 1e6, svc - 1, (unsigned long long)lr);
    else snprintf(buf, size, "%s %.1f ms (lr=%llx)", name, (double)ns / 1e6, (unsigned long long)lr);
}

// ------------------------------------------------------------------ handle table
#define MAX_HANDLES 4096
static KObject *handles[MAX_HANDLES];

static uint32_t handle_alloc(KObject *o) {
    for (int i = 1; i < MAX_HANDLES; i++) {
        if (!handles[i]) {
            handles[i] = o;
            o->refs++;
            return 0x100 + i;
        }
    }
    FATAL("out of handles\n");
}

KObject *handle_get(uint32_t h) {
    if (h == PSEUDO_THREAD) return &t_cur->obj;
    if (h < 0x101 || h >= 0x100 + MAX_HANDLES) return NULL;
    return handles[h - 0x100];
}

uint32_t kernel_new_handle(KObject *o) {
    pthread_mutex_lock(&g_klock);
    uint32_t h = handle_alloc(o);
    pthread_mutex_unlock(&g_klock);
    return h;
}

static void handle_close(uint32_t h) {
    KObject *o = handle_get(h);
    if (!o || h == PSEUDO_THREAD) return;
    handles[h - 0x100] = NULL;
    o->refs--;
}

// Threads blocked in WaitSynchronization; object signals wake only these (caller holds g_klock).
static KThread *g_syncwaiters;

static void wake(KThread *t) { pthread_cond_signal(&t->cond); }

void kernel_signal(KObject *o) {
    // caller holds g_klock
    o->signaled = true;
    for (KThread *t = g_syncwaiters; t; t = t->snext) wake(t);
}

// ------------------------------------------------------------------ time

uint64_t rt_ticks(void) {
    // 19.2 MHz system tick (running the game's own code: the counter its rewritten reads see, native.c)
    if (native_on()) return native_ticks();
    uint64_t ns = plat_now_ns();
    static double scale = -1;
    if (scale < 0) scale = getenv("LARECOMP_TICK_SCALE") ? atof(getenv("LARECOMP_TICK_SCALE")) : 1.0;
    if (scale != 1.0) ns = (uint64_t)(ns * scale);
    return (uint64_t)((__uint128_t)ns * 192 / 10000);
}

// The kernel's timed waits (sleeps, timed waits on objects, condvars, arbiters) run on CLOCK_MONOTONIC: a deadline on the
// wall clock (CLOCK_REALTIME, the default of pthread_cond_timedwait) moves when Android sets the time - a network time
// correction or a time zone change backwards made a game thread's 100 ms sleep last until the clock caught up, minutes
// (seen as a freeze; peanuts-native dm/host/hle_thread.c wait_cv_init does the same, MIT). Every condition the
// kernel waits on with a deadline is made by kcond_init, so the clock it reads and the one it waits on agree.
#if defined(__linux__) || defined(__ANDROID__)
#define KCLOCK CLOCK_MONOTONIC
static void kcond_init(pthread_cond_t *c) {
    pthread_condattr_t a;
    pthread_condattr_init(&a);
    pthread_condattr_setclock(&a, CLOCK_MONOTONIC);
    pthread_cond_init(c, &a);
    pthread_condattr_destroy(&a);
}
#else
#define KCLOCK CLOCK_REALTIME  // (macOS: no pthread_condattr_setclock)
static void kcond_init(pthread_cond_t *c) { pthread_cond_init(c, NULL); }
#endif

static void deadline(struct timespec *ts, int64_t timeout_ns) {
    clock_gettime(KCLOCK, ts);
    ts->tv_sec += timeout_ns / 1000000000;
    ts->tv_nsec += timeout_ns % 1000000000;
    if (ts->tv_nsec >= 1000000000) { ts->tv_sec++; ts->tv_nsec -= 1000000000; }
}

// Sleep on the current thread's condition. Returns false on timeout. Caller holds g_klock.
static pthread_cond_t g_nothread_cond;  // (kcond_init, once: nothread_cond_init)
static pthread_once_t g_nothread_once = PTHREAD_ONCE_INIT;
static void nothread_cond_init(void) { kcond_init(&g_nothread_cond); }
// Time this thread spent blocked in the kernel (waits, sleeps): idle, not work. Frame pacing (exec.c vk_pace_frame)
// takes the presenting thread's: a frame's busy time is its period minus this.
__thread uint64_t g_blocked_ns;

static bool kwait(int64_t timeout_ns, const struct timespec *ts) {
    if (!t_cur) pthread_once(&g_nothread_once, nothread_cond_init);
    pthread_cond_t *cv = t_cur ? &t_cur->cond : &g_nothread_cond;
    KThread *t = t_cur;
    bool sync_wait = t && t->in_sync_wait;
    WaitKind wk = t ? t->wait_kind : WAIT_NONE;
    uint64_t t0 = plat_now_ns();
    bool r = true;
    if (timeout_ns < 0) pthread_cond_wait(cv, &g_klock);
    else r = pthread_cond_timedwait(cv, &g_klock, ts) == 0;
    uint64_t dt = plat_now_ns() - t0;
    g_blocked_ns += dt;
    FrameDiagBlock bk = sync_wait || wk == WAIT_NONE ? FRAME_DIAG_BLOCK_KWAIT_SYNC
                        : wk == WAIT_MUTEX ? FRAME_DIAG_BLOCK_KWAIT_MUTEX
                        : wk == WAIT_CONDVAR ? FRAME_DIAG_BLOCK_KWAIT_CONDVAR
                        : wk == WAIT_ARBITER ? FRAME_DIAG_BLOCK_KWAIT_ARBITER
                        : FRAME_DIAG_BLOCK_KWAIT_SYNC;
    frame_diag_block(bk, dt);
    thread_last_block_note(t, bk, dt);
    game_block_note(bk, dt);
    return r;
}

// ------------------------------------------------------------------ memory map
typedef struct { uint64_t addr, size; uint32_t type, perm; } Region;
static Region regions[1024];
static int nregions;
static uint64_t heap_size;
#ifdef __ANDROID__
static uint64_t tls_next;  // (TLS_BASE moves with the window: kernel_init sets it)
#else
static uint64_t tls_next = TLS_BASE;
#endif
uint64_t kernel_heap_size(void) { return heap_size; }  // bytes from HEAP_BASE set by SetHeapSize
// Writable guest data regions (heap, mapped/physical memory, module .data): for debug/runtime memory scans.
int kernel_data_regions(uint64_t *addr, uint64_t *size, int max) {
    int n = 0;
    for (int i = 0; i < nregions && n < max; i++)
        if ((regions[i].perm & 2) && regions[i].type != 0xB && regions[i].type != 0xC) {
            addr[n] = regions[i].addr; size[n] = regions[i].size; n++;
        }
    return n;
}

// [addr, addr+size) inside the guest's window
static bool guest_range_ok(uint64_t addr, uint64_t size) {
    return addr >= GUEST_LO && addr <= GUEST_HI && size <= GUEST_HI - addr;
}

static void region_add(uint64_t addr, uint64_t size, uint32_t type, uint32_t perm) {
    if (nregions == 1024) FATAL("too many regions\n");
    plat_commit(addr, size);  // back it before the OS writes there (Windows: file reads into the heap)
    int i = nregions++;
    while (i > 0 && regions[i - 1].addr > addr) { regions[i] = regions[i - 1]; i--; }
    regions[i] = (Region){addr, size, type, perm};
}

static void region_remove(uint64_t addr) {
    for (int i = 0; i < nregions; i++) {
        if (regions[i].addr == addr) {
            memmove(&regions[i], &regions[i + 1], (nregions - i - 1) * sizeof(Region));
            nregions--;
            return;
        }
    }
}

static void query_memory(uint64_t addr, uint64_t out) {
    uint64_t prev_end = 0;
    uint64_t info[5] = {0};  // addr, size, type|attr<<32, perm|ipc<<32, device|pad<<32
    for (int i = 0; i < nregions; i++) {
        Region *r = &regions[i];
        if (addr >= r->addr && addr < r->addr + r->size) {
            info[0] = r->addr;
            info[1] = r->size;
            info[2] = r->type;
            info[3] = r->perm;
            memcpy((void *)out, info, 0x28);
            return;
        }
        if (addr < r->addr) {
            info[0] = prev_end;
            info[1] = r->addr - prev_end;
            memcpy((void *)out, info, 0x28);
            return;
        }
        prev_end = r->addr + r->size;
    }
    info[0] = prev_end;
    info[1] = (1ull << 39) - prev_end;
    memcpy((void *)out, info, 0x28);
}

// ------------------------------------------------------------------ threads
static uint64_t next_thread_id = 0x50;

// ------------------------------------------------------------------ in-place reboot
// Recompiled guest code can't be killed from outside, so a reboot (runtime/main.c) sets g_rt_unwind, wakes every
// waiting thread, and each guest thread longjmps back to thread_main at its next safe point: rt_svc (entry and
// exit), an HLE call (runtime/dispatch.c), or a kernel wait (which returns early while g_rt_unwind is set). The
// frames dropped are recompiled code (its state lives in guest memory, which is wiped next) and HLE functions;
// none of those hold a host lock across a call into the guest, so nothing stays locked. svcExitThread ends a
// thread the same way.
volatile int g_rt_unwind;
static KThread *g_threads;  // every thread of this boot (g_klock)

void rt_unwind_point(void) {
    if (__builtin_expect(g_rt_unwind, 0) && t_cur) longjmp(t_cur->unwind, 1);
}

#ifdef __ANDROID__
// ---- core 0, one thread at a time (LARECOMP_NO_CORE0=1: off)
// On the Switch the threads of one core take turns: one runs until it blocks in the kernel (a wait, a sleep, a yield,
// an IPC request), and only then does another of that core run. The game relies on it. Its job workers are created
// for the main thread's core (core -2: the process's, 0) at the main thread's priority, so to the main thread a
// worker's "run the job, then tell its owner" is one step - here, with every thread truly parallel, the main thread
// sometimes moved on between the two and the worker told an owner that was gone (2026-10-16: crashes, and a hang
// when the notification was skipped instead: hle/job_race.c). So the threads of core 0 take turns here too: a runnable
// queue, held while the thread runs and handed on at its blocking SVCs (and around the host's long waits for the
// renderer: kernel_blocking_begin / _end). Cores 1-3 stay parallel by default.
// LARECOMP_CORE_LOCKS=<mask> (default 1: core 0 only; 7: cores 0-2): the same turns on those cores too, as on the
// Switch, where two threads of one core never run at once. #401 (Mali-G1, 0.4.8): the main thread looped forever in
// a corrupted list of the effect system (nw::eft2::System at main+0x658f0, list walk at main+0x4e9c0); the game's
// effect code picks a 0x830-byte work context by a TLS slot, or GetCurrentCoreNumber() for a thread without one
// (main+0x105b5c8), so two such threads of core 1 or 2 running at once here share one context.
static pthread_mutex_t c0_m = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t c0_cv = PTHREAD_COND_INITIALIZER;
static struct { KThread *head, *tail, *holder; uint64_t since; } cq[4];  // (c0_m) each core's queue and its holder
#define c0_head cq[0].head
#define c0_tail cq[0].tail
#define c0_holder cq[0].holder  // (c0_m) the thread that has core 0, since c0_since
#define c0_since cq[0].since
static int c0_on = -1;
static unsigned core_locks = 1;  // the cores whose threads take turns (bit n: core n)

// Priorities (LARECOMP_TURN_PRIO; default: on when cores past 0 take turns, Settings > Switch-style core turns). On the
// Switch a thread that becomes runnable takes its core from a running one of lower priority (a higher number) at once;
// here a core's queue is kept in priority order (first come first among equals) and the holder of lower priority is
// asked to give the turn up at its next safe point - the next function the lifted game enters (cpu.h FN_ENTER,
// fnprof.c) or its next return from a host function (kernel_hle_leave: Native mode's only one, besides blocking),
// never inside a host function the game called (it may hold the runtime's locks there). Why: with turns on cores 0-2, a
// low-priority game thread's pass over the map's placement objects (1.9.0 main+0x15453d0, ~43 ms in Recompiled mode,
// every 10 s in Zora's Domain) kept a job worker's core and stalled the frame (simpleperf, POCO F7 Ultra, 14/12).
// There (Recompiled, turns on cores 0-2, 2 x 45 s): without it 1% low 26.0 / 25.0 fps, 3 / 4 frames over 40 ms (one
// every 10 s); with it 27.2 / 26.8, 1 / 1. Native: 29.5 / 29.6, none over 40 ms (with the job-queue wait, hle/jobq.c).
static int turn_prio;
static int c0_nyield;  // (c0_m) threads asked to give their turn up (g_fnprof bit 4: FN_ENTER calls the safe point)
static struct { uint64_t asked, given; } yield_stat;  // (c0_m)
static uint64_t inh_stat;  // (c0_m) priorities passed to a mutex's owner (turn_inherit)

// Telemetry (c0_m; issue #41: how much of a frame goes to waiting for core 0, against a slow clock): every 30 s one log
// line - how often core 0 changed hands, the waits for it (total, longest) and how much of the time it was held.
static struct { uint64_t start, takes, waited, longest, held; } c0_stat;
static void c0_held_until(uint64_t now) {
    if (c0_holder) c0_stat.held += now - c0_since;
}
static void c0_stat_log(uint64_t now) {
    if (!c0_stat.start) { c0_stat.start = now; return; }
    uint64_t span = now - c0_stat.start;
    if (span < 30000000000ull) return;
    LOG("[kernel] core 0, last %.0f s: %llu takes, waited %.0f ms in all (longest %.1f ms), held %.0f%% of the time\n",
        span / 1e9, (unsigned long long)c0_stat.takes, c0_stat.waited / 1e6, c0_stat.longest / 1e6,
        100.0 * (double)c0_stat.held / (double)span);
    if (turn_prio) {
        LOG("[kernel] turns by priority, last %.0f s: %llu holders asked to give way, %llu gave it at a safe point, %llu "
            "mutex owners took a waiter's priority\n", span / 1e9, (unsigned long long)yield_stat.asked,
            (unsigned long long)yield_stat.given, (unsigned long long)inh_stat);
        memset(&yield_stat, 0, sizeof yield_stat);
        inh_stat = 0;
    }
    memset(&c0_stat, 0, sizeof c0_stat);
    c0_stat.start = now;
}

// Optional cooperative slices: request a handoff at the next function entry/SVC, never run two owners at once.
// RLG1's busy waits depend on workers on other cores, handled by SetThreadCoreMask, not by forcing a handoff.
// (LARECOMP_C0_SLICE_MS: the slice; default 0)
extern volatile int g_fnprof;  // runtime/fnprof.c
static int c0_nevicted;  // (c0_m)
static uint64_t c0_slice_ns;  // affinity handles RLG1's cross-core waits; slicing is diagnostic only
static void *core0_slicer(void *arg) {
    (void)arg;
    for (;;) {
        struct timespec ts = {0, 2000000};
        nanosleep(&ts, NULL);
        pthread_mutex_lock(&c0_m);
        if (c0_holder && c0_head && !c0_holder->core0_evicted && plat_now_ns() - c0_since > c0_slice_ns) {
            static uint64_t n;
            if (n++ < 10 || ENV("LARECOMP_LOG_C0"))
                LOG("[kernel] core 0: t%llu ran %llums without blocking, handoff requested\n", (unsigned long long)c0_holder->id,
                    (unsigned long long)((plat_now_ns() - c0_since) / 1000000));
            __atomic_store_n(&c0_holder->core0_evicted, true, __ATOMIC_RELEASE);
            if (c0_nevicted++ == 0) __atomic_fetch_or(&g_fnprof, 2, __ATOMIC_SEQ_CST);
            // The old owner must reach a safe point before another thread can run. Merely clearing the owner
            // here lets both execute guest code at once, corrupting the game's supposedly serial work queues.
        }
        pthread_mutex_unlock(&c0_m);
    }
    return NULL;
}

static pthread_once_t c0_once = PTHREAD_ONCE_INIT;
static void core0_init(void) {
    c0_on = !getenv("LARECOMP_NO_CORE0");
    const char *cl = getenv("LARECOMP_CORE_LOCKS");
    if (cl && *cl) core_locks = (unsigned)strtoul(cl, NULL, 0) & 0xF;
    else if (settings_core_turns && settings_core_turns()) core_locks = 7;  // (Settings > Switch-style core turns)
    if (!c0_on) core_locks = 0;
    if (core_locks != 1) LOG("[kernel] threads take turns on cores (mask) %#x (LARECOMP_CORE_LOCKS)\n", core_locks);
    const char *tp = getenv("LARECOMP_TURN_PRIO");
    turn_prio = tp && *tp ? atoi(tp) != 0 : (core_locks & ~1u) != 0;
    if (turn_prio) LOG("[kernel] core turns by priority: a waiter of higher priority takes the turn at the holder's next "
                       "safe point (LARECOMP_TURN_PRIO)\n");
    const char *e = getenv("LARECOMP_C0_SLICE_MS");
    if (e && atoi(e) > 0) c0_slice_ns = (uint64_t)atoi(e) * 1000000;
    if (c0_on && c0_slice_ns) {
        pthread_t th;
        pthread_create(&th, NULL, core0_slicer, NULL);
        pthread_detach(th);
    }
}
// A thread's priority for its core's turn: its own, or a higher one it inherits while it holds a mutex a thread of
// higher priority waits for (turn_inh, svc_arbitrate_lock - as Horizon's mutexes do)
static int eprio(const KThread *t) {
    int i = __atomic_load_n(&t->turn_inh, __ATOMIC_RELAXED);
    return i && i < t->prio ? i : t->prio;
}
// Queue t for core's turn in priority order, after the waiters of the same priority, and ask a holder of lower
// priority to give way (caller holds c0_m)
static void cq_insert(int core, KThread *t) {
    int p = eprio(t);
    KThread **q = &cq[core].head;
    while (*q && eprio(*q) <= p) q = &(*q)->core0_next;
    t->core0_next = *q;
    *q = t;
    if (!t->core0_next) cq[core].tail = t;
    KThread *h = cq[core].holder;
    if (h && h != t && eprio(h) > p && !h->turn_yield) {
        __atomic_store_n(&h->turn_yield, true, __ATOMIC_RELEASE);
        if (c0_nyield++ == 0) __atomic_fetch_or(&g_fnprof, 4, __ATOMIC_SEQ_CST);
        yield_stat.asked++;
        static int nlog;
        if (nlog < 10 || ENV("LARECOMP_LOG_C0"))
            nlog++, LOG("[kernel] core %d: t%llu (priority %d) waits, t%llu (priority %d) asked to give way after "
                        "%.1f ms\n", core, (unsigned long long)t->id, p, (unsigned long long)h->id, eprio(h),
                        (plat_now_ns() - cq[core].since) / 1e6);
    }
}
// owner holds a mutex that a thread of priority p now waits for (svc_arbitrate_lock, caller holds g_klock): owner
// takes that priority for its core's turn until it lets a mutex go - moved up its core's queue if it waits there,
// and the holder of that core asked to give way (on the Switch it takes the core at once). The main thread waited
// 30 ms every 10 s for a mutex whose owner (priority 48) waited for core 2's turn behind the thread doing the map's
// placement pass (also 48), Recompiled mode, Zora's Domain, POCO 14/12.
static void turn_inherit(KThread *owner, int p) {
    if (!turn_prio || !c0_on || eprio(owner) <= p) return;
    pthread_mutex_lock(&c0_m);
    __atomic_store_n(&owner->turn_inh, p, __ATOMIC_RELAXED);
    inh_stat++;
    for (int k = 0; k < 4; k++) {
        KThread **q = &cq[k].head, *prev = NULL;
        while (*q && *q != owner) prev = *q, q = &(*q)->core0_next;
        if (!*q) continue;
        *q = owner->core0_next;  // (out, and in again at its new place)
        if (cq[k].tail == owner) cq[k].tail = prev;
        owner->core0_next = NULL;
        cq_insert(k, owner);
        pthread_cond_broadcast(&c0_cv);
        break;
    }
    pthread_mutex_unlock(&c0_m);
}
// A holder's request to give way, done or no longer needed (caller holds c0_m)
static void yield_clear(KThread *t) {
    if (!t->turn_yield) return;
    __atomic_store_n(&t->turn_yield, false, __ATOMIC_RELEASE);
    if (--c0_nyield == 0) __atomic_fetch_and(&g_fnprof, ~4, __ATOMIC_SEQ_CST);
}
// Give up the turn t holds (caller holds c0_m)
static void core_drop(KThread *t) {
    yield_clear(t);
    if (!t->core0_held) return;
    t->core0_held = false;
    int k = t->lock_core;
    if (cq[k].holder == t) {
        if (!k) c0_held_until(plat_now_ns());
        cq[k].holder = NULL;
    }
    pthread_cond_broadcast(&c0_cv);
}
static void core0_acquire(KThread *t) {
    pthread_once(&c0_once, core0_init);
    if (!t || !c0_on) return;
    pthread_mutex_lock(&c0_m);
    if (t->core0_evicted) {
        __atomic_store_n(&t->core0_evicted, false, __ATOMIC_RELEASE);
        if (--c0_nevicted == 0) __atomic_fetch_and(&g_fnprof, ~2, __ATOMIC_SEQ_CST);
        core_drop(t);
    }
    for (;;) {
        int core = __atomic_load_n(&t->core, __ATOMIC_ACQUIRE);
        if (core < 0 || core > 3 || !(core_locks & (1u << core))) {  // (a core whose threads run in parallel)
            core_drop(t);
            break;
        }
        if (t->core0_held) {
            if (t->lock_core == core) break;
            core_drop(t);  // (moved to another core: that core's turn now)
        }
        // A removable queue lets SetThreadCoreMask move a waiter to another core without waiting for the current
        // owner to yield (that owner may itself be spinning for this worker).
        t->core0_next = NULL;
        if (!turn_prio) {
            if (cq[core].tail) cq[core].tail->core0_next = t;
            else cq[core].head = t;
            cq[core].tail = t;
        } else cq_insert(core, t);
        uint64_t t0 = plat_now_ns();
        while ((cq[core].holder || cq[core].head != t) && __atomic_load_n(&t->core, __ATOMIC_ACQUIRE) == core &&
               !g_rt_unwind)
            pthread_cond_wait(&c0_cv, &c0_m);
        uint64_t now = plat_now_ns(), w = now - t0;
        g_blocked_ns += w;
        frame_diag_block(FRAME_DIAG_BLOCK_CORE0, w);
        thread_last_block_note(t, FRAME_DIAG_BLOCK_CORE0, w);
        game_block_note(FRAME_DIAG_BLOCK_CORE0, w);
        if (!core) {
            c0_stat.takes++, c0_stat.waited += w;
            if (w > c0_stat.longest) c0_stat.longest = w;
            c0_stat_log(now);
        }
        KThread **p = &cq[core].head, *prev = NULL;
        while (*p != t) { prev = *p; p = &(*p)->core0_next; }
        *p = t->core0_next;
        if (cq[core].tail == t) cq[core].tail = prev;
        t->core0_next = NULL;
        if (g_rt_unwind) {
            pthread_cond_broadcast(&c0_cv);
            break;
        }
        if (__atomic_load_n(&t->core, __ATOMIC_ACQUIRE) != core) {  // (moved meanwhile: the new core's turn)
            pthread_cond_broadcast(&c0_cv);
            continue;
        }
        t->core0_held = true;
        t->lock_core = core;
        cq[core].holder = t;
        cq[core].since = now;
        break;
    }
    pthread_mutex_unlock(&c0_m);
}

// Apply a pending migration or cooperative handoff at a guest safe point.
void kernel_preempt_point(void) {
    KThread *t = t_cur;
    if (!t) return;
    if (__atomic_load_n(&t->core0_evicted, __ATOMIC_ACQUIRE)) core0_acquire(t);
    // A waiter of higher priority (turn_prio): the turn goes to it, and this thread queues again behind it. Not inside a
    // host function the game called (hle_depth: the runtime's own locks may be held there).
    if (__atomic_load_n(&t->turn_yield, __ATOMIC_ACQUIRE) && !t->hle_depth) {
        pthread_mutex_lock(&c0_m);
        bool go = t->turn_yield && t->core0_held;
        if (go) yield_stat.given++, core_drop(t);  // (core_drop clears the request too)
        else yield_clear(t);
        pthread_mutex_unlock(&c0_m);
        if (go) core0_acquire(t);
    }
}

static void core0_release(KThread *t) {
    if (!t) return;
    pthread_mutex_lock(&c0_m);
    if (t->core0_evicted) {
        __atomic_store_n(&t->core0_evicted, false, __ATOMIC_RELEASE);
        if (--c0_nevicted == 0) __atomic_fetch_and(&g_fnprof, ~2, __ATOMIC_SEQ_CST);
    }
    core_drop(t);
    pthread_mutex_unlock(&c0_m);
}

// The SVCs a thread blocks in on the Switch (the core goes to another of its threads meanwhile)
static bool svc_blocks(uint32_t imm) {
    switch (imm) {
    case 0x0A: case 0x0B: case 0x18: case 0x1A: case 0x1C: case 0x21: case 0x22: case 0x34: case 0x43: return true;
    default: return false;
    }
}

// The host's own long waits on a guest thread (the GPU, the render thread): core 0 goes to its other threads meanwhile
// (the wait counts as blocked, as a kernel wait: the frame pacer measures the presenting thread's own work)
// Nested pairs count: only the outermost hands core 0 on and takes it back (vulkan/async.c's waits run inside
// objects.c's GPU waits - taking core 0 back at the inner end would hold it through the rest of the outer wait).
static __thread uint64_t blocking_t0;
static __thread int blocking_depth;
// With LARECOMP_CORE_LOCKS past core 0, a wait that ends inside a host function (native.c native_hle_c) takes the
// core's turn back only when that function returns to the game's code: the host code may still hold its own locks
// there (the first try, 2026-11-20: a core-1 thread back from push's queue-full wait waited for core 1's turn while
// holding a lock that core 1's holder, t87 in an NVN call, waited for - the game stopped at frame 59). The lifted
// game reaches host functions through rt_dispatch, not native_hle_c (dispatch.c hle_counted wraps those calls;
// the second try, without it, stopped at frame 60 the same way: t82 back from push with p_lock, t87 in
// vk_async_call waiting for p_lock while holding core 1's turn).
// Both are in the KThread (Cpu.thread), not in TLS: native_hle_c runs them for every call into the runtime, and a
// __thread access in a dlopened library goes through the dynamic TLS resolver - three a call, ~6-8% of the game's
// threads (simpleperf, POCO F7 Ultra, 1.9.0, 2026-11-30). A thread without a KThread has no turn to take back.
bool kernel_turns_past_core0(void) { return (core_locks & ~1u) != 0; }
__attribute__((visibility("hidden"))) void kernel_hle_enter(Cpu *c) {
    KThread *t = c->thread;
    if (t) t->hle_depth++;
}
__attribute__((visibility("hidden"))) void kernel_hle_leave(Cpu *c) {
    KThread *t = c->thread;
    if (!t || --t->hle_depth > 0) return;
    if (t->turn_owed) t->turn_owed = false, core0_acquire(t);
    // (back in the game's code: a safe point for a waiter of higher priority too - Native mode's only one besides
    // the blocking SVCs)
    if (__atomic_load_n(&t->turn_yield, __ATOMIC_ACQUIRE)) kernel_preempt_point();
}
void kernel_blocking_begin(void) {
    if (blocking_depth++) return;
    blocking_t0 = plat_now_ns();
    core0_release(t_cur);
}
void kernel_blocking_end(void) {
    if (blocking_depth <= 0 || --blocking_depth) return;
    if (t_cur && t_cur->hle_depth > 0 && (core_locks & ~1u)) t_cur->turn_owed = true;
    else core0_acquire(t_cur);
    if (blocking_t0) {
        uint64_t now = plat_now_ns(), w = now - blocking_t0;
        g_blocked_ns += w;
        frame_diag_block(FRAME_DIAG_BLOCK_HOST, w);
        thread_last_block_note(t_cur, FRAME_DIAG_BLOCK_HOST, w);
        game_block_note(FRAME_DIAG_BLOCK_HOST, w);
        blocking_t0 = 0;
    }
}

// ---- for the freeze watchdog (vulkan/watchdog.c): who has core 0, and where it is.
// The first 0.4.7 logs of #401 (Mali-G1, native mode): every thread waiting, a 100 ms sleep 10 s old, and the main
// thread "running" with core 0 - in no SVC and no marked host wait. Whether it spins in the game's code or sits in a
// host call nobody marked is what the fix depends on, so the watchdog asks: SIGUSR2 to the holder, whose handler
// keeps where it was (pc, lr, and the frame-pointer chain), read back by the watchdog. Async-signal-safe: plain
// stores into a static record, no locks, no allocation. No lock on the watchdog's side either (racy reads: a stale
// value is only a worse diagnostic).
#include <signal.h>
#include <ucontext.h>
#define C0_FRAMES 16
static struct { volatile uint64_t seq; uint64_t pc, lr, sp, fp, frames[C0_FRAMES]; int nframes; } c0_where;
static void c0_where_handler(int sig, siginfo_t *si, void *ctx) {
    (void)sig, (void)si;
    ucontext_t *uc = ctx;
    uint64_t sp = uc->uc_mcontext.sp, fp = uc->uc_mcontext.regs[29];
    c0_where.pc = uc->uc_mcontext.pc, c0_where.lr = uc->uc_mcontext.regs[30], c0_where.sp = sp, c0_where.fp = fp;
    int n = 0;
    // (the frame-pointer chain: [fp] = caller's fp, [fp+8] = return address; only inside this stack, upwards)
    for (uint64_t f = fp; n < C0_FRAMES && f >= sp && f < sp + (8u << 20) && !(f & 7); n++) {
        uint64_t next = ((const uint64_t *)(uintptr_t)f)[0], ret = ((const uint64_t *)(uintptr_t)f)[1];
        c0_where.frames[n] = ret;
        if (next <= f) { n++; break; }
        f = next;
    }
    c0_where.nframes = n;
    __atomic_add_fetch(&c0_where.seq, 1, __ATOMIC_RELEASE);
}

// Core 0's holder (id, for how long) and the threads queued for it; false when nobody holds it.
bool kernel_core0_info(uint64_t *id, uint64_t *held_ns, uint64_t *waiters, int max, int *nwaiters) {
    KThread *h = c0_holder;
    *nwaiters = 0;
    for (KThread *w = c0_head; w && *nwaiters < max; w = w->core0_next) waiters[(*nwaiters)++] = w->id;
    if (!h) return false;
    *id = h->id;
    uint64_t since = c0_since, now = plat_now_ns();
    *held_ns = now > since ? now - since : 0;
    return true;
}

// Where core 0's holder is right now (its host registers and frames); false if there is none or it didn't answer
// within ~200 ms (a thread stuck in the kernel with signals blocked).
static bool thread_where(KThread *h, uint64_t *pc, uint64_t *lr, uint64_t *frames, int max, int *nframes);
bool kernel_core0_where(uint64_t *pc, uint64_t *lr, uint64_t *frames, int max, int *nframes) {
    return thread_where(c0_holder, pc, lr, frames, max, nframes);
}

// The threads that run but stand still (in a host function, or holding a core's turn) and aren't core 0's holder
// (log_core0 shows that one): where each is, as for core 0's holder. LARECOMP_CORE_LOCKS=7 stopped the game with a
// core-1 thread in nvnTexturePoolRegisterTexture holding core 1 and another in nvnQueuePresentTexture, marked as
// waiting for room in an empty render queue: which host waits they sit in is what this shows. `fmt` names an address.
void kernel_log_stuck_stacks(void (*fmt)(char *out, size_t cap, uint64_t a)) {
    extern const char *hle_slot_name(uint64_t pc);
    for (KThread *t = g_threads; t; t = t->anext) {
        if (!t->started || t->finished || t == c0_holder) continue;
        uint32_t n = t->svc_now;
        bool in_host = hle_slot_name(t->cpu.pc) != NULL;
        if (n && !in_host) continue;  // (in an svc: the thread list says which)
        if (!in_host && !t->core0_held) continue;
        uint64_t pc = 0, lr = 0, fr[16];
        int nf = 0;
        if (!thread_where(t, &pc, &lr, fr, 16, &nf)) {
            LOG("[watchdog]   t%llu did not answer the signal\n", (unsigned long long)t->id);
            continue;
        }
        char a[200], b[200];
        fmt(a, sizeof a, pc), fmt(b, sizeof b, lr);
        LOG("[watchdog]   t%llu (host tid %d) is at pc %s, lr %s\n", (unsigned long long)t->id, (int)pthread_gettid_np(t->host),
            a, b);
        for (int i = 0; i < nf; i++) {
            fmt(a, sizeof a, fr[i]);
            LOG("[watchdog]     #%d %s\n", i, a);
        }
    }
}

static bool thread_where(KThread *h, uint64_t *pc, uint64_t *lr, uint64_t *frames, int max, int *nframes) {
    static bool installed;
    if (!installed) {
        struct sigaction sa;
        memset(&sa, 0, sizeof sa);
        sa.sa_sigaction = c0_where_handler;
        sa.sa_flags = SA_SIGINFO | SA_RESTART;
        sigemptyset(&sa.sa_mask);
        if (sigaction(SIGUSR2, &sa, NULL)) return false;
        installed = true;
    }
    if (!h) return false;
    uint64_t before = __atomic_load_n(&c0_where.seq, __ATOMIC_ACQUIRE);
    if (pthread_kill(h->host, SIGUSR2)) return false;
    for (int i = 0; i < 40 && __atomic_load_n(&c0_where.seq, __ATOMIC_ACQUIRE) == before; i++) {
        struct timespec ts = {0, 5000000};
        nanosleep(&ts, NULL);
    }
    if (__atomic_load_n(&c0_where.seq, __ATOMIC_ACQUIRE) == before) return false;
    *pc = c0_where.pc, *lr = c0_where.lr;
    int n = c0_where.nframes < max ? c0_where.nframes : max;
    for (int i = 0; i < n; i++) frames[i] = c0_where.frames[i];
    *nframes = n;
    return true;
}
#endif

static void *thread_main(void *arg) {
    KThread *t = arg;
    t_cur = t;
#ifdef __ANDROID__
    plat_thread_unpin();  // (not the presenting thread's fast cores: platform.h)
#endif
    crash_handler_install();
    rt_set_fpcr(0);
#ifdef __ANDROID__
    if (!setjmp(t->unwind)) {
        core0_acquire(t);
        rt_unwind_point();
        guest_call(&t->cpu, t->entry);
    }
    core0_release(t);
    native_thread_end();
#else
    if (!setjmp(t->unwind)) guest_call(&t->cpu, t->entry);
#endif
    pthread_mutex_lock(&g_klock);
    t->finished = true;
    kernel_signal(&t->obj);
    pthread_mutex_unlock(&g_klock);
    t_cur = NULL;
    return NULL;
}

static KThread *thread_new(uint64_t entry, uint64_t arg, uint64_t stack_top, int prio, int core) {
    // Each thread has two regions: a 0x200-byte ThreadLocalRegion (TPIDRRO_EL0: IPC message
    // buffer at +0, TLS TP at +0x1f0, current ThreadType* at +0x1f8) and a separate TLS block
    // (TPIDR_EL0). main's TLS has objects at offsets 0 and 0x1860, so it needs at least 0x2000
    // bytes and must not alias the ThreadLocalRegion.
    // Allocation is serialized with g_klock (CreateThread can run on several guest threads at once).
    // The top 0x1000 page of the region is GetInfo 20's UserExceptionContextAddress (zero page):
    // never hand it out.
    const uint64_t tls_limit = TLS_BASE + TLS_SIZE - 0x1000;
    pthread_mutex_lock(&g_klock);
    if (tls_next < TLS_BASE || tls_next > tls_limit - 0x3000) {
        uint64_t next = tls_next;
        pthread_mutex_unlock(&g_klock);
        LOG("[kernel] TLS region full: next=%llx base=%llx size=%llx limit=%llx, CreateThread "
            "entry=%llx arg=%llx stack=%llx prio=%d core=%d\n",
            (unsigned long long)next, (unsigned long long)TLS_BASE, (unsigned long long)TLS_SIZE,
            (unsigned long long)tls_limit, (unsigned long long)entry, (unsigned long long)arg,
            (unsigned long long)stack_top, prio, core);
        return NULL;
    }
    KThread *t = calloc(1, sizeof *t);
    if (!t) {
        pthread_mutex_unlock(&g_klock);
        FATAL("out of memory\n");
    }
    kcond_init(&t->cond);
    t->obj.type = KOBJ_THREAD;
    t->entry = entry;
    t->prio = prio;
    t->core = core < 0 ? 0 : core;
    t->ideal_core = t->core;
    t->core_mask = 1ull << t->core;
    t->id = next_thread_id++;
    t->cpu.x[0] = arg;
    t->cpu.sp = stack_top & ~15ull;
    t->cpu.excl_addr = ~0ull;
    uint64_t tls_block = tls_next, tlr = tls_next + 0x2000;
    tls_next += 0x3000;
    memset((void *)(uintptr_t)tls_block, 0, 0x2000);
    memset((void *)(uintptr_t)tlr, 0, 0x200);
    t->tlr = tlr;
    t->cpu.tpidr = tls_block;
    t->cpu.tpidrro = tlr;
    *(uint64_t *)(uintptr_t)(tlr + 0x1f0) = tls_block;
    t->cpu.thread = t;
    t->anext = g_threads;
    g_threads = t;
    pthread_mutex_unlock(&g_klock);
    return t;
}

// Caller holds g_klock. Core ownership changes only at a guest safe point.
static uint32_t thread_set_core_mask(KThread *t, int ideal, uint64_t mask) {
    uint32_t result = R_OK;
    if (ideal == -2) { ideal = 0; mask = 1; }  // process default (GetInfo 20)
    if (ideal == -3) ideal = t->ideal_core;     // preserve preference
    if (ideal < -1 || ideal > 3 || (mask & ~0xFull)) result = R_INVALID_CORE;
    else if (!mask || (ideal >= 0 && !(mask & (1ull << ideal)))) result = R_INVALID_COMBINATION;
    int old_core = __atomic_load_n(&t->core, __ATOMIC_ACQUIRE), core = old_core;
    if (!result) {
        if (!(mask & (1ull << core))) core = ideal >= 0 ? ideal : __builtin_ctzll(mask);
        t->ideal_core = ideal;
        t->core_mask = mask;
#ifdef __ANDROID__
        pthread_mutex_lock(&c0_m);
#endif
        __atomic_store_n(&t->core, core, __ATOMIC_RELEASE);
#ifdef __ANDROID__
        if (core != old_core && t->started && c0_on && !t->core0_evicted) {
            __atomic_store_n(&t->core0_evicted, true, __ATOMIC_RELEASE);
            if (c0_nevicted++ == 0) __atomic_fetch_or(&g_fnprof, 2, __ATOMIC_SEQ_CST);
        }
        pthread_cond_broadcast(&c0_cv);
        pthread_mutex_unlock(&c0_m);
#endif
    }
    return result;
}

static void thread_start(KThread *t) {
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 256ull << 20);  // guest recursion runs on the host stack
    t->started = true;
    pthread_create(&t->host, &attr, thread_main, t);
    pthread_attr_destroy(&attr);
}

KThread *kernel_create_main_thread(uint64_t entry, uint64_t stack_size, int prio) {
    uint64_t stack = STACK_BASE + STACK_SIZE - ((stack_size + 0xFFFF) & ~0xFFFFull);
    region_add(stack, stack_size, 0xB, 3);
    KThread *t = thread_new(entry, 0, stack + stack_size, prio, 0);
    if (!t) FATAL("[kernel] TLS region full: cannot create the main thread\n");
    t->handle = kernel_new_handle(&t->obj);
    g_game_thread = t;
    return t;
}

void kernel_run_main(KThread *t, uint64_t x0, uint64_t x1, uint64_t x2, uint64_t x3, uint64_t x4) {
    t->cpu.x[0] = x0; t->cpu.x[1] = x1; t->cpu.x[2] = x2; t->cpu.x[3] = x3; t->cpu.x[4] = x4;
    thread_start(t);  // the host main thread goes on to run the window event loop
}

uint32_t kernel_current_thread_handle(void) { return t_cur ? t_cur->handle : 0; }
Cpu *kernel_current_cpu(void) { return t_cur ? &t_cur->cpu : NULL; }
KThread *kernel_current_thread(void) { return t_cur; }

// ---- TLS free-list validation (main 1.0.0's allocator at +0xa0a0ec)
// Every thread gets a 0x2000-byte TLS block at TPIDR_EL0. The allocator indexes its per-class
// free-list heads at TPIDR_EL0 + tls_offset + class * 24 (x19), then takes the head (x8 = [x19])
// and dereferences it (x9 = [x8]). A head outside the guest window (or misaligned) crashes there.
// These checks run before those loads (native hooks); they only report and return 0, so the
// original instruction - and its fault - is left visible. The synchronous platform log puts the
// evidence in the crash ring/journal before the fault, where the async log thread can't.
static void tls_log_line(const char *line) {
#ifdef __ANDROID__
    plat_log_sync(line);
#else
    fprintf(stderr, "%s\n", line);
#endif
}

static void tls_log_frames(const char *where, const Cpu *c) {
    uint64_t fp = c->x[29];
    char frames[16 * 19 + 1];
    size_t n = 0;
    frames[0] = 0;
    for (int i = 0; i < 16 && fp >= GUEST_LO && fp <= GUEST_HI - 16 && !(fp & 7); i++) {
        uint64_t next = *(const uint64_t *)(uintptr_t)fp;
        uint64_t ret = *(const uint64_t *)(uintptr_t)(fp + 8);
        int w = snprintf(frames + n, sizeof frames - n, " %llx", (unsigned long long)ret);
        if (w > 0 && (size_t)w < sizeof frames - n) n += (size_t)w;
        if (next <= fp) break;
        fp = next;
    }
    char line[400];
    snprintf(line, sizeof line, "[tls] %s guest frames (fp=%llx lr=%llx):%s", where,
             (unsigned long long)c->x[29], (unsigned long long)c->x[30], n ? frames : " (none readable)");
    tls_log_line(line);
}

void kernel_tls_check_slot(Cpu *c, const char *where) {
    const uint64_t tpidr = c->tpidr, slot = c->x[19];
    const uint32_t cls = (uint32_t)c->x[11];
    const KThread *kt = t_cur;
    const bool tls_ok = tpidr >= GUEST_LO && tpidr <= GUEST_HI - 0x2000;
    const bool slot_ok = tls_ok && slot >= tpidr && slot <= tpidr + 0x2000 - 8 && !(slot & 7);
    if (slot_ok) return;
    static unsigned bad;
    unsigned n = __atomic_fetch_add(&bad, 1, __ATOMIC_RELAXED);
    if (n >= 32 && (n & 255)) return;
    char line[512];
    snprintf(line, sizeof line,
             "[tls] %s invalid free-list slot: tpidr=%llx class=%u slot=%llx offset=%lld tls_ok=%d "
             "thread=%llu/%x tpidr_expected=%llx lr=%llx sp=%llx fp=%llx invalid=%u",
             where, (unsigned long long)tpidr, cls, (unsigned long long)slot,
             (long long)(slot - tpidr), tls_ok ? 1 : 0,
             (unsigned long long)(kt ? kt->id : 0), kt ? kt->handle : 0,
             (unsigned long long)(kt ? kt->cpu.tpidr : 0), (unsigned long long)c->x[30],
             (unsigned long long)c->sp, (unsigned long long)c->x[29], n + 1);
    tls_log_line(line);
    tls_log_frames(where, c);
}

void kernel_tls_check_head(Cpu *c, const char *where) {
    const uint64_t tpidr = c->tpidr, slot = c->x[19], head = c->x[8];
    const uint32_t cls = (uint32_t)c->x[11];
    const KThread *kt = t_cur;
    const bool tls_ok = tpidr >= GUEST_LO && tpidr <= GUEST_HI - 0x2000;
    const bool slot_ok = tls_ok && slot >= tpidr && slot <= tpidr + 0x2000 - 8 && !(slot & 7);
    const bool head_ok = head != 0 && !(head & 7) && head >= GUEST_LO && head <= GUEST_HI - 8;
    if (head_ok) return;
    static unsigned bad;
    unsigned n = __atomic_fetch_add(&bad, 1, __ATOMIC_RELAXED);
    if (n >= 32 && (n & 255)) return;
    uint64_t slot_val = 0;
    if (slot_ok) slot_val = *(const uint64_t *)(uintptr_t)slot;
    char line[512];
    snprintf(line, sizeof line,
             "[tls] %s invalid free-list head: head=%llx tpidr=%llx class=%u slot=%llx offset=%lld "
             "slot_val=%llx slot_ok=%d head_ok=%d thread=%llu/%x tpidr_expected=%llx lr=%llx sp=%llx fp=%llx invalid=%u",
             where, (unsigned long long)head, (unsigned long long)tpidr, cls, (unsigned long long)slot,
             (long long)(slot - tpidr), (unsigned long long)slot_val, slot_ok ? 1 : 0, head_ok ? 1 : 0,
             (unsigned long long)(kt ? kt->id : 0), kt ? kt->handle : 0,
             (unsigned long long)(kt ? kt->cpu.tpidr : 0), (unsigned long long)c->x[30],
             (unsigned long long)c->sp, (unsigned long long)c->x[29], n + 1);
    tls_log_line(line);
    tls_log_frames(where, c);
}

// Format `words` little-endian u64 values at guest address `addr` as 16 hex chars each.
static void tls_hex_words(uint64_t addr, int words, char *out) {
    size_t n = 0;
    for (int i = 0; i < words; i++) {
        uint64_t v = *(const uint64_t *)(uintptr_t)(addr + 8 * i);
        int w = snprintf(out + n, 17, "%016llx", (unsigned long long)v);
        if (w < 0 || (size_t)w >= 17) break;
        n += (size_t)w;
    }
    out[n] = '\0';
}

// ---- class 46 free-list insertion history and GPU-copy overlap diagnostics
// Observation only: these hooks record what the allocator and GPU copies touch; they never alter
// the free list or any copy. Class 46 blocks are 1792 (0x700) bytes = 16 records of 112 (0x70).
#define TLS_FREE_RING 256
#define TLS_FREE_FRAMES 16
#define TLS_FREE_STACK 8
#define TLS_FREE_SNAP 128
typedef struct {
    uint64_t seq, block, slot, old_head;
    uint64_t thread_id, thread_handle, tpidr;
    uint64_t lr, sp, fp;
    uint64_t frames[TLS_FREE_FRAMES], stack[TLS_FREE_STACK];
    int nframes;
    uint8_t before[TLS_FREE_SNAP];
    int before_ok;
    int duplicate;
    uint64_t dup_seq;
    const char *where;
} TlsFreeRec;
static TlsFreeRec tls_free_ring[TLS_FREE_RING];
static uint64_t tls_free_seq;
static int tls_free_next, tls_free_count;
static pthread_mutex_t tls_free_lock = PTHREAD_MUTEX_INITIALIZER;
static unsigned tls_dup_logs;

#define GPU_COPY_RING 4096
typedef struct {
    uint64_t seq, src, src_len, dst, dst_len;
    const char *where, *what;
} GpuCopyRec;
static GpuCopyRec gpu_copy_ring[GPU_COPY_RING];
static uint64_t gpu_copy_seq;
static int gpu_copy_next, gpu_copy_count;
static pthread_mutex_t gpu_copy_lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t tls_watch_lo, tls_watch_hi;
static unsigned tls_watch_live_logs;
static bool tls_suspect_logged;

static uint64_t tls_range_end(uint64_t a, uint64_t n) {
    return n > ~0ull - a ? ~0ull : a + n;
}
static bool tls_range_overlap(uint64_t a, uint64_t an, uint64_t b, uint64_t bn) {
    if (!an || !bn) return false;
    return a < tls_range_end(b, bn) && b < tls_range_end(a, an);
}
static bool tls_guest_range(uint64_t a, uint64_t n) {
    return n && a >= GUEST_LO && a <= GUEST_HI && n <= GUEST_HI - a;
}
static void tls_hex_bytes(const uint8_t *p, size_t n, char *out) {
    static const char h[] = "0123456789abcdef";
    for (size_t i = 0; i < n; i++) {
        out[2 * i] = h[p[i] >> 4];
        out[2 * i + 1] = h[p[i] & 15];
    }
    out[2 * n] = '\0';
}

// Every free-list insertion site calls this before reading the old head and writing block[0] = old.
// Only class 46 is kept, with the 128 bytes at block as they are before that write.
void rt_tls_free_pre(Cpu *c, const char *where, uint64_t block, uint64_t slot, uint32_t cls) {
    if (cls != 46 || !c) return;
    const KThread *kt = t_cur;
    TlsFreeRec r;
    memset(&r, 0, sizeof r);
    r.block = block;
    r.slot = slot;
    r.thread_id = kt ? kt->id : 0;
    r.thread_handle = kt ? kt->handle : 0;
    r.tpidr = c->tpidr;
    r.lr = c->x[30];
    r.sp = c->sp;
    r.fp = c->x[29];
    r.where = where ? where : "?";
    if (tls_guest_range(slot, 8)) r.old_head = *(const volatile uint64_t *)(uintptr_t)slot;
    uint64_t fp = r.fp;
    for (int i = 0; i < TLS_FREE_FRAMES && fp >= GUEST_LO && fp <= GUEST_HI - 16 && !(fp & 7); i++) {
        uint64_t next = *(const volatile uint64_t *)(uintptr_t)fp;
        uint64_t ret = *(const volatile uint64_t *)(uintptr_t)(fp + 8);
        r.frames[r.nframes++] = ret;
        if (next <= fp) break;
        fp = next;
    }
    if (tls_guest_range(r.sp, TLS_FREE_STACK * 8))
        memcpy(r.stack, (const void *)(uintptr_t)r.sp, sizeof r.stack);
    if (tls_guest_range(block, TLS_FREE_SNAP)) {
        memcpy(r.before, (const void *)(uintptr_t)block, sizeof r.before);
        r.before_ok = 1;
    }
    pthread_mutex_lock(&tls_free_lock);
    for (int i = 0; i < tls_free_count; i++) {
        int idx = (tls_free_next - 1 - i + TLS_FREE_RING) % TLS_FREE_RING;
        if (block && tls_free_ring[idx].block == block) {
            r.duplicate = 1;
            r.dup_seq = tls_free_ring[idx].seq;
            break;
        }
    }
    r.seq = ++tls_free_seq;
    tls_free_ring[tls_free_next] = r;
    tls_free_next = (tls_free_next + 1) % TLS_FREE_RING;
    if (tls_free_count < TLS_FREE_RING) tls_free_count++;
    pthread_mutex_unlock(&tls_free_lock);
    if (r.duplicate) {
        unsigned n = __atomic_add_fetch(&tls_dup_logs, 1, __ATOMIC_RELAXED);
        if (n < 33 || !(n & 255)) {
            char line[384];
            snprintf(line, sizeof line,
                     "[tls-free] DOUBLE FREE class=46 block=%016llx where=%s seq=%llu prev_seq=%llu thread=%llu/%x "
                     "lr=%016llx sp=%016llx slot=%016llx old_head=%016llx duplicate_total=%u",
                     (unsigned long long)block, r.where, (unsigned long long)r.seq,
                     (unsigned long long)r.dup_seq, (unsigned long long)r.thread_id, r.thread_handle,
                     (unsigned long long)r.lr, (unsigned long long)r.sp, (unsigned long long)r.slot,
                     (unsigned long long)r.old_head, n);
            tls_log_line(line);
        }
    }
}

// Record a GPU/CPU copy that touches guest memory (or an active suspect watch range). Keeping
// the host-copy noise out of the ring leaves room for the guest-heap transfers around a crash.
void rt_gpu_copy_note(const char *where, const char *what, uint64_t src, uint64_t src_len,
                      uint64_t dst, uint64_t dst_len) {
    if (!src_len && !dst_len) return;
    bool guest = tls_guest_range(src, src_len) || tls_guest_range(dst, dst_len) ||
                 tls_range_overlap(src, src_len, GUEST_LO, GUEST_HI - GUEST_LO) ||
                 tls_range_overlap(dst, dst_len, GUEST_LO, GUEST_HI - GUEST_LO);
    uint64_t wlo, whi, seq = 0;
    bool hit_s, hit_d, recorded = false;
    pthread_mutex_lock(&gpu_copy_lock);
    wlo = tls_watch_lo, whi = tls_watch_hi;
    hit_s = wlo < whi && tls_range_overlap(src, src_len, wlo, whi - wlo);
    hit_d = wlo < whi && tls_range_overlap(dst, dst_len, wlo, whi - wlo);
    if (guest || hit_s || hit_d) {
        GpuCopyRec r = {.seq = ++gpu_copy_seq, .src = src, .src_len = src_len, .dst = dst, .dst_len = dst_len,
                        .where = where ? where : "?", .what = what ? what : "?"};
        seq = r.seq;
        gpu_copy_ring[gpu_copy_next] = r;
        gpu_copy_next = (gpu_copy_next + 1) % GPU_COPY_RING;
        if (gpu_copy_count < GPU_COPY_RING) gpu_copy_count++;
        recorded = true;
    }
    pthread_mutex_unlock(&gpu_copy_lock);
    if (recorded && (hit_s || hit_d)) {
        unsigned n = __atomic_add_fetch(&tls_watch_live_logs, 1, __ATOMIC_RELAXED);
        if (n <= 256 || !(n & 255)) {
            char line[512];
            snprintf(line, sizeof line,
                     "[gpu-copy] live seq=%llu where=%s what=%s src=%016llx+%llu dst=%016llx+%llu "
                     "watch=[%016llx,%016llx) hit=%s%s live_total=%u",
                     (unsigned long long)seq, where ? where : "?", what ? what : "?",
                     (unsigned long long)src, (unsigned long long)src_len,
                     (unsigned long long)dst, (unsigned long long)dst_len,
                     (unsigned long long)wlo, (unsigned long long)whi,
                     hit_s ? "src" : "", hit_d ? (hit_s ? "+dst" : "dst") : "", n);
            tls_log_line(line);
        }
    }
}

static void tls_log_free_record(const TlsFreeRec *r) {
    char line[512], frames[TLS_FREE_FRAMES * 17 + 1], stack[TLS_FREE_STACK * 17 + 1], hex[2 * 64 + 1];
    snprintf(line, sizeof line,
             "[tls-free] entry #%llu where=%s block=%016llx slot=%016llx old_head=%016llx class=46 "
             "thread=%llu/%x tpidr=%016llx double_free=%d dup_seq=%llu lr=%016llx sp=%016llx fp=%016llx before_ok=%d",
             (unsigned long long)r->seq, r->where, (unsigned long long)r->block,
             (unsigned long long)r->slot, (unsigned long long)r->old_head,
             (unsigned long long)r->thread_id, r->thread_handle, (unsigned long long)r->tpidr,
             r->duplicate, (unsigned long long)r->dup_seq, (unsigned long long)r->lr,
             (unsigned long long)r->sp, (unsigned long long)r->fp, r->before_ok);
    tls_log_line(line);
    frames[0] = 0;
    for (int i = 0; i < r->nframes; i++) {
        int o = (int)strlen(frames);
        snprintf(frames + o, sizeof frames - (size_t)o, "%s%016llx", i ? " " : "",
                 (unsigned long long)r->frames[i]);
    }
    snprintf(line, sizeof line, "[tls-free] entry #%llu frames(%d) [lr=%016llx]%s%s",
             (unsigned long long)r->seq, r->nframes, (unsigned long long)r->lr,
             r->nframes ? " " : "", r->nframes ? frames : "(none readable)");
    tls_log_line(line);
    stack[0] = 0;
    for (int i = 0; i < TLS_FREE_STACK; i++) {
        int o = (int)strlen(stack);
        snprintf(stack + o, sizeof stack - (size_t)o, "%s%016llx", i ? " " : "",
                 (unsigned long long)r->stack[i]);
    }
    snprintf(line, sizeof line, "[tls-free] entry #%llu stack[sp..sp+63]=%s",
             (unsigned long long)r->seq, stack);
    tls_log_line(line);
    if (r->before_ok) {
        for (int k = 0; k < TLS_FREE_SNAP; k += 64) {
            tls_hex_bytes(r->before + k, 64, hex);
            snprintf(line, sizeof line, "[tls-free] entry #%llu before[%d:%d]=%s",
                     (unsigned long long)r->seq, k, k + 64, hex);
            tls_log_line(line);
        }
    } else {
        snprintf(line, sizeof line, "[tls-free] entry #%llu before=unreadable", (unsigned long long)r->seq);
        tls_log_line(line);
    }
}

static void tls_report_free_history(uint64_t x8) {
    int total = 0, dups = 0;
    pthread_mutex_lock(&tls_free_lock);
    for (int i = 0; i < tls_free_count; i++) {
        int idx = (tls_free_next - tls_free_count + i + TLS_FREE_RING) % TLS_FREE_RING;
        if (tls_free_ring[idx].block == x8) {
            total++;
            if (tls_free_ring[idx].duplicate) dups++;
        }
    }
    char line[512];
    snprintf(line, sizeof line,
             "[suspect] free-history x8=%016llx class=46 entries=%d double_free=%d ring=%d/%d",
             (unsigned long long)x8, total, (dups || total > 1) ? 1 : 0, tls_free_count, TLS_FREE_RING);
    tls_log_line(line);
    for (int i = 0; i < tls_free_count; i++) {
        int idx = (tls_free_next - tls_free_count + i + TLS_FREE_RING) % TLS_FREE_RING;
        if (tls_free_ring[idx].block == x8) tls_log_free_record(&tls_free_ring[idx]);
    }
    pthread_mutex_unlock(&tls_free_lock);
}

// Post-call diagnostic for f_7000823e80 at 0x823f88, right after the call to f_70009f1c24.
// Logs x19, [x19+0x88], [x19+0x58], the last freed class-46 pointer(s) from the ring and the
// w0 returned by 9f1c24. Observation only: no guest memory or register is changed.
void rt_tls_9f1c24_post(Cpu *c) {
    if (!c) return;
    const uint64_t x19 = c->x[19];
    uint64_t v88 = 0, v58 = 0;
    int ok88 = 0, ok58 = 0;
    if (x19 >= GUEST_LO && x19 <= GUEST_HI - 0x90 && !(x19 & 7)) {
        v58 = *(const volatile uint64_t *)(uintptr_t)(x19 + 0x58);
        v88 = *(const volatile uint64_t *)(uintptr_t)(x19 + 0x88);
        ok58 = ok88 = 1;
    }
    uint64_t freed[4] = {0}, freed_seq[4] = {0};
    int nfreed = 0;
    pthread_mutex_lock(&tls_free_lock);
    for (int i = 0; i < 4 && i < tls_free_count; i++) {
        int idx = (tls_free_next - 1 - i + TLS_FREE_RING) % TLS_FREE_RING;
        freed[i] = tls_free_ring[idx].block;
        freed_seq[i] = tls_free_ring[idx].seq;
        nfreed++;
    }
    pthread_mutex_unlock(&tls_free_lock);
    if (v88 == 0 || nfreed == 0 || freed[0] != v88) return;
    static unsigned logged;
    unsigned n = __atomic_add_fetch(&logged, 1, __ATOMIC_RELAXED);
    if (n > 128 && (n & 63)) return;
    char line[512];
    snprintf(line, sizeof line,
             "[tls-post] 9f1c24 w0=%08x x19=%016llx [x19+0x88]=%016llx [x19+0x58]=%016llx "
             "freed=%016llx seq=%llu freed_prev=%016llx prev_seq=%llu ok88=%d ok58=%d match=%d n=%u",
             (unsigned)c->x[0], (unsigned long long)x19, (unsigned long long)v88,
             (unsigned long long)v58, (unsigned long long)freed[0], (unsigned long long)freed_seq[0],
             nfreed > 1 ? (unsigned long long)freed[1] : 0ull,
             nfreed > 1 ? (unsigned long long)freed_seq[1] : 0ull,
             ok88, ok58, freed[0] == v88 ? 1 : 0, n);
    tls_log_line(line);
}

static void tls_report_gpu_history(uint64_t lo, uint64_t hi) {
    int matches = 0;
    pthread_mutex_lock(&gpu_copy_lock);
    for (int i = 0; i < gpu_copy_count; i++) {
        int idx = (gpu_copy_next - gpu_copy_count + i + GPU_COPY_RING) % GPU_COPY_RING;
        const GpuCopyRec *r = &gpu_copy_ring[idx];
        if (tls_range_overlap(r->src, r->src_len, lo, hi - lo) ||
            tls_range_overlap(r->dst, r->dst_len, lo, hi - lo))
            matches++;
    }
    char line[512];
    snprintf(line, sizeof line,
             "[gpu-copy] suspect-history watch=[%016llx,%016llx) overlaps=%d ring=%d/%d",
             (unsigned long long)lo, (unsigned long long)hi, matches, gpu_copy_count, GPU_COPY_RING);
    tls_log_line(line);
    for (int i = 0; i < gpu_copy_count; i++) {
        int idx = (gpu_copy_next - gpu_copy_count + i + GPU_COPY_RING) % GPU_COPY_RING;
        const GpuCopyRec *r = &gpu_copy_ring[idx];
        bool hs = tls_range_overlap(r->src, r->src_len, lo, hi - lo);
        bool hd = tls_range_overlap(r->dst, r->dst_len, lo, hi - lo);
        if (!hs && !hd) continue;
        snprintf(line, sizeof line,
                 "[gpu-copy] suspect-hist seq=%llu where=%s what=%s src=%016llx+%llu dst=%016llx+%llu "
                 "watch=[%016llx,%016llx) hit=%s%s",
                 (unsigned long long)r->seq, r->where, r->what,
                 (unsigned long long)r->src, (unsigned long long)r->src_len,
                 (unsigned long long)r->dst, (unsigned long long)r->dst_len,
                 (unsigned long long)lo, (unsigned long long)hi,
                 hs ? "src" : "", hd ? (hs ? "+dst" : "dst") : "");
        tls_log_line(line);
    }
    pthread_mutex_unlock(&gpu_copy_lock);
}

// Watch the free-list head value loaded by the patched "ldr x9, [x8]" (tools/patches.py).
// Called right after the load, so c->x[9] holds the loaded value: if it is non-null but
// invalid (misaligned or outside the guest window), log once. The log reports the source
// block x8 (not the slot x19), x9, the class, the thread, the guest LR, and the memory
// around x8 (64 bytes before, 128 from). Then dump every recent class-46 free of x8, flag a
// double free, give the class-46 block geometry, watch [x8, x8+224), and list overlapping
// GPU copies from the recent ring (live overlaps keep being logged afterwards).
void rt_tls_write_watch(Cpu *c) {
    const uint64_t x9 = c->x[9];
    if (x9 == 0) return;
    if ((x9 & 7) == 0 && x9 >= GUEST_LO && x9 <= GUEST_HI - 8) return;
    if (tls_suspect_logged) return;
    tls_suspect_logged = true;
    const uint64_t x8 = c->x[8];
    const uint32_t cls = (uint32_t)c->x[11];
    const KThread *kt = t_cur;
    const uint64_t thread_id = kt ? kt->id : 0;
    const uint64_t lr = c->x[30];
    // The dump covers [x8-64, x8-1] (64 bytes) and [x8, x8+127] (128 bytes); only
    // read it once the whole range is inside the guest window.
    const bool zone_ok = x8 >= GUEST_LO + 64 && x8 <= GUEST_HI - 128;
    char line[640];
    char before[8 * 16 + 1];
    char from[16 * 16 + 1];
    int n = snprintf(line, sizeof line,
        "[suspect] source block x8=%016llx x9=%016llx class=%u thread=%llu lr=%016llx zone_ok=%d",
        (unsigned long long)x8, (unsigned long long)x9, cls,
        (unsigned long long)thread_id, (unsigned long long)lr, zone_ok ? 1 : 0);
    if (n > 0 && (size_t)n < sizeof line) {
        if (zone_ok) {
            tls_hex_words(x8 - 64, 8, before);
            tls_hex_words(x8, 16, from);
            n = snprintf(line + n, sizeof line - (size_t)n, " before=[%s] from=[%s]", before, from);
        }
    }
    tls_log_line(line);
    uint64_t watch_lo = x8, watch_hi = x8 <= ~0ull - 224 ? x8 + 224 : ~0ull;
    pthread_mutex_lock(&gpu_copy_lock);
    tls_watch_lo = watch_lo;
    tls_watch_hi = watch_hi;
    tls_watch_live_logs = 0;
    pthread_mutex_unlock(&gpu_copy_lock);
    snprintf(line, sizeof line,
             "[suspect] class=46 block_size=1792(0x700) record_size=112(0x70) records=16 "
             "watch=[%016llx,%016llx) run_addr=%016llx matches_0x369201700=%d",
             (unsigned long long)watch_lo, (unsigned long long)watch_hi,
             (unsigned long long)x8, x8 == 0x369201700ull ? 1 : 0);
    tls_log_line(line);
    tls_report_free_history(x8);
    tls_report_gpu_history(watch_lo, watch_hi);
}

static void tls_diag_reset(void) {
    pthread_mutex_lock(&tls_free_lock);
    memset(tls_free_ring, 0, sizeof tls_free_ring);
    tls_free_seq = 0, tls_free_next = tls_free_count = 0, tls_dup_logs = 0;
    pthread_mutex_unlock(&tls_free_lock);
    pthread_mutex_lock(&gpu_copy_lock);
    memset(gpu_copy_ring, 0, sizeof gpu_copy_ring);
    gpu_copy_seq = 0, gpu_copy_next = gpu_copy_count = 0;
    tls_watch_lo = tls_watch_hi = 0, tls_watch_live_logs = 0, tls_suspect_logged = false;
    pthread_mutex_unlock(&gpu_copy_lock);
}

// ------------------------------------------------------------------ mutex / condvar (Horizon semantics)
// Mutex word: owner handle | WAITERS_BIT. Waiting threads sleep on the global cond and are handed ownership.

static uint32_t *u32p(uint64_t a) { return (uint32_t *)(uintptr_t)a; }

// Try to take mutex `m` for `tag`, or mark it contended. Returns true if acquired. Uses CAS so a
// concurrent user-space unlock (owner storing 0) is never overwritten.
static bool mutex_acquire_or_mark(uint64_t m, uint32_t tag) {
    for (;;) {
        uint32_t v = __atomic_load_n(u32p(m), __ATOMIC_SEQ_CST);
        if (v == 0) {
            if (__atomic_compare_exchange_n(u32p(m), &v, tag, false, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST)) return true;
        } else {
            if ((v & WAITERS_BIT) ||
                __atomic_compare_exchange_n(u32p(m), &v, v | WAITERS_BIT, false, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST))
                return false;
        }
    }
}

// Pick a thread waiting on mutex `addr` and give it ownership. Caller holds g_klock.
static void mutex_release(uint64_t addr) {
#ifdef __ANDROID__
    if (t_cur) __atomic_store_n(&t_cur->turn_inh, 0, __ATOMIC_RELAXED);  // (turn_inherit's priority ends here)
#endif
    KThread *next = NULL;
    int count = 0;
    for (KThread *t = g_waitlist; t; t = t->wnext) {
        if (t->wait_kind == WAIT_MUTEX && t->wait_addr == addr) {
            if (!next || t->prio < next->prio) next = t;
            count++;
        }
    }
    if (!next) {
        __atomic_store_n(u32p(addr), 0, __ATOMIC_SEQ_CST);
        return;
    }
    __atomic_store_n(u32p(addr), next->handle | (count > 1 ? WAITERS_BIT : 0), __ATOMIC_SEQ_CST);
    next->wait_kind = WAIT_NONE;
    next->wait_result = R_OK;
    wake(next);
}

KThread *g_waitlist;

static void waitlist_add(KThread *t) { t->wnext = g_waitlist; g_waitlist = t; }
static void waitlist_remove(KThread *t) {
    for (KThread **p = &g_waitlist; *p; p = &(*p)->wnext)
        if (*p == t) { *p = t->wnext; return; }
}

// Block until wait_kind is cleared by a waker, timeout, or cancel. Caller holds g_klock.
static uint32_t block_current(int64_t timeout_ns) {
    KThread *t = t_cur;
    struct timespec ts;
    if (timeout_ns >= 0) deadline(&ts, timeout_ns);
    t->wait_since = plat_now_ns();  // the thread started blocking
    waitlist_add(t);
#ifdef __ANDROID__
    int kind0 = t->wait_kind;
    {   // LARECOMP_KWAIT_SPIN_US=<us>: a short wait first without sleeping (the kernel lock let go meanwhile) - the
        // main thread hands work to its job workers and waits for their results many times a frame, each wake-up a
        // futex and maybe a sleeping core brought back. A/B in one run (LARECOMP_AB=<n>:kspin), 1.9.0 with FSR 1 +
        // FXAA (GPU-bound near 20 ms): 50 us +4%, +1.4%, +0.4% in three runs, 150 us nothing. Off by default: with the
        // default settings the frame sits at the 60 fps cap with the GPU as the limit, where a spin is only CPU heat.
        static long spin_ns = -1;
        if (spin_ns < 0) { const char *e = getenv("LARECOMP_KWAIT_SPIN_US"); spin_ns = (e ? atol(e) : 0) * 1000; }
        extern int vk_ab(const char *what);
        if (spin_ns > 0 && (timeout_ns < 0 || timeout_ns > spin_ns) && vk_ab("kspin") != 0) {
            pthread_mutex_unlock(&g_klock);
            for (uint64_t end = plat_now_ns() + (uint64_t)spin_ns; plat_now_ns() < end;) {
                if (__atomic_load_n(&t->wait_kind, __ATOMIC_ACQUIRE) != kind0 || g_rt_unwind) break;
                __asm__ volatile("yield");
            }
            pthread_mutex_lock(&g_klock);
        }
    }
#endif
    while (t->wait_kind != WAIT_NONE) {
        if (g_rt_unwind) {  // reboot: give up the wait (the thread unwinds when its svc returns)
            t->wait_kind = WAIT_NONE;
            t->wait_result = R_CANCELLED;
            break;
        }
        // (no CancelSynchronization here: on Horizon it ends only a WaitSynchronization - svc_wait_synchronization's own
        // loop - and otherwise stays pending for the thread's next one. Taken here it ended mutex, condition-variable
        // and arbiter waits too: ArbitrateLock's caller then went on as if it held the lock (peanuts-native
        // hle_thread.c applies it to WaitSynchronization only, as here now))
        if (!kwait(timeout_ns, &ts)) {
#ifdef __ANDROID__
            // the wait ended while the timeout fired: a waker got there first (woken: wait_kind is NONE and the
            // loop ends with its result - a condition variable's thread may own the mutex by now) or moved it on
            // (a condition variable's thread signalled, now waiting for its mutex: no timeout for that part)
            if (t->wait_kind != kind0) {
                timeout_ns = -1;
                continue;
            }
#endif
            t->wait_kind = WAIT_NONE;
            t->wait_result = R_TIMEOUT;
            break;
        }
    }
    waitlist_remove(t);
    t->wait_since = 0;
    return t->wait_result;
}

// Game-thread activity (kernel_game_activity): what the main (game) thread is currently
// doing: "cpu", "sleep", "mutex", "condvar", "svc" or "fichier <path>".
void kernel_game_activity(char *buf, size_t size) {
    const char *act = "cpu";
    const char *path = NULL;
    if (g_game_thread) {
        if (g_game_thread->file_path) { act = "fichier"; path = g_game_thread->file_path; }
        else if (g_game_thread->svc_now) act = "svc";
        else if (g_game_thread->wait_kind == WAIT_MUTEX) act = "mutex";
        else if (g_game_thread->wait_kind == WAIT_CONDVAR) act = "condvar";
        else if (g_game_thread->wait_kind != WAIT_NONE || g_game_thread->wait_since != 0) act = "sleep";
    }
    if (path) snprintf(buf, size, "fichier %s", path);
    else if (g_game_thread && g_game_thread->svc_now)
        snprintf(buf, size, "svc #%u x0=%llx x1=%llx lr=%llx", (unsigned)(g_game_thread->svc_now - 1),
                 (unsigned long long)g_game_thread->svc_args[0], (unsigned long long)g_game_thread->svc_args[1],
                 (unsigned long long)g_game_thread->svc_lr);
    else snprintf(buf, size, "%s", act);
}

// File operation hooks (fs.c): caller is the thread inside the file operation.
void kernel_file_begin(const char *path, uint32_t op) {
    KThread *t = t_cur;
    if (!t) return;
    t->file_path = path;
    t->file_op = op;
    t->file_since = plat_now_ns();
}

void kernel_file_end(void) {
    KThread *t = t_cur;
    if (!t) return;
    t->file_path = NULL;
    t->file_op = 0;
    t->file_since = 0;
}

static uint32_t svc_arbitrate_lock(uint32_t owner, uint64_t addr, uint32_t tag) {
    pthread_mutex_lock(&g_klock);
    uint32_t v = __atomic_load_n(u32p(addr), __ATOMIC_SEQ_CST);
    if (v != (owner | WAITERS_BIT)) {
        pthread_mutex_unlock(&g_klock);
        return R_OK;
    }
    KThread *t = t_cur;
#ifdef __ANDROID__
    KObject *o = handle_get(owner);
    if (o && o->type == KOBJ_THREAD && (KThread *)o != t) turn_inherit((KThread *)o, eprio(t));
#endif
    t->wait_kind = WAIT_MUTEX;
    t->wait_addr = addr;
    t->wait_tag = tag;
    uint32_t r = block_current(-1);
    pthread_mutex_unlock(&g_klock);
    return r == R_CANCELLED ? R_OK : r;
}

static uint32_t svc_arbitrate_unlock(uint64_t addr) {
    pthread_mutex_lock(&g_klock);
    mutex_release(addr);
    pthread_mutex_unlock(&g_klock);
    return R_OK;
}

static uint32_t svc_wait_process_wide_key(uint64_t mutex, uint64_t key, uint32_t tag, int64_t timeout) {
    pthread_mutex_lock(&g_klock);
    KThread *t = t_cur;
#ifdef __ANDROID__
    // the key says "waiters" before the mutex goes: once it's released, a thread that takes it, changes the state
    // and checks the key must see this waiter (else it skips the signal and the wakeup is lost)
    __atomic_store_n(u32p(key), 1, __ATOMIC_SEQ_CST);
#endif
    mutex_release(mutex);
    t->wait_kind = WAIT_CONDVAR;
    t->wait_addr = key;
    t->wait_mutex = mutex;
    t->wait_tag = tag;
    __atomic_store_n(u32p(key), 1, __ATOMIC_SEQ_CST);
    uint32_t r = block_current(timeout);
    // A wait that timed out returns without the mutex in RLG1 1.8.2's SDK, as on the console: user mode takes it
    // again (InternalConditionVariableImplByHorizon::TimedWait calls Enter on 0xea01). Taken here too, the thread then
    // waited for the mutex it held, and every thread after it (SavageWindRecomp). The older SDKs run as before.
    if (r != R_OK && !(r == R_TIMEOUT && g_game_version >= 182)) {
        // timed out / cancelled: still must reacquire the mutex
        if (!mutex_acquire_or_mark(mutex, tag)) {
            t->wait_kind = WAIT_MUTEX;
            t->wait_addr = mutex;
            block_current(-1);
        }
    }
    pthread_mutex_unlock(&g_klock);
    return r;
}

static void svc_signal_process_wide_key(uint64_t key, int32_t count) {
    pthread_mutex_lock(&g_klock);
    int woken = 0;
    bool any_left = false;
    for (;;) {
        if (count > 0 && woken >= count) break;
        KThread *best = NULL;
        for (KThread *t = g_waitlist; t; t = t->wnext)
            if (t->wait_kind == WAIT_CONDVAR && t->wait_addr == key && (!best || t->prio < best->prio)) best = t;
        if (!best) break;
        woken++;
        // the woken thread must reacquire its mutex
        uint64_t m = best->wait_mutex;
        best->wait_result = R_OK;
        if (mutex_acquire_or_mark(m, best->wait_tag)) {
            best->wait_kind = WAIT_NONE;
            wake(best);
        } else {
            best->wait_kind = WAIT_MUTEX;
            best->wait_addr = m;
        }
    }
    for (KThread *t = g_waitlist; t; t = t->wnext)
        if (t->wait_kind == WAIT_CONDVAR && t->wait_addr == key) any_left = true;
    if (!any_left) __atomic_store_n(u32p(key), 0, __ATOMIC_SEQ_CST);
    pthread_mutex_unlock(&g_klock);
}

// ------------------------------------------------------------------ address arbiter
enum { ARB_WAIT_LESS = 0, ARB_DEC_WAIT_LESS = 1, ARB_WAIT_EQ = 2 };
enum { ARB_SIGNAL = 0, ARB_SIGNAL_INC_EQ = 1, ARB_SIGNAL_MOD_EQ = 2 };

static uint32_t svc_wait_for_address(uint64_t addr, uint32_t type, int32_t value, int64_t timeout) {
    pthread_mutex_lock(&g_klock);
    int32_t cur = (int32_t)__atomic_load_n(u32p(addr), __ATOMIC_SEQ_CST);
    bool wait;
    if (type == ARB_WAIT_LESS) wait = cur < value;
    else if (type == ARB_DEC_WAIT_LESS) {
        wait = cur < value;
#ifdef __ANDROID__
        while (wait && !__atomic_compare_exchange_n(u32p(addr), (uint32_t *)&cur, (uint32_t)(cur - 1), false,
                                                    __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST))
            wait = cur < value;  // (cur reloaded by the failed exchange)
#else
        if (wait) __atomic_store_n(u32p(addr), (uint32_t)(cur - 1), __ATOMIC_SEQ_CST);
#endif
    } else if (type == ARB_WAIT_EQ) wait = cur == value;
    else { pthread_mutex_unlock(&g_klock); return R_INVALID_ENUM; }
    if (!wait) { pthread_mutex_unlock(&g_klock); return R_INVALID_STATE; }
    if (timeout == 0) { pthread_mutex_unlock(&g_klock); return R_TIMEOUT; }
    t_cur->wait_kind = WAIT_ARBITER;
    t_cur->wait_addr = addr;
    uint32_t r = block_current(timeout);
    pthread_mutex_unlock(&g_klock);
    return r;
}

static int arbiter_wake(uint64_t addr, int32_t count) {
    int woken = 0;
    for (KThread *t = g_waitlist; t; t = t->wnext) {
        if (count > 0 && woken >= count) break;
        if (t->wait_kind == WAIT_ARBITER && t->wait_addr == addr) {
            t->wait_kind = WAIT_NONE;
            t->wait_result = R_OK;
            wake(t);
            woken++;
        }
    }
    return woken;
}

static uint32_t svc_signal_to_address(uint64_t addr, uint32_t type, int32_t value, int32_t count) {
    pthread_mutex_lock(&g_klock);
    uint32_t r = R_OK;
    int32_t cur = (int32_t)__atomic_load_n(u32p(addr), __ATOMIC_SEQ_CST);
    if (type == ARB_SIGNAL) {
        arbiter_wake(addr, count);
    } else if (type == ARB_SIGNAL_INC_EQ) {
#ifdef __ANDROID__
        uint32_t expect = (uint32_t)value;
        if (!__atomic_compare_exchange_n(u32p(addr), &expect, (uint32_t)value + 1, false, __ATOMIC_SEQ_CST,
                                         __ATOMIC_SEQ_CST)) r = R_INVALID_STATE;
        else arbiter_wake(addr, count);
#else
        if (cur != value) r = R_INVALID_STATE;
        else { __atomic_store_n(u32p(addr), (uint32_t)(cur + 1), __ATOMIC_SEQ_CST); arbiter_wake(addr, count); }
#endif
    } else if (type == ARB_SIGNAL_MOD_EQ) {
        int waiting = 0;
        for (KThread *t = g_waitlist; t; t = t->wnext)
            if (t->wait_kind == WAIT_ARBITER && t->wait_addr == addr) waiting++;
        int32_t nv;
        if (count <= 0) nv = waiting > 0 ? value - 2 : value + 1;
        else nv = waiting == 0 ? value + 1 : (waiting <= count ? value - 1 : value);
#ifdef __ANDROID__
        uint32_t expect = (uint32_t)value;
        if (!__atomic_compare_exchange_n(u32p(addr), &expect, (uint32_t)nv, false, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST))
            r = R_INVALID_STATE;
        else arbiter_wake(addr, count);
#else
        if (cur != value) r = R_INVALID_STATE;
        else { __atomic_store_n(u32p(addr), (uint32_t)nv, __ATOMIC_SEQ_CST); arbiter_wake(addr, count); }
#endif
    } else {
        r = R_INVALID_ENUM;
    }
    pthread_mutex_unlock(&g_klock);
    return r;
}

// ------------------------------------------------------------------ wait diag buffering (WAITDIAG v2)
// Active only when the wait_diag setting is on.  Buffers are dynamic (all hitches > 50 ms of a
// session, all senders), no log per call: events are accumulated in memory and finalized once
// per frame; one [waitdiag] line is written for each hitch > 50 ms and the full v2 export is built
// on demand by kernel_waitdiag_export_summary().

#define WAITDIAG_DEFINE_VEC(nm, ty)                                                       \
    typedef struct { ty *v; uint32_t n, cap; } nm;                                        \
    static ty *nm##_add(nm *b) {                                                          \
        if (b->n == b->cap) {                                                             \
            uint32_t nc = b->cap ? b->cap * 2 : 16;                                       \
            if (nc <= b->cap) return NULL;                                                \
            ty *p = (ty *)realloc(b->v, (size_t)nc * sizeof *p);                          \
            if (!p) return NULL;                                                          \
            b->v = p;                                                                     \
            b->cap = nc;                                                                  \
        }                                                                                 \
        ty *e = &b->v[b->n++];                                                            \
        memset(e, 0, sizeof *e);                                                          \
        return e;                                                                         \
    }                                                                                     \
    static void nm##_clear(nm *b) {                                                       \
        free(b->v);                                                                       \
        b->v = NULL;                                                                      \
        b->n = b->cap = 0;                                                                \
    }

#define WAITDIAG_DEFINE_TAKE(fn, nm, ty)                                                  \
    static ty *fn(nm *b, uint64_t frame, uint32_t *out_n) {                               \
        uint32_t take = 0;                                                                \
        for (uint32_t i = 0; i < b->n; i++)                                               \
            if (b->v[i].frame <= frame) take++;                                           \
        *out_n = 0;                                                                       \
        if (!take) return NULL;                                                           \
        ty *out = (ty *)malloc((size_t)take * sizeof *out);                               \
        if (!out) return NULL;                                                            \
        uint32_t j = 0, k = 0;                                                            \
        for (uint32_t i = 0; i < b->n; i++) {                                             \
            if (b->v[i].frame <= frame) out[j++] = b->v[i];                               \
            else b->v[k++] = b->v[i];                                                     \
        }                                                                                 \
        b->n = k;                                                                         \
        *out_n = j;                                                                       \
        return out;                                                                       \
    }

typedef struct {
    uint64_t timestamp_ns;
    uint64_t frame;
    uint64_t queue_addr;
    uint64_t node;
    uint64_t sender_tid;
    uint64_t sender_lr;
} WaitDiagPendingSend;

WAITDIAG_DEFINE_VEC(WaitDiagSleepVec, WaitDiagSleepEvent)
WAITDIAG_DEFINE_VEC(WaitDiagSyncVec, WaitDiagSyncEvent)
WAITDIAG_DEFINE_VEC(WaitDiagSendVec, WaitDiagSendEvent)
WAITDIAG_DEFINE_VEC(WaitDiagReceiveVec, WaitDiagReceiveEvent)
WAITDIAG_DEFINE_VEC(WaitDiagJobVec, WaitDiagJobEvent)
WAITDIAG_DEFINE_TAKE(wait_diag_take_sleep, WaitDiagSleepVec, WaitDiagSleepEvent)
WAITDIAG_DEFINE_TAKE(wait_diag_take_sync, WaitDiagSyncVec, WaitDiagSyncEvent)
WAITDIAG_DEFINE_TAKE(wait_diag_take_sends, WaitDiagSendVec, WaitDiagSendEvent)
WAITDIAG_DEFINE_TAKE(wait_diag_take_recvs, WaitDiagReceiveVec, WaitDiagReceiveEvent)
WAITDIAG_DEFINE_TAKE(wait_diag_take_jobs, WaitDiagJobVec, WaitDiagJobEvent)

// Fixed ring for pushes waiting for their pop (envoi -> réception latency).  O(1) on full:
// drops the oldest entry instead of memmoving a large table on every push.
#define WAIT_DIAG_PENDING_MAX 65536
static WaitDiagPendingSend wait_diag_pending[WAIT_DIAG_PENDING_MAX];
static uint32_t wait_diag_pending_head, wait_diag_pending_n;

static void wait_diag_pending_clear(void) {
    wait_diag_pending_head = wait_diag_pending_n = 0;
}

static void wait_diag_pending_push(const WaitDiagPendingSend *e) {
    uint32_t tail = (wait_diag_pending_head + wait_diag_pending_n) % WAIT_DIAG_PENDING_MAX;
    if (wait_diag_pending_n == WAIT_DIAG_PENDING_MAX) {
        wait_diag_pending_head = (wait_diag_pending_head + 1) % WAIT_DIAG_PENDING_MAX;
        wait_diag_pending_n--;
    }
    wait_diag_pending[tail] = *e;
    wait_diag_pending_n++;
}

// Find the first pending push of (queue, node), copy it out and remove it (swap with last).
static bool wait_diag_pending_take(uint64_t queue_addr, uint64_t node, uint64_t now,
                                   WaitDiagPendingSend *out) {
    for (uint32_t i = 0; i < wait_diag_pending_n; i++) {
        uint32_t idx = (wait_diag_pending_head + i) % WAIT_DIAG_PENDING_MAX;
        WaitDiagPendingSend *p = &wait_diag_pending[idx];
        if (p->queue_addr == queue_addr && p->node == node && p->timestamp_ns <= now) {
            *out = *p;
            wait_diag_pending_n--;
            if (i != wait_diag_pending_n) {
                uint32_t last = (wait_diag_pending_head + wait_diag_pending_n) % WAIT_DIAG_PENDING_MAX;
                wait_diag_pending[idx] = wait_diag_pending[last];
            }
            return true;
        }
    }
    return false;
}

static pthread_mutex_t wait_diag_lock = PTHREAD_MUTEX_INITIALIZER;
static WaitDiagSession wait_diag_sess;
static bool wait_diag_sess_ready;
static uint32_t wait_diag_gen = 1;
static WaitDiagSleepVec wait_diag_sleeps;
static WaitDiagSyncVec wait_diag_syncs;
static WaitDiagSendVec wait_diag_sends;
static WaitDiagReceiveVec wait_diag_recvs;
static WaitDiagJobVec wait_diag_jobs;

// Per-thread stack of jobs currently executing (normally depth 0 or 1).  Blocking time reported by
// frame_diag_block is attributed to every active job of this thread (including waits on core 0).
#define WAITDIAG_JOB_DEPTH 4
typedef struct {
    uint64_t func_addr;
    uint64_t start_ns;
    uint64_t tid;
    uint64_t blocked_ns[FRAME_DIAG_BLOCK_COUNT];
} WaitDiagJobFrame;
static __thread WaitDiagJobFrame wait_diag_job_stack[WAITDIAG_JOB_DEPTH];
static __thread uint32_t wait_diag_job_depth;

// Game thread's queue address (x19+504), captured by the target sleep site or the target pop.
static uint64_t g_game_thread_queue_addr;

// Forward declaration for persistence function (called from wait_diag_finalize_frame).
static void waitdiag_persist_export_locked(void);

// Runtime hook pointers called by the generated wrappers for main's 0xa0cbf8 (push) and
// 0xa0cc68 (pop), and by rt_dispatch for job execute calls (0x857624 / 0x855e24).
// NULL unless the wait_diag setting is active.
__attribute__((visibility("default"))) void (*rt_wait_diag_push_hook)(Cpu *, GuestFn) = NULL;
__attribute__((visibility("default"))) void (*rt_wait_diag_pop_hook)(Cpu *, GuestFn) = NULL;
__attribute__((visibility("default"))) void (*rt_wait_diag_job_hook)(Cpu *, GuestFn, uint64_t) = NULL;
int g_wait_diag_job_active;

typedef struct {
    uint64_t tid;
    uint64_t frame;
    uint32_t game;
} WaitDiagContext;

static bool wait_diag_enabled(void) {
    return settings_wait_diag && settings_wait_diag();
}

static void wait_diag_ensure_ready_locked(void) {
    if (!wait_diag_sess_ready) {
        waitdiag_session_init(&wait_diag_sess);
        wait_diag_sess_ready = true;
    }
}

static void wait_diag_reset_state_locked(void) {
    waitdiag_session_free(&wait_diag_sess);
    waitdiag_session_init(&wait_diag_sess);
    WaitDiagSleepVec_clear(&wait_diag_sleeps);
    WaitDiagSyncVec_clear(&wait_diag_syncs);
    WaitDiagSendVec_clear(&wait_diag_sends);
    WaitDiagReceiveVec_clear(&wait_diag_recvs);
    WaitDiagJobVec_clear(&wait_diag_jobs);
    wait_diag_pending_clear();
    wait_diag_job_depth = 0;
    wait_diag_gen = 1;
    __atomic_store_n(&g_game_thread_queue_addr, 0, __ATOMIC_RELEASE);
    wait_diag_sess_ready = true;
}

static WaitDiagContext wait_diag_context(void) {
    WaitDiagContext c = {0, 0, 0};
    c.frame = frame_diag_current_frame();
    if (t_cur) {
        c.tid = t_cur->id;
        c.game = t_cur == g_game_thread;
    }
    return c;
}

// Generated wrapper hook for the game's intrusive lock-free queue push (0xa0cbf8):
// x0 = queue, x1 = node.  Runs before the body, so the sender's last block and LR are intact.
static void wait_diag_push_hook(Cpu *c, GuestFn body) {
    if (!wait_diag_enabled()) {
        body(c);
        return;
    }
    uint64_t queue_addr = c->x[0];
    uint64_t node = c->x[1];
    uint64_t lr = c->x[30];
    uint64_t now = plat_now_ns();
    uint64_t frame = frame_diag_current_frame();
    KThread *t = t_cur;
    uint64_t tid = t ? t->id : 0;
    uint32_t block_kind = 0;
    uint64_t block_ns = 0, block_age = 0;
    if (t) {
        block_kind = t->last_block_kind;
        block_ns = t->last_block_ns;
        if (block_kind && t->last_block_end_ns && now >= t->last_block_end_ns)
            block_age = now - t->last_block_end_ns;
    }
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    wait_diag_sess.sends_captured++;
    uint64_t qnow = __atomic_load_n(&g_game_thread_queue_addr, __ATOMIC_ACQUIRE);
    bool is_game_queue = (qnow == 0 || queue_addr == qnow);
    if (is_game_queue) {
        WaitDiagSendEvent *e = WaitDiagSendVec_add(&wait_diag_sends);
        if (e) {
            e->timestamp_ns = now;
            e->frame = frame;
            e->queue_addr = queue_addr;
            e->node = node;
            e->sender_tid = tid;
            e->sender_lr = lr;
            e->sender_blocked_kind = block_kind;
            e->sender_blocked_ns = block_ns;
            e->sender_blocked_age_ns = block_age;
        }
        WaitDiagPendingSend *p = &(WaitDiagPendingSend){
            .timestamp_ns = now,
            .frame = frame,
            .queue_addr = queue_addr,
            .node = node,
            .sender_tid = tid,
            .sender_lr = lr,
        };
        // Match pending entries by (queue, node) only; the sender/lr here may come from another queue.
        wait_diag_pending_push(p);
    }
    pthread_mutex_unlock(&wait_diag_lock);
    body(c);
}

// Generated wrapper hook for the queue pop (0xa0cc68): x0 = queue before the body, node (or 0)
// in x0 after it.  Correlates a non-empty pop with the matching pending push for envoi-reception.
static void wait_diag_pop_hook(Cpu *c, GuestFn body) {
    if (!wait_diag_enabled()) {
        body(c);
        return;
    }
    uint64_t queue_addr = c->x[0];
    uint64_t lr = c->x[30];
    uint64_t frame = frame_diag_current_frame();
    KThread *t = t_cur;
    bool target_pop = t && t == g_game_thread && lr == MAIN_BASE + 0x8581a4 && queue_addr != 0;
    if (target_pop) __atomic_store_n(&g_game_thread_queue_addr, queue_addr, __ATOMIC_RELEASE);
    body(c);
    if (!wait_diag_enabled()) return;
    uint64_t node = c->x[0];
    uint64_t now = plat_now_ns();
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    uint64_t qnow = __atomic_load_n(&g_game_thread_queue_addr, __ATOMIC_ACQUIRE);
    if (qnow != 0 && queue_addr == qnow && node != 0) {
        wait_diag_sess.receives_captured++;
        WaitDiagReceiveEvent *r = WaitDiagReceiveVec_add(&wait_diag_recvs);
        if (r) {
            r->timestamp_ns = now;
            r->frame = frame;
            r->queue_addr = queue_addr;
            r->node = node;
            r->sender_tid = 0;
            r->sender_lr = 0;
            r->latency_ns = 0;
            r->matched = 0;
            WaitDiagPendingSend p;
            if (wait_diag_pending_take(queue_addr, node, now, &p)) {
                r->sender_tid = p.sender_tid;
                r->sender_lr = p.sender_lr;
                r->latency_ns = now - p.timestamp_ns;
                r->matched = 1;
            }
        }
    }
    pthread_mutex_unlock(&wait_diag_lock);
}

// Called by frame_diag_block for every completed block while tracking is active; attributes it to
// the active job(s) of this thread (kernel waits, sleeps, host waits and core 0 turn waits).
void kernel_wait_diag_job_block(int kind, uint64_t ns) {
    if (!ns || kind < 0 || kind >= FRAME_DIAG_BLOCK_COUNT) return;
    uint32_t d = wait_diag_job_depth;
    if (d > WAITDIAG_JOB_DEPTH) d = WAITDIAG_JOB_DEPTH;
    for (uint32_t i = 0; i < d; i++) wait_diag_job_stack[i].blocked_ns[kind] += ns;
}

// rt_dispatch hook around the job execute calls (worker blr 0x857624, game thread blr 0x855e24):
// measures the real duration, execution time and blocked time by cause for one job.  Off: body is
// called unchanged without reading any guest state.
static void wait_diag_job_call(Cpu *c, GuestFn body, uint64_t func_addr) {
    if (!wait_diag_enabled()) {
        body(c);
        return;
    }
    uint32_t d = wait_diag_job_depth;
    if (d >= WAITDIAG_JOB_DEPTH) {
        body(c);
        return;
    }
    WaitDiagJobFrame *jf = &wait_diag_job_stack[d];
    memset(jf, 0, sizeof *jf);
    jf->func_addr = func_addr;
    jf->start_ns = plat_now_ns();
    jf->tid = t_cur ? t_cur->id : 0;
    wait_diag_job_depth = d + 1;
    body(c);
    wait_diag_job_depth = d;
    uint64_t end = plat_now_ns();
    uint64_t actual = end >= jf->start_ns ? end - jf->start_ns : 0;
    WaitDiagJobEvent ev;
    memset(&ev, 0, sizeof ev);
    ev.frame = frame_diag_current_frame();
    ev.func_addr = jf->func_addr;
    ev.tid = jf->tid;
    ev.actual_ns = actual;
    for (int k = 0; k < FRAME_DIAG_BLOCK_COUNT; k++) {
        ev.blocked_ns += jf->blocked_ns[k];
        ev.blocked_kind_ns[k + 1] = jf->blocked_ns[k];
    }
    ev.exec_ns = actual > ev.blocked_ns ? actual - ev.blocked_ns : 0;
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    WaitDiagJobEvent *slot = WaitDiagJobVec_add(&wait_diag_jobs);
    if (slot) {
        *slot = ev;
        wait_diag_sess.jobs_captured++;
    }
    pthread_mutex_unlock(&wait_diag_lock);
}

// Install/clear the generated wrappers' and dispatch's hook pointers.  Called at kernel init/reset
// and lazily from SleepThread when the setting becomes active.
static void wait_diag_update_hooks(bool on) {
    __atomic_store_n(&rt_wait_diag_push_hook, on ? wait_diag_push_hook : NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&rt_wait_diag_pop_hook, on ? wait_diag_pop_hook : NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&rt_wait_diag_job_hook, on ? wait_diag_job_call : NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&g_wait_diag_job_active, on ? 1 : 0, __ATOMIC_RELEASE);
}

static void wait_diag_record_sleep(uint64_t req_ns, uint64_t actual_ns, uint64_t lr, uint64_t lr2,
                                   const WaitDiagContext *ctx, int32_t game_queue_empty, uint64_t game_queue_addr) {
    if (!wait_diag_enabled()) return;
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    WaitDiagSleepEvent *e = WaitDiagSleepVec_add(&wait_diag_sleeps);
    if (e) {
        e->req_ns = req_ns;
        e->actual_ns = actual_ns;
        e->lr = lr;
        e->lr2 = lr2;
        e->tid = ctx->tid;
        e->frame = ctx->frame;
        e->game = ctx->game;
        e->game_queue_empty = game_queue_empty;
        e->game_queue_addr = game_queue_addr;
    }
    pthread_mutex_unlock(&wait_diag_lock);
}

// Returns a (generation << 32 | slot) token, 0 when disabled/full.
static uint64_t wait_diag_record_sync(const uint32_t *handles, int count, int64_t timeout_ns, uint64_t lr,
                                      uint64_t lr2) {
    if (!wait_diag_enabled()) return 0;
    WaitDiagContext ctx = wait_diag_context();
    uint64_t token = 0;
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    uint32_t idx = wait_diag_syncs.n;
    WaitDiagSyncEvent *e = WaitDiagSyncVec_add(&wait_diag_syncs);
    if (e) {
        int n = count > 0 ? count : 0;
        e->count = n < WAITDIAG_MAX_HANDLES ? n : WAITDIAG_MAX_HANDLES;
        for (int i = 0; i < e->count; i++) e->handles[i] = handles[i];
        e->timeout_ns = timeout_ns;
        e->lr = lr;
        e->lr2 = lr2;
        e->wait_ns = 0;
        e->tid = ctx.tid;
        e->frame = ctx.frame;
        e->signaled_by = 0;
        e->game = ctx.game;
        token = ((uint64_t)wait_diag_gen << 32) | idx;
    }
    pthread_mutex_unlock(&wait_diag_lock);
    return token;
}

static void wait_diag_note_sync_result(uint64_t token, uint32_t signaled_handle, uint64_t wait_ns) {
    if (!token) return;
    uint32_t idx = (uint32_t)token, gen = (uint32_t)(token >> 32);
    pthread_mutex_lock(&wait_diag_lock);
    if (gen == wait_diag_gen && idx < wait_diag_syncs.n) {
        wait_diag_syncs.v[idx].wait_ns = wait_ns;
        wait_diag_syncs.v[idx].signaled_by = signaled_handle;
    }
    pthread_mutex_unlock(&wait_diag_lock);
}

// Consume all buffered events with frame <= frame, apply sends to the sender table and, for a
// hitch > 50 ms, record a complete summary.  Events of later frames stay buffered.
static void wait_diag_finalize_frame(uint64_t frame, uint64_t period_ns, const char *frame_cause, bool is_hitch) {
    WaitDiagSleepEvent *sleeps = NULL;
    WaitDiagSyncEvent *syncs = NULL;
    WaitDiagSendEvent *sends = NULL;
    WaitDiagReceiveEvent *recvs = NULL;
    WaitDiagJobEvent *jobs = NULL;
    uint32_t sleep_n = 0, sync_n = 0, send_n = 0, recv_n = 0, job_n = 0;

    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    sleeps = wait_diag_take_sleep(&wait_diag_sleeps, frame, &sleep_n);
    syncs = wait_diag_take_sync(&wait_diag_syncs, frame, &sync_n);
    if (sync_n) {  // sync slots were compacted: invalidate in-flight (gen, idx) tokens
        if (++wait_diag_gen == 0) wait_diag_gen = 1;
    }
    sends = wait_diag_take_sends(&wait_diag_sends, frame, &send_n);
    recvs = wait_diag_take_recvs(&wait_diag_recvs, frame, &recv_n);
    jobs = wait_diag_take_jobs(&wait_diag_jobs, frame, &job_n);
    pthread_mutex_unlock(&wait_diag_lock);

    uint64_t qaddr = __atomic_load_n(&g_game_thread_queue_addr, __ATOMIC_ACQUIRE);
    uint64_t game_sleep_ns = 0;
    uint32_t qempty_count[3] = {0, 0, 0};  // -1, 0, 1
    for (uint32_t i = 0; i < sleep_n; i++) {
        WaitDiagSleepEvent *e = &sleeps[i];
        if (e->game_queue_addr) qaddr = e->game_queue_addr;
        if (e->game && e->lr == MAIN_BASE + 0x8581f8) {
            game_sleep_ns += e->actual_ns;
            if (e->game_queue_empty == -1) qempty_count[0]++;
            else if (e->game_queue_empty == 0) qempty_count[1]++;
            else if (e->game_queue_empty == 1) qempty_count[2]++;
        }
    }
    int32_t qempty_dominant = -1;
    if (qempty_count[2] > qempty_count[1] && qempty_count[2] > qempty_count[0]) qempty_dominant = 1;
    else if (qempty_count[1] > qempty_count[2] && qempty_count[1] > qempty_count[0]) qempty_dominant = 0;

    uint32_t sends_during_hitch = 0;
    uint64_t sel_tid = 0, sel_lr = 0, sel_blocked_ns = 0, sel_blocked_age_ns = 0, sel_ts = 0;
    uint32_t sel_blocked_kind = 0;
    bool have_sender = false;
    uint64_t best_latency = 0;
    uint32_t latency_known = 0;

    for (uint32_t i = 0; i < recv_n && is_hitch; i++) {
        WaitDiagReceiveEvent *r = &recvs[i];
        if (qaddr && r->queue_addr == qaddr && r->matched && r->latency_ns >= best_latency) {
            best_latency = r->latency_ns;
            latency_known = 1;
        }
    }

    WaitDiagHitch h;
    memset(&h, 0, sizeof h);
    WaitDiagCause cause = WAITDIAG_CAUSE_UNKNOWN;

    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    for (uint32_t i = 0; i < send_n; i++) {
        WaitDiagSendEvent *e = &sends[i];
        if (!qaddr || e->queue_addr != qaddr) continue;
        waitdiag_session_apply_send(&wait_diag_sess, e, is_hitch ? 1 : 0);
        if (is_hitch) {
            sends_during_hitch++;
            if (!have_sender || e->timestamp_ns >= sel_ts) {
                have_sender = true;
                sel_ts = e->timestamp_ns;
                sel_tid = e->sender_tid;
                sel_lr = e->sender_lr;
                sel_blocked_kind = e->sender_blocked_kind;
                sel_blocked_ns = e->sender_blocked_ns;
                sel_blocked_age_ns = e->sender_blocked_age_ns;
            }
        }
    }
    if (is_hitch) {
        h.frame = frame;
        h.period_ns = period_ns;
        h.game_sleep_ns = game_sleep_ns;
        h.qempty_dominant = qempty_dominant;
        h.sends_during_hitch = sends_during_hitch;
        h.game_queue_addr = qaddr;
        h.sender_tid = sel_tid;
        h.sender_lr = sel_lr;
        h.sender_blocked_kind = sel_blocked_kind;
        h.sender_blocked_ns = sel_blocked_ns;
        h.sender_blocked_age_ns = sel_blocked_age_ns;
        h.latency_known = latency_known;
        h.send_receive_latency_ns = best_latency;
        const char *fc = frame_cause && frame_cause[0] ? frame_cause : "unknown";
        strncpy(h.frame_cause, fc, sizeof h.frame_cause - 1);
        h.frame_cause[sizeof h.frame_cause - 1] = '\0';
        cause = waitdiag_classify(h.frame_cause, period_ns, game_sleep_ns, qempty_dominant);
        h.cause = cause;
        waitdiag_aggregate_jobs(&h, jobs, job_n);
        waitdiag_session_record_hitch(&wait_diag_sess, &h);
        waitdiag_persist_export_locked();
    }
    pthread_mutex_unlock(&wait_diag_lock);

    if (is_hitch) {
        LOG("[waitdiag] frame=%llu period=%.1fms cause=%s game_sleep=%.1fms qempty=%d queue=%llx sends=%u "
            "sender_tid=%llu sender_lr=%llx latency=%.2fms latency_known=%u sender_blocked_kind=%s "
            "sender_blocked_ms=%.1fms sender_blocked_age_ms=%.1fms frame_cause=%s\n",
            (unsigned long long)h.frame, (double)h.period_ns / 1e6, waitdiag_cause_slug(cause),
            (double)h.game_sleep_ns / 1e6, (int)h.qempty_dominant, (unsigned long long)h.game_queue_addr,
            h.sends_during_hitch, (unsigned long long)h.sender_tid, (unsigned long long)h.sender_lr,
            (double)h.send_receive_latency_ns / 1e6, h.latency_known,
            waitdiag_block_name(h.sender_blocked_kind), (double)h.sender_blocked_ns / 1e6,
            (double)h.sender_blocked_age_ns / 1e6, h.frame_cause);
    }
    free(sleeps);
    free(syncs);
    free(sends);
    free(recvs);
    free(jobs);
}

void kernel_wait_diag_frame(uint64_t frame, uint64_t period_ns) {
    if (!wait_diag_enabled() || period_ns > 50000000ull) return;
    wait_diag_finalize_frame(frame, period_ns, NULL, false);
}

// Called by frame_diag_hitch when period > 50 ms: analyzes buffered wait diag data and produces
// one summary line + stored entry for every hitch, without any per-frame limit.
void kernel_wait_diag_dump(uint64_t frame, uint64_t period_ns, const char *frame_cause) {
    if (!wait_diag_enabled() || period_ns <= 50000000ull) return;
    wait_diag_finalize_frame(frame, period_ns, frame_cause, true);
}

static char *wait_diag_dup(const char *s) {
    size_t n = strlen(s) + 1;
    char *p = (char *)malloc(n);
    if (p) memcpy(p, s, n);
    return p;
}

static void waitdiag_fill_sleep_short(WaitDiagSession *s) {
    s->sleep_short_count = __atomic_load_n(&g_game_sleep_short_count, __ATOMIC_RELAXED);
    s->sleep_short_total_ns = __atomic_load_n(&g_game_sleep_short_total_ns, __ATOMIC_RELAXED);
    s->sleep_short_max_ns = __atomic_load_n(&g_game_sleep_short_max_ns, __ATOMIC_RELAXED);
}

static int waitdiag_session_clone(WaitDiagSession *dst, const WaitDiagSession *src) {
    waitdiag_session_init(dst);
    dst->hitches_seen = src->hitches_seen;
    dst->sends_captured = src->sends_captured;
    dst->sends_to_game_queue = src->sends_to_game_queue;
    dst->receives_captured = src->receives_captured;
    dst->jobs_captured = src->jobs_captured;
    dst->sleep_short_count = src->sleep_short_count;
    dst->sleep_short_total_ns = src->sleep_short_total_ns;
    dst->sleep_short_max_ns = src->sleep_short_max_ns;
    if (src->hitch_count) {
        dst->hitches = (WaitDiagHitch *)malloc((size_t)src->hitch_count * sizeof *dst->hitches);
        if (!dst->hitches) return 0;
        memcpy(dst->hitches, src->hitches, (size_t)src->hitch_count * sizeof *dst->hitches);
        dst->hitch_count = src->hitch_count;
        dst->hitch_cap = src->hitch_count;
    }
    if (src->sender_count) {
        dst->senders = (WaitDiagSender *)malloc((size_t)src->sender_count * sizeof *dst->senders);
        if (!dst->senders) {
            free(dst->hitches);
            memset(dst, 0, sizeof *dst);
            return 0;
        }
        memcpy(dst->senders, src->senders, (size_t)src->sender_count * sizeof *dst->senders);
        dst->sender_count = src->sender_count;
        dst->sender_cap = src->sender_count;
    }
    return 1;
}

// Write the WAITDIAG v2 export to a file atomically (for inter-process persistence).
// Called after each hitch is finalized so the report survives process recreation.
static void waitdiag_persist_export_locked(void) {
    WaitDiagSession copy;
    memset(&copy, 0, sizeof copy);
    int ok = waitdiag_session_clone(&copy, &wait_diag_sess);
    if (!ok) return;
    waitdiag_fill_sleep_short(&copy);
    char *out = waitdiag_session_export(&copy);
    waitdiag_session_free(&copy);
    if (!out) return;

    const char *root = rt_data_root();
    if (!root || !*root) {
        free(out);
        return;
    }
    char path[1024], tmp[1024];
    snprintf(path, sizeof path, "%s/waitdiag-v2.txt", root);
    snprintf(tmp, sizeof tmp, "%s/waitdiag-v2.txt.tmp", root);
    FILE *f = fopen(tmp, "w");
    if (f) {
        fwrite(out, 1, strlen(out), f);
        fclose(f);
        rename(tmp, path);
    }
    free(out);
}

// Export the complete WAITDIAG v2 report (called from Java export).  The caller frees the result.
// If wait_diag is currently disabled but a session was captured, export it anyway.
// Returns NULL only on OOM; caller must free.
char *kernel_waitdiag_export_summary(void) {
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_ensure_ready_locked();
    bool has_session = wait_diag_sess.hitch_count > 0 || wait_diag_sess.sender_count > 0 ||
                       wait_diag_sess.sends_captured > 0 || wait_diag_sess.jobs_captured > 0;
    pthread_mutex_unlock(&wait_diag_lock);

    uint64_t short_count = __atomic_load_n(&g_game_sleep_short_count, __ATOMIC_RELAXED);
    if (!has_session) {
        if (short_count == 0) {
            if (!wait_diag_enabled())
                return wait_diag_dup("wait_diag disabled: no session captured\n");
            return wait_diag_dup("wait_diag enabled but no hitches > 50 ms recorded\n");
        }
        uint64_t short_total = __atomic_load_n(&g_game_sleep_short_total_ns, __ATOMIC_RELAXED);
        uint64_t short_max = __atomic_load_n(&g_game_sleep_short_max_ns, __ATOMIC_RELAXED);
        char *out = waitdiag_sleep_short_export(short_count, short_total, short_max);
        if (!out) return wait_diag_dup("WAITDIAG export failed: out of memory\n");
        return out;
    }

    WaitDiagSession copy;
    memset(&copy, 0, sizeof copy);
    pthread_mutex_lock(&wait_diag_lock);
    int ok = waitdiag_session_clone(&copy, &wait_diag_sess);
    pthread_mutex_unlock(&wait_diag_lock);
    if (!ok) return wait_diag_dup("WAITDIAG export failed: out of memory\n");
    waitdiag_fill_sleep_short(&copy);
    char *out = waitdiag_session_export(&copy);
    waitdiag_session_free(&copy);
    if (!out) return wait_diag_dup("WAITDIAG export failed: out of memory\n");
    return out;
}

// ------------------------------------------------------------------ wait synchronization

static uint32_t svc_wait_synchronization(uint64_t handles_ptr, int32_t count, int64_t timeout, int32_t *index) {
    static int dbg_sync = -1;
    if (dbg_sync < 0) dbg_sync = getenv("LARECOMP_DBG_SYNC") != NULL;
    uint64_t lr = t_cur ? t_cur->cpu.x[30] : 0;
    uint64_t lr2 = 0;
    if (t_cur) {
        uint64_t fp = t_cur->cpu.x[29];
        if (fp >= GUEST_LO && fp + 16 <= GUEST_HI && !(fp & 7)) {
            lr2 = *(const uint64_t *)(uintptr_t)(fp + 8);
        }
    }
    uint32_t *hs = (uint32_t *)(uintptr_t)handles_ptr;
    uint64_t wait_diag_token = wait_diag_record_sync(hs, count, timeout, lr, lr2);
    uint64_t sync_start = plat_now_ns();

    if (dbg_sync && count == 0) LOG("[syncdbg] t%llu/%x WaitSynchronization count=0 timeout=%lld enter lr=%llx\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (long long)timeout, (unsigned long long)(t_cur ? t_cur->cpu.x[30] : 0));
    pthread_mutex_lock(&g_klock);
    struct timespec ts;
    if (timeout > 0) deadline(&ts, timeout);
    KThread *t = t_cur;
    uint32_t r;
    if (ENV("LARECOMP_VSYNC_BT")) {  // (debug) who waits for the display's vsync event: the game's frame loop
        extern uint32_t vi_vsync_handle(void);
        static int shown;
        for (int i = 0; i < count && shown < 2; i++)
            if (hs[i] && hs[i] == vi_vsync_handle()) {
                shown++;
                LOG("[vsync-bt] wait on vsync (%d handles, timeout %lld) lr %llx:\n", count, (long long)timeout,
                    (unsigned long long)(t ? t->cpu.x[30] : 0));
                plat_print_backtrace();
            }
    }
    for (;;) {
        for (int i = 0; i < count; i++) {
            KObject *o = handle_get(hs[i]);
            if (!o) { r = R_INVALID_HANDLE; goto out; }
            if (o->signaled) { *index = i; r = R_OK; goto out; }
        }
        if (t->cancel) { t->cancel = false; r = R_CANCELLED; goto out; }
        if (g_rt_unwind) { r = R_CANCELLED; goto out; }
        if (timeout == 0) { r = R_TIMEOUT; goto out; }
        t->in_sync_wait = true;
        t->snext = g_syncwaiters;
        g_syncwaiters = t;
        bool ok = kwait(timeout < 0 ? -1 : timeout, &ts);
        for (KThread **p = &g_syncwaiters; *p; p = &(*p)->snext)
            if (*p == t) { *p = t->snext; break; }
        t->in_sync_wait = false;
        if (!ok) { r = R_TIMEOUT; goto out; }
    }
out:
    {
        uint64_t wait_ns = plat_now_ns() - sync_start;
        wait_diag_note_sync_result(wait_diag_token, r == R_OK ? hs[*index] : 0, wait_ns);
    }
    if (dbg_sync && (count == 0 || r != R_OK)) LOG("[syncdbg] t%llu/%x WaitSynchronization count=%d -> %x cancel=%d lr=%llx\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, count, r, t_cur ? t_cur->cancel : 0, (unsigned long long)(t_cur ? t_cur->cpu.x[30] : 0));
    pthread_mutex_unlock(&g_klock);
    return r;
}

// ------------------------------------------------------------------ debug output
static void debug_string(uint64_t p, uint64_t len) {
    fprintf(stderr, "[guest] %.*s", (int)len, (const char *)(uintptr_t)p);
    if (len && ((const char *)(uintptr_t)p)[len - 1] != '\n') fputc('\n', stderr);
}

// ------------------------------------------------------------------ SVC dispatch
static int trace_svc = -1;

static void svc_impl(Cpu *c, uint32_t imm, uint64_t pc);

static _Atomic uint64_t svc_wait_ns[32][0x80], svc_calls[32][0x80];
static int prof_svc = -1;

static void svc_entry(Cpu *c, uint32_t imm, uint64_t pc);

// The game's threads: those in one svc for longer than svc_ns, with its arguments, caller and what they wait on, and
// where each of the others is (its guest lr; core 0's holder on Android). No lock (a stuck thread may hold g_klock):
// the list only grows during a boot. Also from the freeze watchdog (vulkan/watchdog.c), once no frame finishes.
void kernel_log_threads(uint64_t svc_ns) {
    uint64_t now = plat_now_ns();
    LOG("[watchdog] threads:\n");
    for (KThread *t = g_threads; t; t = t->anext) {
        if (t->finished) continue;
        uint32_t n = t->svc_now;
#ifdef __ANDROID__
        char c0[24] = "";
        if (t->core0_held) snprintf(c0, sizeof c0, ", holds core %d", t->lock_core);
#else
        const char *c0 = "";
#endif
        if (n && now - t->svc_since > svc_ns)
            LOG("[watchdog]  t%llu prio %d core %d: svc %02x for %.1f s (%llx, %llx, %llx, %llx) from %llx; wait kind %d addr %llx%s\n",
                (unsigned long long)t->id, t->prio, __atomic_load_n(&t->core, __ATOMIC_RELAXED), n - 1,
                (now - t->svc_since) / 1e9, (unsigned long long)t->svc_args[0], (unsigned long long)t->svc_args[1],
                (unsigned long long)t->svc_args[2], (unsigned long long)t->svc_args[3],
                (unsigned long long)t->svc_lr, (int)t->wait_kind, (unsigned long long)t->wait_addr, c0);
        else {
            extern const char *hle_slot_name(uint64_t pc);  // (dispatch.c: a host function's fake address)
            const char *fn = hle_slot_name(t->cpu.pc);
            LOG("[watchdog]  t%llu prio %d core %d: running%s, pc %llx%s%s lr %llx%s\n", (unsigned long long)t->id, t->prio,
                __atomic_load_n(&t->core, __ATOMIC_RELAXED), n ? " (short svc)" : "", (unsigned long long)t->cpu.pc,
                fn ? " in " : "", fn ? fn : "", (unsigned long long)t->cpu.x[30], c0);
        }
    }
}

// LARECOMP_WATCHDOG=<seconds>: every that many seconds, kernel_log_threads - for hangs.
static void *watchdog_main(void *arg) {
    uint64_t every = (uint64_t)(uintptr_t)arg;
    for (;;) {
        sleep((unsigned)every);
        kernel_log_threads(every * 1000000000ull);
    }
    return NULL;
}

static void watchdog_start(void) {
    static int started;
    const char *e = getenv("LARECOMP_WATCHDOG");
    if (started || !e || atoi(e) <= 0) return;
    started = 1;
    pthread_t th;
    pthread_create(&th, NULL, watchdog_main, (void *)(uintptr_t)atoi(e));
    pthread_detach(th);
}

// LARECOMP_TEST_CRASH=<seconds> (a test of the crash report, dispatch.c rt_fatal_trace): that long after start, the
// next two of the game's threads to make an SVC write to address 0 - a fault with a guest context, as a crash in the
// game's code would be, and two at once as in issue #24 (the report gate).
static void test_crash(void) {
    static int64_t at = -1;
    static int n;
    if (at < 0) {
        const char *e = getenv("LARECOMP_TEST_CRASH");
        at = e && atoi(e) > 0 ? (int64_t)(plat_now_ns() + (uint64_t)atoi(e) * 1000000000ull) : 0;
    }
    if (!at || plat_now_ns() < (uint64_t)at || __atomic_fetch_add(&n, 1, __ATOMIC_SEQ_CST) >= 2) return;
    LOG("[kernel] LARECOMP_TEST_CRASH: a write to address 0 on t%llu\n", (unsigned long long)(t_cur ? t_cur->id : 0));
    *(volatile uint32_t *)(uintptr_t)0 = 0;
}

void rt_svc(Cpu *c, uint32_t imm, uint64_t pc) {
    rt_unwind_point();
    test_crash();
    KThread *me = t_cur;
    if (me) {
        me->svc_since = plat_now_ns();
        for (int i = 0; i < 4; i++) me->svc_args[i] = c->x[i];
        me->svc_lr = c->x[30];
        me->svc_now = imm + 1;
    }
#ifdef __ANDROID__
    kernel_preempt_point();
    bool blocks = svc_blocks(imm);
    if (blocks) core0_release(t_cur);
    svc_entry(c, imm, pc);
    if (blocks) core0_acquire(t_cur);
    kernel_preempt_point();
#else
    svc_entry(c, imm, pc);
#endif
    if (me) me->svc_now = 0;
    rt_unwind_point();
}

static void svc_entry(Cpu *c, uint32_t imm, uint64_t pc) {
    if (prof_svc < 0) prof_svc = ENV("LARECOMP_PROF_SVC") != NULL;
    if (prof_svc && imm < 0x80) {
        uint64_t a0 = c->x[0], a1 = c->x[1], a2 = c->x[2], a3 = c->x[3], lr = c->x[30];
        uint32_t h0 = imm == 0x18 && a2 ? *(uint32_t *)(uintptr_t)a1 : 0;
        uint64_t t0 = plat_now_ns();
        svc_impl(c, imm, pc);
        uint64_t dt = plat_now_ns() - t0;
        static _Atomic int nslow;
        static long watch_tid = -2, watch_tid2 = -1;  // LARECOMP_PROF_SVC_TID=<id>[+<id>]: those threads' every SVC
        if (watch_tid == -2) {
            const char *e = ENV("LARECOMP_PROF_SVC_TID");
            watch_tid = e ? strtol(e, (char **)&e, 10) : -1;
            if (e && *e == '+') watch_tid2 = atol(e + 1);
        }
        static uint64_t from = ~0ull;  // LARECOMP_PROF_SVC_FROM=<s>: the watched threads from that many seconds in
        if (from == ~0ull) from = t0 + (ENV("LARECOMP_PROF_SVC_FROM") ? (uint64_t)atol(ENV("LARECOMP_PROF_SVC_FROM")) * 1000000000ull : 0);
        bool watched = t_cur && ((long)t_cur->id == watch_tid || (long)t_cur->id == watch_tid2) && t0 >= from;
        static uint64_t watch_key = ~0ull;  // LARECOMP_PROF_SVC_KEY=<hex>: who signals that condition variable key
        if (watch_key == ~0ull) watch_key = ENV("LARECOMP_PROF_SVC_KEY") ? strtoull(ENV("LARECOMP_PROF_SVC_KEY"), NULL, 16) : 0;
        bool sig = watch_key && imm == 0x1d && a0 == watch_key;
        if ((watched || sig || (watch_tid < 0 && !watch_key && dt > 10000000 && imm != 0x0b && imm != 0x1c)) && nslow < 20000) {
            nslow++;
            uint64_t st[4] = {0}, fp = c->x[29];  // (callers: the frame pointer chain, 4 deep)
            for (int k = 0; k < 4 && fp >= GUEST_LO && fp < GUEST_HI && !(fp & 7); k++) {
                st[k] = *(const uint64_t *)(uintptr_t)(fp + 8);
                fp = *(const uint64_t *)(uintptr_t)fp;
            }
            LOG("[slow] t%llu/%x svc%02x %.3fms at %.3f a=%llx,%llx,%llx,%llx h0=%x lr=%llx up=%llx,%llx,%llx,%llx\n",
                (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, imm, dt / 1e6, t0 / 1e6, (unsigned long long)a0, (unsigned long long)a1,
                (unsigned long long)a2, (unsigned long long)a3, h0, (unsigned long long)lr, (unsigned long long)st[0],
                (unsigned long long)st[1], (unsigned long long)st[2], (unsigned long long)st[3]);
        }
        unsigned tid = t_cur ? (unsigned)(t_cur->id & 31) : 31;
        svc_wait_ns[tid][imm] += dt;
        svc_calls[tid][imm]++;
        static _Atomic uint64_t last;
        uint64_t now = plat_now_ns();
        if (now - last > 2000000000ull) {
            last = now;
            for (int t = 0; t < 32; t++) {
                int any = 0;
                for (int i = 0; i < 0x80; i++)
                    if (svc_calls[t][i]) {
                        if (!any) { LOG("[svcprof] t%d", t); any = 1; }
                        LOG(" %02x:%llu/%llums", i, (unsigned long long)svc_calls[t][i], (unsigned long long)(svc_wait_ns[t][i] / 1000000));
                        svc_calls[t][i] = 0; svc_wait_ns[t][i] = 0;
                    }
                if (any) LOG("\n");
            }
        }
        return;
    }
    if (trace_svc < 0) trace_svc = getenv("LARECOMP_TRACE_SVC") != NULL;
    if (!trace_svc) return svc_impl(c, imm, pc);
    uint64_t in[4] = {c->x[0], c->x[1], c->x[2], c->x[3]};
    svc_impl(c, imm, pc);
    LOG("[svc] %02x(%llx, %llx, %llx, %llx) -> %llx %llx %llx  @%llx\n", imm, in[0], in[1], in[2], in[3], c->x[0],
        c->x[1], c->x[2], pc);
}

static void svc_impl(Cpu *c, uint32_t imm, uint64_t pc) {
    uint64_t *x = c->x;
    switch (imm) {
    case 0x01: {  // SetHeapSize
        uint64_t size = x[1];
        if (size > HEAP_MAX) { x[0] = R_OUT_OF_RESOURCE; break; }
        heap_size = size;
        region_remove(HEAP_BASE);
        if (size) region_add(HEAP_BASE, size, 5, 3);
#ifdef __ANDROID__
        {   // the heap as GPU memory where the driver allows it (nvn/vulkan/exec.c vk_heap_place), before the game writes it
            extern bool vk_heap_place(uint64_t size);
            LOG("[kernel] SetHeapSize %llu MB\n", (unsigned long long)(size >> 20));
            vk_heap_place(size);
            extern void rt_watch_heap_changed(void);
            rt_watch_heap_changed();
            extern void watch_arm(void);
            watch_arm();
        }
#endif
        x[0] = R_OK;
        x[1] = HEAP_BASE;
        break;
    }
    case 0x02: case 0x03: x[0] = R_OK; break;  // SetMemoryPermission / SetMemoryAttribute
    case 0x04:  // MapMemory(dst, src, size): src is inaccessible while mapped, so copying is equivalent
        // (an address outside the guest window, as a null stack from an allocation the game didn't check (issue #31),
        // is the kernel's InvalidAddress, not a copy from it)
        if (!guest_range_ok(x[0], x[2]) || !guest_range_ok(x[1], x[2])) {
            LOG("[kernel] MapMemory dst=%llx src=%llx size=%llx: outside the guest's memory\n",
                (unsigned long long)x[0], (unsigned long long)x[1], (unsigned long long)x[2]);
            x[0] = R_INVALID_ADDRESS;
            break;
        }
        memcpy((void *)x[0], (void *)x[1], x[2]);
        region_add(x[0], x[2], 0xB, 3);
        x[0] = R_OK;
        break;
    case 0x05:  // UnmapMemory(dst, src, size): copy back
        if (!guest_range_ok(x[0], x[2]) || !guest_range_ok(x[1], x[2])) {
            LOG("[kernel] UnmapMemory dst=%llx src=%llx size=%llx: outside the guest's memory\n",
                (unsigned long long)x[0], (unsigned long long)x[1], (unsigned long long)x[2]);
            x[0] = R_INVALID_ADDRESS;
            break;
        }
        memcpy((void *)x[1], (void *)x[0], x[2]);
        region_remove(x[0]);
        x[0] = R_OK;
        break;
    case 0x06:  // QueryMemory(out_info, _, addr)
        query_memory(x[2], x[0]);
        x[0] = R_OK;
        x[1] = 0;
        break;
    case 0x07: LOG("ExitProcess\n"); exit(0);
    case 0x08: {  // CreateThread(_, entry, arg, stack_top, prio, core)
        int core = (int32_t)x[5];
        if (core != -2 && (core < 0 || core > 3)) { x[0] = R_INVALID_CORE; break; }
        KThread *t = thread_new(x[1], x[2], x[3], (int)x[4], (int)(int32_t)x[5]);
        if (!t) { x[0] = R_OUT_OF_RESOURCE; break; }
        t->handle = kernel_new_handle(&t->obj);
#ifdef __ANDROID__
        LOG("[kernel] CreateThread entry=%llx arg=%llx stack=%llx prio=%d core=%d -> %x (by %x)\n", x[1], x[2], x[3],
            (int)x[4], (int)(int32_t)x[5], t->handle, t_cur ? t_cur->handle : 0);
#else
        LOG("[kernel] CreateThread entry=%llx stack=%llx prio=%d -> %x\n", x[1], x[3], (int)x[4], t->handle);
#endif
        x[0] = R_OK;
        x[1] = t->handle;
        break;
    }
    case 0x09: {  // StartThread
        KObject *o = handle_get((uint32_t)x[0]);
        if (!o || o->type != KOBJ_THREAD) { x[0] = R_INVALID_HANDLE; break; }
        thread_start((KThread *)o);
        x[0] = R_OK;
        break;
    }
    case 0x0A: longjmp(t_cur->unwind, 1);  // ExitThread: back to thread_main, which signals the thread object
    case 0x0B: {  // SleepThread (in slices of at most 50 ms: a reboot doesn't wait out a long sleep)
        int64_t ns = (int64_t)x[0];
        if (ns <= 0) {
            // A yield returns at once, without the host's: the game's job workers spin on yields, and a host sched_yield
            // took ~30 us - each look at the job queue came that much later (TOTKRecompAndroid, 2026-10-31: +6% fps,
            // +14% with core 0's too, whose yield still hands the core on: its queue, svc_blocks).
            // LARECOMP_HOST_YIELD=1: the host's yield as before; =2: skipped off core 0 only. LARECOMP_AB=<n>:yield.
#ifdef __ANDROID__
            static int host_yield = -1;
            if (host_yield < 0) host_yield = getenv("LARECOMP_HOST_YIELD") ? atoi(getenv("LARECOMP_HOST_YIELD")) : 0;
            extern int vk_ab(const char *what);
            int ab = vk_ab("yield");
            bool c0 = t_cur && __atomic_load_n(&t_cur->core, __ATOMIC_ACQUIRE) == 0;
            if (ab >= 0 ? ab == 1 : host_yield == 0 || (host_yield == 2 && !c0)) break;
#endif
            sched_yield();
            break;
        }
        uint64_t lr = t_cur ? t_cur->cpu.x[30] : 0;
        uint64_t lr2 = 0;
        if (t_cur) {
            uint64_t fp = t_cur->cpu.x[29];
            if (fp >= GUEST_LO && fp + 16 <= GUEST_HI && !(fp & 7)) {
                lr2 = *(const uint64_t *)(uintptr_t)(fp + 8);
            }
        }
        // Experimental (off by default): the game thread's 1 ms SleepThread at LR 0x8581f8
        // becomes a 50 us nanosleep (50000 ns), independent of wait_diag and with the same
        // core 0 release/acquire around the SVC; the game itself rechecks its queue.
        bool shorten_game_sleep = settings_game_sleep_50us && settings_game_sleep_50us() && t_cur &&
                                  t_cur == g_game_thread && lr == MAIN_BASE + 0x8581f8;
        uint64_t sleep_ns = game_sleep_effective_ns(shorten_game_sleep, ns);
        if (t_cur) t_cur->wait_since = plat_now_ns();  // the thread is sleeping
        bool wait_diag_on = settings_wait_diag && settings_wait_diag();
        WaitDiagContext wait_diag_ctx = {0, 0, 0};
        int32_t game_queue_empty = -1;  // -1 = unknown (not measured, invalid ptr, wrong site, diag off)
        uint64_t game_queue_addr = 0;   // x19+504 value (0 if invalid or not measured)
        wait_diag_update_hooks(wait_diag_on);  // hooks on when active, cleared as soon as off
        if (wait_diag_on) {
            wait_diag_ctx = wait_diag_context();  // frame of the sleep start
            // Only for the specific game thread sleep site we're investigating:
            // LR = MAIN_BASE + 0x8581f8 (helper at 0x85815c: ldr x0, [x19, #504] -> bl 0xa0cc68)
            // This avoids dereferencing x19 on arbitrary threads/sleep sites.
            if (wait_diag_ctx.game && t_cur && lr == MAIN_BASE + 0x8581f8) {
                uint64_t game_ctx = t_cur->cpu.x[19];
                // Validate guest pointer before dereferencing
                if (game_ctx >= GUEST_LO && game_ctx < GUEST_HI) {
                    uint64_t queue_ptr_addr = game_ctx + 504;
                    if (queue_ptr_addr + 8 <= GUEST_HI) {
                        uint64_t queue_ptr = *(uint64_t *)(uintptr_t)queue_ptr_addr;
                        game_queue_addr = queue_ptr;  // capture for send tracking
                        if (queue_ptr == 0) {
                            game_queue_empty = 1;  // queue pointer is null -> empty
                        } else if (queue_ptr >= GUEST_LO && queue_ptr < GUEST_HI) {
                            uint64_t queue_head = *(uint64_t *)(uintptr_t)queue_ptr;
                            game_queue_empty = (queue_head == 0) ? 1 : 0;  // 1=empty, 0=non-empty
                        } else {
                            game_queue_empty = -1;  // queue pointer invalid -> unknown
                        }
                    } else {
                        game_queue_empty = -1;  // queue_ptr_addr out of range -> unknown
                    }
                } else {
                    game_queue_empty = -1;  // game_ctx invalid -> unknown
                }
                // Update global game thread queue address for send tracking
                if (game_queue_addr != 0)
                    __atomic_store_n(&g_game_thread_queue_addr, game_queue_addr, __ATOMIC_RELEASE);
            }
            // else: not the target site -> game_queue_empty stays -1 (unknown)
        }
        // else: wait_diag off -> game_queue_empty stays -1 (unknown)
        uint64_t start = plat_now_ns();
        uint64_t slept = 0;
        for (uint64_t end = start + sleep_ns, now; !g_rt_unwind && (now = plat_now_ns()) < end;) {
            uint64_t d = end - now < 50000000 ? end - now : 50000000;
            struct timespec ts = {(time_t)(d / 1000000000), (long)(d % 1000000000)};
            nanosleep(&ts, NULL);
            uint64_t dt = plat_now_ns() - now;
            g_blocked_ns += dt;
            frame_diag_block(FRAME_DIAG_BLOCK_SLEEP, dt);
            slept += dt;
        }
        uint64_t actual = plat_now_ns() - start;
        if (shorten_game_sleep) game_sleep_note_shortened(actual);
        if (wait_diag_on) wait_diag_record_sleep(ns, actual, lr, lr2, &wait_diag_ctx, game_queue_empty, game_queue_addr);
        if (slept) {
            thread_last_block_note(t_cur, FRAME_DIAG_BLOCK_SLEEP, slept);
            game_block_note(FRAME_DIAG_BLOCK_SLEEP, slept);
        }
        if (t_cur) t_cur->wait_since = 0;
        break;
    }
    case 0x0C: {  // GetThreadPriority(_, handle)
        KObject *o = handle_get((uint32_t)x[1]);
        x[0] = o ? R_OK : R_INVALID_HANDLE;
        x[1] = o ? (uint64_t)((KThread *)o)->prio : 0;
        break;
    }
    case 0x0D: {  // SetThreadPriority
        KObject *o = handle_get((uint32_t)x[0]);
        if (o) ((KThread *)o)->prio = (int)x[1];
        x[0] = o ? R_OK : R_INVALID_HANDLE;
        break;
    }
    case 0x0E: {  // GetThreadCoreMask(_, _, handle)
        pthread_mutex_lock(&g_klock);
        KObject *o = handle_get((uint32_t)x[2]);
        bool valid = o && o->type == KOBJ_THREAD;
        x[0] = valid ? R_OK : R_INVALID_HANDLE;
        x[1] = valid ? (uint64_t)(int64_t)((KThread *)o)->ideal_core : 0;
        x[2] = valid ? ((KThread *)o)->core_mask : 0;
        pthread_mutex_unlock(&g_klock);
        break;
    }
    case 0x0F: {  // SetThreadCoreMask(handle, ideal_core, affinity_mask)
        pthread_mutex_lock(&g_klock);
        KObject *o = handle_get((uint32_t)x[0]);
        if (!o || o->type != KOBJ_THREAD) {
            pthread_mutex_unlock(&g_klock);
            x[0] = R_INVALID_HANDLE;
            break;
        }
        KThread *t = (KThread *)o;
        int old_core = __atomic_load_n(&t->core, __ATOMIC_ACQUIRE);
        uint32_t result = thread_set_core_mask(t, (int32_t)x[1], x[2]);
        if (ENV("LARECOMP_LOG_AFFINITY"))
            LOG("[kernel] SetThreadCoreMask handle=%x core=%d mask=%llx by t%llu lr=%llx -> t%llu core %d->%d result=%x\n",
                (unsigned)x[0], (int)(int32_t)x[1], (unsigned long long)x[2],
                (unsigned long long)t_cur->id, (unsigned long long)c->x[30], (unsigned long long)t->id,
                old_core, __atomic_load_n(&t->core, __ATOMIC_ACQUIRE), result);
        pthread_mutex_unlock(&g_klock);
        x[0] = result;
        break;
    }
    case 0x10: x[0] = __atomic_load_n(&t_cur->core, __ATOMIC_ACQUIRE); break;  // GetCurrentProcessorNumber
    case 0x11: case 0x12: case 0x17: {  // SignalEvent / ClearEvent / ResetSignal
        pthread_mutex_lock(&g_klock);
        KObject *o = handle_get((uint32_t)x[0]);
        if (!o) x[0] = R_INVALID_HANDLE;
        else {
            KObject *ev = o->type == KOBJ_EVENT ? o : NULL;
            if (!ev) x[0] = R_INVALID_HANDLE;
            else {
                if (imm == 0x11) kernel_signal(ev);
                else if (imm == 0x17 && !ev->signaled) { x[0] = R_INVALID_STATE; pthread_mutex_unlock(&g_klock); break; }
                else ev->signaled = false;
                x[0] = R_OK;
            }
        }
        pthread_mutex_unlock(&g_klock);
        break;
    }
    case 0x13: {  // MapSharedMemory(handle, addr, size, perm)
        KObject *o = handle_get((uint32_t)x[0]);
        if (!o || o->type != KOBJ_SHMEM) { x[0] = R_INVALID_HANDLE; break; }
        KSharedMem *s = (KSharedMem *)o;
        memset((void *)x[1], 0, x[2]);
        s->guest_addr = x[1];  // HLE services write straight into the guest's mapping
        region_add(x[1], x[2], 6, 3);
        if (s->on_map) s->on_map(s);
        x[0] = R_OK;
        break;
    }
    case 0x14: region_remove(x[1]); x[0] = R_OK; break;  // UnmapSharedMemory
    case 0x15: {  // CreateTransferMemory(_, addr, size, perm)
        KTransferMem *t = calloc(1, sizeof *t);
        t->obj.type = KOBJ_TMEM;
        t->addr = x[1];
        t->size = x[2];
        x[0] = R_OK;
        x[1] = kernel_new_handle(&t->obj);
        break;
    }
    case 0x16:  // CloseHandle
        pthread_mutex_lock(&g_klock);
        handle_close((uint32_t)x[0]);
        pthread_mutex_unlock(&g_klock);
        x[0] = R_OK;
        break;
    case 0x18: {  // WaitSynchronization(_, handles, count, timeout)
        // Log WaitSynchronization calls to identify what the game thread waits on.
        static int sync_log = -1;
        if (sync_log < 0) sync_log = getenv("LARECOMP_LOG_SYNC") != NULL;
        if (sync_log && t_cur) {
            uint32_t *hs = (uint32_t *)(uintptr_t)x[1];
            LOG("[sync] t%llu cnt=%d timeout=%lld handles=%x,%x,%x,%x lr=%llx\n",
                (unsigned long long)t_cur->id, (int)x[2], (long long)x[3],
                hs[0], hs[1], hs[2], hs[3], (unsigned long long)t_cur->cpu.x[30]);
        }
        int32_t idx = -1;
        x[0] = svc_wait_synchronization(x[1], (int32_t)x[2], (int64_t)x[3], &idx);
        x[1] = (uint32_t)idx;
        break;
    }
    case 0x19: {  // CancelSynchronization
        static int dbg_sync = -1;
        if (dbg_sync < 0) dbg_sync = getenv("LARECOMP_DBG_SYNC") != NULL;
        pthread_mutex_lock(&g_klock);
        KObject *o = handle_get((uint32_t)x[0]);
        if (o && o->type == KOBJ_THREAD) {
            ((KThread *)o)->cancel = true;
            wake((KThread *)o);
            if (dbg_sync) LOG("[syncdbg] t%llu/%x cancel thread %llu handle %x -> OK\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (unsigned long long)((KThread *)o)->id, (unsigned)x[0]);
            x[0] = R_OK;
        } else {
            if (dbg_sync) LOG("[syncdbg] t%llu/%x cancel handle %x invalid type=%d\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (unsigned)x[0], o ? (int)o->type : -1);
            x[0] = R_INVALID_HANDLE;
        }
        pthread_mutex_unlock(&g_klock);
        break;
    }
    case 0x1A: x[0] = svc_arbitrate_lock((uint32_t)x[0], x[1], (uint32_t)x[2]); break;
    case 0x1B: x[0] = svc_arbitrate_unlock(x[0]); break;
    case 0x1C: {
        static int dbg_cv = -1;
        if (dbg_cv < 0) dbg_cv = getenv("LARECOMP_DBG_SYNC") != NULL;
        if (dbg_cv && x[1] >= 0x7269201d00ull && x[1] < 0x7269201e00ull)
            LOG("[cvdbg] t%llu/%x WaitKey mutex=%llx key=%llx tag=%x timeout=%lld lr=%llx\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (unsigned long long)x[0], (unsigned long long)x[1], (unsigned)x[2], (long long)x[3], (unsigned long long)(t_cur ? t_cur->cpu.x[30] : 0));
        x[0] = svc_wait_process_wide_key(x[0], x[1], (uint32_t)x[2], (int64_t)x[3]);
        if (dbg_cv)
            LOG("[cvdbg] t%llu/%x WaitKey done r=%x\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (unsigned)x[0]);
        break;
    }
    case 0x1D: {
        static int dbg_cv = -1;
        if (dbg_cv < 0) dbg_cv = getenv("LARECOMP_DBG_SYNC") != NULL;
        if (dbg_cv && x[0] >= 0x7269201d00ull && x[0] < 0x7269201e00ull) {
            int n = 0;
            pthread_mutex_lock(&g_klock);
            for (KThread *w = g_waitlist; w; w = w->wnext) if (w->wait_kind == WAIT_CONDVAR && w->wait_addr == x[0]) n++;
            pthread_mutex_unlock(&g_klock);
            LOG("[cvdbg] t%llu/%x SignalKey key=%llx count=%lld waiters=%d lr=%llx\n", (unsigned long long)(t_cur ? t_cur->id : 0), t_cur ? t_cur->handle : 0, (unsigned long long)x[0], (long long)x[1], n, (unsigned long long)(t_cur ? t_cur->cpu.x[30] : 0));
        }
        svc_signal_process_wide_key(x[0], (int32_t)x[1]); x[0] = R_OK; break;
    }
    case 0x1E: x[0] = rt_ticks(); break;
    case 0x1F: {  // ConnectToNamedPort(_, name)
        uint32_t h = ipc_connect_named_port((const char *)(uintptr_t)x[1]);
        x[0] = h ? R_OK : R_NOT_FOUND;
        x[1] = h;
        break;
    }
    case 0x21: x[0] = ipc_handle_request(c, (uint32_t)x[0]); break;  // SendSyncRequest
    case 0x22: {  // SendSyncRequestWithUserBuffer(buf, size, handle)
        uint64_t saved = c->tpidrro;
        c->tpidrro = x[0];
        x[0] = ipc_handle_request(c, (uint32_t)x[2]);
        c->tpidrro = saved;
        break;
    }
    case 0x24: x[0] = R_OK; x[1] = 0x81; break;  // GetProcessId
    case 0x25: {  // GetThreadId(_, handle)
        KObject *o = handle_get((uint32_t)x[1]);
        x[0] = o ? R_OK : R_INVALID_HANDLE;
        x[1] = o ? ((KThread *)o)->id : 0;
        break;
    }
    case 0x26:  // Break
        if (x[0] & 0x80000000u) { LOG("[kernel] Break notification %llx\n", x[0]); x[0] = R_OK; break; }
        {   // what failed: the 4-byte info is the Result an abort carries; the callers by the frame pointers
            if (x[2] == 4 && x[1] >= GUEST_LO && x[1] + 4 <= GUEST_HI)
                LOG("[kernel] svcBreak: result %#x (module %u, description %u)\n", *u32p(x[1]), *u32p(x[1]) & 0x1FF,
                    (*u32p(x[1]) >> 9) & 0x1FFF);
            LOG("[kernel] svcBreak: lr %llx, callers", (unsigned long long)x[30]);
            uint64_t fp = x[29];
            for (int i = 0; i < 12 && fp >= GUEST_LO && fp + 16 <= GUEST_HI; i++, fp = *(uint64_t *)(uintptr_t)fp)
                LOG(" %llx", (unsigned long long)*(uint64_t *)(uintptr_t)(fp + 8));
            LOG("\n");
        }
        FATAL("svcBreak(reason=%llx, info=%llx, size=%llx) at %llx\n", x[0], x[1], x[2], pc);
    case 0x27: debug_string(x[0], x[1]); x[0] = R_OK; break;
    case 0x29: {  // GetInfo(_, id0, handle, id1)
        uint32_t id0 = (uint32_t)x[1];
        uint64_t v = 0;
        uint32_t r = R_OK;
        switch (id0) {
        case 0: {  // core mask (the NPDM says cores 0-2, 0x7; 0x7 changed none of RLG1's heap budgets).
                   // LARECOMP_CORE_MASK=<hex> (test)
            static uint64_t m;
            if (!m) m = getenv("LARECOMP_CORE_MASK") ? strtoull(getenv("LARECOMP_CORE_MASK"), NULL, 16) : 0xF;
            v = m;
            break;
        }
        case 1: v = 0xFFFFFFFFFFFFFFFFull; break;
        case 2: v = ALIAS_BASE; break;
        case 3: v = ALIAS_SIZE; break;
        case 4: v = HEAP_BASE; break;
        case 5: v = HEAP_MAX; break;
        case 6: case 21: {  // application memory (3.2 GB, as on hardware); LARECOMP_TOTAL_MEM=<hex bytes> (test)
            static uint64_t tot = 0;
            if (!tot) tot = getenv("LARECOMP_TOTAL_MEM") ? strtoull(getenv("LARECOMP_TOTAL_MEM"), NULL, 16) : 0xCD500000ull;
            v = tot;
            static int nlog;
            if (nlog++ < 8) LOG("[kernel] GetInfo total memory -> %#llx\n", (unsigned long long)v);
            break;
        }
        case 7: case 22: {  // used: the heap + the rest (code, data, stacks); LARECOMP_USED_EXTRA=<hex bytes> (test)
            static uint64_t extra = ~0ull;
            if (extra == ~0ull) extra = getenv("LARECOMP_USED_EXTRA") ? strtoull(getenv("LARECOMP_USED_EXTRA"), NULL, 16) : 0x4000000;
            v = heap_size + extra;
            static int nlog;
            if (nlog++ < 8) LOG("[kernel] GetInfo used memory -> %#llx (heap %#llx)\n", (unsigned long long)v, (unsigned long long)heap_size);
            break;
        }
        case 8: v = 0; break;
        case 9: v = 0; break;
        case 11: v = ((uint64_t)arc4random() << 32) | arc4random(); break;
        case 12: v = GUEST_LO; break;
        case 13: v = GUEST_HI - GUEST_LO; break;
        case 14: v = STACK_BASE; break;
        case 15: v = STACK_SIZE; break;
        case 16: case 17: v = 0; break;
        case 18: v = 0x01007EF00011E000ull; break;  // program id (RLG1)
        // UserExceptionContextAddress: a zeroed page at the top of the TLS region (RLG1 1.8.2's SDK passes it to
        // SetDyingMessageRegion, which needs it non-null - SavageWindRecomp); AliasRegionExtraSize (HOS 18+): none
        case 20: v = TLS_BASE + TLS_SIZE - 0x1000; break;
        case 28: v = 0; break;
        default: r = R_INVALID_ENUM; LOG("[kernel] GetInfo unknown id %u/%llu\n", id0, x[3]);
        }
        x[0] = r;
        x[1] = v;
        break;
    }
    case 0x2C:  // MapPhysicalMemory(addr, size)
        memset((void *)x[0], 0, x[1]);
        region_add(x[0], x[1], 0x7, 3);
        x[0] = R_OK;
        break;
    case 0x2D:  // UnmapPhysicalMemory
        region_remove(x[0]);
        x[0] = R_OK;
        break;
    case 0x34: x[0] = svc_wait_for_address(x[0], (uint32_t)x[1], (int32_t)x[2], (int64_t)x[3]); break;
    case 0x35: x[0] = svc_signal_to_address(x[0], (uint32_t)x[1], (int32_t)x[2], (int32_t)x[3]); break;
    case 0x45: {  // CreateEvent -> w1 writable, w2 readable
        KObject *ev = calloc(1, sizeof *ev);
        ev->type = KOBJ_EVENT;
        x[0] = R_OK;
        x[1] = kernel_new_handle(ev);
        x[2] = kernel_new_handle(ev);
        if (ENV("LARECOMP_PROF_SVC")) LOG("[evt] guest w=%llx r=%llx lr=%llx\n", (unsigned long long)x[1], (unsigned long long)x[2], (unsigned long long)x[30]);
        break;
    }
    default:
        FATAL("unimplemented svc 0x%x at %llx (x0=%llx x1=%llx x2=%llx)\n", imm, pc, x[0], x[1], x[2]);
    }
}

// Reboot, step 1: stop every guest thread (see rt_unwind_point) and join it. `idle` keeps the window responsive.
void kernel_stop_threads(void (*idle)(void)) {
    g_rt_unwind = 1;
    uint64_t t0 = plat_now_ns(), logged = t0;
    for (;;) {
        int live = 0;
        pthread_mutex_lock(&g_klock);
        for (KThread *t = g_threads; t; t = t->anext)
            if (t->started && !t->finished) { live++; wake(t); }
        pthread_once(&g_nothread_once, nothread_cond_init);
        pthread_cond_broadcast(&g_nothread_cond);
        pthread_mutex_unlock(&g_klock);
#ifdef __ANDROID__
        pthread_mutex_lock(&c0_m);
        pthread_cond_broadcast(&c0_cv);
        pthread_mutex_unlock(&c0_m);
#endif
        if (!live) break;
        uint64_t now = plat_now_ns();
        if (now - logged > 3000000000ull) {  // (a thread that never reaches a safe point: who and where)
            logged = now;
            LOG("[reboot] still waiting for %d guest threads after %llums:\n", live, (unsigned long long)((now - t0) / 1000000));
            for (KThread *t = g_threads; t; t = t->anext)
                if (t->started && !t->finished)
                    LOG("[reboot]   thread %llu (entry %llx) pc %llx lr %llx wait %d sync %d\n", (unsigned long long)t->id,
                        (unsigned long long)t->entry, (unsigned long long)t->cpu.pc, (unsigned long long)t->cpu.x[30],
                        t->wait_kind, t->in_sync_wait);
        }
        if (idle) idle();
        usleep(2000);
    }
    int n = 0;
    for (KThread *t = g_threads; t; t = t->anext)
        if (t->started) { pthread_join(t->host, NULL); n++; }
    LOG("[reboot] %d guest threads stopped in %llums\n", n, (unsigned long long)((plat_now_ns() - t0) / 1000000));
}

// Reboot, step 2 (threads stopped): a fresh kernel. Kernel objects are leaked rather than freed: host statics
// can still point at some (vi.c's vsync event, signalled by its host timer thread).
void kernel_reset(void) {
    pthread_mutex_lock(&g_klock);
    __atomic_store_n(&rt_wait_diag_push_hook, NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&rt_wait_diag_pop_hook, NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&rt_wait_diag_job_hook, NULL, __ATOMIC_RELEASE);
    __atomic_store_n(&g_wait_diag_job_active, 0, __ATOMIC_RELEASE);
    __atomic_store_n(&g_game_sleep_short_count, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_sleep_short_total_ns, 0, __ATOMIC_RELAXED);
    __atomic_store_n(&g_game_sleep_short_max_ns, 0, __ATOMIC_RELAXED);
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_reset_state_locked();
    pthread_mutex_unlock(&wait_diag_lock);
#ifdef __ANDROID__
    pthread_mutex_lock(&c0_m);
    memset(cq, 0, sizeof cq);
    c0_nevicted = 0, c0_nyield = 0;
    __atomic_fetch_and(&g_fnprof, ~6, __ATOMIC_SEQ_CST);
    pthread_mutex_unlock(&c0_m);
#endif
    for (KThread *t = g_threads, *next; t; t = next) {
        next = t->anext;
        pthread_cond_destroy(&t->cond);
#ifdef __ANDROID__
        free(t->dcache);
#endif
        free(t);
    }
    g_threads = NULL;
    g_waitlist = NULL;
    g_syncwaiters = NULL;
    memset(handles, 0, sizeof handles);
    nregions = 0;
    heap_size = 0;
    tls_next = TLS_BASE;
    next_thread_id = 0x50;
    g_rt_unwind = 0;
    tls_diag_reset();
    pthread_mutex_unlock(&g_klock);
}

void kernel_init(void) {
    watchdog_start();
    pthread_mutex_lock(&wait_diag_lock);
    wait_diag_reset_state_locked();
    pthread_mutex_unlock(&wait_diag_lock);
    wait_diag_update_hooks(wait_diag_enabled());
#ifdef __ANDROID__
    tls_next = TLS_BASE;
#endif
    // Reserve the heap, alias, stack, and TLS regions.
    region_add(TLS_BASE, TLS_SIZE, 0xC, 3);
    for (int i = 0; i < g_nmodules; i++) {
        Module *m = &g_modules[i];
        region_add(m->base + m->text_off, m->ro_off - m->text_off, 3, 5);
        region_add(m->base + m->ro_off, m->data_off - m->ro_off, 3, 1);
        region_add(m->base + m->data_off, m->size - m->data_off, 4, 3);
    }
}

KEvent *kernel_create_event_pair(uint32_t *w, uint32_t *r) {
    KObject *ev = calloc(1, sizeof *ev);
    ev->type = KOBJ_EVENT;
    *w = kernel_new_handle(ev);
    *r = kernel_new_handle(ev);
    if (ENV("LARECOMP_PROF_SVC")) { const char *s = plat_symbol((uint64_t)(uintptr_t)__builtin_return_address(0), NULL); LOG("[evt] hle w=%x r=%x from %s\n", *w, *r, s ? s : "?"); }
    return ev;
}

KSharedMem *kernel_create_shared_memory(uint64_t size, void (*on_map)(KSharedMem *), uint32_t *handle) {
    KSharedMem *s = calloc(1, sizeof *s);
    s->obj.type = KOBJ_SHMEM;
    s->size = size;
    s->on_map = on_map;
    *handle = kernel_new_handle(&s->obj);
    return s;
}
