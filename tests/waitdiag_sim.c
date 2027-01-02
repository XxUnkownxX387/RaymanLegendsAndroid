/* Host simulation of the pure WAITDIAG v2 model (runtime/waitdiag.h).
 *
 * Checks classification, 6000 hitches > 50 ms in one export (far beyond the old 32768-byte
 * buffer), per-cause totals, sender table intervals/max block, and the explicit no-sends notes.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "../runtime/waitdiag.h"

static int failures;

static void check(int cond, const char *what) {
    if (!cond) {
        fprintf(stderr, "FAIL: %s\n", what);
        failures++;
    }
}

static int count_occurrences(const char *hay, const char *needle) {
    int n = 0;
    size_t len = strlen(needle);
    for (const char *p = hay; (p = strstr(p, needle)) != NULL; p += len) n++;
    return n;
}

static void test_classification(void) {
    check(waitdiag_classify("queue_empty", 60000000ull, 50000000ull, -1) == WAITDIAG_CAUSE_THIS_QUEUE,
          "queue_empty -> cette_file");
    check(waitdiag_classify("gpu", 60000000ull, 0, -1) == WAITDIAG_CAUSE_GPU, "gpu -> GPU");
    check(waitdiag_classify("shader", 60000000ull, 0, -1) == WAITDIAG_CAUSE_GPU, "shader -> GPU");
    check(waitdiag_classify("texture", 60000000ull, 0, -1) == WAITDIAG_CAUSE_GPU, "texture -> GPU");
    check(waitdiag_classify("render-cpu", 60000000ull, 0, -1) == WAITDIAG_CAUSE_COMPUTE, "render-cpu -> calcul");
    check(waitdiag_classify("game-cpu", 60000000ull, 0, -1) == WAITDIAG_CAUSE_COMPUTE, "game-cpu -> calcul");
    check(waitdiag_classify("file", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT, "file -> autre_attente");
    check(waitdiag_classify("wait-render", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "wait-render -> autre_attente");
    check(waitdiag_classify("wait-game", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "wait-game -> autre_attente");
    check(waitdiag_classify("game-blocked", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "game-blocked -> autre_attente");
    check(waitdiag_classify("cadence", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "cadence -> autre_attente");
    check(waitdiag_classify("sync_wait", 60000000ull, 0, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "sync_wait -> autre_attente");
    // Fallbacks when frame_diag has no decisive cause.
    check(waitdiag_classify("other", 60000000ull, 10000000ull, 1) == WAITDIAG_CAUSE_THIS_QUEUE,
          "other+qempty=1 -> cette_file");
    check(waitdiag_classify("other", 60000000ull, 10000000ull, 0) == WAITDIAG_CAUSE_OTHER_WAIT,
          "other+qempty=0 -> autre_attente");
    check(waitdiag_classify("other", 60000000ull, 10000000ull, -1) == WAITDIAG_CAUSE_OTHER_WAIT,
          "other+little game sleep -> autre_attente");
    check(waitdiag_classify("other", 60000000ull, 50000000ull, -1) == WAITDIAG_CAUSE_UNKNOWN,
          "other+no clue -> inconnu");
    check(waitdiag_classify("", 60000000ull, 50000000ull, -1) == WAITDIAG_CAUSE_UNKNOWN,
          "empty cause -> inconnu");
}

static void test_no_sends_export(void) {
    WaitDiagSession s;
    waitdiag_session_init(&s);
    WaitDiagHitch h;
    memset(&h, 0, sizeof h);
    h.frame = 7;
    h.period_ns = 60000000ull;
    h.game_sleep_ns = 55000000ull;
    h.qempty_dominant = 1;
    h.game_queue_addr = 0x123450;
    snprintf(h.frame_cause, sizeof h.frame_cause, "other");
    waitdiag_session_record_hitch(&s, &h);
    char *out = waitdiag_session_export(&s);
    check(out != NULL, "export no-sends allocated");
    if (out) {
        check(strstr(out, "===== WAITDIAG v2 =====") != NULL, "v2 header");
        check(strstr(out, "[EXPORT_CONTROL] hitches_seen=1 hitches_summarized=1 sends_captured=0 "
                          "sends_to_game_queue=0 receives_captured=0") != NULL,
              "control line with zero sends");
        check(strstr(out, "[NO_SENDS]") != NULL, "explicit [NO_SENDS] when sends_captured=0");
        check(strstr(out, "cause=cette_file") != NULL, "fallback qempty=1 classified cette_file");
        check(strstr(out, "[CAUSE_TOTALS]") != NULL, "cause totals present");
        check(strstr(out, "cette_file=1/60.0ms") != NULL, "cause total count/time");
        check(strstr(out, "total=1/60.0ms") != NULL, "total count/time");
        check(strstr(out, "[SENDER_TABLE] senders=0 sends_to_game_queue=0") != NULL, "empty sender table");
        check(strstr(out, "[SLEEP_SHORT] shortened=0 total_real_ms=0.000 max_ms=0.000") != NULL,
              "sleep-short counters present in v2 export");
        free(out);
    }
    waitdiag_session_free(&s);
}

static void test_six_thousand_hitches_and_sender(void) {
    const uint32_t N = 6000;
    WaitDiagSession s;
    waitdiag_session_init(&s);

    uint64_t expected_count[WAITDIAG_CAUSE_COUNT] = {0};
    uint64_t expected_ns[WAITDIAG_CAUSE_COUNT] = {0};
    uint64_t total_ns = 0;
    const char *causes[5] = {"queue_empty", "file", "game-cpu", "gpu", "other"};
    WaitDiagCause expects[5] = {WAITDIAG_CAUSE_THIS_QUEUE, WAITDIAG_CAUSE_OTHER_WAIT,
                                WAITDIAG_CAUSE_COMPUTE, WAITDIAG_CAUSE_GPU, WAITDIAG_CAUSE_UNKNOWN};

    for (uint32_t i = 0; i < N; i++) {
        WaitDiagHitch h;
        memset(&h, 0, sizeof h);
        h.frame = 1000 + i;
        h.period_ns = (uint64_t)(60 + (i % 10)) * 1000000ull;
        h.game_sleep_ns = 50000000ull;
        h.qempty_dominant = -1;
        h.sends_during_hitch = 0;
        h.game_queue_addr = 0xABCDE000ull;
        h.sender_tid = 42;
        h.sender_lr = 0x8576c4ull;
        h.sender_blocked_kind = WAITDIAG_BLOCK_SLEEP;
        h.sender_blocked_ns = 12000000ull;
        h.sender_blocked_age_ns = 3000000ull;
        h.send_receive_latency_ns = 5000000ull;
        h.latency_known = 1;
        int c = (int)(i % 5);
        snprintf(h.frame_cause, sizeof h.frame_cause, "%s", causes[c]);
        if (c == 4) h.qempty_dominant = -1;  // stays unknown
        waitdiag_session_record_hitch(&s, &h);
        expected_count[expects[c]]++;
        expected_ns[expects[c]] += h.period_ns;
        total_ns += h.period_ns;
    }

    // Sender timeline: normal interval 40 ms, then two hitch intervals 60 ms and 30 ms.
    WaitDiagSendEvent e;
    memset(&e, 0, sizeof e);
    e.queue_addr = 0xABCDE000ull;
    e.node = 1;
    e.sender_tid = 42;
    e.sender_lr = 0x8576c4ull;
    e.sender_blocked_kind = WAITDIAG_BLOCK_SLEEP;
    e.sender_blocked_ns = 12000000ull;
    e.timestamp_ns = 100000000ull;
    waitdiag_session_apply_send(&s, &e, 0);
    e.timestamp_ns = 140000000ull;
    e.node = 2;
    waitdiag_session_apply_send(&s, &e, 0);
    e.timestamp_ns = 200000000ull;
    e.node = 3;
    e.sender_blocked_kind = WAITDIAG_BLOCK_CORE0;
    e.sender_blocked_ns = 25000000ull;
    waitdiag_session_apply_send(&s, &e, 1);
    e.timestamp_ns = 230000000ull;
    e.node = 4;
    waitdiag_session_apply_send(&s, &e, 1);
    s.sends_captured = 4;

    char *out = waitdiag_session_export(&s);
    check(out != NULL, "6000-hitch export allocated");
    if (out) {
        size_t len = strlen(out);
        check(len > 32768, "export larger than the old 32768-byte buffer");
        char control[256];
        snprintf(control, sizeof control,
                 "[EXPORT_CONTROL] hitches_seen=6000 hitches_summarized=6000 sends_captured=4 "
                 "sends_to_game_queue=4 receives_captured=0");
        check(strstr(out, control) != NULL, "control header counts all 6000 hitches");
        check(count_occurrences(out, "[HITCH_SUMMARY]") == (int)N,
              "one [HITCH_SUMMARY] line per hitch > 50 ms");
        check(strstr(out, "[CAUSE_TOTALS]") != NULL, "cause totals present for 6000 hitches");
        for (int c = 0; c < WAITDIAG_CAUSE_COUNT; c++) {
            char tok[128];
            snprintf(tok, sizeof tok, "%s=%llu/%.1fms", waitdiag_cause_slug((WaitDiagCause)c),
                     (unsigned long long)expected_count[c], (double)expected_ns[c] / 1e6);
            check(strstr(out, tok) != NULL, tok);
        }
        {
            char tok[128];
            snprintf(tok, sizeof tok, "total=6000/%.1fms", (double)total_ns / 1e6);
            check(strstr(out, tok) != NULL, tok);
        }
        check(strstr(out, "[SENDER_TABLE] senders=1 sends_to_game_queue=4") != NULL, "sender table header");
        check(strstr(out, "[SENDER_ROW] tid=42 lr=8576c4 sends=4 sends_hitch=2 "
                          "normal_intervals=1 normal_avg_ms=40.00 normal_max_ms=40.00 "
                          "hitch_intervals=2 hitch_avg_ms=45.00 hitch_max_ms=60.00 "
                          "max_blocked_kind=core0 max_blocked_ms=25.00") != NULL,
              "sender row intervals and longest wait");
        check(strstr(out, "sender_blocked_kind=sleep sender_blocked_ms=12.0ms "
                          "sender_blocked_age_ms=3.0ms") != NULL,
              "hitch line carries what sender was blocked on and for how long");
        check(strstr(out, "[NO_SENDS]") == NULL, "no [NO_SENDS] when sends were captured");
        free(out);
    }
    waitdiag_session_free(&s);
}

static void test_sends_not_to_game_queue_note(void) {
    WaitDiagSession s;
    waitdiag_session_init(&s);
    s.sends_captured = 3;  // captured, but none matched the game's queue address
    char *out = waitdiag_session_export(&s);
    check(out != NULL, "note export allocated");
    if (out) {
        check(strstr(out, "[EXPORT_NOTE]") != NULL, "explicit [EXPORT_NOTE] when sends_to_game_queue=0");
        check(strstr(out, "[NO_SENDS]") == NULL, "no [NO_SENDS] when sends were captured");
        free(out);
    }
    waitdiag_session_free(&s);
}

static void test_job_top_ten_summary(void) {
    WaitDiagSession s;
    waitdiag_session_init(&s);
    WaitDiagHitch h;
    memset(&h, 0, sizeof h);
    h.frame = 42;
    h.period_ns = 60000000ull;
    h.game_sleep_ns = 55000000ull;
    h.qempty_dominant = 1;
    h.game_queue_addr = 0x123450;
    snprintf(h.frame_cause, sizeof h.frame_cause, "queue_empty");

    // 11 distinct job functions, two jobs each, except the smallest (evicted from the top 10).
    WaitDiagJobEvent jobs[22];
    memset(jobs, 0, sizeof jobs);
    for (int i = 0; i < 11; i++) {
        for (int k = 0; k < 2; k++) {
            WaitDiagJobEvent *e = &jobs[i * 2 + k];
            e->frame = 42;
            e->func_addr = 0x100000 + (uint64_t)i * 0x100;
            e->tid = 95 + (k & 1);
            uint64_t actual = i < 10 ? (uint64_t)(10 - i) * 1000000ull : 500000ull;
            actual /= 2;
            e->actual_ns = actual;
            e->blocked_ns = i == 0 ? 1000000ull : 100000ull;
            e->blocked_kind_ns[i == 0 ? WAITDIAG_BLOCK_CORE0 : WAITDIAG_BLOCK_SLEEP] = e->blocked_ns;
            e->exec_ns = actual - e->blocked_ns;
        }
    }
    waitdiag_aggregate_jobs(&h, jobs, 22);
    check(h.jobs_count == 22, "all jobs counted");
    check(h.job_top_count == WAITDIAG_JOB_TOP, "top 10 kept");
    check(h.job_top[0].func_addr == 0x100000, "costliest function first");
    check(h.job_top[0].count == 2, "same function jobs aggregated");
    check(h.job_top[0].actual_ns == 10000000ull, "aggregate actual duration");
    check(h.job_top[0].blocked_ns == 2000000ull, "aggregate blocked duration");
    check(h.job_top[0].exec_ns == 8000000ull, "aggregate exec duration");
    check(h.job_top[0].max_blocked_kind == WAITDIAG_BLOCK_CORE0, "core0 block reported");
    check(h.job_top[9].func_addr == 0x100000 + 9 * 0x100, "10th function is rank 9");
    int evicted = 1;
    for (uint32_t i = 0; i < h.job_top_count; i++)
        if (h.job_top[i].func_addr == 0x100000 + 10 * 0x100) evicted = 0;
    check(evicted, "11th function excluded from top 10");

    waitdiag_session_record_hitch(&s, &h);
    s.jobs_captured = 22;
    char *out = waitdiag_session_export(&s);
    check(out != NULL, "job export allocated");
    if (out) {
        check(strstr(out, "[JOB_CONTROL] jobs_captured=22 hitches_with_jobs=1 top_functions=10") != NULL,
              "job control line");
        check(strstr(out, "[JOB_SUMMARY] frame=42 jobs=22 total_ms=") != NULL, "job summary per hitch");
        check(count_occurrences(out, "[JOB_TOP]") == 10, "only top 10 job functions exported");
        check(strstr(out, "func=100000 jobs=2") != NULL, "job function address and count");
        check(strstr(out, "blocked_kinds=core0=2.00") != NULL, "blocked cause including core0");
        check(strstr(out, "max_blocked_kind=core0") != NULL, "dominant blocked kind");
        check(strstr(out, "func=100a00") == NULL, "evicted function absent from export");
        free(out);
    }
    waitdiag_session_free(&s);
}

int main(void) {
    test_classification();
    test_no_sends_export();
    test_six_thousand_hitches_and_sender();
    test_sends_not_to_game_queue_note();
    test_job_top_ten_summary();
    if (failures) {
        fprintf(stderr, "%d WAITDIAG_SIM FAILURE(S)\n", failures);
        return 1;
    }
    printf("WAITDIAG_SIM PASS\n");
    return 0;
}
