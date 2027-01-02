"""Garde-fous statiques des contrôles TLS traduits, du moniteur d'écriture et de l'export audio."""

from __future__ import annotations

import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
DISPATCH = REPO_ROOT / "runtime" / "dispatch.c"
KERNEL = REPO_ROOT / "runtime" / "kernel.c"
ANDROID = REPO_ROOT / "runtime" / "platform" / "android.c"
AUDIO = REPO_ROOT / "runtime" / "services" / "audio.c"


def read(path: Path) -> str:
    return path.read_text(encoding="utf-8")


class TlsPatchTranslationTests(unittest.TestCase):
    def test_generator_uses_patches_before_lifted_instruction(self) -> None:
        gen = read(REPO_ROOT / "tools" / "gen.py")
        self.assertIn("self.patches = patches_for(self.nso.build_id)", gen)
        self.assertIn("if a in self.patches:", gen)
        self.assertLess(gen.index("if a in self.patches:"), gen.index("out.append('    ' + rebase_patch", gen.index("if a in self.patches:")))

    def test_generation_id_inputs_include_patches(self) -> None:
        gradle = read(REPO_ROOT / "app" / "build.gradle.kts")
        self.assertIn('"tools/patches.py"', gradle)
        self.assertIn("assets/gen.id", gradle)
        self.assertIn("tools/patches.py", read(REPO_ROOT / "android" / "gamelib_id.cmake"))


class WriteMonitorTests(unittest.TestCase):
    def test_watcher_targets_heap_offset_and_logs_startup(self) -> None:
        dispatch = read(DISPATCH)
        main = read(REPO_ROOT / "runtime" / "main.c")
        self.assertIn("#define TWATCH_HEAP_OFF 0x127878ull", dispatch)
        self.assertIn("HEAP_BASE + TWATCH_HEAP_OFF", dispatch)
        self.assertIn("watch_arm();", main)
        self.assertIn("[twatch] write monitor ACTIVE target=0x340127878", dispatch)
        for field in ("pc=", "sym=", "thread=", "tid=", "stack:"):
            self.assertIn(field, dispatch)

    def test_watcher_reopens_and_platform_checks_it_before_other_faults(self) -> None:
        dispatch = read(DISPATCH)
        self.assertIn("plat_protect(page, TWATCH_PAGE_SIZE, PLAT_PROT_RW)", dispatch)
        self.assertIn("plat_write_prepare(a, TWATCH_TARGET_LEN)", dispatch)
        android = read(ANDROID)
        self.assertIn("if (rt_fault_watch(fa, pc, uc)) return;", android)
        self.assertLess(android.index("if (rt_fault_watch(fa, pc, uc)) return;"), android.index("if (sig == SIGSEGV && wt_fault(fa)) return;"))

    def test_watcher_emulates_store_and_keeps_page_read_only(self) -> None:
        dispatch = read(DISPATCH)
        self.assertIn("static bool twatch_emulate_store(ucontext_t *uc, uint64_t pc, uint64_t fa)", dispatch)
        self.assertIn("pwrite(fd, buf, (size_t)size, off)", dispatch)
        self.assertIn("uc->uc_mcontext.pc = pc + 4;", dispatch)
        self.assertIn("bool emulated = uc && twatch_emulate_store(uc, pc, fa);", dispatch)

    def test_watcher_rearmed_after_set_heap_size_remap(self) -> None:
        kernel = read(KERNEL)
        block = kernel.split("case 0x01: {  // SetHeapSize", 1)[1].split("case 0x02:", 1)[0]
        self.assertLess(block.index("vk_heap_place(size);"), block.index("rt_watch_heap_changed();"))
        self.assertLess(block.index("rt_watch_heap_changed();"), block.index("watch_arm();"))


class TlsFreeAndGpuCopyDiagnosticsTests(unittest.TestCase):
    """Instrumentation d'observation : insertions free-list classe 46 et copies GPU/writeback."""

    def test_kernel_keeps_class46_free_ring_with_pre_write_snapshot(self) -> None:
        kernel = read(KERNEL)
        self.assertIn("#define TLS_FREE_RING 256", kernel)
        self.assertIn("#define TLS_FREE_SNAP 128", kernel)
        self.assertIn(
            "void rt_tls_free_pre(Cpu *c, const char *where, uint64_t block, uint64_t slot, uint32_t cls)",
            kernel,
        )
        pre = kernel[kernel.index("void rt_tls_free_pre("):kernel.index("void rt_gpu_copy_note(")]
        self.assertIn("if (cls != 46 || !c) return;", pre)
        self.assertIn("memcpy(r.before, (const void *)(uintptr_t)block, sizeof r.before);", pre)
        self.assertIn("r.before_ok = 1;", pre)
        self.assertIn("tls_free_ring[idx].block == block", pre)
        self.assertIn("r.duplicate = 1;", pre)
        self.assertIn("[tls-free] DOUBLE FREE class=46 block=", pre)
        self.assertIn("r.stack", pre)
        self.assertIn("r.frames", pre)

    def test_kernel_gpu_copy_ring_watch_and_suspect_report(self) -> None:
        kernel = read(KERNEL)
        self.assertIn("#define GPU_COPY_RING 4096", kernel)
        self.assertIn(
            "void rt_gpu_copy_note(const char *where, const char *what, uint64_t src, uint64_t src_len,",
            kernel,
        )
        note = kernel[kernel.index("void rt_gpu_copy_note("):kernel.index("static void tls_log_free_record(")]
        self.assertIn("tls_guest_range(src, src_len) || tls_guest_range(dst, dst_len)", note)
        self.assertIn("wlo = tls_watch_lo, whi = tls_watch_hi;", note)
        self.assertIn("hit_s = wlo < whi && tls_range_overlap(src, src_len, wlo, whi - wlo);", note)
        self.assertIn("hit_d = wlo < whi && tls_range_overlap(dst, dst_len, wlo, whi - wlo);", note)
        self.assertIn("[gpu-copy] live seq=", note)
        suspect = kernel[kernel.index("void rt_tls_write_watch(Cpu *c)"):kernel.index("static void tls_diag_reset(")]
        self.assertIn("const bool zone_ok = x8 >= GUEST_LO + 64 && x8 <= GUEST_HI - 128;", suspect)
        self.assertNotIn("x8 + 128 <= GUEST_HI", suspect)
        self.assertIn("char line[640];", suspect)
        self.assertIn("class=46 block_size=1792(0x700) record_size=112(0x70) records=16", suspect)
        self.assertIn("matches_0x369201700=%d", suspect)
        self.assertIn("tls_report_free_history(x8);", suspect)
        self.assertIn("tls_report_gpu_history(watch_lo, watch_hi);", suspect)
        self.assertIn("watch_lo = x8, watch_hi = x8 <= ~0ull - 224 ? x8 + 224 : ~0ull;", suspect)
        self.assertIn("[suspect] free-history x8=", kernel)
        self.assertIn("[gpu-copy] suspect-history watch=", kernel)

    def test_native_fixes_trace_all_four_insertion_sites_without_replacing_load(self) -> None:
        native = read(REPO_ROOT / "runtime" / "native.c")
        for where, slot in (("0xa0adf4", 21), ("0xa0b018", 20), ("0xa0b0a8", 20), ("0xa0b1a0", 21)):
            self.assertIn(
                f'rt_tls_free_pre(c, "{where}", c->x[19], c->x[{slot}], (uint32_t)c->x[8]);',
                native,
            )
        for addr, word, fn in (
            ("0x7000a0adf4", "0xf94002a8", "trace_tls_free_adf4_100"),
            ("0x7000a0b018", "0xf9400288", "trace_tls_free_b018_100"),
            ("0x7000a0b0a8", "0xf9400288", "trace_tls_free_b0a8_100"),
            ("0x7000a0b1a0", "0xf94002a8", "trace_tls_free_b1a0_100"),
        ):
            self.assertIn(f"{{100, {addr}, 0, {word}, {fn},", native)
            body = native[native.index(f"static int {fn}(Cpu *c)"):]
            self.assertIn("return 0;", body[:body.index("}")])

    def test_post_9f1c24_logs_guest_fields_free_ring_and_w0(self) -> None:
        kernel = read(KERNEL)
        self.assertIn("void rt_tls_9f1c24_post(Cpu *c)", kernel)
        post = kernel[kernel.index("void rt_tls_9f1c24_post("):kernel.index("static void tls_report_gpu_history(")]
        for field in ("c->x[19]", "0x88", "0x58", "freed[0]", "freed[1]", "(unsigned)c->x[0]",
                      "[tls-post] 9f1c24 w0=", "[x19+0x88]=", "[x19+0x58]="):
            self.assertIn(field, post)
        patches_py = read(REPO_ROOT / "tools" / "patches.py")
        self.assertIn("0x7000823f88: _tls_post_9f1c24", patches_py)
        self.assertIn('rt_tls_9f1c24_post(c);', patches_py)

    def test_cmdbuf_and_vulkan_copy_paths_note_guest_transfers(self) -> None:
        cmdbuf = read(REPO_ROOT / "runtime" / "nvn" / "cmdbuf.c")
        self.assertIn(
            'rt_gpu_copy_note("cmdbuf.c", "CopyBufferToBuffer", s.x[1], s.x[3], s.x[2], s.x[3]);',
            cmdbuf,
        )
        self.assertIn(
            'rt_gpu_copy_note("cmdbuf.c", "UpdateUniformBuffer", A(5), A(4), A(1) + A(3), A(4));',
            cmdbuf,
        )
        exec_c = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "exec.c")
        for what in (
            "vk_transient_copy",
            "cbwin_patch_rows",
            "gfast_prepare",
            "gfast_finish",
            "gcopy_retire",
            "gres_sync",
            "gres_get",
            "ga_load_copy",
            "cs_snap_prepare",
            "cs_snap_finish",
            "gsnap_prepare",
            "gcopy_prepare",
            "vc_flush_gpu",
            "vc_flush_copy",
            "index_expand8",
            "index_expand",
            "vertex_stream_copy",
            "CopyBufferToTexture",
            "CopyTextureToBuffer",
            "CopyTextureToTexture",
            "wb_apply_row",
            "wb_apply_swizzle",
            "UpdateUniformBuffer",
            "CopyBufferToBuffer",
        ):
            self.assertIn(f'"exec.c", "{what}"', exec_c)
        textures = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "textures.c")
        self.assertIn('rt_gpu_copy_note("textures.c", "upload_texture", t->addr, total, 0, 0);', textures)
        self.assertIn(
            'rt_gpu_copy_note("textures.c", "bc_shadow_fill", t->addr, tegra_total_size(&t->layout), 0, 0);',
            textures,
        )


