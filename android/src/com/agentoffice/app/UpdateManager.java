package com.agentoffice.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.zip.ZipFile;

/**
 * Android-side update flow: GitHub Release check, APK download into app cache,
 * then hand off a content:// URI to the system package installer.
 */
public final class UpdateManager {
    private static final String TAG = "OfficeUpdate";
    private static final int CONNECT_TIMEOUT_MS = 20000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final long MAX_APK_BYTES = 150L * 1024 * 1024;
    static final String APK_NAME = "office-update.apk";
    static final String UPDATE_DIR = "updates";

    private final Context appContext;
    private final UpdateService updateService = new UpdateService();

    public UpdateManager(Context context) {
        this.appContext = context.getApplicationContext();
    }

    public synchronized JSONObject check() {
        try {
            JSONObject result = updateService.check();
            String status = result.optString("status", "");
            Diag.i(TAG, "check status=" + status);
            return result;
        } catch (Throwable t) {
            Diag.w(TAG, "check failed: " + t.getClass().getSimpleName());
            return error("检查失败，请检查网络后重试。");
        }
    }

    public synchronized JSONObject downloadAndInstall(String rawUrl, String rawName) {
        File tmp = null;
        try {
            String url = rawUrl == null ? "" : rawUrl.trim();
            if (!isAllowedDownloadUrl(new URL(url))) {
                return error("下载地址无效或不安全，已取消。");
            }
            if (Build.VERSION.SDK_INT >= 26
                    && !appContext.getPackageManager().canRequestPackageInstalls()) {
                openInstallSettings();
                return error("请先允许本应用「安装未知应用」，授权后返回再点一次下载。");
            }
            File dir = updateDir();
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("cannot create update dir");
            File apk = new File(dir, APK_NAME);
            tmp = new File(dir, APK_NAME + ".part");
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            download(url, tmp);
            long len = tmp.length();
            if (len < 1024) throw new IOException("downloaded file too small");
            try (ZipFile zip = new ZipFile(tmp)) {
                if (zip.getEntry("AndroidManifest.xml") == null) {
                    throw new IOException("not an apk");
                }
            }
            //noinspection ResultOfMethodCallIgnored
            apk.delete();
            if (!tmp.renameTo(apk)) throw new IOException("cannot finalize apk");
            tmp = null;
            Uri uri = new Uri.Builder()
                    .scheme("content")
                    .authority(UpdateApkProvider.AUTHORITY)
                    .appendPath(APK_NAME)
                    .build();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
            Diag.i(TAG, "installer launched");
            JSONObject ok = new JSONObject();
            ok.put("status", "installing");
            ok.put("message", "已下载，正在调起系统安装…");
            return ok;
        } catch (Throwable t) {
            Diag.w(TAG, "download failed: " + t.getClass().getSimpleName());
            return error("下载失败，请检查网络或安装权限后重试。");
        } finally {
            if (tmp != null) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private File updateDir() throws IOException {
        File cache = appContext.getCacheDir();
        if (cache == null) throw new IOException("cache dir unavailable");
        return new File(cache, UPDATE_DIR);
    }

    private void openInstallSettings() {
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + appContext.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
        } catch (Throwable t) {
            Diag.w(TAG, "open install settings failed: " + t.getClass().getSimpleName());
        }
    }

    private static JSONObject error(String message) {
        JSONObject out = new JSONObject();
        try {
            out.put("status", "error");
            out.put("current", AppVersion.VERSION_NAME);
            out.put("error", message);
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static boolean isAllowedDownloadUrl(URL url) {
        if (url == null) return false;
        String scheme = url.getProtocol();
        if (!"https".equalsIgnoreCase(scheme)) return false;
        String host = url.getHost();
        if (host == null) return false;
        host = host.toLowerCase(Locale.US);
        return "github.com".equals(host)
                || "www.github.com".equals(host)
                || "api.github.com".equals(host)
                || "objects.githubusercontent.com".equals(host)
                || "release-assets.githubusercontent.com".equals(host)
                || host.endsWith(".githubusercontent.com");
    }

    private void download(String url, File target) throws Exception {
        String current = url;
        for (int redirects = 0; redirects < 6; redirects++) {
            URL u = new URL(current);
            if (!isAllowedDownloadUrl(u)) throw new IOException("redirect host not allowed");
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setRequestProperty("User-Agent", "AgentOffice/" + AppVersion.VERSION_NAME);
                conn.setRequestProperty("Accept", "application/vnd.android.package-archive,*/*");
                conn.setRequestProperty("Accept-Encoding", "identity");
                int status = conn.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isEmpty()) throw new IOException("bad redirect");
                    current = new URL(u, location).toString();
                    continue;
                }
                if (status != 200) throw new IOException("http " + status);
                long total = 0;
                try (InputStream in = conn.getInputStream();
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > MAX_APK_BYTES) throw new IOException("apk too large");
                        out.write(buf, 0, n);
                    }
                    out.getFD().sync();
                }
                return;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }
}
