"""Parité des réglages de l'accueil avec le menu en jeu.

L'écran d'accueil édite le même ``raylegends.ini`` que ``runtime/settings.c``. Ces tests vérifient
statiquement que chaque clé Kotlin est une clé ini connue du parseur C, que les réglages principaux
sont présents, que l'écran est bien branché, et que l'export journalise les lignes ``[pace]``.
"""

from __future__ import annotations

import re
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
KOTLIN = REPO_ROOT / "app" / "src" / "main" / "java" / "com" / "raylegends" / "beta"
SECTION = KOTLIN / "ui" / "GameSettingsSection.kt"
SCREENS = KOTLIN / "ui" / "Screens.kt"
MAIN = KOTLIN / "MainActivity.kt"
SETTINGS_C = REPO_ROOT / "runtime" / "settings.c"


def kotlin_keys(src: str) -> list[str]:
    # GSetting("cle", ...) : la première chaîne après GSetting(
    return re.findall(r'GSetting\(\s*"([a-z0-9_]+)"', src)


def c_known_keys(src: str) -> set[str]:
    # Toutes les clés acceptées par settings_load : !strcmp(key, "cle")
    return set(re.findall(r'strcmp\(key,\s*"([a-z0-9_]+)"\)', src))


class GameSettingsIniParityTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.kt = SECTION.read_text(encoding="utf-8")
        cls.c = SETTINGS_C.read_text(encoding="utf-8")
        cls.keys = kotlin_keys(cls.kt)
        cls.known = c_known_keys(cls.c)

    def test_section_file_exists_and_has_ini_store(self) -> None:
        self.assertTrue(SECTION.is_file())
        for token in (
            "object GameIni",
            "fun active(context: Context): File",
            "fun read(file: File): LinkedHashMap<String, String>",
            "fun writeValue(file: File, key: String, value: String)",
            'const val NAME = "raylegends.ini"',
        ):
            self.assertIn(token, self.kt)

    def test_every_kotlin_key_is_known_to_the_c_parser(self) -> None:
        unknown = sorted({k for k in self.keys if k not in self.known})
        self.assertEqual(unknown, [], f"clés ini inconnues du parseur C: {unknown}")

    def test_all_main_in_game_settings_are_exposed(self) -> None:
        required = {
            # Vidéo / affichage
            "aspect", "center_world_map", "show_fps", "overlay", "frame_rate", "thermal_cap",
            "gpu_floor", "cutscenes_60", "touch_controls",
            # Effets
            "shadows", "bloom", "depth_of_field", "ambient_occlusion", "local_lights",
            "light_shafts", "grass",
            # Rendu
            "resolution", "dynamic_min", "upscaler", "output", "output_scaling",
            "scaling_filter", "antialias", "color_saturation", "color_contrast", "color_brightness",
            # Système
            "sync_lag", "native_code", "pipe_prewarm", "core_turns", "shader_int32", "low_ram",
            "wait_diag", "game_sleep_50us",
            # Audio
            "volume", "music_volume", "effects_volume", "reverb", "movie_audio",
            # Contrôles
            "language", "motion", "motion_source", "pad_gyro_axes", "motion_flat", "vibration",
            "vibration_phone", "stick_deadzone", "stick_anti_deadzone",
            # Tactile
            "touch_scale", "touch_opacity", "touch_scheme", "touch_aim_sens", "touch_cam_sens",
            "touch_cam_sens_y", "touch_drag_sens", "touch_talk", "touch_lock_toggle",
            "touch_run_toggle", "touch_auto_run", "touch_dpad", "touch_ride", "touch_hide_events",
            "touch_minimap_top", "touch_drag_camera", "touch_cam_direct", "touch_sticks_hidden",
            "touch_half_areas",
            # Coop
            "coop_enabled", "coop_name", "coop_room", "coop_tint", "coop_map_off",
            "coop_enemyhp", "coop_port",
        }
        missing = sorted(k for k in required if k not in self.keys)
        self.assertEqual(missing, [], f"réglages absents de l'écran d'accueil: {missing}")

    def test_a_large_number_of_settings_are_listed(self) -> None:
        # Garde-fou contre une régression qui ne garderait qu'une poignée de réglages.
        self.assertGreaterEqual(len(set(self.keys)), 60)

    def test_frame_rate_options_match_c_values(self) -> None:
        # Le parseur C mappe exactement ces chaînes.
        branch = self.c[self.c.index('!strcmp(key, "frame_rate")'):self.c.index('!strcmp(key, "shader_int32")')]
        # "auto" n'a pas de littéral C : toute valeur inconnue (dont "auto") tombe sur le mode 0.
        for value in ('"30"', '"60"', '"20"', '"45"', '"120"'):
            self.assertIn(value, branch)
        kt_fr = self.kt[self.kt.index('GSetting("frame_rate"'):self.kt.index('GSetting("thermal_cap"')]
        for value in ('"auto"', '"20"', '"30"', '"45"', '"60"', '"120"'):
            self.assertIn(f'GOption({value}', kt_fr)

    def test_resolution_options_match_c_values(self) -> None:
        kt_res = self.kt[self.kt.index('GSetting("resolution"'):self.kt.index('GSetting("dynamic_min"')]
        for value in ('"25%"', '"50%"', '"75%"', '"match"', '"dynamic"', '"1x"', '"2x"'):
            self.assertIn(f'GOption({value}', kt_res)

    def test_screen_is_wired_into_settings(self) -> None:
        screens = SCREENS.read_text(encoding="utf-8")
        self.assertIn("GameSettingsSection.add(card, activity, ui, store.animations)", screens)

    def test_pace_lines_are_exported(self) -> None:
        main = MAIN.read_text(encoding="utf-8")
        self.assertIn('val paceLines = mutableListOf<String>()', main)
        self.assertIn('tag.startsWith("[pace]")', main)
        self.assertIn('writer.write("\\n===== PACE =====\\n")', main)
        self.assertIn("for (l in paceLines) writer.write(l + \"\\n\")", main)


if __name__ == "__main__":
    unittest.main()
