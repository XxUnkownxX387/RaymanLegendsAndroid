package com.raylegends.beta.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Réglages du jeu partagés avec le menu en jeu.
 *
 * La source de vérité est le fichier plat `raylegends.ini` (mêmes clés et mêmes valeurs que
 * runtime/settings.c : `settings_load` / `settings_save`). L'écran d'accueil lit et écrit ce même
 * fichier avant le lancement du jeu ; le menu en jeu le lit au démarrage du runtime et le réécrit
 * à la fermeture. Aucune valeur n'est dupliquée dans SharedPreferences.
 */
object GameIni {
    const val NAME = "raylegends.ini"
    private val VERSIONS = listOf("v160", "v182", "v190")

    /** Tous les emplacements possibles, dans l'ordre de recherche des journaux (MainActivity). */
    fun candidates(context: Context): List<File> {
        val bases = listOfNotNull(context.getExternalFilesDir(null), context.filesDir)
        val out = mutableListOf<File>()
        for (base in bases) {
            out.add(File(base, NAME))
            for (v in VERSIONS) out.add(File(File(base, v), NAME))
        }
        return out
    }

    /** INI actif : le plus récent des fichiers existants ; sinon l'INI racine par défaut. */
    fun active(context: Context): File {
        val existing = candidates(context).filter { it.isFile }.maxByOrNull { it.lastModified() }
        if (existing != null) return existing
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return File(base, NAME)
    }

    fun read(file: File): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (!file.isFile) return map
        file.readLines().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eq = line.indexOf('=')
            if (eq <= 0) return@forEach
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim()
            if (key.isNotEmpty()) map[key] = value
        }
        return map
    }

    /** Remplace la ligne d'une clé si présente, sinon l'ajoute ; conserve les autres lignes. */
    @Synchronized
    fun writeValue(file: File, key: String, value: String) {
        file.parentFile?.mkdirs()
        val lines = if (file.isFile) file.readLines().toMutableList() else mutableListOf()
        var found = false
        val updated = lines.map { line ->
            val eq = line.indexOf('=')
            if (eq > 0 && line.substring(0, eq).trim() == key) {
                found = true
                "$key = $value"
            } else {
                line
            }
        }.toMutableList()
        if (!found) updated.add("$key = $value")
        val body = updated.joinToString("\n") + "\n"
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.writeText(body)
            if (!tmp.renameTo(file)) {
                file.writeText(body)
                tmp.delete()
            }
        } catch (_: Exception) {
            // Le stockage peut refuser l'écriture (dossier du jeu sur une archive) : l'UI garde l'ancienne valeur.
        }
    }
}

enum class GKind { BOOL, CHOICE, TEXT }

data class GOption(val value: String, val label: String)

data class GSetting(
    val key: String,
    val title: String,
    val desc: String,
    val restart: Boolean,
    val kind: GKind,
    val options: List<GOption> = emptyList(),
    val default: String = "",
    val bit: Int = 0, // >0 : booléen stocké dans le masque entier `key` (overlay_items)
)

/** Options numériques entières (valeurs ini = entiers). */
private fun intOpts(start: Int, end: Int, step: Int, suffix: String = ""): List<GOption> {
    val out = mutableListOf<GOption>()
    var v = start
    while (v <= end) {
        out.add(GOption(v.toString(), if (suffix.isEmpty()) v.toString() else "$v$suffix"))
        v += step
    }
    return out
}

/** Options numériques flottantes (valeurs ini = %.2f, acceptées par atof). */
private fun floatOpts(start: Double, end: Double, step: Double): List<GOption> {
    val out = mutableListOf<GOption>()
    var v = start
    while (v <= end + 1e-9) {
        val s = String.format(Locale.US, "%.2f", v)
        out.add(GOption(s, s))
        v += step
    }
    return out
}

/**
 * Tous les réglages persistants du menu en jeu (onglets Vidéo, Audio, Contrôles, Tactile, Coop),
 * dans les mêmes clés/valeurs que runtime/settings.c. Les réglages non scalaires (éditeur de
 * disposition tactile, bindings manette, liste/ordre des mods, salons coop, cheats) restent dans
 * le menu en jeu : ils dépendent du runtime, de la manette ou du réseau.
 */
