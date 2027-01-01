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
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Local integration harness (test only, not part of the APK):
 *  - /bridge  : exposes the real OfficeService to the page via the same JSON contract as OfficeBridge
 *  - API mock : OpenAI/Gemini-compatible local endpoints returning test replies for UI acceptance
 */
public final class UiMockServer {
    static class MemStore implements ConfigStore {
        final Map<String, String> data = new HashMap<>();
        public synchronized JSONObject load(String id) throws Exception {
            String s = data.get(id);
            return s == null ? new JSONObject() : new JSONObject(s);
        }
        public synchronized void save(String id, JSONObject cfg) throws Exception {
            data.put(id, cfg.toString());
        }
        public synchronized void clear(String id) { data.remove(id); }
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static void send(HttpExchange ex, int status, String contentType, String text) throws Exception {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType + "; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    static String chatResponse(String content, String finish) throws Exception {
        return "{\"choices\":[{\"message\":{\"content\":" + JSONObject.quote(content) + "},\"finish_reason\":" + JSONObject.quote(finish) + "}]}";
    }

    static String geminiResponse(String content) throws Exception {
        return "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":" + JSONObject.quote(content) + "}]},\"finishReason\":\"STOP\"}]}";
    }

    static String pickReply(String seat, String stage, boolean serious) {
        if ("nono".equals(seat)) {
            if (serious) {
                if ("host".equals(stage)) {
                    return "认真模式，本轮目标：为 30 分钟部门分享会确定一个主题和可执行提纲。要求主题聚焦、结构完整、能现场互动，最后给出明确结论。请各席按主笔、审稿顺序发言。";
                }
                return "定版：主题《把 AI 接进日常工作流》，总时长 30 分钟。\n1. 开场 5 分钟：收集大家最耗时的 3 件重复工作；\n2. 中段 15 分钟：演示会议纪要、周报润色、资料检索三个流程，每个流程给出输入、步骤和验收标准；\n3. 结尾 10 分钟：每人写下一个下周可执行的小任务，周五复盘。\n会前准备：脱敏样例数据、可投屏环境、任务收集表。未决问题：投屏权限需会前确认。";
            }
            if ("host".equals(stage)) {
                return "来，今晚不聊虚的——下周部门分享会，30 分钟，主题和提纲还没定。ChatGPT、Gemini、Grok、豆包、DeepSeek 都在，先各自抛一个能讲满 30 分钟、不冷场的主题，最后我来收。别给我列论文，我要能落地的那种。";
            }
            return "收一下：最稳的是 ChatGPT 的「真实场景」路线，Gemini 的「能力边界」适合新人。建议主题定为「把 AI 接进日常工作流」，按 10+10+10 结构走，豆包带现场练习，DeepSeek 的周报案例压轴。散会。";
        }
        if (serious) {
            if ("chatgpt".equals(seat)) {
                if ("host".equals(stage)) return "认真模式，本轮目标：确定 30 分钟部门分享会的主题与提纲。要求主题聚焦、结构完整、可现场互动，最后给出明确结论。请各席依次补充。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，30 分钟。5 分钟开场收集痛点，15 分钟演示三个流程，10 分钟制定行动清单。会前准备脱敏样例和投屏环境，周五复盘。";
                return "主笔初稿：主题《把 AI 接进日常工作流》。\n1. 开场 5 分钟：收集大家最耗时的 3 件重复工作；\n2. 中段 15 分钟：现场演示会议纪要、周报整理、资料检索三个流程，每个流程给出输入、步骤和验收标准；\n3. 结尾 10 分钟：每人写下一个下周可执行的自动化小任务，并约定周五复盘。\n待核实：会议室是否能投屏演示。";
            }
            if ("gemini".equals(seat)) {
                if ("host".equals(stage)) return "认真模式，本轮目标：确定分享会主题与 30 分钟提纲。请各席给出可执行方案，最后由我汇总定版。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，总时长 30 分钟。5 分钟开场调研，15 分钟演示会议纪要、周报润色、资料检索三个流程，10 分钟制定下周行动清单；周五复盘。待确认：投屏权限。";
                return "审稿意见：\n1. 初稿结构完整，但三个演示场景时间偏紧，建议会前准备好数据和账号，现场只演示关键步骤；\n2. 缺少受众说明，建议开场先区分新人和常用 AI 的同事；\n3. 验收标准要可观察，例如「能独立完成一次会议纪要整理」。其余同意。";
            }
            if ("grok".equals(seat)) {
                if ("host".equals(stage)) return "认真模式，本轮目标：敲定分享会主题、提纲和现场互动方式。请直接给可执行方案。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，30 分钟。开场 5 分钟，演示 15 分钟，行动清单 10 分钟。会前准备样例数据和投屏环境，周五复盘。";
                return "审稿补充：\n1. 「周五复盘」需要明确负责人和收集方式，否则容易落空；\n2. 建议把三个流程按团队痛点排序，不要平均分配时间；\n3. 可加一页常见失败案例，降低预期偏差。";
            }
            if ("doubao".equals(seat)) {
                if ("host".equals(stage)) return "认真模式，本轮目标：为 30 分钟部门分享会确定主题和提纲。请各席给出可直接落地的建议。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，30 分钟。会前准备脱敏样例数据，现场演示会议纪要、周报润色和资料检索，最后形成下周行动清单。";
                return "审稿意见：建议把「资料检索」换成「周报润色」，因为团队每周都要做，演示效果更直观；另外请提前准备一份脱敏样例数据，避免现场临时找材料。";
            }
            if ("deepseek".equals(seat)) {
                if ("host".equals(stage)) return "认真模式，本轮目标：确定 30 分钟分享会主题与提纲。请各席给出具体、可验收的方案。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，30 分钟。5 分钟开场，15 分钟演示会议纪要、周报润色、资料检索，10 分钟制定行动清单；下周五前提交使用反馈。";
                return "审稿补充：验收标准建议改为可量化清单：完成 1 份会议纪要、1 份周报、1 个可复用提示词模板；并约定分享会后一周内提交使用反馈。";
            }
        }
        // casual mode
        if ("chatgpt".equals(seat)) {
            if ("host".equals(stage)) return "收到，本轮先不展开。请各席围绕 30 分钟部门分享会，给出一个主题和提纲，最后由主持汇总。";
            if ("summary".equals(stage)) return "总结：建议主题《把 AI 接进日常工作流》，按 5 分钟开场、15 分钟演示、10 分钟行动清单推进。";
            return "主题建议：「把 AI 接进日常工作流：3 个真实场景」。提纲：10 分钟讲我们本周踩过的坑，10 分钟现场演示一个自动化流程，10 分钟让大家写下一个明天就能试的小任务。";
        }
        if ("gemini".equals(seat)) {
            if ("host".equals(stage)) return "收到，本轮先不展开。请各席给出一个 30 分钟分享会主题和提纲，最后我来汇总。";
            if ("summary".equals(stage)) return "总结：主题《把 AI 接进日常工作流》，5 分钟开场、15 分钟演示、10 分钟行动清单，周五复盘。";
            return "主题：「30 分钟看懂 AI 助手的能力边界」。提纲：开场用 3 个问题调研大家的日常痛点（5 分钟）；中段对比写作、检索、自动化三类任务的适用场景（15 分钟）；结尾给出团队下周可试用的 3 条清单（10 分钟）。";
        }
        if ("grok".equals(seat)) {
            if ("host".equals(stage)) return "收到，本轮先不展开。请各席给出一个 30 分钟分享会主题和提纲，最后由主持汇总。";
            if ("summary".equals(stage)) return "总结：主题《把 AI 接进日常工作流》，5 分钟开场、15 分钟演示、10 分钟行动清单。";
            return "换个更有争议的：「AI 会先替掉我们哪部分工作？」——5 分钟抛三个真实岗位场景，10 分钟让各组投票和辩论，10 分钟复盘哪些环节其实只是工具变了，最后 5 分钟定一条下月试验规则。";
        }
        if ("doubao".equals(seat)) {
            if ("host".equals(stage)) return "收到，本轮先不展开。请各席给出一个 30 分钟分享会主题和提纲，最后由主持汇总。";
            if ("summary".equals(stage)) return "总结：主题《把 AI 接进日常工作流》，5 分钟开场、15 分钟演示、10 分钟行动清单。";
            return "主题：「零基础也能用的 AI 提效清单」。提纲：5 分钟演示怎么写清楚需求；15 分钟带大家现场做会议纪要、周报润色、资料整理三个小练习；10 分钟分享避坑清单和团队共享模板的用法。";
        }
        if ("deepseek".equals(seat)) {
            if ("host".equals(stage)) return "收到，本轮先不展开。请各席给出一个 30 分钟分享会主题和提纲，最后由主持汇总。";
            if ("summary".equals(stage)) return "总结：主题《把 AI 接进日常工作流》，5 分钟开场、15 分钟演示、10 分钟行动清单。";
            return "建议主题：「用 AI 做一次可复用的周报复盘」。5 分钟讲清目标和数据口径，15 分钟演示从原始记录到周报的整理流程，10 分钟让每个人用自己的材料试一遍，最后 3 分钟约定模板和负责人，2 分钟答疑。";
        }
        if ("claude".equals(seat)) {
            if (serious) {
                if ("host".equals(stage)) return "认真模式，本轮目标：确定 30 分钟分享会主题与提纲。请各席给出结构完整、可落地的方案。";
                if ("summary".equals(stage)) return "定版：主题《把 AI 接进日常工作流》，30 分钟。5 分钟开场，15 分钟演示会议纪要、周报润色、资料检索，10 分钟制定行动清单，周五复盘。";
                return "Claude 主笔初稿：主题《把 AI 接进日常工作流》，按开场 5 分钟、演示 15 分钟、行动清单 10 分钟组织。\n```\n主题：把 AI 接进日常工作流\n1. 开场 5 分钟\n2. 演示 15 分钟\n3. 行动清单 10 分钟\n```";
            }
            if ("host".equals(stage)) return "Claude 开场：今天聊 30 分钟部门分享会怎么定主题和提纲，大家直接给能落地的建议。";
            if ("summary".equals(stage)) return "总结：采用《把 AI 接进日常工作流》，5 分钟开场、15 分钟演示、10 分钟行动清单，周五复盘。";
            return "Claude 建议：用「真实任务演示 + 现场跟做」的结构，开场先收集三个最耗时的重复工作作为切入点。";
        }
        return "收到。";
    }

    static JSONObject mockLocalUpdate(String raw) throws Exception {
        JSONObject req = new JSONObject(raw);
        String action = req.optString("action", "");
        long seq = req.optLong("seq", 0);
        JSONObject result = null;
        if ("getVersion".equals(action)) {
            result = new JSONObject().put("version", AppVersion.VERSION_NAME).put("versionCode", AppVersion.VERSION_CODE);
        } else if ("checkUpdate".equals(action)) {
            result = new JSONObject()
                    .put("status", "update")
                    .put("current", AppVersion.VERSION_NAME)
                    .put("latest", "9.9.9")
                    .put("name", "智能体办公室-Android-v9.9.9.apk")
                    .put("url", "https://github.com/123557675/agent-office/releases/download/v9.9.9/app.apk")
                    .put("size", 123);
        } else if ("downloadUpdate".equals(action)) {
            result = new JSONObject().put("status", "error").put("current", AppVersion.VERSION_NAME)
                    .put("error", "测试环境不下载 APK");
        }
        if (result == null) return null;
        return new JSONObject().put("seq", seq).put("result", result);
    }

    public static void main(String[] args) throws Exception {
        int bridgePort = Integer.parseInt(args[0]);
        int apiPort = Integer.parseInt(args[1]);
        final String base = "http://127.0.0.1:" + apiPort;
        OfficeService.ROUTES.put("chatgpt", base + "/oai");
        OfficeService.ROUTES.put("gemini", base + "/v1beta/models/");
        OfficeService.ROUTES.put("grok", base + "/grok");
        OfficeService.ROUTES.put("doubao", base + "/doubao");
        OfficeService.ROUTES.put("deepseek", base + "/deepseek");
        OfficeService.ROUTES.put("claude", base + "/claude");

        HttpServer api = HttpServer.create(new InetSocketAddress("127.0.0.1", apiPort), 0);
        api.setExecutor(Executors.newCachedThreadPool());
        api.createContext("/", ex -> {
            try {
                String path = ex.getRequestURI().getPath();
                String raw = readAll(ex.getRequestBody());
                JSONObject body = new JSONObject(raw);
                String seat, prompt, system = "", stage = "discuss";
                if (path.startsWith("/v1beta/models/")) {
                    seat = "gemini";
                    prompt = body.getJSONArray("contents").getJSONObject(0)
                            .getJSONArray("parts").getJSONObject(0).optString("text");
                    boolean serious = prompt.contains("认真模式");
                    if (prompt.contains("请开场")) stage = "host";
                    else if (prompt.contains("请根据本轮已有发言总结") || prompt.contains("请根据本轮初稿和审阅意见核实并定版")) stage = "summary";
                    String reply = pickReply(seat, stage, serious);
                    send(ex, 200, "application/json", geminiResponse(reply));
                    return;
                }
                if (path.startsWith("/oai")) seat = "chatgpt";
                else if (path.startsWith("/grok")) seat = "grok";
                else if (path.startsWith("/doubao")) seat = "doubao";
                else if (path.startsWith("/claude")) seat = "claude";
                else seat = "deepseek";
                JSONArray messages = body.getJSONArray("messages");
                prompt = "";
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject m = messages.getJSONObject(i);
                    if ("system".equals(m.optString("role"))) system += m.optString("content") + "\n";
                    if ("user".equals(m.optString("role"))) prompt = m.optString("content");
                }
                boolean nono = system.contains("你是模拟主持，非诺诺本人");
                boolean serious = system.contains("认真模式") || prompt.contains("认真模式");
                if (nono) {
                    seat = "nono";
                    stage = system.contains("你只负责开场") ? "host" : "summary";
                } else if (prompt.contains("请开场")) {
                    stage = "host";
                } else if (prompt.contains("请根据本轮已有发言总结") || prompt.contains("请根据本轮初稿和审阅意见核实并定版")) {
                    stage = "summary";
                }
                String authHeader = ex.getRequestHeaders().getFirst("Authorization");
                if ("Bearer sk-test-error".equals(authHeader)) {
                    send(ex, 401, "application/json", "{\"error\":{\"type\":\"authentication_error\",\"code\":\"invalid_api_key\",\"message\":\"Incorrect API key provided: sk-test-error\"}}");
                    return;
                }
                String reply = pickReply(seat, stage, serious);
                Thread.sleep(180);
                send(ex, 200, "application/json", chatResponse(reply, "stop"));
            } catch (Exception e) {
                try { send(ex, 500, "application/json", "{\"error\":{\"message\":\"mock error\"}}"); } catch (Exception ignored) {}
            }
        });
        api.start();

        final OfficeService service = new OfficeService(new MemStore());
        HttpServer bridge = HttpServer.create(new InetSocketAddress("127.0.0.1", bridgePort), 0);
        bridge.setExecutor(Executors.newCachedThreadPool());
        bridge.createContext("/health", ex -> {
            try { send(ex, 200, "text/plain", "ok"); } catch (Exception ignored) {}
        });
        bridge.createContext("/bridge", ex -> {
            try {
                String raw = readAll(ex.getRequestBody());
                JSONObject resp = mockLocalUpdate(raw);
                if (resp == null) resp = service.handleRequest(raw);
                if (resp == null) {
                    ex.sendResponseHeaders(204, -1);
                    ex.close();
                } else {
                    send(ex, 200, "application/json", resp.toString());
                }
            } catch (Exception e) {
                try { send(ex, 500, "text/plain", "bridge error"); } catch (Exception ignored) {}
            }
        });
        bridge.start();
        System.out.println("READY " + bridgePort + " " + apiPort);
        System.out.flush();
        Thread.currentThread().join();
    }
}
