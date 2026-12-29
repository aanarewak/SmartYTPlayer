package com.scanpro.smartyt.updater;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import com.scanpro.smartyt.core.HttpClientProvider;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import okhttp3.CacheControl;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

public class AppUpdater {
    private static final String TAG = "AppUpdater";
    private static final String PREFS_NAME = "smartyt_prefs";
    private static final String KEY_SKIP_APK = "skip_apk_tag";
    private static final String DEFAULT_REPO = "aanarewak/SmartYTPlayer";
    private static final long MAX_APK_AGE_MS = 24L * 60L * 60L * 1000L;
    private static volatile boolean autoCheckedThisSession = false;

    private final Context context;
    private final OkHttpClient client;
    private final SharedPreferences prefs;
    private final Handler mainHandler;

    public static class UpdateInfo {
        public final String versionName;
        public final long versionCode;
        public final String apkUrl;
        public final String assetName;
        public final String sha256;
        public final String notes;
        public final long sizeBytes;
        public final boolean force;
        public final boolean isUnsigned;

        UpdateInfo(String versionName, long versionCode, String apkUrl, String assetName,
                   String sha256, String notes, long sizeBytes, boolean force, boolean isUnsigned) {
            this.versionName = versionName != null ? versionName : "";
            this.versionCode = versionCode;
            this.apkUrl = apkUrl != null ? apkUrl : "";
            this.assetName = assetName != null ? assetName : "update.apk";
            this.sha256 = sha256 != null ? sha256 : "";
            this.notes = notes != null ? notes : "";
            this.sizeBytes = sizeBytes;
            this.force = force;
            this.isUnsigned = isUnsigned;
        }
    }

    public AppUpdater(Context context) {
        this.context = context.getApplicationContext();
        this.client = HttpClientProvider.getClient();
        this.prefs = this.context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        this.mainHandler = new Handler(Looper.getMainLooper());
    }

