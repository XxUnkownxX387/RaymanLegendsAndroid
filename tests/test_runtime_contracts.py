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
        self.assertIn("fwrite(buffer, 1, (size_t)size, g_wav.file)", audio)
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
    def test_export_keeps_twatch_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val twatchLines = mutableListOf<String>()", main)
        self.assertIn("if (line.trim().startsWith(\"[twatch]\")) twatchLines.add(line)", main)
        self.assertIn("writer.write(\"\\n===== TWATCH =====\\n\")", main)

    def test_export_keeps_fs_open_failure_lines(self) -> None:
        main = read(REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta" / "MainActivity.kt")
        self.assertIn("val fsOpenLines = mutableListOf<String>()", main)
        self.assertIn('if (line.trim().startsWith("[fs-open]")) fsOpenLines.add(line)', main)
        self.assertIn('writer.write("\\n===== FS OPEN =====\\n")', main)
        self.assertIn("for (l in fsOpenLines) writer.write(l + \"\\n\")", main)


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


if __name__ == "__main__":
    unittest.main()