class AudioCaptureTests(unittest.TestCase):
    def test_postmix_capture_is_attached_on_both_outputs(self) -> None:
        audio = read(AUDIO)
        self.assertIn("SDL_SetAudioPostmixCallback(dev, audio_wav_postmix, stream)", audio)
        self.assertEqual(audio.count("audio_wav_attach("), 3)  # definition + audren + audout
        self.assertGreaterEqual(audio.count("audio_wav_detach("), 3)  # definition + audout_free + audio_stop
        self.assertLess(audio.index("audio_wav_attach(r->stream)"), audio.index("SDL_ResumeAudioStreamDevice(r->stream)"))
        self.assertIn("audio_wav_stop_all();", audio)

    def test_wav_header_is_float_and_uses_actual_device_spec(self) -> None:
        audio = read(AUDIO)
        self.assertIn("3u | (channels << 16)", audio)
        self.assertIn("align | (32u << 16)", audio)
        self.assertIn("g_wav.rate = (uint32_t)spec->freq", audio)
        self.assertIn("g_wav.channels = (uint32_t)spec->channels", audio)
        self.assertIn(
            "g_wav.bytes += audio_write_all(g_wav.file, (const char *)buffer + (size_t)(skip * 4u), (size_t)size);",
            audio,
        )
        self.assertIn("g_wav.max_bytes = (uint64_t)g_wav.rate * 20u * frame", audio)


class AndroidGameLibStorageTests(unittest.TestCase):
    def test_android_candidates_only_return_internal_copy(self) -> None:
        src = read(REPO_ROOT / "runtime" / "gamelib.c")
        cand = src[src.index("static int candidates("):src.index("bool gamelib_present(")]
        android = cand[cand.index("#ifdef __ANDROID__"):cand.index("#else")]
        self.assertIn("internal_game_lib(game_dir, lib, sizeof lib)", android)
        self.assertIn("sync_from_game_dir(game_dir, lib)", android)
        self.assertIn("snprintf(out[n++], 1100, \"%s\", lib)", android)
        self.assertNotIn("game_dir, GAMELIB_NAME", android)
        self.assertNotIn("rt_resource(GAMELIB_NAME", android)

    def test_android_sync_copies_library_and_id_pair_when_different(self) -> None:
        src = read(REPO_ROOT / "runtime" / "gamelib.c")
        sync = src[src.index("static void sync_from_game_dir("):src.index("static int candidates(")]
        self.assertIn("same_contents(src, lib) && same_contents(sid, did)", sync)
        self.assertIn("copy_pair(src, lib)", sync)
        pair = src[src.index("static bool copy_pair("):src.index("static void sync_from_game_dir(")]
        self.assertIn("\"%s.id\", src", pair)
        self.assertIn("\"%s.id\", dst", pair)
        self.assertIn("copy_temp(src, stmp) && copy_temp(sid, dtmp)", pair)
        self.assertIn("rename(stmp, dst) == 0 && rename(dtmp, did) == 0", pair)

    def test_old_game_dir_copy_does_not_replace_fresh_internal_library(self) -> None:
        """Ancienne copie dans game_dir (ancien .id ou ancien id embarqué), bibliothèque interne neuve.

        sync_from_game_dir() ne doit copier la source que si son .id ET son id embarqué sont
        ceux attendus ; sinon elle l'ignore (sans toucher la copie interne) et journalise son chemin.
        Le chemin que game_dir désigne est journalisé.
        """
        src = read(REPO_ROOT / "runtime" / "gamelib.c")
        sync = src[src.index("static void sync_from_game_dir("):src.index("static int candidates(")]
        self.assertIn('LOG("[gamelib] game_dir library: %s\\n", src);', sync)
        self.assertIn('LOG("[gamelib] ignoring %s:', sync)
        self.assertIn("bool id_file_ok = id_matches(src, game_dir);", sync)
        self.assertIn("bool embedded_ok = gamelib_file_has_id(src, GAMELIB_ID, found, sizeof found);", sync)
        self.assertIn("if (!id_file_ok || !embedded_ok)", sync)
        # Le refus (retour) intervient AVANT la comparaison/copie vers la bibliothèque interne.
        guard = sync.index("if (!id_file_ok || !embedded_ok)")
        self.assertLess(guard, sync.index("same_contents(src, lib) && same_contents(sid, did)"))
        self.assertLess(guard, sync.index("copy_pair(src, lib)"))
        self.assertIn("return;", sync[guard:sync.index("if (same_contents(src, lib)")])