object GameSettingsSchema {
    val GROUPS: List<Pair<String, List<GSetting>>> = listOf(
        "Affichage" to listOf(
            GSetting("aspect", "Format d'image", "Recadrage caméra et HUD.", true, GKind.CHOICE,
                listOf(GOption("unlocked", "Libre (étendu)"), GOption("original", "16:9 d'origine")), "unlocked"),
            GSetting("center_world_map", "Centrer la carte du monde", "Carte recentrée en 16:9.", false, GKind.BOOL, default = "0"),
            GSetting("show_fps", "Afficher les i/s", "Overlay de performance.", false, GKind.BOOL, default = "1"),
            GSetting("overlay", "Style de l'affichage", "Overlay de performance.", false, GKind.CHOICE,
                listOf(GOption("full", "Détaillé"), GOption("compact", "Compact"), GOption("fps", "FPS seul")), "full"),
            GSetting("overlay_scale", "Taille de l'overlay", "Pourcentage.", false, GKind.CHOICE, intOpts(40, 150, 5, " %"), "75"),
            GSetting("overlay_opacity", "Opacité de l'overlay", "Pourcentage.", false, GKind.CHOICE, intOpts(20, 100, 5, " %"), "100"),
            GSetting("overlay_bg", "Fond de l'overlay", "Opacité du fond.", false, GKind.CHOICE, intOpts(0, 100, 10, " %"), "100"),
            GSetting("overlay_fps_color", "Colorer la fréquence", "FPS colorés selon la fluidité.", false, GKind.BOOL, default = "0"),
            GSetting("overlay_items", "Ligne FPS", "FPS et image par seconde.", false, GKind.BOOL, default = "63", bit = 1),
            GSetting("overlay_items", "Ligne thermique", "État thermique du téléphone.", false, GKind.BOOL, default = "63", bit = 2),
            GSetting("overlay_items", "Ligne GPU", "Temps GPU.", false, GKind.BOOL, default = "63", bit = 4),
            GSetting("overlay_items", "Ligne CPU", "Temps CPU.", false, GKind.BOOL, default = "63", bit = 8),
            GSetting("overlay_items", "Ligne batterie", "Batterie et températures.", false, GKind.BOOL, default = "63", bit = 16),
            GSetting("overlay_items", "Ligne mémoire", "Mémoire.", false, GKind.BOOL, default = "63", bit = 32),
            GSetting("overlay_items", "1 % bas", "1 % bas des images.", false, GKind.BOOL, default = "63", bit = 64),
            GSetting("overlay_items", "Consommation", "Consommation électrique.", false, GKind.BOOL, default = "63", bit = 128),
            GSetting("touch_controls", "Commandes tactiles", "Affichage et zones tactiles.", false, GKind.BOOL, default = "1"),
            GSetting("frame_rate", "Fréquence d'images", "Limite d'affichage ; la simulation reste à 60 i/s.", false, GKind.CHOICE,
                listOf(GOption("auto", "Auto"), GOption("20", "20"), GOption("30", "30"), GOption("45", "40/45"),
                    GOption("60", "60"), GOption("120", "120")), "30"),
            GSetting("thermal_cap", "30 i/s en surchauffe", "Baisse la cadence si le téléphone chauffe.", false, GKind.BOOL, default = "1"),
            GSetting("gpu_floor", "Fréquence GPU minimale", "Maintient les fréquences GPU (Turnip/Adreno).", false, GKind.CHOICE,
                listOf(GOption("0", "Off"), GOption("2", "Auto"), GOption("1", "On")), "0"),
            GSetting("cutscenes_60", "Cinématiques à 60 i/s", "Expérimental.", false, GKind.BOOL, default = "0"),
        ),
        "Effets graphiques" to listOf(
            GSetting("shadows", "Ombres", "Ombres dynamiques.", false, GKind.BOOL, default = "1"),
            GSetting("bloom", "Bloom", "Halo lumineux.", false, GKind.BOOL, default = "1"),
            GSetting("depth_of_field", "Profondeur de champ", "Flou de profondeur.", false, GKind.BOOL, default = "1"),
            GSetting("ambient_occlusion", "Occlusion ambiante", "Ombres de contact.", false, GKind.BOOL, default = "1"),
            GSetting("local_lights", "Lampes et torches", "Éclairage local.", false, GKind.BOOL, default = "1"),
            GSetting("light_shafts", "Rayons de lumière", "Effet de god rays.", false, GKind.BOOL, default = "1"),
            GSetting("grass", "Herbe", "Rendu de la végétation.", false, GKind.BOOL, default = "1"),
        ),
        "Rendu" to listOf(
            GSetting("resolution", "Résolution interne", "Échelle de la scène 3D.", false, GKind.CHOICE,
                listOf(GOption("25%", "25 %"), GOption("50%", "50 %"), GOption("75%", "75 %"),
                    GOption("match", "Écran"), GOption("dynamic", "Dynamique"),
                    GOption("1x", "1x"), GOption("2x", "2x")), "1x"),
            GSetting("dynamic_min", "Résolution dynamique min.", "Pourcentage minimal en mode dynamique.", false, GKind.CHOICE,
                intOpts(50, 100, 5, " %"), "50"),
            GSetting("upscaler", "Mise à l'échelle", "Upscale de l'image 3D.", false, GKind.CHOICE,
                listOf(GOption("bilinear", "Bilinéaire"), GOption("fsr1", "AMD FSR 1"), GOption("sgsr1", "Snapdragon GSR 1"),
                    GOption("bicubic", "Bicubique"), GOption("bicubic_sharp", "Bicubique net")), "sgsr1"),
            GSetting("output", "Résolution de sortie", "Taille de l'image finale.", false, GKind.CHOICE,
                listOf(GOption("auto", "Auto"), GOption("screen", "Écran")) +
                    listOf(1440, 1080, 900, 810, 720, 630, 540).map { GOption(it.toString(), "${it}p") }, "auto"),
            GSetting("output_scaling", "Mise à l'échelle écran", "GPU ou compositeur d'affichage.", true, GKind.CHOICE,
                listOf(GOption("gpu", "GPU"), GOption("display", "Écran")), "gpu"),
            GSetting("scaling_filter", "Filtre de mise à l'échelle", "Filtre de l'image finale.", false, GKind.CHOICE,
                listOf(GOption("bilinear", "Bilinéaire"), GOption("nearest", "Plus proche"),
                    GOption("bicubic", "Bicubique"), GOption("fsr1", "FSR 1")), "bilinear"),
            GSetting("antialias", "Anticrénelage", "SMAA / FXAA.", false, GKind.CHOICE,
                listOf(GOption("off", "Aucun"), GOption("smaa", "SMAA"), GOption("fxaa", "FXAA")), "off"),
            GSetting("color_saturation", "Saturation", "Couleur.", false, GKind.CHOICE, floatOpts(0.5, 1.5, 0.05), "1.00"),
            GSetting("color_contrast", "Contraste", "Couleur.", false, GKind.CHOICE, floatOpts(0.8, 1.3, 0.05), "1.00"),
            GSetting("color_brightness", "Luminosité", "Couleur.", false, GKind.CHOICE, floatOpts(0.8, 1.2, 0.05), "1.00"),
        ),
        "Système (expérimental)" to listOf(
            GSetting("sync_lag", "Décalage de synchro", "Compensation de latence.", false, GKind.BOOL, default = "1"),
            GSetting("wait_diag", "Diagnostic d'attente", "Enregistre SleepThread/WaitSynchronization pour les saccades > 50 ms.", false, GKind.BOOL, default = "0"),
            GSetting("job_poll_fix", "Correctif polling jobs", "Remplace le sleep 1 ms du helper de jobs par un yield court si jobs en attente. EXPÉRIMENTAL, DÉSACTIVÉ PAR DÉFAUT. Risques : busy-spin si file jamais vidée, race avec workers, deadlock si tours core 0, crash si pointeurs guest invalides.", true, GKind.BOOL, default = "0"),
            GSetting("native_code", "Code natif du jeu", "Expérimental.", true, GKind.BOOL, default = "0"),
            GSetting("pipe_prewarm", "Préchauffage des pipelines", "Expérimental ; prochain chargement.", true, GKind.BOOL, default = "0"),
            GSetting("core_turns", "Tours par cœur (Switch)", "Expérimental.", true, GKind.BOOL, default = "0"),
            GSetting("shader_int32", "Shaders en 32 bits", "Expérimental ; redémarrage complet.", true, GKind.BOOL, default = "0"),
            GSetting("low_ram", "Économie de RAM", "Auto / On / Off.", true, GKind.CHOICE,
                listOf(GOption("auto", "Auto"), GOption("1", "On"), GOption("0", "Off")), "auto"),
        ),
        "Audio" to listOf(
            GSetting("volume", "Volume général", "0 à 200 %.", false, GKind.CHOICE, floatOpts(0.0, 2.0, 0.05), "1.00"),
            GSetting("music_volume", "Volume musique", "0 à 100 ; appliqué au démarrage du jeu.", true, GKind.CHOICE, intOpts(0, 100, 5), "100"),
            GSetting("effects_volume", "Volume effets", "0 à 100 ; appliqué au démarrage du jeu.", true, GKind.CHOICE, intOpts(0, 100, 5), "100"),
            GSetting("reverb", "Réverbération", "Réverbération audio.", false, GKind.BOOL, default = "1"),
            GSetting("movie_audio", "Son des cinématiques", "Pistes audio des vidéos.", false, GKind.BOOL, default = "1"),
        ),
        "Contrôles" to listOf(
            GSetting("language", "Langue du jeu", "Texte du jeu ; redémarrage.", true, GKind.CHOICE,
                listOf("auto", "ja", "en-US", "es", "fr", "de", "it", "nl", "ru", "ko", "zh-Hans", "zh-Hant", "pt-BR", "es-419", "fr-CA")
                    .map { GOption(it, if (it == "auto") "Auto" else it) }, "auto"),
            GSetting("motion", "Commandes par mouvement", "Gyroscope.", false, GKind.BOOL, default = "1"),
            GSetting("motion_source", "Capteur de mouvement", "Source du gyroscope.", false, GKind.CHOICE,
                listOf(GOption("0", "Auto"), GOption("1", "Téléphone"), GOption("2", "Manette")), "0"),
            GSetting("pad_gyro_axes", "Axes gyro manette", "Correspondance des axes.", false, GKind.CHOICE,
                listOf(GOption("0", "Tels quels"), GOption("1", "Inversés X/Y"), GOption("2", "Y + inclinaison"), GOption("3", "X + inclinaison")), "0"),
            GSetting("motion_flat", "Mouvement à plat", "Comme l'écran de la Switch.", false, GKind.BOOL, default = "0"),
            GSetting("vibration", "Vibration", "Intensité des retours.", false, GKind.CHOICE,
                listOf(GOption("0", "Off"), GOption("25", "25 %"), GOption("50", "50 %"), GOption("75", "75 %"), GOption("100", "100 %")), "100"),
            GSetting("vibration_phone", "Vibreur du téléphone", "Si la manette n'a pas de vibration.", false, GKind.BOOL, default = "0"),
            GSetting("stick_deadzone", "Zone morte du stick", "Fraction 0 à 0,40.", false, GKind.CHOICE, floatOpts(0.0, 0.4, 0.05), "0.00"),
            GSetting("stick_anti_deadzone", "Anti zone morte", "Fraction 0 à 0,30.", false, GKind.CHOICE, floatOpts(0.0, 0.3, 0.05), "0.00"),
        ),
        "Commandes tactiles" to listOf(
            GSetting("touch_scale", "Taille des boutons", "60 à 160 %.", false, GKind.CHOICE, floatOpts(0.6, 1.6, 0.05), "1.00"),
            GSetting("touch_opacity", "Opacité des boutons", "20 à 100 %.", false, GKind.CHOICE, floatOpts(0.2, 1.0, 0.05), "1.00"),
            GSetting("touch_scheme", "Style de disposition", "Classique ou icônes.", false, GKind.CHOICE,
                listOf(GOption("0", "Classique"), GOption("1", "Icônes")), "1"),
            GSetting("touch_aim_sens", "Sensibilité visée", "Arc, lancer.", false, GKind.CHOICE, floatOpts(0.25, 2.0, 0.05), "1.00"),
            GSetting("touch_cam_sens", "Sensibilité caméra", "Caméra tactile.", false, GKind.CHOICE, floatOpts(0.25, 4.0, 0.05), "1.00"),
            GSetting("touch_cam_sens_y", "Sensibilité verticale", "Caméra tactile.", false, GKind.CHOICE, floatOpts(0.25, 2.0, 0.05), "0.75"),
            GSetting("touch_drag_sens", "Sensibilité glisser", "Caméra au glisser.", false, GKind.CHOICE, floatOpts(0.25, 4.0, 0.05), "1.00"),
            GSetting("touch_talk", "Commandes simples (dialogues)", "Dialogues.", false, GKind.BOOL, default = "1"),
            GSetting("touch_lock_toggle", "Toucher pour garder le bouclier", "Bascule.", false, GKind.BOOL, default = "0"),
            GSetting("touch_run_toggle", "Toucher pour courir", "Bascule.", false, GKind.BOOL, default = "0"),
            GSetting("touch_auto_run", "Courir avec le stick", "Course auto.", false, GKind.BOOL, default = "0"),
            GSetting("touch_dpad", "Toujours afficher la croix", "Disposition icônes.", false, GKind.BOOL, default = "0"),
            GSetting("touch_ride", "Disposition de monture", "À cheval.", false, GKind.BOOL, default = "0"),
            GSetting("touch_hide_events", "Masquer en cinématique", "Pendant les vidéos.", false, GKind.BOOL, default = "0"),
            GSetting("touch_minimap_top", "Mini-carte en haut", "Position de la carte.", false, GKind.BOOL, default = "1"),
            GSetting("touch_drag_camera", "Caméra au glisser", "Glisser pour tourner.", false, GKind.BOOL, default = "0"),
            GSetting("touch_cam_direct", "Caméra directe", "Contrôle direct.", false, GKind.BOOL, default = "1"),
            GSetting("touch_sticks_hidden", "Sticks au toucher", "Sticks masqués sinon.", false, GKind.BOOL, default = "0"),
            GSetting("touch_half_areas", "Zones de stick élargies", "Confort tactile.", false, GKind.BOOL, default = "0"),
        ),
        "Coopération" to listOf(
            GSetting("coop_enabled", "Activer la coop", "Le mode coop se construit au démarrage.", true, GKind.BOOL, default = "0"),
            GSetting("coop_name", "Pseudo", "Nom affiché en réseau.", false, GKind.TEXT, default = ""),
            GSetting("coop_room", "Nom de la salle", "Salon coop.", false, GKind.TEXT, default = ""),
            GSetting("coop_tint", "Couleur du marqueur", "0 auto, 1 rouge … 7 blanc.", false, GKind.CHOICE,
                listOf("Auto", "Rouge", "Bleu", "Vert", "Jaune", "Violet", "Noir", "Blanc")
                    .mapIndexed { i, l -> GOption(i.toString(), l) }, "0"),
            GSetting("coop_map_off", "Masquer les joueurs sur la carte", "coop_map_off.", false, GKind.BOOL, default = "0"),
            GSetting("coop_enemyhp", "Vie des ennemis", "Hôte uniquement.", false, GKind.CHOICE,
                listOf(GOption("0", "Off"), GOption("25", "+25 %"), GOption("50", "+50 %"), GOption("75", "+75 %"),
                    GOption("100", "+100 %"), GOption("150", "+150 %"), GOption("200", "+200 %")), "50"),
            GSetting("coop_port", "Port réseau", "1 à 65535.", false, GKind.TEXT, default = "47000"),
        ),
    )
}

