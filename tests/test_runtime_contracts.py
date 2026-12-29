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


if __name__ == "__main__":
    unittest.main()
