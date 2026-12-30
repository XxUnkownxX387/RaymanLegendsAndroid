package com.raylegends.beta;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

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
        return readNsoHeader(file) != null;
    }

    /** En-tête NSO : signature NSO0 + build id (32 octets à 0x40..0x5f). */
    private static final int NSO_HEADER_SIZE = 0x60;

    private static byte[] readNsoHeader(File file) {
        if (file == null || !file.isFile()) return null;
        byte[] header = new byte[NSO_HEADER_SIZE];
        try (FileInputStream in = new FileInputStream(file)) {
            int offset = 0;
            while (offset < header.length) {
                int n = in.read(header, offset, header.length - offset);
                if (n <= 0) break;
                offset += n;
            }
            if (offset < header.length) return null;
        } catch (IOException | SecurityException e) {
            return null;
        }
        if ((header[0] & 0xFF) != 'N'
                || (header[1] & 0xFF) != 'S'
                || (header[2] & 0xFF) != 'O'
                || (header[3] & 0xFF) != '0') {
            return null;
        }
        return header;
    }

    /**
     * Builds connus du runtime (mêmes 8 premiers octets que la table k_builds de
     * runtime/loader.c : lus à 0x40..0x47 dans l'en-tête NSO).
     */
    private static final class KnownBuild {
        final String id;
        final int version;
        final String label;

        KnownBuild(String id, int version, String label) {
            this.id = id;
            this.version = version;
            this.label = label;
        }
    }

    private static final KnownBuild[] KNOWN_BUILDS = {
            new KnownBuild("2094f152836683a3", 100, "1.0.0"),
            new KnownBuild("8e9978d50bdd20b4", 160, "1.6.0"),
            new KnownBuild("de0b6ac4efc1dda7", 182, "1.8.2"),
            new KnownBuild("cd57b23fa4bbad65", 190, "1.9.0"),
    };

    /** Résultat de la lecture de l'en-tête du main (version / build id). */
    public static final class MainInfo {
        public final boolean valid;
        public final String buildId;
        public final String fullBuildId;
        public final int version;
        public final String versionLabel;
        public final boolean known;
        public final String detectedLine;
        public final String warning;

        MainInfo(boolean valid, String buildId, String fullBuildId, int version,
                 String versionLabel, boolean known, String detectedLine, String warning) {
            this.valid = valid;
            this.buildId = buildId;
            this.fullBuildId = fullBuildId;
            this.version = version;
            this.versionLabel = versionLabel;
            this.known = known;
            this.detectedLine = detectedLine;
            this.warning = warning;
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        return sb.toString();
    }

    /**
     * Lit exefs/main dans le dossier donné et identifie la version du main à partir
     * des 8 premiers octets du build id (0x40..0x47), comme runtime/loader.c. Le
     * build id complet (32 octets, 0x40..0x5f) est aussi exposé. Si le build n'est
     * pas reconnu, known=false et warning contient un avertissement explicite.
     */
    public static MainInfo inspectMain(String path) {
        if (path == null || path.trim().isEmpty()) return invalidMainInfo();
        return inspectMainFile(new File(new File(path.trim()), "exefs/main"));
    }

    public static MainInfo inspectMainFile(File mainFile) {
        byte[] header = readNsoHeader(mainFile);
        if (header == null) return invalidMainInfo();
        byte[] full = new byte[32];
        System.arraycopy(header, 0x40, full, 0, full.length);
        byte[] id8 = new byte[8];
        System.arraycopy(header, 0x40, id8, 0, id8.length);
        String buildId = hex(id8);
        String fullBuildId = hex(full);
        for (KnownBuild known : KNOWN_BUILDS) {
            if (known.id.equals(buildId)) {
                String line = "Version du main détectée : " + known.label + " (build " + buildId + ")";
                return new MainInfo(true, buildId, fullBuildId, known.version,
                        known.label, true, line, "");
            }
        }
        String line = "Version du main détectée : inconnue (build " + buildId + ")";
        String warning = "Avertissement : main non reconnu (" + buildId
                + "). Le runtime ne connaît pas cette version du jeu.";
        return new MainInfo(true, buildId, fullBuildId, 0, "inconnue", false, line, warning);
    }

    private static MainInfo invalidMainInfo() {
        return new MainInfo(false, "", "", 0, "illisible", false,
                "Version du main détectée : illisible (exefs/main absent ou non NSO)",
                "Avertissement : exefs/main absent, illisible ou non NSO.");
    }
}
