package com.agentoffice.app;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class OfficeServiceTest {
    static int pass = 0, fail = 0;
    static final List<Captured> captured = Collections.synchronizedList(new ArrayList<>());

    static class MemStore implements ConfigStore {
        final Map<String, String> data = new HashMap<>();
        public synchronized JSONObject load(String id) throws Exception {
            String s = data.get(id);
            return s == null ? new JSONObject() : new JSONObject(s);
        }
        public synchronized void save(String id, JSONObject cfg) throws Exception {
            data.put(id, cfg.toString());
        }
        public synchronized void clear(String id) {
            data.remove(id);
        }
    }

    static class Captured {
        String method, path, auth, goog, body;
        Captured(String method, String path, String auth, String goog, String body) {
            this.method = method; this.path = path; this.auth = auth; this.goog = goog; this.body = body;
        }
    }

    static void check(String name, boolean ok) {
        if (ok) { pass++; System.out.println("PASS " + name); }
        else { fail++; System.out.println("FAIL " + name); }
    }

    static String body(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static JSONObject request(OfficeService svc, String raw) {
        JSONObject resp = svc.handleRequest(raw);
        return resp == null ? null : resp.optJSONObject("result");
    }

    static JSONObject call(OfficeService svc, long seq, String action, String seatId, JSONObject extra) throws Exception {
        JSONObject req = new JSONObject();
        req.put("seq", seq);
        req.put("action", action);
        req.put("seatId", seatId);
        if (extra != null) {
            for (String k : extra.keySet()) req.put(k, extra.get(k));
        }
        JSONObject resp = svc.handleRequest(req.toString());
        if (resp == null) return null;
        if (resp.getLong("seq") != seq) throw new RuntimeException("seq mismatch");
        return resp.optJSONObject("result");
    }

    static JSONObject send(OfficeService svc, long seq, String seatId, String stage, boolean serious, String text, String notebook) throws Exception {
        JSONObject msg = new JSONObject().put("text", text);
        JSONObject extra = new JSONObject().put("stage", stage).put("serious", serious).put("message", msg);
        if (notebook != null) extra.put("notebook", notebook);
        return call(svc, seq, "send", seatId, extra);
    }

    static JSONObject send(OfficeService svc, long seq, String seatId, String stage, boolean serious, String text) throws Exception {
        return send(svc, seq, seatId, stage, serious, text, null);
    }

    static JSONObject cfg(String model, String key, String url) throws Exception {
        return new JSONObject().put("model", model).put("key", key).put("url", url);
    }

    static void respond(HttpExchange ex, int status, String contentType, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    static String chatOk(String content, String finish) {
        return "{\"choices\":[{\"message\":{\"content\":" + JSONObject.quote(content) + "},\"finish_reason\":" + JSONObject.quote(finish) + "}]}";
    }

    static void startMock() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ex -> {
            try {
                String path = ex.getRequestURI().getPath();
                String auth = ex.getRequestHeaders().getFirst("Authorization");
                String goog = ex.getRequestHeaders().getFirst("x-goog-api-key");
                String b = body(ex.getRequestBody());
                captured.add(new Captured(ex.getRequestMethod(), path, auth, goog, b));

                if (path.equals("/user/balance")) {
                    String balToken = auth == null ? "" : auth.replaceFirst("^Bearer ", "");
                    if ("sk-ds-cny".equals(balToken)) {
                        respond(ex, 200, "application/json", "{\"is_available\":true,\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"110.00\",\"granted_balance\":\"10.00\",\"topped_up_balance\":\"100.00\"}]}");
                    } else if ("sk-ds-multi".equals(balToken)) {
                        respond(ex, 200, "application/json", "{\"is_available\":true,\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"110.00\"},{\"currency\":\"USD\",\"total_balance\":\"5.5\"}]}");
                    } else if ("sk-ds-empty".equals(balToken)) {
                        respond(ex, 200, "application/json", "{\"is_available\":false,\"balance_infos\":[]}");
                    } else if ("sk-ds-unavailable".equals(balToken)) {
                        respond(ex, 200, "application/json", "{\"is_available\":false,\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"0.00\"}]}");
                    } else if ("sk-ds-badjson".equals(balToken)) {
                        respond(ex, 200, "application/json", "not json");
                    } else if ("sk-ds-401".equals(balToken)) {
                        respond(ex, 401, "application/json", "{\"error\":{\"message\":\"Authentication Fails\"}}");
                    } else if ("sk-ds-500".equals(balToken)) {
                        respond(ex, 500, "text/plain", "server error");
                    } else {
                        respond(ex, 200, "application/json", "{\"is_available\":true,\"balance_infos\":[{\"currency\":\"EUR\",\"total_balance\":\"7\"}]}");
                    }
                    return;
                }

                if (path.startsWith("/v1beta/models/")) {
                    if ("sk-gemini-test".equals(goog)) {
                        String r = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"internal thought\",\"thought\":true},{\"text\":\"gemini visible answer\"}]},\"finishReason\":\"STOP\"}]}";
                        respond(ex, 200, "application/json", r);
                    } else if ("sk-gemini-length".equals(goog)) {
                        String r = "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"gemini partial\"}]},\"finishReason\":\"MAX_TOKENS\"}]}";
                        respond(ex, 200, "application/json", r);
                    } else {
                        respond(ex, 403, "application/json", "{\"error\":{\"message\":\"denied\",\"status\":\"PERMISSION_DENIED\"}}");
                    }
                    return;
                }

                String token = auth == null ? "" : auth.replaceFirst("^Bearer ", "");
                if ("sk-both-retry".equals(token)) {
                    if (b.contains("\"thinking\"")) {
                        respond(ex, 400, "application/json", "{\"error\":{\"message\":\"unsupported parameter: thinking\",\"type\":\"invalid_request_error\"}}");
                    } else if (b.contains("\"max_tokens\"")) {
                        respond(ex, 400, "application/json", "{\"error\":{\"message\":\"max_tokens is not supported, use max_completion_tokens\",\"type\":\"invalid_request_error\"}}");
                    } else {
                        respond(ex, 200, "application/json", chatOk("both retried ok", "stop"));
                    }
                    return;
                }
                if ("sk-leak-999".equals(token)) {
                    respond(ex, 401, "application/json", "{\"error\":{\"type\":\"authentication_error\",\"code\":\"invalid_api_key\",\"message\":\"Incorrect API key provided: sk-leak-999\"}}");
                    return;
                }
                if ("sk-leak-500".equals(token)) {
                    respond(ex, 500, "text/plain", "upstream Authorization: Bearer sk-leak-500 and key=sk-leak-500 failed");
                    return;
                }
                if ("sk-model-404".equals(token)) {
                    respond(ex, 404, "application/json", "{\"error\":{\"message\":\"The model `foo` does not exist\"}}");
                    return;
                }
                if ("sk-403".equals(token)) {
                    respond(ex, 403, "application/json", "{\"error\":{\"message\":\"forbidden\"}}");
                    return;
                }
                if ("sk-429".equals(token)) {
                    respond(ex, 429, "application/json", "{\"error\":{\"message\":\"rate limit\"}}");
                    return;
                }
                if ("sk-404".equals(token)) {
                    respond(ex, 404, "text/plain", "not found");
                    return;
                }
                if ("sk-length".equals(token)) {
                    respond(ex, 200, "application/json", chatOk("partial answer", "length"));
                    return;
                }
                if ("sk-echo-secret".equals(token)) {
                    respond(ex, 200, "application/json", chatOk("answer contains sk-echo-secret inside", "stop"));
                    return;
                }
                if ("sk-empty".equals(token)) {
                    respond(ex, 200, "application/json", chatOk("", "stop"));
                    return;
                }
                if ("sk-err-json".equals(token)) {
                    respond(ex, 200, "application/json", "{\"error\":{\"message\":\"bad thing\",\"type\":\"server_error\"}}");
                    return;
                }
                if ("sk-bad-content".equals(token)) {
                    respond(ex, 200, "application/json", "{\"choices\":[{\"message\":{\"content\":null},\"finish_reason\":\"stop\"}]}");
                    return;
                }
                if ("sk-nono-key".equals(token)) {
                    respond(ex, 200, "application/json", chatOk("nono reply", "stop"));
                    return;
                }
                respond(ex, 200, "application/json", chatOk("ok:" + token, "stop"));
            } catch (Exception e) {
                try { respond(ex, 500, "text/plain", "mock error: " + e); } catch (Exception ignored) {}
            }
        });
        server.start();
        int port = server.getAddress().getPort();
        base = "http://127.0.0.1:" + port;
        serverInstance = server;
    }

    static String base;
    static HttpServer serverInstance;
    static Captured last() { return captured.get(captured.size() - 1); }

    public static void main(String[] args) throws Exception {
        Map<String, String> originalRoutes = new LinkedHashMap<>(OfficeService.ROUTES);
        startMock();
        // Route the "official" endpoints to the local mock server so the exact same code paths are exercised.
        OfficeService.ROUTES.put("chatgpt", base + "/oai");
        OfficeService.ROUTES.put("gemini", base + "/v1beta/models/");
        OfficeService.ROUTES.put("grok", base + "/grok");
        OfficeService.ROUTES.put("doubao", base + "/doubao");
        OfficeService.ROUTES.put("deepseek", base + "/deepseek");
        OfficeService.ROUTES.put("claude", base + "/claude");

        MemStore store = new MemStore();
        OfficeService svc = new OfficeService(store);

        // ---------- config load / save validation ----------
        JSONObject r = call(svc, 1, "load", "grok", null);
        check("load empty config", "".equals(r.optString("model")) && "".equals(r.optString("url")) && "".equals(r.optString("key")));
        check("invalid non-local http url rejected", request(svc, cfgReq(2, "grok", "m", "sk-abc123", "http://example.com/v1")).optString("error").startsWith("请填写 HTTPS"));
        check("userinfo url rejected", request(svc, cfgReq(3, "grok", "m", "sk-abc123", "https://u:p@example.com/v1")).optString("error").startsWith("请填写 HTTPS"));
        check("query url rejected", request(svc, cfgReq(4, "grok", "m", "sk-abc123", "https://example.com/v1?x=1")).optString("error").startsWith("请填写 HTTPS"));
        check("backslash url rejected", request(svc, cfgReq(5, "grok", "m", "sk-abc123", "https://example.com\\v1")).optString("error").startsWith("请填写 HTTPS"));
        check("model required", request(svc, cfgReq(6, "grok", " ", "sk-abc123", "https://example.com/v1")).optString("error").equals("请填写平台提供的模型名。"));
        check("model dot rejected", request(svc, cfgReq(7, "grok", "..", "sk-abc123", "https://example.com/v1")).optString("error").equals("请填写平台提供的模型名。"));
        check("key required", request(svc, cfgReq(8, "grok", "m", " ", "https://example.com/v1")).optString("error").equals("请填写 API Key。"));
        check("key space rejected", request(svc, cfgReq(9, "grok", "m", "sk abc123", "https://example.com/v1")).optString("error").equals("Key 无效，请检查空格或换行。"));
        check("key in model rejected", request(svc, cfgReq(10, "grok", "m-sk-abc123", "sk-abc123", "https://example.com/v1")).optString("error").equals("请仅在 Key 栏填写密钥。"));
        check("key in url rejected", request(svc, cfgReq(11, "grok", "m", "sk-abc123", "https://example.com/sk-abc123")).optString("error").equals("请仅在 Key 栏填写密钥。"));

        JSONObject saved = call(svc, 12, "save", "grok", cfg(" grok-4 ", " sk-abc123 ", " https://api.example.com/v1/// "));
        check("save masks key", "•••• c123".equals(saved.optString("key")) && !saved.toString().contains("sk-abc123"));
        check("save trims model/url", "grok-4".equals(saved.optString("model")) && "https://api.example.com/v1".equals(saved.optString("url")));
        JSONObject reloaded = call(svc, 13, "load", "grok", null);
        check("reload keeps masked key only", "•••• c123".equals(reloaded.optString("key")) && !reloaded.toString().contains("sk-abc123"));
        check("stored ciphertext via store only keeps full key", store.data.get("grok").contains("sk-abc123"));

        JSONObject reuse = call(svc, 14, "save", "grok", cfg("grok-4.7", "", "https://api.example.com/v1"));
        check("blank key reuses old key when url unchanged", reuse.has("key") && reuse.optString("key").equals("•••• c123"));
        JSONObject changed = call(svc, 15, "save", "grok", cfg("grok-4.7", "", "https://other.example.com/v1"));
        check("url change without key rejected", changed.optString("error").equals("地址变更，请重新输入该平台的 Key。"));
        JSONObject shortKey = call(svc, 16, "save", "chatgpt", cfg("m", "sk-1", "https://api.example.com/v1"));
        check("short key mask matches desktop", "•••• ".equals(shortKey.optString("key")));
        JSONObject cleared = call(svc, 17, "clear", "grok", new JSONObject());
        check("clear returns empty public config", "".equals(cleared.optString("key")) && "".equals(cleared.optString("model")));
        check("clear removes stored config", !store.data.containsKey("grok"));
        check("nono config action ignored", call(svc, 18, "load", "nono", null) == null);
        check("unknown seat ignored", call(svc, 19, "load", "unknown", null) == null);
        JSONObject malformed = svc.handleRequest("{bad json");
        check("malformed request returns local store error", malformed.optLong("seq") == 0 && malformed.optJSONObject("result").optString("error").startsWith("本地配置读写失败"));

        // ---------- no config / validation of stage ----------
        JSONObject noKey = send(svc, 20, "grok", "host", false, "hi");
        check("empty seat key error", noKey.optString("role").equals("error") && noKey.optString("text").equals("未配置 API Key，请到状态页填写后重试。"));
        check("seatMsg contract fields", noKey.optString("seatId").equals("grok") && noKey.has("ts") && noKey.optLong("ts") > 0);
        check("bad stage error", send(svc, 21, "grok", "wrong", false, "hi").optString("text").equals("轮次异常，请重试。"));

        // Configure via public API using local HTTP URLs.
        call(svc, 30, "save", "chatgpt", cfg("gpt-test", "sk-oai-key", base + "/oai"));
        call(svc, 31, "save", "grok", cfg("grok-test", "sk-grok-key", base + "/grok"));
        call(svc, 32, "save", "doubao", cfg("doubao-test", "sk-doubao-key", base + "/doubao"));
        call(svc, 33, "save", "gemini", cfg("gemini-test", "sk-gemini-key", base + "/gem"));
        call(svc, 34, "save", "deepseek", cfg("deepseek-v4-pro", "sk-nono-key", base + "/deepseek"));

        // ---------- ordinary OpenAI-compatible call ----------
        int before = captured.size();
        JSONObject ok = send(svc, 40, "grok", "discuss", false, "hello grok");
        check("grok reply role=stage", ok.optString("role").equals("discuss") && ok.optString("seatId").equals("grok") && ok.optString("text").equals("ok:[已隐藏]"));
        check("grok endpoint path", captured.size() == before + 1 && last().path.equals("/grok/chat/completions"));
        JSONObject reqBody = new JSONObject(last().body);
        check("grok payload model/messages", reqBody.optString("model").equals("grok-test") && reqBody.optJSONArray("messages").length() == 1 && reqBody.optJSONArray("messages").getJSONObject(0).optString("role").equals("user") && reqBody.optJSONArray("messages").getJSONObject(0).optString("content").equals("hello grok"));
        check("grok auth header", "Bearer sk-grok-key".equals(last().auth));
        check("casual no token limit field", !reqBody.has("max_tokens") && !reqBody.has("max_completion_tokens"));

        // casual summary for nono not triggered; normal seat serious max_tokens etc.
        captured.clear();
        JSONObject seriousGrok = send(svc, 41, "grok", "host", true, "serious grok");
        JSONObject sgBody = new JSONObject(last().body);
        check("serious custom-URL uses max_tokens=8192", seriousGrok.optString("role").equals("host") && sgBody.optInt("max_tokens") == 8192 && !sgBody.has("max_completion_tokens"));

        // official ChatGPT (empty url) serious uses max_completion_tokens
        call(svc, 42, "save", "chatgpt", cfg("gpt-test", "sk-oai-key", ""));
        JSONObject officialChat = send(svc, 43, "chatgpt", "discuss", true, "hi");
        JSONObject ocBody = new JSONObject(last().body);
        check("official chatgpt serious uses max_completion_tokens", officialChat.optString("text").startsWith("ok:") && last().path.equals("/oai/chat/completions") && ocBody.optInt("max_completion_tokens") == 8192 && !ocBody.has("max_tokens"));

        // Gemini native branch (empty url, google=true)
        call(svc, 44, "save", "gemini", cfg("models/gemini-x", "sk-gemini-test", ""));
        captured.clear();
        JSONObject gem = send(svc, 45, "gemini", "discuss", true, "hello gemini");
        check("gemini native reply skips thought parts", gem.optString("text").equals("gemini visible answer") && gem.optString("role").equals("discuss"));
        check("gemini endpoint strips models/ and encodes", captured.size() == 1 && last().path.equals("/v1beta/models/gemini-x:generateContent"));
        check("gemini uses x-goog-api-key only", "sk-gemini-test".equals(last().goog) && (last().auth == null || !last().auth.contains("sk-gemini-test")));
        JSONObject gemBody = new JSONObject(last().body);
        check("gemini payload contents/generationConfig", gemBody.optJSONArray("contents").getJSONObject(0).optJSONArray("parts").getJSONObject(0).optString("text").equals("hello gemini") && gemBody.optJSONObject("generationConfig").optInt("maxOutputTokens") == 8192 && !gemBody.has("model"));
        call(svc, 461, "save", "gemini", cfg("models/gemini-x", "sk-gemini-length", ""));
        JSONObject gemLen = send(svc, 46, "gemini", "discuss", true, "long");
        check("gemini serious MAX_TOKENS -> truncation error", gemLen.optString("role").equals("error") && gemLen.optString("text").startsWith("模型达到输出上限，回复被截断。请调整模型后重试。"));
        JSONObject gemCasual = send(svc, 47, "gemini", "discuss", false, "short");
        JSONObject gcb = new JSONObject(last().body);
        check("gemini casual has no generationConfig", !gcb.has("generationConfig") && gemCasual.optString("role").equals("discuss"));

        // Gemini with custom URL uses OpenAI-compatible /chat/completions
        call(svc, 48, "save", "gemini", cfg("gemini-x", "sk-gem-key", base + "/gem"));
        JSONObject gemCustom = send(svc, 49, "gemini", "discuss", false, "custom gemini");
        check("gemini custom URL uses chat/completions + Bearer", gemCustom.optString("text").equals("ok:[已隐藏]") && last().path.equals("/gem/chat/completions") && "Bearer sk-gem-key".equals(last().auth));

        // Doubao thinking disabled
        captured.clear();
        JSONObject db = send(svc, 50, "doubao", "discuss", false, "hello doubao");
        JSONObject dbBody = new JSONObject(last().body);
        check("doubao adds thinking disabled", db.optString("text").equals("ok:[已隐藏]") && dbBody.optJSONObject("thinking").optString("type").equals("disabled"));

        // Retry loop: thinking parameter then max_tokens -> max_completion_tokens
        call(svc, 51, "save", "grok", cfg("grok-retry", "sk-both-retry", base + "/grok"));
        captured.clear();
        JSONObject retried = send(svc, 52, "grok", "discuss", true, "retry me");
        check("max_tokens retry succeeds after one 400", retried.optString("text").equals("both retried ok") && captured.size() == 2);
        if (captured.size() == 2) {
            JSONObject b1 = new JSONObject(captured.get(0).body), b2 = new JSONObject(captured.get(1).body);
            check("first request has max_tokens (no thinking for grok)", b1.has("max_tokens") && !b1.has("thinking"));
            check("max_tokens moved to max_completion_tokens on retry", !b2.has("max_tokens") && b2.optInt("max_completion_tokens") == 8192);
        }
        // Doubao thinking retry specifically
        call(svc, 53, "save", "doubao", cfg("doubao-retry", "sk-both-retry", base + "/doubao"));
        captured.clear();
        JSONObject dbre = send(svc, 54, "doubao", "discuss", true, "retry thinking");
        if (captured.size() >= 1) {
            JSONObject first = new JSONObject(captured.get(0).body);
            check("doubao retry sequence starts with thinking + max_tokens", first.has("thinking") && first.has("max_tokens"));
        }
        if (captured.size() >= 2) {
            JSONObject second = new JSONObject(captured.get(1).body);
            check("doubao thinking removed after first 400", !second.has("thinking") && second.has("max_tokens"));
        }
        check("doubao retry loop succeeds", dbre.optString("text").equals("both retried ok") && captured.size() == 3);

        // ---------- Claude (OpenAI-compatible /chat/completions) ----------
        call(svc, 35, "save", "claude", cfg("claude-opus-4-8", "sk-ant-claude-key-0007", base + "/claude"));
        captured.clear();
        JSONObject claude = send(svc, 36, "claude", "discuss", false, "hello claude");
        check("claude casual reply via chat/completions", claude.optString("role").equals("discuss") && claude.optString("seatId").equals("claude") && claude.optString("text").equals("ok:[已隐藏]"));
        check("claude endpoint + bearer auth", captured.size() == 1 && last().path.equals("/claude/chat/completions") && "Bearer sk-ant-claude-key-0007".equals(last().auth) && (last().goog == null || last().goog.isEmpty()));
        JSONObject claudeBody = new JSONObject(last().body);
        check("claude payload model/messages", claudeBody.optString("model").equals("claude-opus-4-8") && claudeBody.optJSONArray("messages").length() == 1 && claudeBody.optJSONArray("messages").getJSONObject(0).optString("role").equals("user") && claudeBody.optJSONArray("messages").getJSONObject(0).optString("content").equals("hello claude"));
        check("claude casual has no token limit/thinking", !claudeBody.has("max_tokens") && !claudeBody.has("max_completion_tokens") && !claudeBody.has("thinking"));
        captured.clear();
        JSONObject claudeSerious = send(svc, 37, "claude", "host", true, "serious claude");
        JSONObject claudeSeriousBody = new JSONObject(last().body);
        check("claude serious uses max_tokens=8192", claudeSerious.optString("role").equals("host") && claudeSeriousBody.optInt("max_tokens") == 8192 && !claudeSeriousBody.has("max_completion_tokens"));
        JSONObject claudeCfg = call(svc, 38, "load", "claude", null);
        check("claude config masked only (no plaintext key)", "•••• 0007".equals(claudeCfg.optString("key")) && !claudeCfg.toString().contains("sk-ant-claude-key-0007") && claudeCfg.optString("model").equals("claude-opus-4-8"));
        // Claude behind a relay with custom URL
        call(svc, 391, "save", "claude", cfg("claude-opus-4-8", "sk-ant-relay-key-0008", base + "/claude-relay"));
        JSONObject claudeRelay = send(svc, 392, "claude", "discuss", false, "relay claude");
        check("claude custom relay url uses /chat/completions", claudeRelay.optString("text").equals("ok:[已隐藏]") && last().path.equals("/claude-relay/chat/completions") && "Bearer sk-ant-relay-key-0008".equals(last().auth));

        // ---------- error handling / redaction ----------
        call(svc, 60, "save", "chatgpt", cfg("gpt", "sk-leak-999", base + "/oai"));
        JSONObject e401 = send(svc, 61, "chatgpt", "discuss", false, "x");
        check("401 maps to key invalid error", e401.optString("role").equals("error") && e401.optString("text").split("\n")[0].equals("Key 无效，请在状态页重新填写。") && e401.optString("text").contains("HTTP 401"));
        check("401 error detail does not leak key", !e401.optString("text").contains("sk-leak-999") && e401.optString("text").contains("[已隐藏]"));

        call(svc, 62, "save", "chatgpt", cfg("gpt", "sk-leak-500", base + "/oai"));
        JSONObject e500 = send(svc, 63, "chatgpt", "discuss", false, "x");
        check("500 body redacts bearer + key= + raw key", !e500.optString("text").contains("sk-leak-500") && e500.optString("text").contains("[已隐藏]") && e500.optString("text").split("\n")[0].equals("接口请求失败（HTTP 500），请检查配置后重试。"));

        call(svc, 64, "save", "chatgpt", cfg("gpt", "sk-model-404", base + "/oai"));
        JSONObject eModel = send(svc, 65, "chatgpt", "discuss", false, "x");
        check("model not found error mapping", eModel.optString("text").split("\n")[0].equals("模型名不对，请核对平台模型名或接入点。"));

        call(svc, 66, "save", "chatgpt", cfg("gpt", "sk-403", base + "/oai"));
        check("403 mapping", send(svc, 67, "chatgpt", "discuss", false, "x").optString("text").split("\n")[0].equals("访问被拒绝，请检查 Key 和模型权限。"));
        call(svc, 68, "save", "chatgpt", cfg("gpt", "sk-429", base + "/oai"));
        check("429 mapping", send(svc, 69, "chatgpt", "discuss", false, "x").optString("text").split("\n")[0].equals("请求过多或额度不足，请稍后重试。"));
        call(svc, 70, "save", "chatgpt", cfg("gpt", "sk-404", base + "/oai"));
        check("404 mapping", send(svc, 71, "chatgpt", "discuss", false, "x").optString("text").split("\n")[0].equals("地址连不上，请检查 API 基础地址。"));

        call(svc, 72, "save", "chatgpt", cfg("gpt", "sk-length", base + "/oai"));
        JSONObject eLen = send(svc, 73, "chatgpt", "summary", true, "x");
        check("serious length finish -> truncation error with partial", eLen.optString("role").equals("error") && eLen.optString("text").contains("partial answer") && eLen.optString("text").startsWith("模型达到输出上限"));
        JSONObject casualLen = send(svc, 74, "chatgpt", "summary", false, "x");
        check("casual length finish accepted", casualLen.optString("role").equals("summary") && casualLen.optString("text").equals("partial answer"));

        call(svc, 75, "save", "chatgpt", cfg("gpt", "sk-echo-secret", base + "/oai"));
        JSONObject echo = send(svc, 76, "chatgpt", "discuss", false, "x");
        check("success text redacts key", echo.optString("text").contains("[已隐藏]") && !echo.optString("text").contains("sk-echo-secret") && echo.optString("role").equals("discuss"));

        call(svc, 77, "save", "chatgpt", cfg("gpt", "sk-empty", base + "/oai"));
        JSONObject empty = send(svc, 78, "chatgpt", "discuss", false, "x");
        check("empty content -> invalid text error", empty.optString("role").equals("error") && empty.optString("text").startsWith("接口未返回有效文本，请检查地址或模型响应格式。") && empty.optString("text").contains("HTTP 200"));

        call(svc, 79, "save", "chatgpt", cfg("gpt", "sk-err-json", base + "/oai"));
        JSONObject errJson = send(svc, 80, "chatgpt", "discuss", false, "x");
        check("200 with error object -> 接口返回错误", errJson.optString("role").equals("error") && errJson.optString("text").startsWith("接口返回错误。") && errJson.optString("text").contains("bad thing"));

        call(svc, 81, "save", "chatgpt", cfg("gpt", "sk-bad-content", base + "/oai"));
        JSONObject badContent = send(svc, 82, "chatgpt", "discuss", false, "x");
        check("non-string content -> invalid text", badContent.optString("role").equals("error") && badContent.optString("text").startsWith("接口未返回有效文本"));

        // Network error path
        call(svc, 83, "save", "chatgpt", cfg("gpt", "sk-net-key", "http://127.0.0.1:1/v1"));
        JSONObject net = send(svc, 84, "chatgpt", "discuss", false, "x");
        check("connection refused -> network error with redaction", net.optString("role").equals("error") && net.optString("text").startsWith("地址连不上，请检查网络和 API 基础地址。") && !net.optString("text").contains("sk-net-key"));

        // ---------- Nono clone ----------
        call(svc, 90, "save", "deepseek", cfg("deepseek-v4-pro", "sk-nono-key", ""));
        captured.clear();
        JSONObject nono = send(svc, 91, "nono", "host", true, "今晚吃什么", "[{\"记录\":\"不吃香菜\"}]");
        check("nono host reply works via deepseek config", nono.optString("seatId").equals("nono") && nono.optString("role").equals("host") && nono.optString("text").equals("nono reply"));
        check("nono request path/auth/model from deepseek", captured.size() == 1 && last().path.equals("/deepseek/chat/completions") && "Bearer sk-nono-key".equals(last().auth));
        JSONObject nonoBody = new JSONObject(last().body);
        check("nono payload model is deepseek model", nonoBody.optString("model").equals("deepseek-v4-pro"));
        JSONArray nonoMsgs = nonoBody.getJSONArray("messages");
        String sys = nonoMsgs.getJSONObject(0).optString("content");
        check("nono sends system + user", nonoMsgs.length() == 2 && nonoMsgs.getJSONObject(0).optString("role").equals("system") && nonoMsgs.getJSONObject(1).optString("role").equals("user") && nonoMsgs.getJSONObject(1).optString("content").equals("今晚吃什么"));
        check("nono system persona/duty/serious/notebook", sys.startsWith("你是诺诺，红头发的姑娘，性格直爽带点小魔女劲儿，说话口语化、爱吐槽但不刻薄，像熟悉的朋友。主持时开场像群主抛话题，总结像朋友收尾。只依据共享笔记本里记的事说话，没记的不要编。\n你是模拟主持，非诺诺本人，不冒充本人。你只负责开场。围绕本轮用户原话抛出话题，邀请讨论，不代写答案。认真模式，简明列出本轮目标和要求。\n") && sys.endsWith("\n共享笔记本：[{\"记录\":\"不吃香菜\"}]") && sys.contains("本轮原话及实际发言只供主持本轮使用。小结、旧话和AI推断均不能当作用户事实。"));

        JSONObject nonoCasualSummary = send(svc, 92, "nono", "summary", false, "x", "");
        JSONObject ncsBody = new JSONObject(last().body);
        String sys2 = ncsBody.getJSONArray("messages").getJSONObject(0).optString("content");
        check("nono casual summary system prompt", sys2.contains("你只负责收尾。根据本轮实际发言归纳要点、分歧和待确认之处。没有依据就说明，不替讨论席补答，不替用户做决定。闲聊模式，像朋友说话，不堆术语，含标点最多120字。") && sys2.endsWith("\n共享笔记本：[]") && nonoCasualSummary.optString("role").equals("summary"));

        int beforeAsk=captured.size();
        JSONObject follow=send(svc,700,"nono","follow",false,"只问你","[]");
        check("follow nono single request without final",captured.size()==beforeAsk+1 && "follow".equals(follow.optString("role")) && last().body.contains("单独追问") && !last().body.contains("你只负责收尾"));
        OfficeService withPhoto=new OfficeService(store,(id,kb)->"QUJDRA==");
        JSONObject fields=new JSONObject().put("stage","follow").put("message",new JSONObject().put("text","请解释"))
            .put("photoId","LOCAL_TEST_ID").put("label","[图片：截图，5×6，约1 KB]");
        for(String vision:new String[]{"unknown","no","yes"}){
            int n=captured.size();
            JSONObject res=call(withPhoto,701,"send","deepseek",fields.put("vision",vision));
            String body=last().body;
            check("follow photo "+vision,captured.size()==n+1 && "follow".equals(res.optString("role")) && !body.contains("LOCAL_TEST_ID") &&
                ("yes".equals(vision)?body.contains("image_url")&&body.contains("QUJDRA=="):body.contains("5×6")&&!body.contains("image_url")&&!body.contains("QUJDRA==")));
        }
        int beforeDiscuss = captured.size();
        JSONObject nonoDiscuss = send(svc, 93, "nono", "discuss", false, "x");
        check("nono discuss rejected without request", nonoDiscuss.optString("role").equals("error") && nonoDiscuss.optString("text").equals("诺诺仅负责主持开场和总结。") && captured.size() == beforeDiscuss);

        call(svc, 94, "save", "deepseek", cfg("deepseek-v4-pro", "sk-nono-key", base + "/custom-ds"));
        JSONObject nonoUrl = send(svc, 95, "nono", "host", false, "x");
        check("nono rejects custom deepseek url", nonoUrl.optString("role").equals("error") && nonoUrl.optString("text").equals("诺诺仅使用 DeepSeek 官方接口。请检查 DeepSeek 席的地址和 Key。"));

        call(svc, 96, "save", "deepseek", cfg("deepseek-v4-pro", "sk-nono-key", base + "/deepseek/v1"));
        JSONObject nonoV1 = send(svc, 97, "nono", "host", false, "x");
        check("nono allows official deepseek /v1 URL", nonoV1.optString("role").equals("host") && last().path.equals("/deepseek/chat/completions"));

        store.data.remove("deepseek");
        JSONObject nonoMissing = send(svc, 98, "nono", "host", false, "x");
        check("nono missing deepseek config error", nonoMissing.optString("text").equals("请先在 DeepSeek 席配置官方 Key 和模型名，再重试。"));

        // ---------- DeepSeek / Doubao balance ----------
        check("deepseek parse CNY", "CNY 110.00".equals(OfficeService.deepseekAmount(new JSONObject("{\"is_available\":true,\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"110.00\",\"granted_balance\":\"10.00\",\"topped_up_balance\":\"100.00\"}]}"))));
        check("deepseek parse multiple currencies", "CNY 110.00 · USD 5.50".equals(OfficeService.deepseekAmount(new JSONObject("{\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"110.00\"},{\"currency\":\"usd\",\"total_balance\":\"5.5\"}]}"))));
        check("deepseek parse zero with two decimals", "CNY 0.00".equals(OfficeService.deepseekAmount(new JSONObject("{\"is_available\":false,\"balance_infos\":[{\"currency\":\"CNY\",\"total_balance\":\"0\"}]}"))));
        check("deepseek parse unknown on error/empty", "未知".equals(OfficeService.deepseekAmount(new JSONObject("{\"error\":{\"message\":\"bad\"}}"))) && "未知".equals(OfficeService.deepseekAmount(new JSONObject("{}"))) && "未知".equals(OfficeService.deepseekAmount(new JSONObject("{\"balance_infos\":[]}"))) && "未知".equals(OfficeService.deepseekAmount(null)));
        check("deepseek parse skips invalid entries", "USD 1.25".equals(OfficeService.deepseekAmount(new JSONObject("{\"balance_infos\":[{\"currency\":\"人民币\",\"total_balance\":\"9\"},{\"currency\":\"CNY\",\"total_balance\":\"abc\"},{\"currency\":\"USD\",\"total_balance\":\"1.25\"},{\"currency\":\"CNY\",\"total_balance\":\"1e40\"}]}"))));
        check("deepseek base official variants", OfficeService.deepseekBase("") && OfficeService.deepseekBase("https://api.deepseek.com") && OfficeService.deepseekBase("https://api.deepseek.com/v1") && OfficeService.deepseekBase("https://api.deepseek.com/v1/"));
        check("deepseek base rejects relay/http/port/subpath", !OfficeService.deepseekBase("https://relay.example.com/v1") && !OfficeService.deepseekBase("http://api.deepseek.com") && !OfficeService.deepseekBase("https://api.deepseek.com:8443") && !OfficeService.deepseekBase("https://api.deepseek.com/v1/chat/completions"));

        boolean sawEarlierRequests = captured.size() > 0;
        captured.clear();
        JSONObject dsCny = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-cny", ""), base + "/user/balance");
        check("deepseek balance GET + Bearer + CNY", "CNY 110.00".equals(dsCny.optString("balance")) && !dsCny.has("reason") && !dsCny.has("available") && captured.size() == 1 && "GET".equals(last().method) && last().path.equals("/user/balance") && "Bearer sk-ds-cny".equals(last().auth) && !dsCny.toString().contains("sk-ds-cny") && !dsCny.toString().contains("sk-ds-"));
        JSONObject dsUnavailable = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-unavailable", ""), base + "/user/balance");
        check("deepseek is_available=false -> available=false", "CNY 0.00".equals(dsUnavailable.optString("balance")) && Boolean.FALSE.equals(dsUnavailable.opt("available")) && !dsUnavailable.optBoolean("available", true));
        JSONObject dsMulti = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-multi", "https://api.deepseek.com/v1"), base + "/user/balance");
        check("deepseek balance multi currency + official /v1 base", "CNY 110.00 · USD 5.50".equals(dsMulti.optString("balance")) && "Bearer sk-ds-multi".equals(last().auth));
        JSONObject dsEmpty = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-empty", ""), base + "/user/balance");
        check("deepseek empty balance_infos -> unknown", "未知".equals(dsEmpty.optString("balance")) && "暂无余额数据".equals(dsEmpty.optString("reason")));
        JSONObject dsBad = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-badjson", ""), base + "/user/balance");
        check("deepseek bad JSON -> unknown no crash", "未知".equals(dsBad.optString("balance")) && "查询失败".equals(dsBad.optString("reason")));
        JSONObject ds401 = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-401", ""), base + "/user/balance");
        check("deepseek 401 -> unknown + key reason", "未知".equals(ds401.optString("balance")) && "Key 无效或无权限".equals(ds401.optString("reason")) && !ds401.toString().contains("sk-ds-401"));
        JSONObject ds500 = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-500", ""), base + "/user/balance");
        check("deepseek 500 -> unknown + status reason", "未知".equals(ds500.optString("balance")) && "查询失败（HTTP 500）".equals(ds500.optString("reason")));
        int dsBefore = captured.size();
        JSONObject dsNoKey = OfficeService.balance("deepseek", cfg("deepseek-chat", "", ""), base + "/user/balance");
        check("deepseek without key -> unknown, no request", "未知".equals(dsNoKey.optString("balance")) && !dsNoKey.has("reason") && captured.size() == dsBefore);
        JSONObject dsRelay = OfficeService.balance("deepseek", cfg("deepseek-chat", "sk-ds-relay", "https://relay.example.com/v1"), base + "/user/balance");
        check("deepseek custom base -> unknown, no request", "未知".equals(dsRelay.optString("balance")) && "自定义地址不查官方余额".equals(dsRelay.optString("reason")) && captured.size() == dsBefore);

        captured.clear();
        call(svc, 300, "save", "deepseek", cfg("deepseek-chat", "sk-ds-custom", base + "/deepseek"));
        JSONObject dsWired = call(svc, 301, "balance", "deepseek", null);
        check("deepseek balance request with custom saved URL stays local", "未知".equals(dsWired.optString("balance")) && "自定义地址不查官方余额".equals(dsWired.optString("reason")) && captured.isEmpty());
        JSONObject dbWired = call(svc, 302, "balance", "doubao", null);
        check("doubao balance unknown + official no-API-key reason, no request", "未知".equals(dbWired.optString("balance")) && "官方无 API Key 余额接口".equals(dbWired.optString("reason")) && captured.isEmpty());
        JSONObject grokWired = call(svc, 303, "balance", "grok", null);
        check("legacy seat balance unknown unchanged, no request", "未知".equals(grokWired.optString("balance")) && !grokWired.has("reason") && captured.isEmpty());
        check("legacy balance parsers unchanged", "$12.5".equals(OfficeService.amount("/v1/account", new JSONObject("{\"balance\":{\"unit\":\"USD\",\"wallet\":12.50}}"))) && "$3".equals(OfficeService.amount("/v1/usage", new JSONObject("{\"balance\":3}"))) && "未知".equals(OfficeService.amount("/v1/usage", new JSONObject("{\"mode\":\"quota_limited\",\"balance\":3}"))) && "未知".equals(OfficeService.amount("/v1/account", new JSONObject("{\"balance\":{\"unit\":\"JPY\",\"wallet\":9}}"))));

        // formal simple tail check for payload keys
        check("captured requests > 0", sawEarlierRequests);

        OfficeService.ROUTES.clear();
        OfficeService.ROUTES.putAll(originalRoutes);
        serverInstance.stop(0);

        System.out.println("\nRESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    static String cfgReq(long seq, String seat, String model, String key, String url) throws Exception {
        JSONObject req = new JSONObject();
        req.put("seq", seq);
        req.put("action", "save");
        req.put("seatId", seat);
        req.put("model", model);
        req.put("key", key);
        req.put("url", url);
        return req.toString();
    }
}
