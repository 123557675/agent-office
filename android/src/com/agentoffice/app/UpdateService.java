package com.agentoffice.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Pure-Java GitHub latest-release checker (JVM unit-testable). Network failures are
 * turned into a friendly {status:"error"} result and never thrown to callers.
 */
public final class UpdateService {
    private static final String TAG = "OfficeUpdate";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;
    private static final int MAX_JSON_BYTES = 2 * 1024 * 1024;

    public JSONObject check() {
        return check(AppVersion.LATEST_RELEASE_API);
    }

    public JSONObject check(String apiUrl) {
        try {
            String body = httpGet(apiUrl);
            JSONObject release = new JSONObject(body);
            return evaluate(release, AppVersion.VERSION_NAME);
        } catch (HttpStatusException e) {
            Diag.w(TAG, "check http status=" + e.status);
            return error(statusMessage(e.status));
        } catch (Throwable t) {
            Diag.w(TAG, "check failed: " + t.getClass().getSimpleName());
            return error("检查失败，请检查网络后重试。");
        }
    }

    static JSONObject evaluate(JSONObject release, String current) {
        try {
            String tag = release.optString("tag_name", "").trim();
            String version = AppVersion.normalized(tag);
            if (version.isEmpty()) return error("检查失败：Release 缺少版本号（tag_name）。");
            if (AppVersion.compare(version, current) <= 0) {
                JSONObject out = new JSONObject();
                out.put("status", "latest");
                out.put("current", current);
                out.put("latest", version);
                return out;
            }
            JSONObject asset = pickApkAsset(release.optJSONArray("assets"), version);
            if (asset == null) {
                JSONObject out = error("发现新版本 v" + version + "，但 Release 中没有 APK 附件。");
                out.put("latest", version);
                return out;
            }
            JSONObject out = new JSONObject();
            out.put("status", "update");
            out.put("current", current);
            out.put("latest", version);
            out.put("name", asset.optString("name", ""));
            out.put("url", asset.optString("browser_download_url", ""));
            out.put("size", asset.optLong("size", 0));
            return out;
        } catch (Throwable t) {
            Diag.w(TAG, "evaluate failed: " + t.getClass().getSimpleName());
            return error("检查失败：版本信息格式异常。");
        }
    }

    private static JSONObject pickApkAsset(JSONArray assets, String version) {
        if (assets == null) return null;
        JSONObject firstApk = null;
        String preferred = "智能体办公室-Android-v" + version + ".apk";
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name", "");
            String url = a.optString("browser_download_url", "");
            if (name.isEmpty() || url.isEmpty()) continue;
            if (!name.toLowerCase(java.util.Locale.US).endsWith(".apk")) continue;
            if (firstApk == null) firstApk = a;
            if (name.equals(preferred) || name.equals("智能体办公室-Android-" + version + ".apk")) return a;
        }
        return firstApk;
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

    private static String statusMessage(int status) {
        if (status == 404) return "检查失败：未找到 Release（HTTP 404）。";
        if (status == 403 || status == 429) return "检查失败：GitHub 请求受限，请稍后再试。";
        return "检查失败（HTTP " + status + "），请稍后重试。";
    }

    private static String httpGet(String apiUrl) throws Exception {
        String current = apiUrl;
        for (int redirects = 0; redirects < 4; redirects++) {
            URL url = new URL(current);
            if (!isAllowedScheme(url)) throw new IOException("unsupported url scheme");
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setRequestProperty("User-Agent", "AgentOffice/" + AppVersion.VERSION_NAME);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
                conn.setRequestProperty("Accept-Encoding", "identity");
                int status = conn.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.isEmpty()) throw new HttpStatusException(status);
                    current = new URL(url, location).toString();
                    continue;
                }
                if (status != 200) throw new HttpStatusException(status);
                InputStream in = conn.getInputStream();
                try {
                    return new String(readLimited(in, MAX_JSON_BYTES), StandardCharsets.UTF_8);
                } finally {
                    try { in.close(); } catch (IOException ignored) {}
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }

    private static boolean isAllowedScheme(URL url) {
        String scheme = url.getProtocol();
        if ("https".equalsIgnoreCase(scheme)) return true;
        if ("http".equalsIgnoreCase(scheme)) {
            String host = url.getHost();
            return "127.0.0.1".equals(host) || "localhost".equals(host);
        }
        return false;
    }

    private static byte[] readLimited(InputStream in, int max) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
            if (out.size() + n > max) throw new IOException("response too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static final class HttpStatusException extends IOException {
        final int status;
        HttpStatusException(int status) {
            super("HTTP " + status);
            this.status = status;
        }
    }
}