class ExportTwatchTests(unittest.TestCase):
    def test_export_matches_tags_after_timestamp_prefix(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("private fun logTagLine(line: String): String {", main)
        self.assertIn("if (t.length > 13 && t[2] == ':' && t[5] == ':' && t[8] == '.' && t[12] == ' ') return t.substring(13)", main)
        self.assertIn("val tag = logTagLine(line)", main)

    def test_export_keeps_twatch_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val twatchLines = mutableListOf<String>()", main)
        self.assertIn('if (tag.startsWith("[twatch]")) twatchLines.add(line)', main)
        self.assertIn("writer.write(\"\\n===== TWATCH =====\\n\")", main)

    def test_export_keeps_fs_open_failure_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val fsOpenLines = mutableListOf<String>()", main)
        self.assertIn('if (tag.startsWith("[fs-open]")) fsOpenLines.add(line)', main)
        self.assertIn('writer.write("\\n===== FS OPEN =====\\n")', main)
        self.assertIn("for (l in fsOpenLines) writer.write(l + \"\\n\")", main)

    def test_export_keeps_movie_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val movieLines = mutableListOf<String>()", main)
        self.assertIn('if (tag.startsWith("[movie]")) movieLines.add(line)', main)
        self.assertIn('writer.write("\\n===== MOVIE =====\\n")', main)
        self.assertIn("for (l in movieLines) writer.write(l + \"\\n\")", main)


class MovieStubContractTests(unittest.TestCase):
    """Stub movie:: 2017 pour le main 1.2 : EOS propre et événements dans l'ordre attendu."""

    IMPORTS = (
        "_ZN5movie12SetAllocatorEPFPvmmS0_EPFvS0_S0_EPFS0_S0_mS0_ES0_",
        "_ZN5movie33CreateVp8DecoderConfigurationDataEiiiPNS_9MediaDataE",
        "_ZN5movie33CreateVp9DecoderConfigurationDataEiiiPNS_9MediaDataE",
        "_ZN5movie34CreateH264DecoderConfigurationDataEPKhmS1_mPNS_9MediaDataE",
        "_ZN5movie6Buffer4BaseEv",
        "_ZN5movie6Buffer4SizeEv",
        "_ZN5movie6Buffer6OffsetEv",
        "_ZN5movie6Buffer8CapacityEv",
        "_ZN5movie6BufferC1Ev",
        "_ZN5movie6BufferD1Ev",
        "_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatE",
        "_ZN5movie9ExtractorC1ENS_13ContainerTypeE",
        "_ZN5movie9MediaData5ClearEv",
        "_ZN5movie9MediaDataC1Ev",
        "_ZN5movie9MediaDataD1Ev",
        "_ZNK5movie9MediaData10FindStringEPKcPS2_",
        "_ZNK5movie9MediaData8FindRectEPKcPiS3_S3_S3_",
        "_ZNK5movie9MediaData9FindInt32EPKcPi",
        "_ZN5movie6Buffer18SetDataAndCapacityEPvm",
        "_ZN5movie6Buffer8SetRangeEii",
        "_ZN5movie37GetH264NalUnitStartPositionAndNalSizeEPPhPmS1_S2_",
        "_ZN5movie37GetH264PropertiresFromSeqParamSetDataEPKhmPiS2_Pd",
    )

    def test_movie_stub_compiled_without_ffmpeg(self) -> None:
        cmake = read(REPO_ROOT / "runtime" / "CMakeLists.txt")
        hle = cmake[cmake.index("set(RT_HLE_C"):]
        hle = hle[:hle.index(")")]
        self.assertIn("${R}/runtime/hle/movie_stub.c", hle)
        self.assertNotIn("runtime/hle/movie.c", hle)
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        self.assertNotIn("#include <libav", src)
        self.assertNotIn("avformat_", src)

    def test_movie_stub_covers_all_1_2_movie_imports(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        self.assertEqual(len(self.IMPORTS), 22)
        for sym in self.IMPORTS:
            self.assertIn(f'HLE_FUNC("{sym}"', src)

    def test_vtables_have_extractor_16_and_decoder_19_slots(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        self.assertIn("HostFn f[16]", src)
        self.assertIn("HostFn f[19]", src)
        self.assertIn("ex_set_path, ex_set_mem, ex_track_count, ex_track_config,", src)
        self.assertIn("ex_select_track, stub_zero_slot, ex_seek, ex_sample_track, ex_read, ex_advance,", src)
        self.assertIn(
            "dec_configure, dec_register_events, dec_get_output_format,",
            src,
        )
        self.assertIn("dec_start, dec_stop, stub_zero_slot, stub_zero_slot, dec_acquire_input,", src)
        self.assertIn("dec_acquire_output, dec_get_output_buffer,", src)
        self.assertIn("dec_get_output_buffer_size, dec_release_output, stub_zero_slot, stub_zero_slot,", src)
        self.assertIn("dec_get_output_buffer_format};", src)

    def test_eos_contract_and_event_order(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        self.assertIn("#define MOVIE_EOS 4u", src)
        # One synthetic video track, Read fails -> the game sets flags=4 (EOS).
        self.assertIn('md_set_str(m, "mime", "video/avc")', src)
        self.assertIn("c->x[0] = 1;", src)
        self.assertIn("flags & MOVIE_EOS", src)
        # Video: Start signals event 2 only; event 0 is deferred to GetOutputFormat (called by
        # the event 2 handler before it allocates the NVN textures).
        start = src[src.index("static void dec_start("):src.index("static void dec_stop(")]
        self.assertIn("d->ev0_signaled = !video;", start)
        self.assertIn("ev0 = video ? 0 : d->events[0];", start)
        self.assertIn("ev2 = video ? d->events[2] : 0;", start)
        fmt = src[src.index("static void dec_get_output_format("):src.index("static void dec_get_output_buffer_format(")]
        self.assertIn("if (d && d->video && d->started && !d->stopped && !d->ev0_signaled)", fmt)
        self.assertIn("if (ev0) signal_event(c, ev0);", fmt)
        self.assertIn('md_set_rect(m, "crop", 0, 0, d->width - 1, d->height - 1);', src)
        # Event 3 (error) is never signalled; event 0 is not re-signalled after EOS.
        self.assertNotIn("events[3]", src.replace("sizeof d->events", ""))
        send = src[src.index("static void dec_send_input("):src.index("static void dec_acquire_output(")]
        self.assertIn("!d->eos_queued && !d->out_delivered", send)
        self.assertNotIn("events[0]", send)
        self.assertIn("signal_event(c, ev1);", send)

    def test_stop_clears_events_and_decoder_stays_allocated_until_reset(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        stop = src[src.index("static void dec_stop("):src.index("static void dec_acquire_input(")]
        self.assertIn("d->stopped = true;", stop)
        self.assertIn("clear_event(c, ev[i]);", stop)
        dtor = src[src.index("static void dec_dtor("):src.index("static void dec_configure(")]
        self.assertIn("d stays allocated until the reboot", dtor)
        self.assertNotIn("free(d);", dtor)
        reset = src[src.index("RT_ON_RESET(movie_stub_reset)"):]
        self.assertIn("free(d);", reset)
        self.assertIn("g_decoders = NULL;", reset)

    def test_movie_logs_are_bounded_and_prefixed(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "movie_stub.c")
        self.assertIn('"[movie] ', src)
        self.assertIn("static int g_log_budget = 16;", src)
        self.assertIn("__atomic_load_n(&g_log_budget, __ATOMIC_RELAXED)", src)
        self.assertIn("__atomic_fetch_sub(&g_log_budget, 1, __ATOMIC_RELAXED)", src)
        self.assertIn("__atomic_store_n(&g_log_budget, 16, __ATOMIC_RELAXED);", src)


class FsOpenFileDiagnosticsTests(unittest.TestCase):
    def test_openfile_wrapper_is_compiled_and_forwards_to_sdk(self) -> None:
        cmake = read(REPO_ROOT / "runtime" / "CMakeLists.txt")
        hle = cmake[cmake.index("set(RT_HLE_C"):]
        hle = hle[:hle.index(")")]
        self.assertIn("${R}/runtime/hle/fs_open.c", hle)
        self.assertNotIn("runtime/hle/movie.c", hle)
        src = read(REPO_ROOT / "runtime" / "hle" / "fs_open.c")
        self.assertIn(
            'HLE_FUNC("_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci", fs_open_file_log)',
            src,
        )
        self.assertIn('guest_call(c, guest_sym("_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci"));', src)
        # Logue seulement apres l'implementation SDK, sans remplacer son Result.
        self.assertLess(src.index("guest_call(c, guest_sym("), src.index('"[fs-open] sdk requested='))
        self.assertIn("if (result == 0) return;", src)
        for field in ('requested=\\"%s\\"', "mode=%u", 'android=\\"%s\\"', "result=%#x", "g_romfs_link"):
            self.assertIn(field, src)

    def test_loader_routes_defined_and_imported_openfile_through_wrapper(self) -> None:
        loader = read(REPO_ROOT / "runtime" / "loader.c")
        self.assertIn(
            '"_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci",       // runtime/hle/fs_open.c',
            loader,
        )

    def test_host_filesystem_openfile_failure_logs_all_fields(self) -> None:
        src = read(REPO_ROOT / "runtime" / "services" / "fs.c")
        block = src[src.index("case 8: {  // OpenFile(mode)"):src.index("case 9: {  // OpenDirectory(mode)")]
        for field in (
            "in_path(req, 0)",
            "mode",
            "p",
            "errno",
            "result=%#x",
            "[fs-open] host requested=",
            "resp->result = res;",
        ):
            self.assertIn(field, block)
        self.assertLess(block.index("if (fd < 0)"), block.index("[fs-open] host requested="))


class AudioTapDiagnosticsTests(unittest.TestCase):
    def test_audio_tap_sources_are_compiled_and_bounded(self) -> None:
        cmake = read(REPO_ROOT / "runtime" / "CMakeLists.txt")
        self.assertIn("${R}/runtime/audio_tap.c", cmake)
        self.assertIn("${R}/runtime/frame_diag.c", cmake)
        tap = read(REPO_ROOT / "runtime" / "audio_tap.c")
        self.assertIn("#define AUDIO_TAP_MAX_OPUS 8", tap)
        self.assertIn("#define AUDIO_TAP_CAPTURE_OPUS 4", tap)
        self.assertIn("#define AUDIO_TAP_MAX_DECODERS 32", tap)
        self.assertIn("#define AUDIO_TAP_MAX_VOICES 8", tap)
        self.assertIn("#define AUDIO_TAP_VOICE_LOG_LIMIT 4096u", tap)
        self.assertIn("#define AUDIO_TAP_VOICE_STARVE_LIMIT 512u", tap)
        self.assertIn("#define AUDIO_TAP_CAP_SECONDS 20ull", tap)
        self.assertIn("LARECOMP_AUDIO_TAPS", tap)
        self.assertIn("LARECOMP_AUDIO_TAPS_DIR", tap)
        self.assertIn("[audio-tap]", tap)
        self.assertIn("runs480", tap)
        self.assertIn("periodic1920", tap)
        self.assertIn("align240", tap)
        self.assertIn("raylegends-audio-voice-%u-%u", tap)
        self.assertIn("(uint64_t)rate * 4ull * AUDIO_TAP_CAP_SECONDS", tap)
        self.assertIn("[audio-tap] voice=%u", tap)
        self.assertIn("further starvation frames suppressed", tap)
        self.assertIn("per-frame logs suppressed", tap)
        header = read(REPO_ROOT / "runtime" / "audio_tap.h")
        self.assertIn("typedef struct {", header)
        self.assertIn("} AudioTapVoiceInfo;", header)
        self.assertIn("void audio_tap_voice_capture(", header)
        self.assertIn("void audio_tap_voice_log(const AudioTapVoiceInfo *v);", header)

    def test_audio_voice_hooks_and_smooth_render_cadence(self) -> None:
        audio = read(AUDIO)
        render = audio[audio.index("static void render_frame("):audio.index("// Waiting for the device's stream")]
        self.assertIn("bool tap_voice = audio_tap_on();", render)
        self.assertIn("audio_tap_voice_capture(vi, (uint32_t)c, smp, N, r->sample_rate);", render)
        self.assertIn("audio_tap_voice_log(&diag_voice);", render)
        self.assertIn("if (!play || v->wb_count == 0 || v->drop) continue;", render)
        self.assertLess(render.index("if (!play || v->wb_count == 0 || v->drop) continue;"), render.index("audio_tap_voice_log(&diag_voice);"))
        self.assertLess(render.index("audio_tap_voice_capture("), render.index("static int solo = -2;"))
        self.assertIn("uint32_t diag_updates, diag_new, diag_flush_req;", audio)
        self.assertIn("v->diag_updates++;", audio)
        self.assertIn("v->diag_new++;", audio)
        self.assertIn("v->diag_flush_req += p[345 + s];", audio)
        tick = audio[audio.index("static void *renderer_tick("):audio.index("// A voice's parameters")]
        for token in (
            "uint64_t period_ns = r->sample_rate ? (uint64_t)N * 1000000000ull / r->sample_rate : 5000000ull;",
            "AudioPace pace;",
            "audio_pace_init(&pace, period_ns);",
            "bool primed = false;",
            "if (primed)",
            "if (!drain.stalled && pace.next)",
            "audio_pace_owed(&pace, t)",
            "audio_pace_resync(&pace, t)",
            'drain_wait(&drain, r->stream, target, period_ns, frame_bytes, &r->quit, "audren");',
            "if (SDL_GetAudioStreamQueued(r->stream) >= target)",
            "audio_pace_start(&pace, mono_ns());",
            "audio_pace_advance(&pace);",
        ):
            self.assertIn(token, tick)
        self.assertLess(tick.index("if (!primed) {"), tick.index("primed = true;"))
        self.assertLess(tick.index("if (!drain.stalled && pace.next)"), tick.index("drain_wait(&drain, r->stream, target, period_ns"))
        self.assertIn("SDL_PutAudioStreamData(r->stream, out, frame_bytes);", tick)

    def test_audio_tap_hooks_cover_opus_mix_and_postmix(self) -> None:
        opus = read(REPO_ROOT / "runtime" / "hle" / "opus.c")
        audio = read(AUDIO)
        self.assertIn('#include "../audio_tap.h"', opus)
        self.assertIn("audio_tap_opus_register(self, (uint32_t)sr, (uint32_t)ch);", opus)
        self.assertIn("audio_tap_opus(self, (const void *)(uintptr_t)pcm, samples, cap);", opus)
        self.assertLess(opus.index("audio_tap_opus_register("), opus.index("DecodeInterleaved"))
        self.assertIn('#include "../audio_tap.h"', audio)
        self.assertIn("audio_tap_mix(out, N, r->sample_rate, 2);", audio)
        self.assertLess(audio.index("audio_tap_mix(out, N, r->sample_rate, 2);"), audio.index("SDL_PutAudioStreamData(r->stream, out, frame_bytes);"))
        self.assertIn("audio_tap_postmix(buffer, frames, (uint32_t)spec->freq, (uint32_t)spec->channels);", audio)
        attach = audio[audio.index("static void audio_wav_attach("):audio.index("static void audio_wav_detach(")]
        self.assertIn("if ((!wav && !audio_tap_on()) || !stream) return;", attach)
        self.assertIn("audio_tap_on()", attach)


class FrameDiagTests(unittest.TestCase):
    def test_frame_diag_is_bounded_and_logs_slow_frames(self) -> None:
        diag = read(REPO_ROOT / "runtime" / "frame_diag.c")
        self.assertIn("#define FRAME_DIAG_HITCH_THRESHOLD_NS 25000000ull", diag)
        self.assertIn("#define FRAME_DIAG_HITCH_LIMIT 512u", diag)
        self.assertIn('LOG("[hitch]', diag)
        self.assertIn("further frames over 25 ms suppressed", diag)
        self.assertIn("char line[768]", diag)
        for cause in (
            "gpu",
            "shader",
            "file",
            "texture",
            "game-cpu",
            "render-cpu",
            "game-blocked",
            "wait-game",
            "wait-render",
            "cadence",
        ):
            self.assertIn(f'"{cause}"', diag)

    def test_frame_diag_periodic_summary_and_export(self) -> None:
        header = read(REPO_ROOT / "runtime" / "frame_diag.h")
        diag = read(REPO_ROOT / "runtime" / "frame_diag.c")
        for token in (
            "#define FRAME_DIAG_SUMMARY_WINDOW_NS 2000000000ull",
            "#define FRAME_DIAG_SUMMARY_LIMIT 1800u",
            "void frame_diag_frame(uint64_t frame, uint64_t period_ns, uint64_t game_ns, uint64_t render_ns,",
            "\"[frame] f=%llu win=%.2fs n=%u fps=%.1f per p50=%.1f",
            "work game=%.1f/%.1f render=%.1f/%.1f gpu=%.1f/%.1f blocked=%.1f",
            "wait[game=%.1f render=%.1f fence=%.1f present=%.1f acq=%.1f mutex=%.1f pace=%.1f] %s",
            "blk[sync=%.1f(%u) mutex=%.1f(%u) cond=%.1f(%u) arb=%.1f(%u) sleep=%.1f(%u) core=%.1f(%u) host=%.1f(%u) grid=%.1f(%u)]",
            "phase=%s game_thread=%s dev %s",
            "plat_device_stats(&ds);",
            "kernel_game_activity(act, sizeof act);",
            "if (now - g_win.start_ns >= FRAME_DIAG_SUMMARY_WINDOW_NS)",
        ):
            self.assertIn(token, diag)
        self.assertIn("frame_diag_frame(", header)
        ex = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "exec.c")
        self.assertIn("frame_diag_frame(diag_frame, p, p > wt ? p - wt : 0, diag_render_ns, diag_gpu_ns, wt,", ex)
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        for token in (
            "val frameLines = mutableListOf<String>()",
            'if (tag.startsWith("[frame]")) {',
            "if (frameLines.size > 400) frameLines.removeAt(0)",
            'writer.write("\\n===== FRAME =====\\n")',
            'for (l in frameLines) writer.write(l + "\\n")',
        ):
            self.assertIn(token, main)
        game = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "GameActivity.java")
        for token in (
            "private static native void nativeDeviceStats(float battTempC, float battPct, float watts,",
            "startDeviceStatsReporter();",
            "private static void reportDeviceStats()",
            "BatteryManager.EXTRA_TEMPERATURE",
            "BatteryManager.BATTERY_PROPERTY_CURRENT_NOW",
            "Intent.ACTION_BATTERY_CHANGED",
            "PowerManager",
            "getCurrentThermalStatus()",
            "getThermalHeadroom(10)",
            "nativeDeviceStats(battTempC, battPct, watts, thermal, headroom, plugged);",
            "display.getSupportedModes()",
        ):
            self.assertIn(token, game)

    def test_frame_diag_hooks_cover_file_shader_texture_gpu_and_cadence(self) -> None:
        fs = read(REPO_ROOT / "runtime" / "services" / "fs.c")
        self.assertIn('#include "../frame_diag.h"', fs)
        self.assertGreaterEqual(fs.count("frame_diag_file(plat_now_ns() - diag_read_t);"), 2)
        ex = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "exec.c")
        self.assertIn('#include "../../frame_diag.h"', ex)
        self.assertIn("frame_diag_shader_wait(dt);", ex)
        self.assertGreaterEqual(ex.count("frame_diag_shader_build(plat_now_ns()"), 6)
        self.assertIn("FrameDiagCounters diag_c = frame_diag_take();", ex)
        pace = ex[ex.index("void vk_pace_frame(void)"):]
        hitch = pace.index("frame_diag_hitch(diag_frame")
        early = pace.index("if (first || p > 100000000ull) return;")
        self.assertLess(hitch, early)
        tex = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "textures.c")
        self.assertIn('#include "../../frame_diag.h"', tex)
        self.assertIn("frame_diag_texture_decode(elapsed);", tex)
        self.assertIn("frame_diag_texture_decode(decode_ns);", tex)
        self.assertIn("frame_diag_texture_upload(SDL_GetTicksNS() - diag_upload_start);", tex)
        dev = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "device.c")
        self.assertIn("uint64_t vk_display_vsync_ns(void)", dev)
        self.assertIn("__atomic_load_n(&vs_period, __ATOMIC_RELAXED)", dev)

    def test_frame_diag_wait_counters_and_render_cpu_suffix(self) -> None:
        header = read(REPO_ROOT / "runtime" / "frame_diag.h")
        for name in (
            "FRAME_DIAG_WAIT_FENCE",
            "FRAME_DIAG_WAIT_PRESENT",
            "FRAME_DIAG_WAIT_ACQUIRE",
            "FRAME_DIAG_WAIT_MUTEX",
            "FRAME_DIAG_WAIT_GAME",
            "FRAME_DIAG_WAIT_RENDER",
            "FRAME_DIAG_WAIT_PACE",
            "FRAME_DIAG_WAIT_COUNT",
        ):
            self.assertIn(name, header)
        self.assertIn("uint64_t wait_ns[FRAME_DIAG_WAIT_COUNT];", header)
        self.assertIn("uint32_t wait_n[FRAME_DIAG_WAIT_COUNT];", header)
        self.assertIn("void frame_diag_wait(FrameDiagWait kind, uint64_t ns);", header)
        diag = read(REPO_ROOT / "runtime" / "frame_diag.c")
        self.assertIn("void frame_diag_wait(FrameDiagWait kind, uint64_t ns)", diag)
        self.assertIn("atomic_exchange_explicit(&g_wait_ns[i], 0, memory_order_relaxed)", diag)
        self.assertIn("atomic_exchange_explicit(&g_wait_n[i], 0, memory_order_relaxed)", diag)
        self.assertIn("c->wait_ns[FRAME_DIAG_WAIT_RENDER] >= 2000000ull", diag)
        self.assertIn(
            '" wait[fence=%.1f(%u) present=%.1f(%u) acq=%.1f(%u) mutex=%.1f(%u) game=%.1f(%u) render=%.1f(%u) pace=%.1f(%u)]"',
            diag,
        )
        self.assertIn("cause, wait_suffix);", diag)
        ex = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "exec.c")
        self.assertIn("frame_diag_wait(FRAME_DIAG_WAIT_FENCE", ex)
        self.assertIn("frame_diag_wait(FRAME_DIAG_WAIT_PACE", ex)
        self.assertIn("frame_diag_wait(FRAME_DIAG_WAIT_MUTEX", ex)
        self.assertGreaterEqual(ex.count("diag_mutex_lock_exec(&seq_lock);"), 3)
        self.assertGreaterEqual(ex.count("diag_mutex_lock_exec(&cq_lock);"), 3)
        dev = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "device.c")
        self.assertIn('#include "../../frame_diag.h"', dev)
        self.assertGreaterEqual(dev.count("frame_diag_wait(FRAME_DIAG_WAIT_ACQUIRE"), 2)
        self.assertGreaterEqual(dev.count("frame_diag_wait(FRAME_DIAG_WAIT_PRESENT"), 4)
        self.assertIn("frame_diag_wait(FRAME_DIAG_WAIT_MUTEX", dev)
        async_c = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "async.c")
        self.assertIn('#include "../../frame_diag.h"', async_c)
        self.assertEqual(async_c.count("frame_diag_wait(FRAME_DIAG_WAIT_GAME"), 1)
        self.assertGreaterEqual(async_c.count("frame_diag_wait(FRAME_DIAG_WAIT_RENDER"), 3)


