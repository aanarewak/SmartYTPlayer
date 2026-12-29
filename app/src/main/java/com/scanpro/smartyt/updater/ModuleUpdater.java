package com.scanpro.smartyt.updater;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.scanpro.smartyt.core.HttpClientProvider;
import dalvik.system.DexClassLoader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import okhttp3.CacheControl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONObject;

public class ModuleUpdater {
    private static final String TAG = "ModuleUpdater";
    private static final String PREFS_NAME = "smartyt_prefs";
    private static final String KEY_MODULE_VERSION = "module_version";
    private static final String KEY_MODULE_FILE = "module_file";
    private static final String KEY_CONFIG_VERSION = "config_version";
    private static final String KEY_CONFIG_JSON = "config_json";

    public interface UpdateListener {
        void onResult(boolean updated, int version, String message);
    }

    private final Context context;
    private final OkHttpClient client;
    private final SharedPreferences prefs;
    private volatile DexClassLoader cachedLoader;
    private volatile String cachedLoaderFile = "";

    public ModuleUpdater(Context context) {
        this.context = context.getApplicationContext();
        this.client = HttpClientProvider.getClient();
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public void checkAndUpdateAsync(String versionUrl) {
        checkAndUpdateAsync(versionUrl, null);
    }

    public void checkAndUpdateAsync(String versionUrl, UpdateListener listener) {
        new Thread(() -> {
            cleanupOldModules(prefs.getString(KEY_MODULE_FILE, ""));
            boolean anyUpdated = false;
            int latestVersion = prefs.getInt(KEY_MODULE_VERSION, 0);
            String msg = "Modul sudah terbaru";

            try {
                Request req = new Request.Builder().url(withCacheBuster(versionUrl)).cacheControl(CacheControl.FORCE_NETWORK).header("Cache-Control", "no-cache").build();
                try (Response res = client.newCall(req).execute()) {
                    if (!res.isSuccessful() || res.body() == null) {
                        notifyResult(listener, false, latestVersion, "Server update tidak merespons");
                        return;
                    }
                    JSONObject json = new JSONObject(res.body().string());

                    // 1. Update config JSON (clientVersion, fallback API URL, dsb.)
                    int remoteCfgVer = json.optInt("config_version", 0);
                    int localCfgVer = prefs.getInt(KEY_CONFIG_VERSION, 0);
                    JSONObject cfgObj = json.optJSONObject("config");
                    if (remoteCfgVer > localCfgVer && cfgObj != null) {
                        prefs.edit()
                                .putInt(KEY_CONFIG_VERSION, remoteCfgVer)
                                .putString(KEY_CONFIG_JSON, cfgObj.toString())
                                .apply();
                        anyUpdated = true;
                        msg = "Konfigurasi engine v" + remoteCfgVer + " diperbarui";
                    }

                    // 2. Update file .dex extractor dinamis (opsional jika ada perubahan besar)
                    int remoteDexVer = json.optInt("version", 0);
                    String dexUrl = json.optString("dex_url", "");
                    String dexSha256 = json.optString("dex_sha256", "");
                    int localDexVer = prefs.getInt(KEY_MODULE_VERSION, 0);

                    if (remoteDexVer > localDexVer && !dexUrl.isEmpty()) {
                        downloadDexModule(dexUrl, remoteDexVer, dexSha256);
                        anyUpdated = true;
                        latestVersion = remoteDexVer;
                        msg = "Modul extractor v" + remoteDexVer + " siap digunakan";
                    }
                }
                notifyResult(listener, anyUpdated, latestVersion, msg);
            } catch (Exception e) {
                Log.e(TAG, "Gagal cek update modul: " + e.getMessage());
                notifyResult(listener, false, latestVersion, "Cek update gagal: " + e.getMessage() + com.scanpro.smartyt.core.TrustedSsl.diagIfSsl(e.getMessage()));
            }
        }).start();
    }

    private void downloadDexModule(String url, int version, String expectedSha256) throws Exception {
        File dir = getModulesDir();
        File tmpFile = new File(dir, "extractor_v" + version + ".tmp");
        File finalFile = new File(dir, "extractor_v" + version + ".dex");

        Request req = new Request.Builder().url(url).build();
        try (Response res = client.newCall(req).execute()) {
            if (!res.isSuccessful() || res.body() == null) {
                throw new IOException("HTTP " + res.code());
            }
            try (InputStream in = res.body().byteStream();
                 FileOutputStream out = new FileOutputStream(tmpFile)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            }
        }

        if (tmpFile.length() == 0) {
            tmpFile.delete();
            throw new IOException("File modul kosong");
        }

        if (expectedSha256 != null && !expectedSha256.trim().isEmpty()) {
            String actual = computeSha256(tmpFile);
            if (!actual.equalsIgnoreCase(expectedSha256.trim())) {
                tmpFile.delete();
                throw new SecurityException("Checksum SHA-256 modul tidak cocok");
            }
        }

        if (finalFile.exists()) {
            finalFile.delete();
        }
        if (!tmpFile.renameTo(finalFile)) {
            tmpFile.delete();
            throw new IOException("Gagal memindahkan file modul");
        }
        // Wajib read-only di Android 14+ (API 34) sebelum dimuat DexClassLoader
        finalFile.setReadOnly();

        prefs.edit()
                .putInt(KEY_MODULE_VERSION, version)
                .putString(KEY_MODULE_FILE, finalFile.getName())
                .apply();
        cachedLoader = null;
        cachedLoaderFile = "";
    }

    private static String withCacheBuster(String url) {
        String sep = url.contains("?") ? "&" : "?";
        return url + sep + "t=" + System.currentTimeMillis();
    }

    public DexClassLoader loadModule() {
        String activeName = prefs.getString(KEY_MODULE_FILE, "");
        if (activeName == null || activeName.isEmpty()) return null;

        File dexFile = new File(getModulesDir(), activeName);
        if (!dexFile.exists() || dexFile.length() == 0) return null;
        if (dexFile.canWrite()) {
            dexFile.setReadOnly();
        }

        // getCodeCacheDir() baru ada di Android 5.0 (API 21)
        File optDir = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
                ? context.getCodeCacheDir()
                : context.getDir("dex_opt", Context.MODE_PRIVATE);

        if (cachedLoader != null && activeName.equals(cachedLoaderFile)) {
            return cachedLoader;
        }
        DexClassLoader loader = new DexClassLoader(
                dexFile.getAbsolutePath(),
                optDir.getAbsolutePath(),
                null,
                context.getClassLoader()
        );
        cachedLoaderFile = activeName;
        cachedLoader = loader;
        return loader;
    }

    public JSONObject getModuleConfig() {
        String raw = prefs.getString(KEY_CONFIG_JSON, "");
        if (raw == null || raw.isEmpty()) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return null;
        }
    }

    public int getInstalledModuleVersion() {
        return prefs.getInt(KEY_MODULE_VERSION, 0);
    }

    public int getInstalledConfigVersion() {
        return prefs.getInt(KEY_CONFIG_VERSION, 0);
    }

    private File getModulesDir() {
        File dir = new File(context.getFilesDir(), "modules");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private void cleanupOldModules(String activeFileName) {
        File[] files = getModulesDir().listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.getName().endsWith(".tmp") || !f.getName().equals(activeFileName)) {
                f.delete();
            }
        }
    }

    private String computeSha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                digest.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private void notifyResult(UpdateListener listener, boolean updated, int version, String msg) {
        if (listener == null) return;
        new Handler(Looper.getMainLooper()).post(() -> listener.onResult(updated, version, msg));
    }
}