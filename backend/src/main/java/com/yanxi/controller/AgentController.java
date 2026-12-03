package com.yanxi.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yanxi.dto.Result;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import javax.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/**
 * AI Agent 接入层（BFF）：把前端的对话请求转发到 Python Agent 微服务，
 * 并把前端登录态（authorization 头，由前端请求拦截器自动携带）透传给 Agent，
 * 使 Agent 以真实用户身份调用研席业务接口（鉴权透传）。
 *
 * 链路：浏览器(hmdp 前端 8080) → /api/agent/chat → 本控制器(8081)
 *        → Python Agent(8000) → 研席业务接口(8081，带真实用户 token 透传)
 *
 * 说明：前端无需感知 Agent 的存在，仍然只跟 /api 打交道；Agent 与主服务解耦，
 * 主服务零业务改动，仅多一个转发入口。
 */
@Slf4j
@RestController
@RequestMapping("/agent")
public class AgentController {

    /**
     * Python Agent 的对话入口（直连 8000，不走 /api 前缀）。
     * 地址可配置：本地开发默认 127.0.0.1；容器化后由 application-docker.yml 覆盖为
     * 服务名 agent（容器里 127.0.0.1 指向自己，连不上 Agent 容器）。
     */
    @Value("${agent.base-url:http://127.0.0.1:8000}")
    private String agentBaseUrl;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RestTemplate restTemplate;
    /**
     * 注意：必须显式指定 HTTP_1_1。
     * JDK HttpClient 默认 version=HTTP_2，对 http:// 明文地址会先发一个 h2c 升级探测请求：
     * 该请求带 Content-Length 但不带 body，uvicorn/FastAPI 按 HTTP/1.1 解析后拿到空 body，
     * 于是返回 422 "body Field required"（前端会把这段 JSON 当答案显示）。
     * 强制 HTTP/1.1 后 body 正常随请求发送。
     */
    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public AgentController() {
        // Agent 首响可能 10s+（冷启动 / 模型推理），读超时给足 60s；连接超时 5s
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(60000);
        this.restTemplate = new RestTemplate(factory);
    }

    @PostMapping("/chat")
    public Result chat(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String message = body.get("message") == null ? "" : String.valueOf(body.get("message")).trim();
        String sessionId = body.get("sessionId") == null ? "default" : String.valueOf(body.get("sessionId"));
        // 透传前端登录态：前端请求拦截器已把用户 token 放进 authorization 头
        String token = request.getHeader("authorization");

        Map<String, Object> agentReq = new HashMap<>(6);
        agentReq.put("session_id", sessionId);
        agentReq.put("message", message);
        if (token != null && !token.isBlank()) {
            agentReq.put("token", token);
        }
        // 透传前端浏览器定位（经度/纬度），Agent 查附近空间时自动补坐标，无需用户手动输入
        Double lat = toDouble(body.get("lat"));
        Double lng = toDouble(body.get("lng"));
        if (lat != null && lng != null) {
            agentReq.put("lat", lat);
            agentReq.put("lng", lng);
        }

        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = restTemplate.postForObject(agentBaseUrl + "/chat", agentReq, Map.class);
            Object reply = (resp == null) ? null : resp.get("reply");
            if (reply == null) {
                return Result.ok("（AI 助手暂无返回，可重试）");
            }
            return Result.ok(reply);
        } catch (Exception e) {
            log.error("调用 AI Agent 失败", e);
            return Result.fail("AI 助手暂时不可用，请稍后再试");
        }
    }

    /**
     * 流式对话转发：把前端请求透传给 Agent 的 /chat/stream，并把 Agent 返回的文本流
     * 逐块写回浏览器（纯文本流）。鉴权 token 同样透传，以支持「我的预约」等需登录的能力。
     */
    @PostMapping("/chat/stream")
    public StreamingResponseBody chatStream(@RequestBody Map<String, Object> body, HttpServletRequest request) {
        String message = body.get("message") == null ? "" : String.valueOf(body.get("message")).trim();
        String sessionId = body.get("sessionId") == null ? "default" : String.valueOf(body.get("sessionId"));
        String token = request.getHeader("authorization");

        Map<String, Object> agentReq = new HashMap<>(6);
        agentReq.put("session_id", sessionId);
        agentReq.put("message", message);
        if (token != null && !token.isBlank()) {
            agentReq.put("token", token);
        }
        // 透传前端浏览器定位（经度/纬度），Agent 查附近空间时自动补坐标，无需用户手动输入
        Double lat = toDouble(body.get("lat"));
        Double lng = toDouble(body.get("lng"));
        if (lat != null && lng != null) {
            agentReq.put("lat", lat);
            agentReq.put("lng", lng);
        }

        return out -> {
            try {
                String json = MAPPER.writeValueAsString(agentReq);
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(agentBaseUrl + "/chat/stream"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .timeout(Duration.ofSeconds(120))
                        .build();
                HttpResponse<java.io.InputStream> resp = httpClient.send(
                        req, HttpResponse.BodyHandlers.ofInputStream());
                // Agent 非 2xx（如 422 校验失败 / 500）时不要把它的错误 JSON 当正文吐给用户，
                // 否则前端会把 {"detail":...} 原样显示成 AI 回复。读掉错误体记日志，回友好文案。
                if (resp.statusCode() / 100 != 2) {
                    String errBody;
                    try (java.io.InputStream in = resp.body()) {
                        errBody = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    }
                    log.error("Agent 流式接口返回 {}: {}", resp.statusCode(), errBody);
                    out.write("\n（AI 助手暂时不可用，请稍后再试）".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    return;
                }
                try (java.io.InputStream in = resp.body()) {
                    byte[] buf = new byte[1024];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        out.flush();
                    }
                }
            } catch (Exception e) {
                log.error("流式调用 AI Agent 失败", e);
                String err = "\n（AI 助手暂时不可用，请稍后再试）";
                try {
                    out.write(err.getBytes(StandardCharsets.UTF_8));
                    out.flush();
                } catch (Exception ignored) {
                }
            }
        };
    }

    /** 从请求体取出经纬度（兼容数字与字符串），非法返回 null。 */
    private static Double toDouble(Object v) {
        if (v == null) return null;
        if (v instanceof Number) return ((Number) v).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }
}