class AudioTapExportTests(unittest.TestCase):
    def test_settings_enable_audio_taps_directory(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        fn = main[main.index("private fun applyAudioExportEnv()"):main.index("// -------------------------------------------------------------- Divers")]
        self.assertIn('File(dir, "raylegends-audio-taps")', fn)
        self.assertIn("if (!taps.isDirectory) taps.mkdirs()", fn)
        self.assertIn('Os.setenv("LARECOMP_AUDIO_TAPS", "1", true)', fn)
        self.assertIn('Os.setenv("LARECOMP_AUDIO_TAPS_DIR", taps.absolutePath, true)', fn)

    def test_export_keeps_audio_tap_and_hitch_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val audioTapLines = mutableListOf<String>()", main)
        self.assertIn('if (tag.startsWith("[audio-tap]")) audioTapLines.add(line)', main)
        self.assertIn('writer.write("\\n===== AUDIO TAP =====\\n")', main)
        self.assertIn("for (l in audioTapLines) writer.write(l + \"\\n\")", main)
        self.assertIn("val hitchLines = mutableListOf<String>()", main)
        self.assertIn('if (tag.startsWith("[hitch]")) hitchLines.add(line)', main)
        self.assertIn('writer.write("\\n===== HITCH =====\\n")', main)
        self.assertIn("for (l in hitchLines) writer.write(l + \"\\n\")", main)


class GameThreadActivityTests(unittest.TestCase):
    """Point 3 : le thread jeu est décrit quand le rendu attend "game" > 25 ms."""

    def test_kernel_tracks_wait_and_file_activity(self) -> None:
        kh = read(REPO_ROOT / "runtime" / "kernel.h")
        for token in (
            "uint64_t wait_since;",
            "const char *file_path;",
            "void kernel_game_activity(char *buf, size_t size);",
            "void kernel_file_begin(const char *path, uint32_t op);",
            "void kernel_file_end(void);",
        ):
            self.assertIn(token, kh)
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        for token in (
            "g_game_thread = t;",
            "t->wait_since = plat_now_ns();",
            "t->wait_since = 0;",
            "void kernel_game_activity(char *buf, size_t size) {",
            "if (g_game_thread->file_path) { act = \"fichier\"; path = g_game_thread->file_path; }",
            '"svc #%u x0=%llx x1=%llx lr=%llx"',
            "void kernel_file_begin(const char *path, uint32_t op) {",
            "void kernel_file_end(void) {",
        ):
            self.assertIn(token, kc)

    def test_file_read_write_report_their_path(self) -> None:
        fs = read(REPO_ROOT / "runtime" / "services" / "fs.c")
        self.assertIn("kernel_file_begin(f->path, 1);  // 1: read", fs)
        self.assertIn("kernel_file_end();", fs)
        self.assertIn("kernel_file_begin(f->path, 2);  // 2: write", fs)
        self.assertIn("kernel_file_end();", fs)

    def test_frame_diag_game_wait_logs_the_game_thread_activity(self) -> None:
        fh = read(REPO_ROOT / "runtime" / "frame_diag.h")
        self.assertIn("void frame_diag_game_wait(uint64_t wait_ns);", fh)
        kh = read(REPO_ROOT / "runtime" / "kernel.h")
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        fc = read(REPO_ROOT / "runtime" / "frame_diag.c")
        for token in (
            "void frame_diag_game_wait(uint64_t wait_ns) {",
            "if (wait_ns <= FRAME_DIAG_HITCH_THRESHOLD_NS) return;",
            "kernel_game_activity(act, sizeof act);",
            "kernel_game_last_block(last, sizeof last);",
            '"[hitch] game wait %.1f ms: the game thread is %s; last block %s"',
        ):
            self.assertIn(token, fc)
        for token in (
            "void kernel_game_last_block(char *buf, size_t size);",
            "void kernel_game_block_note(int kind, uint64_t ns);",
        ):
            self.assertIn(token, kh)
        for token in (
            "static void game_block_note(FrameDiagBlock kind, uint64_t ns) {",
            "void kernel_game_last_block(char *buf, size_t size) {",
            "void kernel_game_block_note(int kind, uint64_t ns) {",
            "game_block_note(bk, dt);",
            "game_block_note(FRAME_DIAG_BLOCK_CORE0, w);",
            "game_block_note(FRAME_DIAG_BLOCK_HOST, w);",
            "game_block_note(FRAME_DIAG_BLOCK_SLEEP, slept);",
        ):
            self.assertIn(token, kc)
        async_c = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "async.c")
        self.assertIn("frame_diag_game_wait(diag_wait_ns);", async_c)

    def test_blocked_time_is_attributed_by_source(self) -> None:
        header = read(REPO_ROOT / "runtime" / "frame_diag.h")
        for token in (
            "FRAME_DIAG_BLOCK_KWAIT_SYNC",
            "FRAME_DIAG_BLOCK_KWAIT_MUTEX",
            "FRAME_DIAG_BLOCK_KWAIT_CONDVAR",
            "FRAME_DIAG_BLOCK_KWAIT_ARBITER",
            "FRAME_DIAG_BLOCK_SLEEP",
            "FRAME_DIAG_BLOCK_CORE0",
            "FRAME_DIAG_BLOCK_HOST",
            "FRAME_DIAG_BLOCK_GRID",
            "FRAME_DIAG_BLOCK_COUNT",
            "uint64_t blocked_ns[FRAME_DIAG_BLOCK_COUNT];",
            "uint32_t blocked_n[FRAME_DIAG_BLOCK_COUNT];",
            "void frame_diag_block(FrameDiagBlock kind, uint64_t ns);",
        ):
            self.assertIn(token, header)
        fc = read(REPO_ROOT / "runtime" / "frame_diag.c")
        for token in (
            "static __thread uint64_t tl_blocked_ns[FRAME_DIAG_BLOCK_COUNT];",
            "void frame_diag_block(FrameDiagBlock kind, uint64_t ns) {",
            "c.blocked_ns[i] = tl_blocked_ns[i];",
            "tl_blocked_ns[i] = 0;",
            "d->blocked_ns[i] += s->blocked_ns[i];",
            "static void blk_suffix(const FrameDiagCounters *c, char *out, size_t size) {",
            "blk_suffix(c, blk, sizeof blk);",
        ):
            self.assertIn(token, fc)
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        self.assertIn('#include "frame_diag.h"', kc)
        for token in (
            "frame_diag_block(bk, dt);",
            "frame_diag_block(FRAME_DIAG_BLOCK_CORE0, w);",
            "frame_diag_block(FRAME_DIAG_BLOCK_HOST, w);",
            "frame_diag_block(FRAME_DIAG_BLOCK_SLEEP, dt);",
        ):
            self.assertIn(token, kc)
        obj = read(REPO_ROOT / "runtime" / "nvn" / "objects.c")
        self.assertIn('#include "../frame_diag.h"', obj)
        self.assertGreaterEqual(obj.count("frame_diag_block(FRAME_DIAG_BLOCK_GRID,"), 2)
        self.assertGreaterEqual(obj.count("kernel_game_block_note(FRAME_DIAG_BLOCK_GRID,"), 2)


