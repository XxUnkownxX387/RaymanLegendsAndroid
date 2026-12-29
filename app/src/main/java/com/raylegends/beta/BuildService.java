package com.raylegends.beta;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.AssetManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.StatFs;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Construit le code du jeu sur l'appareil (runtime/gamebuild.c), en service de premier
 * plan : la notification suit la progression et un verrou partiel garde le CPU éveillé
 * quand l'écran s'éteint. Le dump est lu sur place ; la bibliothèque compilée et son
 * identifiant sont écrits dans le stockage privé de l'application (<filesDir>/res).
 */
public class BuildService extends Service {

    private static final String TAG = "BuildService";
    private static final String CHANNEL = "build";
    private static final int NOTIFICATION_ID = 1;
    private static final long MIN_FREE_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final int LOG_TAIL_BYTES = 512 * 1024;

    public static final int STATE_IDLE = 0;
    public static final int STATE_RUNNING = 1;
    public static final int STATE_DONE = 2;
    public static final int STATE_ERROR = 3;

    private static final Object STATE_LOCK = new Object();
    private static final Object LOG_LOCK = new Object();

    private static volatile int state = STATE_IDLE;
    private static volatile int percent = 0;
    private static volatile String step = "";
    private static volatile String error = "";
    private static volatile BuildService active;

    private PowerManager.WakeLock wake;
    private Thread worker;

    private static final class BuildFailure extends Exception {
        BuildFailure(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------- API statique

    public static void start(Context c) {
        synchronized (STATE_LOCK) {
            if (state == STATE_RUNNING) return;
            state = STATE_RUNNING;
            percent = 0;
            step = "Préparation…";
            error = "";
        }
        try {
            c.startForegroundService(new Intent(c, BuildService.class));
        } catch (Exception e) {
            Log.w(TAG, "démarrage du service : " + e);
            String msg = "Impossible de démarrer le service de construction : " + e.getMessage();
            appendLog(c, "=== Échec de la construction ===\n" + msg);
            synchronized (STATE_LOCK) {
                state = STATE_ERROR;
                step = "Échec";
                error = msg;
            }
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, BuildService.class));
        } catch (Exception ignored) {
        }
    }

    public static int getState() {
        return state;
    }

    public static int getPercent() {
        return percent;
    }

    public static String getStep() {
        return step;
    }

    public static String getError() {
        return error;
    }

    public static boolean isRunning() {
        return state == STATE_RUNNING;
    }

    /** Vrai si le code du jeu compilé et son identifiant sont présents dans le stockage privé. */
    public static boolean gameCodePresent(Context c) {
        File res = new File(c.getFilesDir(), "res");
        File lib = new File(res, "raymangame.so");
        File id = new File(res, "raymangame.so.id");
        if (!(lib.isFile() && lib.length() > 0 && id.isFile() && id.length() > 0)) return false;
        // The stored id must match this app's expected id: a library built for another
        // version is not usable, so the app offers the build screen instead.
        String expected;
        try {
            expected = expectedGameLibId();
        } catch (UnsatisfiedLinkError e) {
            return true;  // native indisponible : on ne peut pas vérifier
        }
        if (expected == null) return true;
        String actual = readId(id);
        if (actual == null) return false;
        // The expected id is the base id; a library for a game with code mods carries the
        // code mods' fingerprint appended (base + "+<hash>"). The .id file is only a claim:
        // the library itself must carry the same base id embedded in its tables.
        boolean idMatches = expected.equals(actual) || actual.startsWith(expected + "+");
        return idMatches && libraryHasEmbeddedId(lib, expected);
    }