/** Construit les lignes de réglages et les ajoute à la carte Paramètres existante. */
object GameSettingsSection {
    fun add(card: LinearLayout, activity: Activity, ui: Ui, animations: Boolean) {
        val file = GameIni.active(activity)

        card.addView(UiKit.divider(activity, ui))
        card.addView(
            UiKit.sectionHeader(activity, ui, "RÉGLAGES DU JEU (raylegends.ini)", Glyph.GEAR, Palette.Gold),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ui.dp(10f) },
        )
        card.addView(
            UiKit.text(activity, ui,
                "Ces réglages sont ceux du menu en jeu, dans le même fichier. Les lignes marquées « redémarrage » " +
                    "s'appliquent au prochain lancement du jeu ; les autres sont lues par le menu en jeu.",
                10f, Palette.TextMuted),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ui.dp(2f); bottomMargin = ui.dp(4f) },
        )

        for ((group, settings) in GameSettingsSchema.GROUPS) {
            val header = UiKit.text(activity, ui, group.uppercase(Locale.FRENCH), 11f, Palette.LeafGreen, bold = true)
            header.letterSpacing = 0.08f
            card.addView(
                header,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = ui.dp(12f); bottomMargin = ui.dp(2f) },
            )
            for (s in settings) card.addView(buildRow(activity, ui, animations, file, s))
        }
    }

    /** Identifiant stable d'un réglage : clé simple ou `clé#bit` pour les options d'overlay. */
    fun settingId(s: GSetting): String = if (s.bit > 0) "${s.key}#${s.bit}" else s.key

    fun findSetting(id: String): GSetting? =
        GameSettingsSchema.GROUPS.asSequence()
            .flatMap { it.second.asSequence() }
            .firstOrNull { settingId(it) == id }

    /** Schéma complet + valeurs courantes de `raylegends.ini`, pour le lanceur WebView. */
    fun schemaJson(context: Context): String {
        val file = GameIni.active(context)
        val root = JSONObject()
        root.put("path", file.absolutePath)
        val groups = JSONArray()
        for ((group, settings) in GameSettingsSchema.GROUPS) {
            val g = JSONObject()
            g.put("name", group)
            val arr = JSONArray()
            for (s in settings) {
                val o = JSONObject()
                o.put("id", settingId(s))
                o.put("key", s.key)
                o.put("title", s.title)
                o.put("desc", s.desc)
                o.put("restart", s.restart)
                o.put("kind", when (s.kind) {
                    GKind.BOOL -> "bool"
                    GKind.CHOICE -> "choice"
                    GKind.TEXT -> "text"
                })
                o.put("value", rawValue(file, s))
                if (s.kind == GKind.BOOL) o.put("on", boolValue(file, s))
                if (s.bit > 0) o.put("bit", s.bit)
                val opts = JSONArray()
                for (opt in s.options) {
                    opts.put(JSONObject().put("value", opt.value).put("label", opt.label))
                }
                o.put("options", opts)
                arr.put(o)
            }
            g.put("settings", arr)
            groups.put(g)
        }
        root.put("groups", groups)
        return root.toString()
    }

    /** Écrit un réglage du jeu dans le même `raylegends.ini` que le menu en jeu. */
    fun writeSetting(context: Context, id: String, value: String): Boolean {
        val s = findSetting(id) ?: return false
        val file = GameIni.active(context)
        when (s.kind) {
            GKind.BOOL -> writeBool(file, s, value == "1" || value.equals("true", ignoreCase = true))
            GKind.CHOICE -> {
                val opt = currentOption(s, value) ?: return false
                GameIni.writeValue(file, s.key, opt.value)
            }
            GKind.TEXT -> GameIni.writeValue(file, s.key, value.trim())
        }
        return true
    }

    private fun rawValue(file: File, s: GSetting): String {
        val map = GameIni.read(file)
        val v = map[s.key]
        if (s.bit > 0) return v ?: s.default
        if (v != null) return v
        return s.default
    }

    private fun boolValue(file: File, s: GSetting): Boolean {
        val raw = rawValue(file, s)
        return if (s.bit > 0) {
            (raw.toIntOrNull() ?: s.default.toIntOrNull() ?: 0) and s.bit != 0
        } else {
            raw == "1" || raw.equals("true", ignoreCase = true)
        }
    }

    private fun writeBool(file: File, s: GSetting, on: Boolean) {
        if (s.bit > 0) {
            val cur = (GameIni.read(file)[s.key]?.toIntOrNull() ?: s.default.toIntOrNull() ?: 0)
            val next = if (on) cur or s.bit else cur and s.bit.inv()
            GameIni.writeValue(file, s.key, next.toString())
        } else {
            GameIni.writeValue(file, s.key, if (on) "1" else "0")
        }
    }

    private fun currentOption(s: GSetting, raw: String): GOption? =
        s.options.firstOrNull { it.value == raw }
            ?: s.options.firstOrNull { it.value.equals(raw, ignoreCase = true) }

    private fun buildRow(activity: Activity, ui: Ui, animations: Boolean, file: File, s: GSetting): View {
        val row = UiKit.glassRow(activity, ui, 12f)
        row.addView(
            UiKit.iconBadge(activity, ui, Glyph.NEXT, Palette.Lagoon, 26f),
            LinearLayout.LayoutParams(ui.dp(26f), ui.dp(26f)),
        )

        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val title = if (s.restart) "${s.title}  ↻" else s.title
        texts.addView(
            UiKit.text(activity, ui, title, 13.5f, Palette.TextPrimary, bold = true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        texts.addView(
            UiKit.text(activity, ui, s.desc, 10.5f, Palette.TextSecondary).apply { setLineSpacing(0f, 1.1f) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = ui.dp(1f) },
        )
        row.addView(
            texts,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = ui.dp(10f) },
        )

        when (s.kind) {
            GKind.BOOL -> {
                val toggle = ToggleSwitchView(activity).apply {
                    animationsEnabled = animations
                    isChecked = boolValue(file, s)
                    setOnCheckedChangeListener { v -> writeBool(file, s, v) }
                }
                row.addView(
                    toggle,
                    LinearLayout.LayoutParams(ui.dp(52f), ui.dp(32f)).apply { marginStart = ui.dp(8f) },
                )
                row.setOnClickListener { toggle.toggle() }
            }
            GKind.CHOICE -> {
                val raw = rawValue(file, s)
                val valueView = UiKit.text(activity, ui, currentOption(s, raw)?.label ?: raw, 12f, Palette.Gold, bold = true)
                valueView.maxLines = 1
                row.addView(
                    valueView,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { marginStart = ui.dp(8f); gravity = Gravity.CENTER_VERTICAL },
                )
                row.setOnClickListener {
                    val cur = rawValue(file, s)
                    val idx = s.options.indexOfFirst { it.value == cur || it.value.equals(cur, ignoreCase = true) }
                    val next = s.options[(if (idx < 0) 0 else idx + 1) % s.options.size]
                    GameIni.writeValue(file, s.key, next.value)
                    valueView.text = next.label
                }
            }
            GKind.TEXT -> {
                val raw = rawValue(file, s)
                val valueView = UiKit.text(activity, ui, raw.ifEmpty { "—" }, 12f, Palette.Gold, bold = true)
                valueView.maxLines = 1
                row.addView(
                    valueView,
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { marginStart = ui.dp(8f); gravity = Gravity.CENTER_VERTICAL },
                )
                row.setOnClickListener {
                    val edit = EditText(activity).apply {
                        setText(rawValue(file, s))
                        inputType = InputType.TYPE_CLASS_TEXT
                    }
                    AlertDialog.Builder(activity)
                        .setTitle(s.title)
                        .setView(edit)
                        .setPositiveButton("OK") { _, _ ->
                            val v = edit.text.toString().trim()
                            GameIni.writeValue(file, s.key, v)
                            valueView.text = v.ifEmpty { "—" }
                        }
                        .setNegativeButton("Annuler", null)
                        .show()
                }
            }
        }
        return row
    }
}