class WaitDiagInstrumentationTests(unittest.TestCase):
    """Diagnostic d'attente : événements dynamiques, hooks push/pop, export v2 complet."""

    def test_frame_number_is_exposed_to_wait_events(self) -> None:
        fh = read(REPO_ROOT / "runtime" / "frame_diag.h")
        for token in (
            "void frame_diag_set_frame(uint64_t frame);",
            "uint64_t frame_diag_current_frame(void);",
        ):
            self.assertIn(token, fh)
        fc = read(REPO_ROOT / "runtime" / "frame_diag.c")
        for token in (
            "static _Atomic uint64_t g_current_frame;",
            "void frame_diag_set_frame(uint64_t frame) {",
            "atomic_store_explicit(&g_current_frame, frame, memory_order_relaxed);",
            "uint64_t frame_diag_current_frame(void) {",
            "return atomic_load_explicit(&g_current_frame, memory_order_relaxed);",
        ):
            self.assertIn(token, fc)
        ex = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "exec.c")
        self.assertIn("frame_diag_set_frame(diag_frame + 1);", ex)
        self.assertLess(ex.index("frame_diag_set_frame(diag_frame + 1);"), ex.index("frame_diag_hitch(diag_frame,"))

    def test_frame_diag_finalizes_wait_diag_for_normal_frames_and_all_hitches(self) -> None:
        fc = read(REPO_ROOT / "runtime" / "frame_diag.c")
        self.assertIn("kernel_wait_diag_frame(frame, period_ns);", fc)
        # Every hitch > 50 ms reaches WAITDIAG even after the 25 ms [hitch] log limit.
        hitch = fc[fc.index("void frame_diag_hitch("):fc.index("// ---------------------------------------------------------------- periodic summary")]
        self.assertIn("if (period_ns > 50000000ull) kernel_wait_diag_dump(frame, period_ns, cause);", hitch)
        self.assertLess(hitch.index("kernel_wait_diag_dump(frame, period_ns, cause);"),
                        hitch.index("if (n >= FRAME_DIAG_HITCH_LIMIT) {"))

    def test_wait_events_carry_thread_game_flag_and_frame(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        for token in (
            "uint64_t tid;",
            "uint64_t frame;",
            "uint32_t game;",
            "static WaitDiagContext wait_diag_context(void) {",
            "c.tid = t_cur->id;",
            "c.game = t_cur == g_game_thread;",
            "c.frame = frame_diag_current_frame();",
            "e->tid = ctx->tid;",
            "e->frame = ctx->frame;",
            "e->game = ctx->game;",
            # Structured [waitdiag] log format for hitches > 50 ms
            '"[waitdiag] frame=%llu period=%.1fms cause=%s game_sleep=%.1fms qempty=%d queue=%llx sends=%u "',
            '"sender_tid=%llu sender_lr=%llx latency=%.2fms latency_known=%u sender_blocked_kind=%s "',
            '"sender_blocked_ms=%.1fms sender_blocked_age_ms=%.1fms frame_cause=%s\\n"',
        ):
            self.assertIn(token, kc)
        # The sleep start frame is captured before nanosleep (a sleep spanning a frame boundary stays attributed).
        sleep_case = kc[kc.index("case 0x0B: {  // SleepThread"):kc.index("case 0x0C: {  // GetThreadPriority")]
        self.assertIn("bool wait_diag_on = settings_wait_diag && settings_wait_diag();", sleep_case)
        self.assertIn("wait_diag_ctx = wait_diag_context();", sleep_case)
        self.assertLess(sleep_case.index("wait_diag_ctx = wait_diag_context();"), sleep_case.index("nanosleep(&ts, NULL);"))
        # Updated signature includes game_queue_addr
        self.assertIn("wait_diag_record_sleep(ns, actual, lr, lr2, &wait_diag_ctx, game_queue_empty, game_queue_addr);", sleep_case)
        # game_queue_empty: -1=unknown (init), 0=non-empty, 1=empty. Set only for target site with valid pointers.
        self.assertIn("int32_t game_queue_empty = -1;", sleep_case)
        self.assertIn("uint64_t game_queue_addr = 0;", sleep_case)
        # Dynamic window base is used on Android (GUEST_LO / MAIN_BASE), never the fixed desktop value.
        self.assertIn("lr == MAIN_BASE + 0x8581f8", sleep_case)
        self.assertNotIn("0x1008581f8", kc)
        # Guest pointer validation before dereferencing x19
        self.assertIn("game_ctx >= GUEST_LO && game_ctx < GUEST_HI", sleep_case)
        self.assertIn("queue_ptr_addr + 8 <= GUEST_HI", sleep_case)
        self.assertIn("queue_ptr >= GUEST_LO && queue_ptr < GUEST_HI", sleep_case)
        # Sets 1 (empty), 0 (non-empty), or -1 (unknown/invalid ptr)
        self.assertIn("game_queue_empty = 1;", sleep_case)
        self.assertIn("game_queue_empty = (queue_head == 0) ? 1 : 0;", sleep_case)
        self.assertIn("game_queue_empty = -1;", sleep_case)
        # Updates global queue address for send tracking (atomic: read by hook threads)
        self.assertIn("__atomic_store_n(&g_game_thread_queue_addr, game_queue_addr, __ATOMIC_RELEASE);", sleep_case)
        # No log line per SleepThread call.
        self.assertNotIn('LOG("[sleep]', sleep_case)
        self.assertNotIn('LOG("[waitdiag]', sleep_case)

    def test_wait_diag_disabled_installs_nothing_and_reads_no_guest_memory(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        # Hooks are NULL when the setting is off: kernel_init/reset and lazy SleepThread update.
        self.assertIn("static void wait_diag_update_hooks(bool on) {", kc)
        self.assertIn("__atomic_store_n(&rt_wait_diag_push_hook, on ? wait_diag_push_hook : NULL, __ATOMIC_RELEASE);", kc)
        self.assertIn("__atomic_store_n(&rt_wait_diag_pop_hook, on ? wait_diag_pop_hook : NULL, __ATOMIC_RELEASE);", kc)
        self.assertIn("wait_diag_update_hooks(wait_diag_on);", kc)
        self.assertIn("__atomic_store_n(&rt_wait_diag_push_hook, NULL, __ATOMIC_RELEASE);", kc)
        self.assertIn("__atomic_store_n(&rt_wait_diag_pop_hook, NULL, __ATOMIC_RELEASE);", kc)
        # Export now allows session export even when wait_diag currently disabled; distinguishes no-session vs disabled.
        self.assertIn("bool has_session = wait_diag_sess.hitch_count > 0", kc)
        self.assertIn("wait_diag disabled: no session captured", kc)
        self.assertIn("wait_diag enabled but no hitches", kc)
        # Each hook checks the setting before reading Cpu/guest state, and calls the body unchanged.
        for name in ("wait_diag_push_hook", "wait_diag_pop_hook"):
            fn = kc[kc.index(f"static void {name}(Cpu *c, GuestFn body) {{"):]
            fn = fn[:fn.index("\n}\n")]
            self.assertIn("if (!wait_diag_enabled()) {", fn)
            self.assertIn("body(c);", fn)
            self.assertLess(fn.index("if (!wait_diag_enabled()) {"), fn.index("c->x["))
        # SleepThread reads x19 only inside the wait_diag_on branch, after the target-LR check.
        sleep_case = kc[kc.index("case 0x0B: {  // SleepThread"):kc.index("case 0x0C: {  // GetThreadPriority")]
        self.assertLess(sleep_case.index("if (wait_diag_on) {"), sleep_case.index("t_cur->cpu.x[19]"))
        self.assertLess(sleep_case.index("lr == MAIN_BASE + 0x8581f8"), sleep_case.index("t_cur->cpu.x[19]"))

    def test_job_measurement_is_wait_diag_only_and_generic(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        kh = read(REPO_ROOT / "runtime" / "kernel.h")
        dc = read(REPO_ROOT / "runtime" / "dispatch.c")
        fc = read(REPO_ROOT / "runtime" / "frame_diag.c")
        h = read(REPO_ROOT / "runtime" / "waitdiag.h")
        for token in (
            "extern int g_wait_diag_job_active;",
            "extern __attribute__((visibility(\"default\"))) void (*rt_wait_diag_job_hook)(Cpu *, GuestFn, uint64_t);",
            "void kernel_wait_diag_job_block(int kind, uint64_t ns);",
        ):
            self.assertIn(token, kh)
        for token in (
            "static void wait_diag_job_call(Cpu *c, GuestFn body, uint64_t func_addr) {",
            "if (!wait_diag_enabled()) {",
            "body(c);",
            "jf->func_addr = func_addr;",
            "jf->start_ns = plat_now_ns();",
            "wait_diag_job_stack[i].blocked_ns[kind] += ns;",
            "ev.actual_ns = actual;",
            "ev.exec_ns = actual > ev.blocked_ns ? actual - ev.blocked_ns : 0;",
            "WaitDiagJobVec_add(&wait_diag_jobs)",
            "wait_diag_sess.jobs_captured++;",
            "waitdiag_aggregate_jobs(&h, jobs, job_n);",
            "wait_diag_take_jobs(&wait_diag_jobs, frame, &job_n);",
            "__atomic_store_n(&rt_wait_diag_job_hook, on ? wait_diag_job_call : NULL, __ATOMIC_RELEASE);",
            "__atomic_store_n(&g_wait_diag_job_active, on ? 1 : 0, __ATOMIC_RELEASE);",
            "__atomic_store_n(&rt_wait_diag_job_hook, NULL, __ATOMIC_RELEASE);",
            "__atomic_store_n(&g_wait_diag_job_active, 0, __ATOMIC_RELEASE);",
        ):
            self.assertIn(token, kc)
        job = kc[kc.index("static void wait_diag_job_call("):]
        job = job[:job.index("\n}\n")]
        self.assertLess(job.index("if (!wait_diag_enabled()) {"), job.index("c->x[") if "c->x[" in job else len(job))
        self.assertNotIn('LOG("[waitdiag]', job)
        self.assertNotIn("job_poll_fix", kc)
        self.assertNotIn("job_futex", kc)
        # The dispatch hook only runs when active; off is one predictable branch and no guest read.
        for token in (
            "MAIN_BASE + 0x857628",
            "MAIN_BASE + 0x855e28",
            "__atomic_load_n(&g_wait_diag_job_active, __ATOMIC_RELAXED)",
            "__atomic_load_n(&rt_wait_diag_job_hook, __ATOMIC_ACQUIRE)",
            "hook(c, f, c->pc);",
            "return f(c);",
        ):
            self.assertIn(token, dc)
        self.assertLess(dc.index("__atomic_load_n(&g_wait_diag_job_active"),
                        dc.index("uint64_t lr = c->x[30];"))
        self.assertNotIn("mprotect", dc)
        self.assertNotIn("mprotect", kc)
        self.assertNotIn("#include <sys/mman.h>", kc)
        # Block attribution is gated by the active flag; model keeps only top 10 per hitch.
        self.assertIn("kernel_wait_diag_job_block((int)kind, ns);", fc)
        self.assertLess(fc.index("g_wait_diag_job_active"), fc.index("kernel_wait_diag_job_block((int)kind, ns);"))
        self.assertIn("#define WAITDIAG_JOB_TOP 10", h)
        self.assertIn("WaitDiagJobTop job_top[WAITDIAG_JOB_TOP];", h)

    def test_sync_result_updates_its_own_thread_event_across_dumps(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        for token in (
            "static uint32_t wait_diag_gen = 1;",
            "static uint64_t wait_diag_record_sync(const uint32_t *handles, int count, int64_t timeout_ns, uint64_t lr,",
            "token = ((uint64_t)wait_diag_gen << 32) | idx;",
            "uint64_t wait_diag_token = wait_diag_record_sync(hs, count, timeout, lr, lr2);",
            "static void wait_diag_note_sync_result(uint64_t token, uint32_t signaled_handle, uint64_t wait_ns) {",
            "if (gen == wait_diag_gen && idx < wait_diag_syncs.n) {",
            "wait_diag_note_sync_result(wait_diag_token, r == R_OK ? hs[*index] : 0, wait_ns);",
        ):
            self.assertIn(token, kc)
        # The old backward scan could attach a result to another thread's event.
        self.assertNotIn("for (int i = wait_diag_sync_count - 1; i >= 0; i--)", kc)
        # Finalization takes buffered events under the lock and invalidates in-flight sync tokens.
        fin = kc[kc.index("static void wait_diag_finalize_frame"):kc.index("void kernel_wait_diag_frame")]
        for token in (
            "pthread_mutex_lock(&wait_diag_lock);",
            "wait_diag_take_sleep(&wait_diag_sleeps, frame, &sleep_n);",
            "wait_diag_take_sync(&wait_diag_syncs, frame, &sync_n);",
            "if (++wait_diag_gen == 0) wait_diag_gen = 1;",
            "wait_diag_take_sends(&wait_diag_sends, frame, &send_n);",
            "wait_diag_take_recvs(&wait_diag_recvs, frame, &recv_n);",
            "pthread_mutex_unlock(&wait_diag_lock);",
        ):
            self.assertIn(token, fin)
        dump = kc[kc.index("void kernel_wait_diag_frame("):kc.index("static char *wait_diag_dup")]
        for token in (
            "if (!wait_diag_enabled() || period_ns > 50000000ull) return;",
            "void kernel_wait_diag_dump(uint64_t frame, uint64_t period_ns, const char *frame_cause) {",
            "if (!wait_diag_enabled() || period_ns <= 50000000ull) return;",
            "wait_diag_finalize_frame(frame, period_ns, frame_cause, true);",
        ):
            self.assertIn(token, dump)
        # No log call for WaitSynchronization per call; the debug env-only line stays gated.
        sync = kc[kc.index("static uint32_t svc_wait_synchronization"):kc.index("// ------------------------------------------------------------------ debug output")]
        self.assertNotIn('LOG("[waitdiag]', sync)

    def test_no_guest_code_patching_or_fake_mprotect_hook(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        self.assertNotIn("mprotect", kc)
        self.assertNotIn("#include <sys/mman.h>", kc)
        self.assertNotIn("0xdb9f00", kc)
        self.assertNotIn("SendMessageQueue", kc)
        # Hooks are runtime pointers exported from kernel.c for the generated wrappers.
        self.assertIn('__attribute__((visibility("default"))) void (*rt_wait_diag_push_hook)(Cpu *, GuestFn) = NULL;', kc)
        self.assertIn('__attribute__((visibility("default"))) void (*rt_wait_diag_pop_hook)(Cpu *, GuestFn) = NULL;', kc)

    def test_generated_wrappers_hook_main_queue_push_and_pop(self) -> None:
        gen = read(REPO_ROOT / "tools" / "gen.py")
        for token in (
            "ap.add_argument('--hook', action='append', metavar='ADDR=SYM',",
            "if addr in hle:",
            "if addr not in entries:",
            "lines[0] = f'void {fname(a)}_body(Cpu *c) {{'",
            "void (*hook)(Cpu *, GuestFn) = __atomic_load_n(&{sym}, __ATOMIC_ACQUIRE);",
            "'    if (hook) { hook(c, ' + fname(a) + '_body); return; }'",
            "extern __attribute__((visibility(\"default\"))) void (*{hooks[a]})(Cpu *, GuestFn);",
        ):
            self.assertIn(token, gen)
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn('add(&a, "--hook"); add(&a, "0x7000a0cbf8=rt_wait_diag_push_hook");', gb)
        self.assertIn('add(&a, "--hook"); add(&a, "0x7000a0cc68=rt_wait_diag_pop_hook");', gb)
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        self.assertIn("lr == MAIN_BASE + 0x8581a4", kc)
        self.assertIn("bool target_pop = t && t == g_game_thread && lr == MAIN_BASE + 0x8581a4 && queue_addr != 0;", kc)

    def test_export_v2_is_dynamic_and_jni_matches_mainactivity(self) -> None:
        kc = read(REPO_ROOT / "runtime" / "kernel.c")
        self.assertIn("char *kernel_waitdiag_export_summary(void) {", kc)
        self.assertIn("waitdiag_session_export(&copy)", kc)
        self.assertIn("waitdiag_session_clone(&copy, &wait_diag_sess)", kc)
        self.assertNotIn("WAIT_DIAG_MAX_HITCHES", kc)
        self.assertNotIn("wait_diag_export_buf", kc)
        andr = read(REPO_ROOT / "runtime" / "platform" / "android.c")
        self.assertIn("JNIEXPORT jstring JNICALL Java_com_raylegends_beta_MainActivity_nativeWaitDiagExport(JNIEnv *env, jclass c) {", andr)
        self.assertNotIn("Java_com_raylegends_beta_GameActivity_nativeWaitDiagExport", andr)
        self.assertIn("char *s = kernel_waitdiag_export_summary();", andr)
        self.assertIn("jstring out = (*env)->NewStringUTF(env, s);", andr)
        self.assertIn("free(s);", andr)
        self.assertNotIn("char buf[32768];", andr)
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("private external fun nativeWaitDiagExport(): String", main)
        self.assertIn('writer.write("\\n===== WAITDIAG v2 =====\\n")', main)
        self.assertIn("val waitDiagV2 = try { nativeWaitDiagExport() }", main)

    def test_export_keeps_bounded_waitdiag_section(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        for token in (
            "val waitDiagLines = ArrayDeque<String>()",
            'if (tag.startsWith("[waitdiag]")) {',
            "waitDiagLines.addLast(line)",
            "if (waitDiagLines.size > 6000) waitDiagLines.removeFirst()",
            'writer.write("\\n===== WAITDIAG =====\\n")',
            "for (l in waitDiagLines) writer.write(l + \"\\n\")",
        ):
            self.assertIn(token, main)

    def test_wait_diag_setting_is_off_by_default_and_known(self) -> None:
        sc = read(REPO_ROOT / "runtime" / "settings.c")
        self.assertIn(".wait_diag = false,", sc)
        self.assertIn('else if (!strcmp(key, "wait_diag")) g_settings.wait_diag = atoi(val) != 0;', sc)
        self.assertIn("bool settings_wait_diag(void) { return g_settings.wait_diag; }", sc)
        kt = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "ui" / "GameSettingsSection.kt")
        self.assertIn('GSetting("wait_diag", "Diagnostic d\'attente"', kt)


class AudioCaptureStartTests(unittest.TestCase):
    """Point 2 : les captures commencent au premier échantillon non nul."""

    def test_tap_streams_skip_the_leading_null_samples(self) -> None:
        tap = read(REPO_ROOT / "runtime" / "audio_tap.c")
        for token in (
            "audio_first_nonzero_frame_s16(data, frames)",
            "audio_first_nonzero_frame_f32(data, frames)",
            "audio_first_nonzero_frame_f32(pcm_f32, n)",
            "skip = first;",
            "audio_write_all(s->file,",
            "audio_write_all(s->file, (const char *)pcm_f32",
        ):
            self.assertIn(token, tap)
        self.assertIn("if (first < frames) {", tap)
        self.assertIn("if (first < n) {", tap)

    def test_audio_tap_stop_closes_the_captures(self) -> None:
        tap = read(REPO_ROOT / "runtime" / "audio_tap.c")
        for token in (
            "void audio_tap_stop(void) {",
            "capture stopped reason=stop",
            "fflush(s->file) != 0 || ferror(s->file)",
        ):
            self.assertIn(token, tap)
        hdr = read(REPO_ROOT / "runtime" / "audio_tap.h")
        self.assertIn("void audio_tap_stop(void);", hdr)
        audio = read(AUDIO)
        self.assertIn("audio_tap_stop();", audio[audio.index("void audio_stop(void)"):])

    def test_wav_postmix_starts_at_the_first_nonzero_sample(self) -> None:
        audio = read(AUDIO)
        self.assertIn("uint32_t first = audio_first_nonzero_frame_f32(buffer, (uint32_t)nsamples);", audio)
        self.assertIn(
            "g_wav.bytes += audio_write_all(g_wav.file, (const char *)buffer + (size_t)(skip * 4u), (size_t)size);",
            audio,
        )


class RotationSurfaceTests(unittest.TestCase):
    """Point 5 : rotation / resize / background invalident la surface Vulkan."""

    def test_device_invalidates_the_window_surface_on_rotation_resize_background(self) -> None:
        dev = read(REPO_ROOT / "runtime" / "nvn" / "vulkan" / "device.c")
        for token in (
            "static bool g_surface_dirty;  // set by the window-surface event watch; consumed by android_surface_ready (__atomic_*)",
            "static bool SDLCALL surface_dirty_watch(void *user, SDL_Event *e)",
            "case SDL_EVENT_WINDOW_RESIZED:",
            "case SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED:",
            "case SDL_EVENT_WINDOW_DISPLAY_CHANGED:",
            "case SDL_EVENT_DISPLAY_ORIENTATION:",
            "SDL_AddEventWatch(surface_dirty_watch, NULL);",
            "static bool surface_lost;  // (android_surface_ready makes the surface and swapchain again at the next frame; __atomic_*)",
            "window surface invalidated (rotation/resize/background): made again",
            "if (__atomic_load_n(&g_surface_dirty, __ATOMIC_ACQUIRE)) {",
            "__atomic_store_n(&g_surface_dirty, 0, __ATOMIC_RELAXED);",
        ):
            self.assertIn(token, dev)
        # surface_lost et g_surface_dirty utilisent seulement __atomic_* (pas de
        # melange avec atomic_load_explicit/atomic_store_explicit ni _Atomic bool).
        surface = dev[dev.index("static bool surface_lost;"):dev.index("void ui_window_init(void)")]
        self.assertNotIn("atomic_load_explicit(&surface_lost", surface)
        self.assertNotIn("atomic_store_explicit(&surface_lost", surface)
        self.assertNotIn("atomic_load_explicit(&g_surface_dirty", surface)
        self.assertNotIn("atomic_store_explicit(&g_surface_dirty", surface)
        self.assertNotIn("_Atomic bool surface_lost", dev)


class AudioTapDefaultOffTests(unittest.TestCase):
    """Point 1 : les captures sont désactivées par défaut (les deux variables d'env doivent être posées)."""

    def test_taps_require_both_env_vars(self) -> None:
        tap = read(REPO_ROOT / "runtime" / "audio_tap.c")
        self.assertIn(
            "g_enabled = (e && atoi(e) != 0) && (d && *d);",
            tap,
        )
        self.assertIn(
            "const char *e = getenv(\"LARECOMP_AUDIO_TAPS\");",
            tap,
        )


class FramePaceSimulationTests(unittest.TestCase):
    """Point 5 : la simulation tourne à 60 fps quel que soit le réglage d'affichage."""

    def test_simulation_helpers_keep_60_fps(self) -> None:
        hdr = read(REPO_ROOT / "runtime" / "framepace.h")
        for token in (
            "int framepace_sim_target(void);",
            "uint64_t framepace_sim_period_ns(void);",
        ):
            self.assertIn(token, hdr)
        src = read(REPO_ROOT / "runtime" / "hle" / "framepace.c")
        for token in (
            "int framepace_sim_target(void) {\n    return 60;",
            "uint64_t framepace_sim_period_ns(void) {\n    return 1000000000ull / 60;",
            "double period = framepace_sim_period_ns() / 1e9;",
            "int target = framepace_sim_target();",
            "int fps = framepace_sim_target();  // the simulation's own pace (60), not the display's",
        ):
            self.assertIn(token, src)

    def test_rt_vfr_update_uses_the_simulation_pace(self) -> None:
        src = read(REPO_ROOT / "runtime" / "hle" / "framepace.c")
        vfr = src[src.index("void rt_vfr_update(uint64_t vfr) {"):]
        self.assertIn("double period = framepace_sim_period_ns() / 1e9;", vfr)
        self.assertIn("int target = framepace_sim_target();", vfr)


class ReleaseBuildOptionsTests(unittest.TestCase):
    """Point 2 : le runtime (C/C++) est compilé avec optimisation; le code du jeu avec -O1."""

    def test_runtime_is_compiled_with_optimization(self) -> None:
        cmake = read(REPO_ROOT / "runtime" / "CMakeLists.txt")
        self.assertIn("-O2 -g -fno-strict-aliasing -Wall -Wno-unused-function -Wno-format", cmake)

    def test_game_code_is_compiled_with_O1(self) -> None:
        gb = read(REPO_ROOT / "runtime" / "gamebuild.c")
        self.assertIn('-O1 -fno-strict-aliasing -Wno-return-type', gb)
        self.assertIn('add(&a, "-O0");', gb)


if __name__ == "__main__":
    unittest.main()
