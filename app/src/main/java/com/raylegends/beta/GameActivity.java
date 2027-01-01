package com.raylegends.beta;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.AssetManager;
import android.content.res.Configuration;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.system.Os;
import android.system.ErrnoException;
import android.util.Log;
import android.view.Display;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Activité SDL du runtime natif.
 *
 * Le code natif (runtime/main.c, chargé par libmain.so via SDL) est démarré par
 * SDLActivity : cette activité prépare ce que le code natif attend avant
 * super.onCreate(...) :
 * - les variables d'environnement (LARECOMP_*) ;
 * - les assets "res" copiés dans <filesDir>/res (ex. res/DejaVuSans.ttf).
 *
 * Les callbacks JNI du natif (runtime/platform/android.c, runtime/ui/mods_tab.mm,
 * runtime/ui/coop_menu.mm) sont des stubs no-op ici : le natif les résout par
 * nom via GetStaticMethodID / GetMethodID sur la classe de l'activité.
 */
public class GameActivity extends SDLActivity {

    private static final String TAG = "GameActivity";
    private static final long DEVICE_STATS_PERIOD_MS = 1000L;
    private Handler deviceStatsHandler;
    private final Runnable deviceStatsTask = new Runnable() {
        @Override
        public void run() {
            reportDeviceStats();
            Handler h = deviceStatsHandler;
            if (h != null) h.postDelayed(this, DEVICE_STATS_PERIOD_MS);
        }
    };

    @Override
    protected String[] getLibraries() {
        // SDL charge aussi libshaderc_shared.so (les shaders du runtime) ;
        // "main" est le runtime lui-même (libmain.so).
        return new String[] { "SDL3", "shaderc_shared", "main" };
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 1) Variables d'environnement AVANT super.onCreate : le code natif les lit
        //    au démarrage (getenv), notamment LARECOMP_NATIVE_LIB_DIR pour
        //    adrenotools et LARECOMP_GAME_DIR pour les données du jeu.
        setEnv("LARECOMP_NATIVE_LIB_DIR", getApplicationInfo().nativeLibraryDir);
        setEnv("LARECOMP_APP", getPackageName());
        setEnv("LARECOMP_NO_LAUNCHER", "1");
        setEnv("LARECOMP_GAME_DIR", GameDir.get(this));
        setEnv("LARECOMP_INTERNAL_DIR", getFilesDir().getAbsolutePath());

        // 2) Copier les assets "res" vers <filesDir>/res AVANT super.onCreate.
        try {
            copyAssetsResToFiles();
        } catch (IOException e) {
            Log.e(TAG, "copy assets/res failed", e);
        }

        super.onCreate(savedInstanceState);

