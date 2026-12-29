package com.raylegends.beta;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Résolution et validation du dossier du jeu.
 *
 * Le chemin codé en dur (l'ancien /storage/emulated/0/MASU/EXTRACTED/01005FF002E2A000)
 * est remplacé par un choix libre : le bouton « Choisir le dossier du jeu » enregistre
 * le dossier choisi dans les mêmes SharedPreferences que SettingsStore
 * (fichier "rl_ui_settings", clé "game_dir"). Sans choix, le dossier par défaut est
 * utilisé.
 *
 * Le dossier choisi doit contenir exefs/main (le main du jeu, vérifié : fichier
 * lisible avec la signature NSO0) et romfs/ (le système de fichiers ROM).
 * Aucun fichier n'est supprimé ni modifié.
 * Les chemins avec espaces et crochets sont gérés : le chemin est utilisé tel quel
 * (File), jamais découpé.
 */
public class GameDir {

    /** Dossier par défaut (l'ancien chemin codé en dur). */
    public static final String DEFAULT =
            "/storage/emulated/0/MASU/EXTRACTED/01005FF002E2A000";

    private static final String PREFS_NAME = "rl_ui_settings";
    private static final String KEY_GAME_DIR = "game_dir";

    /** Dossier choisi, ou le dossier par défaut s'il n'y a pas de choix. */
    public static String get(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String dir = prefs.getString(KEY_GAME_DIR, null);
        if (dir == null || dir.trim().isEmpty()) return DEFAULT;
        return dir.trim();
    }

    /** Enregistre le dossier choisi (l'entrée est mémorisée telle quelle, sans découpage). */
    public static void set(Context context, String path) {
        if (path == null || path.trim().isEmpty()) return;
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putString(KEY_GAME_DIR, path.trim()).apply();
    }

    /**
     * Renvoie la liste des éléments manquants pour que le dossier soit utilisable :
     * le dossier doit exister et contenir exefs/main (main lisible avec la signature
     * NSO0) et romfs/ (répertoire). Vide si le dossier est valide.
     */
    public static List<String> problems(String path) {
        List<String> problems = new ArrayList<>();
        if (path == null || path.trim().isEmpty()) {
            problems.add("dossier du jeu non défini");
            return problems;
        }
        String dirPath = path.trim();
        File dir = new File(dirPath);
        if (!dir.isDirectory()) {
            problems.add("dossier introuvable : " + dirPath);
            return problems;
        }
        if (!isUsableMain(new File(dir, "exefs/main"))) {
            problems.add("exefs/main absent, illisible ou non NSO");
        }
        if (!new File(dir, "romfs").isDirectory()) {
            problems.add("romfs/ absent ou illisible");
        }
        return problems;
    }

    /**
     * Le main choisi est compatible s'il est un fichier lisible commençant par la
     * signature NSO0 (executable Nintendo Switch).
     */
    private static boolean isUsableMain(File file) {
        if (!file.isFile()) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] magic = new byte[4];
            int n = in.read(magic);
            if (n < 4) return false;
            return (magic[0] & 0xFF) == 'N'
                    && (magic[1] & 0xFF) == 'S'
                    && (magic[2] & 0xFF) == 'O'
                    && (magic[3] & 0xFF) == '0';
        } catch (IOException | SecurityException e) {
            return false;
        }
    }
}