    /**
     * Vérifie, sans charger la bibliothèque, que la .so produite contient bien l'id de base
     * encodé dans ses tables (chaîne ASCII terminée par un octet NUL), et pas seulement le
     * fichier .id qui l'accompagne.
     */
    private static boolean libraryHasEmbeddedId(File lib, String expected) {
        if (lib == null || expected == null || expected.isEmpty()) return false;
        byte[] needle = expected.getBytes(StandardCharsets.US_ASCII);
        byte[] buf = new byte[1 << 16];
        try (InputStream in = new FileInputStream(lib)) {
            int keep = 0;
            int n;
            while ((n = in.read(buf, keep, buf.length - keep)) > 0) {
                int total = keep + n;
                for (int i = 0; i + needle.length < total; i++) {
                    if (buf[i] != needle[0]) continue;
                    boolean same = true;
                    for (int j = 1; j < needle.length; j++) {
                        if (buf[i + j] != needle[j]) {
                            same = false;
                            break;
                        }
                    }
                    if (same && buf[i + needle.length] == 0) return true;
                }
                keep = Math.min(needle.length, total);
                System.arraycopy(buf, total - keep, buf, 0, keep);
            }
        } catch (IOException | SecurityException e) {
            return false;
        }
        return false;
    }

    private static String readId(File id) {
        try {
            StringBuilder sb = new StringBuilder();
            try (InputStream in = new FileInputStream(id)) {
                byte[] buf = new byte[128];
                int n;
                while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, java.nio.charset.StandardCharsets.US_ASCII));
            }
            return sb.toString().trim();
        } catch (IOException | SecurityException e) {
            return null;
        }
    }

    /** Les 512 derniers Kio du journal de construction (vide s'il n'existe pas encore). */
    public static String logText(Context c) {
        File f = new File(c.getFilesDir(), "gamebuild.log");
        synchronized (LOG_LOCK) {
            if (!f.isFile()) return "";
            long length = f.length();
            long skip = Math.max(0L, length - (long) LOG_TAIL_BYTES);
            try (InputStream in = new FileInputStream(f)) {
                long skipped = 0;
                while (skipped < skip) {
                    long n = in.skip(skip - skipped);
                    if (n <= 0) break;
                    skipped += n;
                }
                ByteArrayOutputStream buf = new ByteArrayOutputStream();
                byte[] tmp = new byte[8192];
                int n;
                while ((n = in.read(tmp)) > 0) buf.write(tmp, 0, n);
                String text = new String(buf.toByteArray(), StandardCharsets.UTF_8);
                return skip > 0 ? "… (début du journal tronqué)\n" + text : text;
            } catch (IOException e) {
                Log.w(TAG, "lecture du journal : " + e);
                return "";
            }
        }
    }

    /** Vide le journal au début d'une nouvelle construction. */
    public static void clearLog(Context c) {
        File f = new File(c.getFilesDir(), "gamebuild.log");
        synchronized (LOG_LOCK) {
            try {
                try (OutputStream out = new FileOutputStream(f, false)) {
                    // tronque
                }
            } catch (IOException e) {
                Log.w(TAG, "effacement du journal : " + e);
            }
        }
    }

    /** Ajoute une ligne au journal de construction. */
    public static void appendLog(Context c, String text) {
        File f = new File(c.getFilesDir(), "gamebuild.log");
        synchronized (LOG_LOCK) {
            try {
                File parent = f.getParentFile();
                if (parent != null) parent.mkdirs();
                try (OutputStream out = new FileOutputStream(f, true)) {
                    out.write((text + "\n").getBytes(StandardCharsets.UTF_8));
                }
            } catch (IOException e) {
                Log.w(TAG, "écriture du journal : " + e);
            }
        }
    }

    /**
     * Progression envoyée par le natif (runtime/gamebuild.c, sur le thread de travail).
     * Le nom et la signature sont résolus par JNI : (ILjava/lang/String;)V.
     */
    public static void buildProgress(int pct, String rawStep) {
        int p = Math.max(0, Math.min(100, pct));
        String fr = translateStep(rawStep);
        synchronized (STATE_LOCK) {
            if (state != STATE_RUNNING) return;
            percent = p;
            step = fr;
        }
        BuildService svc = active;
        if (svc != null) svc.updateNotification(p, fr);
    }

    // ---------------------------------------------------------------- Service

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        active = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(
                    new NotificationChannel(CHANNEL, getString(R.string.build_channel),
                            NotificationManager.IMPORTANCE_LOW));
        }
        enterForeground();
        if (wake == null) {
            PowerManager pm = getSystemService(PowerManager.class);
            if (pm != null) wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "raylegends:build");
        }
        if (wake != null && !wake.isHeld()) wake.acquire(4 * 60 * 60 * 1000L);
        if (worker == null || !worker.isAlive()) {
            worker = new Thread(() -> runBuild(startId), "gamebuild");
            worker.start();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (active == this) active = null;
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void enterForeground() {
        Notification n = notification(this, percent, step);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Exception e) {
            Log.w(TAG, "service au premier plan : " + e);
        }
    }

    private void updateNotification(int pct, String text) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        try {
            nm.notify(NOTIFICATION_ID, notification(this, pct, text));
        } catch (Exception e) {
            Log.w(TAG, "notification : " + e);
        }
    }

    private static Notification notification(Context c, int pct, String text) {
        String body = text == null || text.isEmpty() ? c.getString(R.string.build_text) : text;
        Notification.Builder b = new Notification.Builder(c, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(c.getString(R.string.build_title))
                .setContentText(body)
                .setProgress(100, Math.max(pct, 0), pct < 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
        if (open != null) {
            b.setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE));
        }
        return b.build();
    }

    // --------------------------------------------------------------- Travail

    private void runBuild(int startId) {
        Context ctx = getApplicationContext();
        try {
            runBuildOrThrow(ctx);
        } catch (BuildFailure e) {
            markError(ctx, e.getMessage());
        } catch (Throwable t) {
            Log.e(TAG, "construction en échec", t);
            String detail = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
            markError(ctx, "Erreur inattendue pendant la construction : " + detail);
        } finally {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf(startId);
        }
    }

    private static void setStep(String text) {
        synchronized (STATE_LOCK) {
            if (state == STATE_RUNNING) step = text;
        }
        BuildService svc = active;
        if (svc != null) svc.updateNotification(percent, text);
    }

    private static void markError(Context ctx, String message) {
        String msg = message == null || message.trim().isEmpty()
                ? "La construction du code du jeu a échoué."
                : message;
        appendLog(ctx, "=== Échec de la construction ===\n" + msg);
        synchronized (STATE_LOCK) {
            state = STATE_ERROR;
            step = "Échec";
            error = msg;
        }
    }

    private void runBuildOrThrow(Context ctx) throws BuildFailure {
        File files = ctx.getFilesDir();
        File gen = new File(files, "gen");
        File gameDir = new File(GameActivity.GAME_DIR);
        File nativeDir = new File(ctx.getApplicationInfo().nativeLibraryDir);

        clearLog(ctx);

        setStep("Extraction des outils…");
        try {
            String[] top = ctx.getAssets().list("gen");
            if (top == null || top.length == 0) {
                throw new BuildFailure(
                        "Les outils de compilation sont absents de cette application (assets/gen manquant).");
            }
            unpackGen(ctx, gen);
        } catch (IOException e) {
            throw new BuildFailure("Impossible de préparer les outils de compilation : " + e.getMessage());
        }

        setStep("Vérification des fichiers…");
        checkDump(gameDir);
        checkFreeSpace(files);

        setEnv("LARECOMP_NATIVE_LIB_DIR", nativeDir.getAbsolutePath());
        setEnv("LARECOMP_APP", ctx.getPackageName());
        setEnv("LARECOMP_NO_LAUNCHER", "1");
        setEnv("LARECOMP_GAME_DIR", gameDir.getAbsolutePath());
        setEnv("LARECOMP_GEN_DIR", gen.getAbsolutePath());
        setEnv("LARECOMP_INTERNAL_DIR", files.getAbsolutePath());

        setStep("Chargement du moteur…");
        try {
            System.loadLibrary("SDL3");
            System.loadLibrary("shaderc_shared");
            System.loadLibrary("main");
        } catch (Throwable t) {
            throw new BuildFailure("Impossible de charger le runtime natif : " + t.getMessage());
        }

        int jobs = computeJobs(ctx);
        String why = nativeBuild(
                gameDir.getAbsolutePath(),
                gen.getAbsolutePath(),
                nativeDir.getAbsolutePath(),
                files.getAbsolutePath(),
                jobs);
        if (why != null && !why.isEmpty()) {
            throw new BuildFailure(translateBuildError(why));
        }

        synchronized (STATE_LOCK) {
            state = STATE_DONE;
            percent = 100;
            step = "Terminé";
            error = "";
        }
        appendLog(ctx, "=== Construction réussie ===");
    }

    private static void setEnv(String name, String value) {
        try {
            Os.setenv(name, value, true);
        } catch (ErrnoException ignored) {
        }
    }

    private static void checkDump(File gameDir) throws BuildFailure {
        if (!gameDir.isDirectory()) {
            throw new BuildFailure(
                    "Dossier du jeu introuvable : " + gameDir.getAbsolutePath()
                            + ". Vérifiez l'accès « Tous les fichiers » et la présence du dump.");
        }
        StringBuilder problems = new StringBuilder();
        checkReadable(new File(gameDir, "exefs/main"), "exefs/main", problems);
        checkReadable(new File(gameDir, "exefs/sdk"), "exefs/sdk", problems);
        checkReadable(new File(gameDir, "exefs/main.npdm"), "exefs/main.npdm", problems);

        File romfsDir = new File(gameDir, "romfs");
        File romfsBin = new File(gameDir, "romfs.bin");
        String dirWhy = null;
        if (!romfsDir.isDirectory() || !romfsDir.canRead()) {
            dirWhy = "romfs/ absent ou illisible";
        } else {
            String[] entries = romfsDir.list();
            if (entries == null) dirWhy = "romfs/ illisible";
            else if (entries.length == 0) dirWhy = "romfs/ vide";
        }
        String binWhy = null;
        if (!romfsBin.isFile()) binWhy = "romfs.bin absent";
        else binWhy = readableWhy(romfsBin);
        if (dirWhy != null && binWhy != null) {
            problems.append("\n- données du jeu manquantes : ").append(dirWhy).append(" et ").append(binWhy);
        }

        if (problems.length() > 0) {
            throw new BuildFailure(
                    "Fichiers du jeu manquants ou illisibles dans " + gameDir.getAbsolutePath() + " :"
                            + problems
                            + "\nVérifiez le dump et l'accès « Tous les fichiers ».");
        }
    }

    private static void checkReadable(File f, String label, StringBuilder problems) {
        String why = readableWhy(f);
        if (why != null) problems.append("\n- ").append(label).append(" : ").append(why);
    }

    private static String readableWhy(File f) {
        if (!f.isFile()) return "fichier absent";
        try (InputStream in = new FileInputStream(f)) {
            if (in.read() < 0) return "fichier vide";
            return null;
        } catch (IOException | SecurityException e) {
            return "illisible (" + e.getMessage() + ")";
        }
    }

    private static void checkFreeSpace(File files) throws BuildFailure {
        long avail;
        try {
            StatFs stat = new StatFs(files.getAbsolutePath());
            avail = stat.getAvailableBytes();
        } catch (IllegalArgumentException e) {
            throw new BuildFailure("Impossible de vérifier l'espace libre : " + e.getMessage());
        }
        if (avail < MIN_FREE_BYTES) {
            String gb = String.format(Locale.US, "%.1f", avail / (1024.0 * 1024.0 * 1024.0));
            throw new BuildFailure(
                    "Espace libre insuffisant dans le stockage interne : " + gb
                            + " Go disponibles, 2 Go minimum requis pour la compilation.");
        }
    }

    private static int computeJobs(Context ctx) {
        int cores = Runtime.getRuntime().availableProcessors();
        int ramGb = 2;
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            ramGb = (int) (info.totalMem / (1024L * 1024L * 1024L));
        }
        int jobs = Math.min(cores, ramGb - 2);
        return Math.max(1, jobs);
    }

    // ---------------------------------------------------- Extraction de assets/gen

    private static void unpackGen(Context ctx, File dir) throws IOException {
        AssetManager am = ctx.getAssets();
        String[] top = am.list("gen");
        if (top == null || top.length == 0) throw new IOException("assets/gen absent");
        String stamp;
        try (InputStream in = am.open("gen.id")) {
            stamp = "sha256:" + new String(readAll(in), StandardCharsets.US_ASCII).trim();
        } catch (IOException missingFingerprint) {
            try {
                stamp = "install:" + ctx.getPackageManager()
                        .getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
            } catch (Exception e) {
                throw new IOException("version de l'application inconnue", e);
            }
        }
        File st = new File(dir, ".stamp");
        if (st.isFile() && stamp.equals(readSmall(st))) return;
        deleteTree(dir);
        copyAssetTree(am, "gen", dir);
        try (OutputStream out = new FileOutputStream(st)) {
            out.write(stamp.getBytes(StandardCharsets.UTF_8));
        }
        Log.i(TAG, "outils gen extraits dans " + dir);
    }

    private static void copyAssetTree(AssetManager am, String from, File to) throws IOException {
        String[] names = am.list(from);
        if (names == null || names.length == 0) {
            try (InputStream in = am.open(from)) {
                File parent = to.getParentFile();
                if (parent != null) parent.mkdirs();
                copyStream(in, to);
            } catch (IOException e) {
                to.mkdirs();
            }
            return;
        }
        to.mkdirs();
        for (String n : names) copyAssetTree(am, from + "/" + n, new File(to, n));
    }

    private static void copyStream(InputStream in, File dst) throws IOException {
        try (OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static String readSmall(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) {
            for (File child : children) deleteTree(child);
        }
        f.delete();
    }

    // ------------------------------------------------------------- Messages

    private static String translateStep(String s) {
        if (s == null) return "";
        switch (s) {
            case "Reading the game code...":
                return "Lecture du code du jeu…";
            case "Recompiling...":
                return "Recompilation du code du jeu…";
            case "Finishing...":
                return "Finalisation…";
            default:
                return s;
        }
    }

    private static String translateBuildError(String why) {
        if (why == null) why = "";
        if (why.startsWith("the game code builder is missing")) {
            return "Les outils de compilation sont absents de cette application.";
        }
        if (why.startsWith("the game code builder didn't start")) {
            return "Le générateur de code n'a pas pu démarrer.";
        }
        if (why.startsWith("the game code couldn't be prepared")) {
            return "La préparation du code du jeu a échoué. Détail : " + why;
        }
        if (why.startsWith("the compiler didn't start")) {
            return "Le compilateur n'a pas pu démarrer.";
        }
        if (why.startsWith("the game code didn't compile")) {
            if (why.contains("Android stopped the compiler")) {
                return "Android a arrêté le compilateur, généralement par manque de mémoire vive (RAM). "
                        + "Détail : " + why;
            }
            if (why.contains("the compiler crashed")) {
                return "Le compilateur a planté. Détail : " + why;
            }
            return "La compilation du code du jeu a échoué. Détail : " + why;
        }
        if (why.startsWith("the game code didn't link")) {
            return "L'édition de liens du code du jeu a échoué. Détail : " + why;
        }
        if (why.startsWith("the game code built has the wrong id")) {
            return "Le code du jeu compilé a un identifiant incorrect. Détail : " + why;
        }
        if (why.startsWith("the game code couldn't be saved")) {
            return "Le code du jeu compilé n'a pas pu être enregistré dans le stockage privé.";
        }
        if (why.startsWith("internal storage is unavailable")) {
            return "Le stockage interne de l'application est indisponible.";
        }
        if (why.startsWith("the game code's folder is unavailable")) {
            return "Le dossier de sortie du code du jeu est indisponible.";
        }
        if (why.startsWith("missing build paths")) {
            return "Chemins de construction manquants.";
        }
        return "La construction du code du jeu a échoué. Détail : " + why;
    }

    private static native String nativeBuild(
            String gameDir, String genDir, String nativeLibDir, String internalDir, int jobs);

    private static native String expectedGameLibId();
}