        // La fenêtre reste contrôlable même si le runtime met le système en veille.
        // setShowWhenLocked / setTurnScreenOn sont des méthodes d'Activity (API 27+).
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        startDeviceStatsReporter();
    }

    @Override
    protected void onDestroy() {
        stopDeviceStatsReporter();
        super.onDestroy();
    }

    // Battery / thermal state for the native runtime (runtime/platform/android.c nativeDeviceStats:
    // thermal cap in hle/framepace.c and the [frame] diagnostic summary). Public Android APIs only.
    private void startDeviceStatsReporter() {
        stopDeviceStatsReporter();
        deviceStatsHandler = new Handler(Looper.getMainLooper());
        deviceStatsHandler.post(deviceStatsTask);
    }

    private void stopDeviceStatsReporter() {
        Handler h = deviceStatsHandler;
        deviceStatsHandler = null;
        if (h != null) h.removeCallbacks(deviceStatsTask);
    }

    private static void reportDeviceStats() {
        try {
            Context ctx = getContext();
            if (ctx == null) return;
            float battTempC = -1f, battPct = -1f, watts = -1f, headroom = -1f;
            int thermal = -1, plugged = -1;
            if (Build.VERSION.SDK_INT >= 29) {
                PowerManager pm = ctx.getSystemService(PowerManager.class);
                if (pm != null) {
                    thermal = pm.getCurrentThermalStatus();
                    if (Build.VERSION.SDK_INT >= 30) {
                        headroom = pm.getThermalHeadroom(10);
                        if (Float.isNaN(headroom) || Float.isInfinite(headroom)) headroom = -1f;
                    }
                }
            }
            int voltageMv = 0;
            try {
                Intent b = ctx.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int temp = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
                    if (temp != Integer.MIN_VALUE) battTempC = temp / 10f;
                    int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, Integer.MIN_VALUE);
                    int scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, Integer.MIN_VALUE);
                    if (level != Integer.MIN_VALUE && scale > 0) battPct = level * 100f / scale;
                    plugged = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
                    voltageMv = b.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0);
                }
            } catch (Throwable t) {
                if (!deviceStatsBatteryWarned) {
                    deviceStatsBatteryWarned = true;
                    Log.w(TAG, "battery intent unavailable", t);
                }
            }
            if (voltageMv > 0) {
                BatteryManager bm = ctx.getSystemService(BatteryManager.class);
                if (bm != null) {
                    long currentUa = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    if (currentUa != Long.MIN_VALUE && currentUa != Integer.MIN_VALUE)
                        watts = (float)(Math.abs((double)currentUa) * voltageMv / 1e9);
                }
            }
            nativeDeviceStats(battTempC, battPct, watts, thermal, headroom, plugged);
        } catch (Throwable t) {
            // Native library not loaded yet / old build: retry on the next period.
            if (!deviceStatsNativeWarned) {
                deviceStatsNativeWarned = true;
                Log.w(TAG, "device stats report failed", t);
            }
        }
    }

    private static boolean deviceStatsBatteryWarned;
    private static boolean deviceStatsNativeWarned;

    // Le manifest demande sensorLandscape + configChanges pour cette activité :
    // une rotation ne recrée pas l'activité (sinon SDLActivity.onCreate verrouille
    // l'app avec System.exit(0) sur la recréation non autorisée). Le code natif
    // doit voir la nouvelle orientation : on propage la rotation courante à SDL.
    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        int rotation = SDLActivity.getCurrentRotation();
        SDLActivity.onNativeRotationChanged(rotation);
        Log.i(TAG, "configuration changed: rotation=" + rotation);
    }

    // SDL demande la orientation à la création de la fenêtre (setOrientationBis, appelé
    // depuis Android_CreateWindow via le JNI). Sans hint, il choisit SENSOR_PORTRAIT si la
    // taille initiale est portrait, ce qui écrase le manifest sensorLandscape. On impose
    // donc le paysage sensoriel : hint "LandscapeLeft LandscapeRight".
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {
        super.setOrientationBis(w, h, resizable, "LandscapeLeft LandscapeRight");
    }

    // ------------------------------------------------------------- Environnement

    private static void setEnv(String name, String value) {
        try {
            Os.setenv(name, value, true);
        } catch (ErrnoException ignored) {
            // (setenv Android échoue rarement sur ces clés)
        }
    }

    // ------------------------------------------------------------- Copie des assets

    /**
     * Copie tout l'asset "res" vers <filesDir>/res : chaque fichier de l'asset
     * "res" (ex. res/DejaVuSans.ttf) est copié à <filesDir>/res/<relativePath>.
     * Les fichiers sont d'abord extraits dans un répertoire temporaire, puis
     * copiés récursivement (recursiveCopy) dans <filesDir>/res.
     */
    private void copyAssetsResToFiles() throws IOException {
        copyAssetDirToRes("res");
        copyAssetDirToRes("licenses");
    }

    // Copie un répertoire d'assets sous <filesDir>/res : "res" à la racine (ex. res/DejaVuSans.ttf),
    // "licenses" dans res/licenses/ (ex. res/licenses/runtime.txt, lu par rt_resource).
    private void copyAssetDirToRes(String assetDir) throws IOException {
        AssetManager am = getAssets();
        String[] names = am.list(assetDir);
        if (names == null || names.length == 0) return;
        File stage = new File(getFilesDir(), ".asset_stage");
        deleteRecursively(stage);
        stage.mkdirs();
        copyAssetTree(am, assetDir, stage);
        File res = new File(getFilesDir(), "res");
        File dest = "res".equals(assetDir) ? res : new File(res, assetDir);
        recursiveCopy(stage, dest);
        deleteRecursively(stage);
    }

    private static void copyAssetTree(AssetManager am, String assetPath, File dst) throws IOException {
        String[] children = am.list(assetPath);
        if (children == null || children.length == 0) {
            dst.getParentFile().mkdirs();
            copyAsset(am, assetPath, dst);
            return;
        }
        dst.mkdirs();
        for (String child : children) copyAssetTree(am, assetPath + "/" + child, new File(dst, child));
    }

    private static void deleteRecursively(File dir) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) deleteRecursively(child);
            else child.delete();
        }
        dir.delete();
    }

    // Copie récursive d'un répertoire de fichiers vers un répertoire de destination.
    private static void recursiveCopy(File srcDir, File destDir) throws IOException {
        if (srcDir == null || !srcDir.exists()) return;
        if (srcDir.isFile()) {
            destDir.getParentFile().mkdirs();
            copyFile(srcDir, destDir);
            return;
        }
        if (!destDir.exists() && !destDir.mkdirs()) {
            throw new IOException("cannot create directory " + destDir);
        }
        File[] children = srcDir.listFiles();
        if (children == null) return;
        for (File child : children) {
            File target = new File(destDir, child.getName());
            if (child.isDirectory()) {
                recursiveCopy(child, target);
            } else {
                copyFile(child, target);
            }
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void copyAsset(AssetManager am, String assetPath, File dst) throws IOException {
        try (InputStream in = am.open(assetPath);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    // ------------------------------------------------------------- Stubs JNI
    // Le natif (runtime/platform/android.c, runtime/ui/mods_tab.mm, runtime/ui/coop_menu.mm)
    // résout ces méthodes sur la classe de l'activité (GetStaticMethodID pour les
    // statiques, GetMethodID pour les instances).

    // Statiques (runtime/platform/android.c).
    public static void vibrateDevice(int amplitude, int ms) {
    }

    public static void gameRunning(boolean on) {
    }

    public static void setMulticastLock(boolean on) {
    }

    public static void setWifiLock(boolean on) {
    }

    @SuppressWarnings("deprecation")
    public static float maxRefreshRate() {
        try {
            Activity act = getContext();
            if (act == null) return 60f;
            Display display = act.getWindowManager().getDefaultDisplay();
            if (display == null) return 60f;
            Display.Mode current = display.getMode();
            float best = current != null ? current.getRefreshRate() : display.getRefreshRate();
            Display.Mode[] modes = display.getSupportedModes();
            if (modes != null && current != null) {
                for (Display.Mode m : modes) {
                    if (m.getPhysicalWidth() == current.getPhysicalWidth() &&
                        m.getPhysicalHeight() == current.getPhysicalHeight())
                        best = Math.max(best, m.getRefreshRate());
                }
            }
            return best > 0f ? best : 60f;
        } catch (Throwable t) {
            return 60f;
        }
    }

    private static native void nativeDeviceStats(float battTempC, float battPct, float watts,
                                                 int thermal, float headroom, int plugged);

    public static boolean driverErrorDialog(String msg) {
        return false;
    }

    // openLog : (Z)I -> l'activité renvoie le ParcelFileDescriptor (fd) ; closeLog : ()V.
    public static int openLog(boolean on) {
        return 0;
    }

    public static void closeLog() {
    }

    // Statiques (runtime/ui/mods_tab.mm).
    public static void importBnp(String path) {
    }

    public static void importModInPlace(String path) {
    }

    public static void importMod(String path) {
    }

    public static void importCheat(String path) {
    }

    // Instances (runtime/ui/coop_menu.mm : GetMethodID sur l'activité).
    public void showCoopVoiceTest() {
    }

    public int coopVoiceCommand(int a, int b, int c) {
        return 0;
    }
}