    public long getCurrentVersionCode() {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 0L;
        }
    }

    public String getCurrentVersionName() {
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    public void checkForUpdateAsync(final Activity activity, final String manifestUrl, final boolean autoMode) {
        if (autoMode && autoCheckedThisSession) {
            return;
        }
        if (autoMode) {
            autoCheckedThisSession = true;
        }
        if (!autoMode) {
            Toast.makeText(activity, "Memeriksa update aplikasi...", Toast.LENGTH_SHORT).show();
        }
        new Thread(() -> {
            cleanupOldApks();
            String errorMsg = "";
            UpdateInfo info = null;
            try {
                info = checkManifest(manifestUrl);
                if (info == null) {
                    info = checkGithubLatestRelease(manifestUrl);
                }
            } catch (Exception e) {
                errorMsg = e.getMessage() != null ? e.getMessage() : "Gagal terhubung";
                Log.w(TAG, "Cek update APK gagal: " + errorMsg);
            }
            final UpdateInfo finalInfo = info;
            final String finalErr = errorMsg;
            mainHandler.post(() -> {
                if (!isActivityAlive(activity)) {
                    return;
                }
                if (finalInfo == null) {
                    if (!autoMode) {
                        String msg = finalErr.isEmpty()
                                ? "Aplikasi sudah versi terbaru (v" + getCurrentVersionName() + ")"
                                : "Gagal cek update: " + finalErr + com.scanpro.smartyt.core.TrustedSsl.diagIfSsl(finalErr);
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                if (finalInfo.isUnsigned) {
                    if (!autoMode) {
                        new AlertDialog.Builder(activity)
                                .setTitle("Update Ditemukan (" + finalInfo.versionName + ")")
                                .setMessage("Rilis baru tersedia di GitHub, tetapi file APK masih berstatus unsigned sehingga belum bisa menimpa versi lama di STB/HP.\n\nAktifkan secret KEYSTORE_BASE64, KEYSTORE_PASSWORD, dan KEY_ALIAS di GitHub Actions agar APK otomatis ditandatangani.")
                                .setPositiveButton("OK", null)
                                .show();
                    }
                    return;
                }
                String skipped = prefs.getString(KEY_SKIP_APK, "");
                if (autoMode && !finalInfo.force && finalInfo.versionName.equals(skipped)) {
                    return;
                }
                showUpdateDialog(activity, finalInfo);
            });
        }).start();
    }

    private UpdateInfo checkManifest(String manifestUrl) {
        if (manifestUrl == null || manifestUrl.trim().isEmpty()) {
            return null;
        }
        try {
            String url = withCacheBuster(manifestUrl.trim());
            Request req = new Request.Builder()
                    .url(url)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("Cache-Control", "no-cache")
                    .header("User-Agent", "SmartYTPlayer/" + getCurrentVersionName())
                    .build();
            try (Response res = client.newCall(req).execute()) {
                if (!res.isSuccessful() || res.body() == null) {
                    return null;
                }
                JSONObject json = new JSONObject(res.body().string());
                long remoteCode = json.optLong("app_version_code", 0L);
                String apkUrl = json.optString("apk_url", "").trim();
                if (remoteCode > getCurrentVersionCode() && !apkUrl.isEmpty()) {
                    String verName = json.optString("app_version_name", "v" + remoteCode).trim();
                    String sha = json.optString("apk_sha256", "").trim();
                    String notes = json.optString("app_changelog", "").trim();
                    boolean force = json.optBoolean("force_update", false);
                    boolean unsigned = apkUrl.toLowerCase(Locale.US).contains("unsigned");
                    String fname = "SmartYTPlayer-" + safeName(verName) + ".apk";
                    return new UpdateInfo(verName, remoteCode, apkUrl, fname, sha, notes, 0L, force, unsigned);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Manifest APK check skip: " + e.getMessage());
        }
        return null;
    }

    private UpdateInfo checkGithubLatestRelease(String manifestUrl) throws Exception {
        String repo = extractGithubRepo(manifestUrl);
        String apiUrl = "https://api.github.com/repos/" + repo + "/releases/latest";
        Request req = new Request.Builder()
                .url(apiUrl)
                .cacheControl(CacheControl.FORCE_NETWORK)
                .header("Accept", "application/vnd.github+json")
                .header("Cache-Control", "no-cache")
                .header("User-Agent", "SmartYTPlayer/" + getCurrentVersionName())
                .build();
        try (Response res = client.newCall(req).execute()) {
            if (!res.isSuccessful() || res.body() == null) {
                throw new IOException("GitHub API HTTP " + res.code());
            }
            JSONObject rel = new JSONObject(res.body().string());
            String tag = rel.optString("tag_name", "").trim();
            if (tag.isEmpty() || tag.toLowerCase(Locale.US).startsWith("dex-")) {
                return null;
            }
            if (compareVersions(tag, getCurrentVersionName()) <= 0) {
                return null;
            }
            JSONArray assets = rel.optJSONArray("assets");
            if (assets == null || assets.length() == 0) {
                return null;
            }
            String signedUrl = "";
            String signedName = "";
            long signedSize = 0L;
            String unsignedUrl = "";
            String unsignedName = "";
            long unsignedSize = 0L;
            String sumsUrl = "";

            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) {
                    continue;
                }
                String name = a.optString("name", "").trim();
                String dlUrl = a.optString("browser_download_url", "").trim();
                long size = a.optLong("size", 0L);
                String lower = name.toLowerCase(Locale.US);
                if (lower.equals("sha256sums.txt")) {
                    sumsUrl = dlUrl;
                } else if (lower.endsWith(".apk")) {
                    if (lower.contains("unsigned")) {
                        unsignedUrl = dlUrl;
                        unsignedName = name;
                        unsignedSize = size;
                    } else if (signedUrl.isEmpty()) {
                        signedUrl = dlUrl;
                        signedName = name;
                        signedSize = size;
                    }
                }
            }

            if (signedUrl.isEmpty() && unsignedUrl.isEmpty()) {
                return null;
            }
            boolean isUnsigned = signedUrl.isEmpty();
            String finalUrl = isUnsigned ? unsignedUrl : signedUrl;
            String finalName = isUnsigned ? unsignedName : signedName;
            long finalSize = isUnsigned ? unsignedSize : signedSize;
            String sha = (!isUnsigned && !sumsUrl.isEmpty()) ? fetchSha256ForAsset(sumsUrl, finalName) : "";
            String body = rel.optString("body", "").trim();
            return new UpdateInfo(tag, 0L, finalUrl, finalName, sha, body, finalSize, false, isUnsigned);
        }
    }

    private String fetchSha256ForAsset(String sumsUrl, String assetName) {
        try {
            Request req = new Request.Builder()
                    .url(sumsUrl)
                    .cacheControl(CacheControl.FORCE_NETWORK)
                    .header("User-Agent", "SmartYTPlayer/" + getCurrentVersionName())
                    .build();
            try (Response res = client.newCall(req).execute()) {
                if (!res.isSuccessful() || res.body() == null) {
                    return "";
                }
                String text = res.body().string();
                String[] lines = text.split("\\r?\\n");
                for (String raw : lines) {
                    String line = raw.trim();
                    if (line.length() < 66) {
                        continue;
                    }
                    String hex = line.substring(0, 64);
                    String rest = line.substring(64).trim();
                    if (rest.startsWith("*")) {
                        rest = rest.substring(1).trim();
                    }
                    if ((rest.equalsIgnoreCase(assetName) || rest.endsWith("/" + assetName))
                            && hex.matches("[0-9a-fA-F]{64}")) {
                        return hex.toLowerCase(Locale.US);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Gagal baca SHA256SUMS: " + e.getMessage());
        }
        return "";
    }

    private void showUpdateDialog(final Activity activity, final UpdateInfo info) {
        StringBuilder msg = new StringBuilder();
        msg.append("Versi terpasang: v").append(getCurrentVersionName()).append("\n");
        msg.append("Versi terbaru: ").append(info.versionName);
        if (info.sizeBytes > 0) {
            msg.append(String.format(Locale.US, " (%.1f MB)", info.sizeBytes / (1024.0 * 1024.0)));
        }
        if (!info.notes.isEmpty()) {
            String trimmed = info.notes.length() > 420 ? info.notes.substring(0, 420) + "..." : info.notes;
            msg.append("\n\n").append(trimmed);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle("Update SmartYT Lite Tersedia")
                .setMessage(msg.toString())
                .setPositiveButton("Download & Install", (d, w) -> downloadAndInstall(activity, info));
        if (!info.force) {
            b.setNeutralButton("Lewati", (d, w) -> prefs.edit().putString(KEY_SKIP_APK, info.versionName).apply());
            b.setNegativeButton("Nanti", null);
        } else {
            b.setCancelable(false);
        }
        b.show();
    }

    private void downloadAndInstall(final Activity activity, final UpdateInfo info) {
        int pad = dp(activity, 20);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(activity, 14), pad, dp(activity, 10));

        final TextView tvStatus = new TextView(activity);
        tvStatus.setText("Menghubungkan ke GitHub...");
        box.addView(tvStatus);

        final ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 12);
        box.addView(bar, lp);

        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Call[] callHolder = new Call[1];

        final AlertDialog dlg = new AlertDialog.Builder(activity)
                .setTitle("Mengunduh " + info.versionName)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Batal", (d, w) -> {
                    cancelled.set(true);
                    final Call c = callHolder[0];
                    if (c != null) {
                        new Thread(() -> {
                            try {
                                c.cancel();
                            } catch (Exception ignored) {
                            }
                        }).start();
                    }
                })
                .create();
        dlg.show();

        new Thread(() -> {
            File dir = getApkDir();
            String safe = safeName(info.versionName);
            File tmpFile = new File(dir, "smartyt_" + safe + ".tmp");
            File finalApk = new File(dir, "smartyt_" + safe + ".apk");
            if (tmpFile.exists()) {
                tmpFile.delete();
            }
            try {
                OkHttpClient dlClient = client.newBuilder()
                        .connectTimeout(20, TimeUnit.SECONDS)
                        .readTimeout(180, TimeUnit.SECONDS)
                        .build();
                Request req = new Request.Builder()
                        .url(info.apkUrl)
                        .header("User-Agent", "SmartYTPlayer/" + getCurrentVersionName())
                        .build();
                Call call = dlClient.newCall(req);
                callHolder[0] = call;

                try (Response res = call.execute()) {
                    if (!res.isSuccessful() || res.body() == null) {
                        throw new IOException("HTTP " + res.code());
                    }
                    long total = res.body().contentLength();
                    if (total <= 0) {
                        total = info.sizeBytes;
                    }
                    final long totalFinal = total;
                    long downloaded = 0L;
                    long lastUi = 0L;
                    byte[] buf = new byte[16384];
                    try (InputStream in = res.body().byteStream();
                         FileOutputStream out = new FileOutputStream(tmpFile)) {
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            if (cancelled.get()) {
                                throw new IOException("Dibatalkan");
                            }
                            out.write(buf, 0, n);
                            downloaded += n;
                            long now = System.currentTimeMillis();
                            if (now - lastUi >= 120 || (totalFinal > 0 && downloaded >= totalFinal)) {
                                lastUi = now;
                                final long dlFinal = downloaded;
                                mainHandler.post(() -> {
                                    if (totalFinal > 0) {
                                        int pct = (int) Math.min(100, (dlFinal * 100L) / totalFinal);
                                        bar.setIndeterminate(false);
                                        bar.setProgress(pct);
                                        tvStatus.setText(String.format(Locale.US, "Mengunduh: %d%% (%.1f / %.1f MB)",
                                                pct, dlFinal / (1024.0 * 1024.0), totalFinal / (1024.0 * 1024.0)));
                                    } else {
                                        tvStatus.setText(String.format(Locale.US, "Mengunduh: %.1f MB",
                                                dlFinal / (1024.0 * 1024.0)));
                                    }
                                });
                            }
                        }
                        out.flush();
                    }
                }

                if (cancelled.get()) {
                    tmpFile.delete();
                    return;
                }
                if (tmpFile.length() < 100000L || !isZipMagic(tmpFile)) {
                    tmpFile.delete();
                    throw new IOException("File APK tidak valid");
                }
                if (!info.sha256.isEmpty()) {
                    mainHandler.post(() -> tvStatus.setText("Memverifikasi SHA-256..."));
                    String actual = computeSha256(tmpFile);
                    if (!actual.equalsIgnoreCase(info.sha256)) {
                        tmpFile.delete();
                        throw new SecurityException("Checksum SHA-256 tidak cocok");
                    }
                }
                if (finalApk.exists()) {
                    finalApk.delete();
                }
                if (!tmpFile.renameTo(finalApk)) {
                    tmpFile.delete();
                    throw new IOException("Gagal menyimpan file APK");
                }

                mainHandler.post(() -> {
                    safeDismiss(dlg);
                    if (isActivityAlive(activity)) {
                        prefs.edit().remove(KEY_SKIP_APK).apply();
                        launchInstaller(activity, finalApk);
                    }
                });
            } catch (Exception e) {
                tmpFile.delete();
                final boolean wasCancelled = cancelled.get();
                final String err = e.getMessage() != null ? e.getMessage() : "Error";
                mainHandler.post(() -> {
                    safeDismiss(dlg);
                    if (isActivityAlive(activity)) {
                        String msg = wasCancelled ? "Download dibatalkan" : "Gagal update APK: " + err + com.scanpro.smartyt.core.TrustedSsl.diagIfSsl(err);
                        Toast.makeText(activity, msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    private void launchInstaller(final Activity activity, final File apkFile) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.getPackageManager().canRequestPackageInstalls()) {
            new AlertDialog.Builder(activity)
                    .setTitle("Izin Install Diperlukan")
                    .setMessage("Aktifkan izin \"Install aplikasi tidak dikenal\" untuk SmartYT Lite agar APK update bisa dipasang otomatis di STB/HP.")
                    .setPositiveButton("Buka Pengaturan", (d, w) -> {
                        try {
                            Intent si = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:" + activity.getPackageName()));
                            activity.startActivity(si);
                        } catch (Exception e) {
                            Toast.makeText(activity, "Buka Setelan -> Aplikasi -> SmartYT Lite -> Izinkan sumber tidak dikenal", Toast.LENGTH_LONG).show();
                        }
                        showRetryInstallDialog(activity, apkFile);
                    })
                    .setNegativeButton("Nanti", null)
                    .show();
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", apkFile);
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                apkFile.setReadable(true, false);
                uri = Uri.fromFile(apkFile);
            }
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(activity, "Gagal membuka installer APK: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void showRetryInstallDialog(final Activity activity, final File apkFile) {
        new AlertDialog.Builder(activity)
                .setTitle("Lanjutkan Install Update")
                .setMessage("Setelah izin aktif, tekan \"Install Sekarang\" untuk memasang APK yang sudah terunduh.")
                .setPositiveButton("Install Sekarang", (d, w) -> launchInstaller(activity, apkFile))
                .setNegativeButton("Tutup", null)
                .show();
    }

    private File getApkDir() {
        File base = null;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            base = context.getExternalCacheDir();
        }
        if (base == null) {
            base = context.getCacheDir();
        }
        File dir = new File(base, "updates");
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    private void cleanupOldApks() {
        long now = System.currentTimeMillis();
        File[] dirs = {new File(context.getCacheDir(), "updates")};
        File ext = context.getExternalCacheDir();
        if (ext != null) {
            dirs = new File[]{dirs[0], new File(ext, "updates")};
        }
        for (File dir : dirs) {
            File[] files = dir.listFiles();
            if (files == null) {
                continue;
            }
            for (File f : files) {
                String n = f.getName().toLowerCase(Locale.US);
                if (n.endsWith(".tmp") || (n.endsWith(".apk") && (now - f.lastModified()) > MAX_APK_AGE_MS)) {
                    f.delete();
                }
            }
        }
    }

    private static boolean isZipMagic(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            int b1 = fis.read();
            int b2 = fis.read();
            return b1 == 0x50 && b2 == 0x4B;
        } catch (Exception e) {
            return false;
        }
    }

    private static String computeSha256(File file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) {
            sb.append(String.format(Locale.US, "%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String extractGithubRepo(String manifestUrl) {
        if (manifestUrl != null) {
            Matcher m = Pattern.compile("raw\\.githubusercontent\\.com/([^/]+)/([^/]+)/").matcher(manifestUrl);
            if (m.find()) {
                return m.group(1) + "/" + m.group(2);
            }
        }
        return DEFAULT_REPO;
    }

    private static String withCacheBuster(String url) {
        String sep = url.contains("?") ? "&" : "?";
        return url + sep + "t=" + System.currentTimeMillis();
    }

    private static int compareVersions(String remote, String local) {
        int[] a = parseVersionParts(remote);
        int[] b = parseVersionParts(local);
        int len = Math.max(a.length, b.length);
        for (int i = 0; i < len; i++) {
            int av = i < a.length ? a[i] : 0;
            int bv = i < b.length ? b[i] : 0;
            if (av != bv) {
                return av > bv ? 1 : -1;
            }
        }
        return 0;
    }

    private static int[] parseVersionParts(String raw) {
        if (raw == null) {
            return new int[]{0};
        }
        String s = raw.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        int dash = s.indexOf('-');
        if (dash >= 0) {
            s = s.substring(0, dash);
        }
        String[] parts = s.split("\\.");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String digits = parts[i].replaceAll("[^0-9]", "");
            try {
                out[i] = digits.isEmpty() ? 0 : Integer.parseInt(digits);
            } catch (Exception e) {
                out[i] = 0;
            }
        }
        return out;
    }

    private static String safeName(String raw) {
        return raw.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static boolean isActivityAlive(Activity a) {
        if (a == null || a.isFinishing()) {
            return false;
        }
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.JELLY_BEAN_MR1 || !a.isDestroyed();
    }

    private static void safeDismiss(AlertDialog dlg) {
        try {
            if (dlg != null && dlg.isShowing()) {
                dlg.dismiss();
            }
        } catch (Exception ignored) {
        }
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}