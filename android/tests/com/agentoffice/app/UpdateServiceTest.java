package com.agentoffice.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

public class UpdateServiceTest {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok) {
        if (ok) { pass++; System.out.println("PASS " + name); }
        else { fail++; System.out.println("FAIL " + name); }
    }

    static void send(HttpExchange ex, int status, String text) throws java.io.IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    static String release(String tag, String apkName) throws java.io.IOException {
        String assets = apkName == null ? "[]"
                : "[{\"name\":\"readme.txt\",\"browser_download_url\":\"https://github.com/123557675/agent-office/releases/download/" + tag + "/readme.txt\",\"size\":10},"
                + "{\"name\":\"" + apkName + "\",\"browser_download_url\":\"https://github.com/123557675/agent-office/releases/download/" + tag + "/" + apkName + "\",\"size\":123456}]";
        return "{\"tag_name\":\"" + tag + "\",\"name\":\"Agent Office " + tag + "\",\"assets\":" + assets + "}";
    }

    public static void main(String[] args) throws Exception {
        // ---------- version comparison ----------
        check("version equal with/without v", AppVersion.compare("v1.1.0", "1.1.0") == 0);
        check("version newer minor", AppVersion.compare("v1.3.0", "1.1.0") > 0);
        check("version newer patch", AppVersion.isNewer("1.1.1", "1.1.0"));
        check("version numeric not lexical", AppVersion.compare("1.10.0", "1.9.9") > 0);
        check("version same -> not newer", !AppVersion.isNewer("v1.1.0", "1.1.0"));
        check("version older -> not newer", !AppVersion.isNewer("1.0.9", "1.1.0"));
        check("prerelease older than release", AppVersion.compare("1.1.0-beta.1", "1.1.0") < 0);
        check("missing patch treated as zero", AppVersion.compare("1.1", "1.1.0") == 0);
        check("current version constant is 1.4.0", "1.4.0".equals(AppVersion.VERSION_NAME) && AppVersion.VERSION_CODE == 8);
        check("update endpoint targets requested repo", AppVersion.LATEST_RELEASE_API.equals("https://api.github.com/repos/123557675/agent-office/releases/latest"));

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", ex -> send(ex, 200, release("v1.4.1", "智能体办公室-Android-v1.4.1.apk")));
        server.createContext("/ok-other-name", ex -> send(ex, 200, release("v1.5.0", "agent-office-release.apk")));
        server.createContext("/same", ex -> send(ex, 200, release("v" + AppVersion.VERSION_NAME, "智能体办公室-Android-v" + AppVersion.VERSION_NAME + ".apk")));
        server.createContext("/old", ex -> send(ex, 200, release("v1.0.9", "智能体办公室-Android-v1.0.9.apk")));
        server.createContext("/no-asset", ex -> send(ex, 200, release("v1.6.0", null)));
        server.createContext("/not-found", ex -> send(ex, 404, "{\"message\":\"Not Found\"}"));
        server.createContext("/rate-limit", ex -> send(ex, 403, "{\"message\":\"API rate limit exceeded\"}"));
        server.createContext("/boom", ex -> send(ex, 500, "{\"message\":\"boom\"}"));
        server.createContext("/bad-json", ex -> send(ex, 200, "not json"));
        server.createContext("/missing-tag", ex -> send(ex, 200, "{\"assets\":[]}"));
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        UpdateService svc = new UpdateService();

        JSONObject r = svc.check(base + "/ok");
        check("newer release -> status update", "update".equals(r.optString("status")));
        check("newer release reports latest + current", "1.4.1".equals(r.optString("latest")) && AppVersion.VERSION_NAME.equals(r.optString("current")));
        check("newer release picks preferred APK asset", "智能体办公室-Android-v1.4.1.apk".equals(r.optString("name")) && r.optString("url").contains("/releases/download/v1.4.1/") && r.optLong("size") == 123456);

        JSONObject other = svc.check(base + "/ok-other-name");
        check("fallback picks any .apk asset", "update".equals(other.optString("status")) && "agent-office-release.apk".equals(other.optString("name")));

        JSONObject same = svc.check(base + "/same");
        check("same version -> latest", "latest".equals(same.optString("status")) && AppVersion.VERSION_NAME.equals(same.optString("latest")) && !same.has("error"));

        JSONObject old = svc.check(base + "/old");
        check("older release -> latest", "latest".equals(old.optString("status")) && "1.0.9".equals(old.optString("latest")));

        JSONObject noAsset = svc.check(base + "/no-asset");
        check("newer without APK -> friendly error", "error".equals(noAsset.optString("status")) && noAsset.optString("error").contains("没有 APK") && "1.6.0".equals(noAsset.optString("latest")));

        JSONObject nf = svc.check(base + "/not-found");
        check("HTTP 404 -> check failed message", "error".equals(nf.optString("status")) && nf.optString("error").contains("404"));

        JSONObject rl = svc.check(base + "/rate-limit");
        check("HTTP 403 -> rate-limit hint", "error".equals(rl.optString("status")) && rl.optString("error").contains("受限"));

        JSONObject boom = svc.check(base + "/boom");
        check("HTTP 500 -> friendly error", "error".equals(boom.optString("status")) && boom.optString("error").contains("HTTP 500"));

        JSONObject bad = svc.check(base + "/bad-json");
        check("malformed JSON -> friendly error, no crash", "error".equals(bad.optString("status")) && bad.optString("error").contains("检查失败"));

        JSONObject noTag = svc.check(base + "/missing-tag");
        check("missing tag -> friendly error", "error".equals(noTag.optString("status")) && noTag.optString("error").contains("版本号"));

        JSONObject net = svc.check("http://127.0.0.1:1/latest");
        check("connection refused -> check failed, no crash", "error".equals(net.optString("status")) && net.optString("error").startsWith("检查失败"));

        JSONObject disallowed = svc.check("ftp://example.com/latest");
        check("unsupported scheme -> friendly error", "error".equals(disallowed.optString("status")));

        server.stop(0);
        System.out.println("\nRESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
