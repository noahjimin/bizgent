package com.bizgent.service.ai;

import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * OpenAI 공통 호출 (새 라이브러리 없이 Spring RestClient).
 * - 텍스트: Responses API (POST {base-url}/responses), 이미지: Images API (POST {base-url}/images/generations, /images/edits)
 * - 요청마다 기능·모델·소요 시간·성공/실패·토큰 수를 INFO 로그로 남긴다.
 * - 오류·타임아웃은 상태 코드와 짧은 메시지만 로그에 남기고 OpenAiException을 던진다. 키와 요청 본문은 로그에 쓰지 않는다.
 */
@Slf4j
@Component
@EnableConfigurationProperties(OpenAiProperties.class)
public class OpenAiClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MESSAGE_LIMIT = 200;

    private final OpenAiProperties props;
    private final RestClient textClient;
    private final RestClient imageClient;

    // Boot 4는 이 프로젝트 의존성으로 RestClient.Builder 빈을 만들지 않아 RestClient.builder()를 직접 쓴다
    @Autowired
    public OpenAiClient(OpenAiProperties props) {
        this(props, client(props.getOpenai().getBaseUrl(), props.getOpenai().getTextTimeout()),
                client(props.getOpenai().getBaseUrl(), props.getOpenai().getImageTimeout()));
    }

    /** 테스트용: 미리 만든 클라이언트를 받는다 (MockRestServiceServer) */
    OpenAiClient(OpenAiProperties props, RestClient textClient, RestClient imageClient) {
        this.props = props;
        this.textClient = textClient;
        this.imageClient = imageClient;
    }

    private static RestClient client(String baseUrl, Duration timeout) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(timeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    /** 구조화 출력: json_schema(strict)로 받은 JSON 문자열 */
    public String callJson(String feature, String model, String systemPrompt, String userInput, String schemaName,
            Map<String, Object> schema) {
        Map<String, Object> format = new LinkedHashMap<>();
        format.put("type", "json_schema");
        format.put("name", schemaName);
        format.put("schema", schema);
        format.put("strict", true);
        return outputText(post(textClient, feature, model, "/responses", MediaType.APPLICATION_JSON,
                responsesBody(model, systemPrompt, userInput, format)));
    }

    /** 형식 지정 없는 글 응답 (연결 확인용) */
    public String callText(String feature, String model, String systemPrompt, String userInput) {
        return outputText(post(textClient, feature, model, "/responses", MediaType.APPLICATION_JSON,
                responsesBody(model, systemPrompt, userInput, null)));
    }

    /** 이미지 생성: b64_json 응답을 바이트로 바꿔 돌려준다 */
    public List<byte[]> generateImages(String feature, String model, String prompt, String size, String quality, int count) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("prompt", prompt);
        body.put("size", size);
        body.put("quality", quality);
        body.put("n", count);
        return images(post(imageClient, feature, model, "/images/generations", MediaType.APPLICATION_JSON, body));
    }

    /** 이미지 편집: 원본 이미지(PNG·JPG·WEBP 바이트) + 지시문 → 수정된 이미지 1장 (multipart). size가 null이면 원본 비율 */
    public byte[] editImage(String feature, String model, byte[] image, String filename, String prompt, String quality,
            String size) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("model", model);
        body.add("prompt", prompt);
        body.add("quality", quality);
        if (size != null) {
            body.add("size", size);
        }
        body.add("n", "1");
        body.add("image", new ByteArrayResource(image) {
            @Override
            public String getFilename() {
                return filename;
            }
        });
        return images(post(imageClient, feature, model, "/images/edits", MediaType.MULTIPART_FORM_DATA, body)).get(0);
    }

    private static List<byte[]> images(JsonNode res) {
        List<byte[]> images = new ArrayList<>();
        for (JsonNode item : res.path("data")) {
            String b64 = item.path("b64_json").asString();
            if (!b64.isEmpty()) {
                images.add(Base64.getDecoder().decode(b64));
            }
        }
        if (images.isEmpty()) {
            throw new OpenAiException(200, "이미지 응답에 b64_json이 없어요", null);
        }
        return images;
    }

    private Map<String, Object> responsesBody(String model, String systemPrompt, String userInput, Map<String, Object> format) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            body.put("instructions", systemPrompt);
        }
        body.put("input", userInput);
        body.put("reasoning", Map.of("effort", props.getOpenai().getReasoningEffort()));
        if (format != null) {
            body.put("text", Map.of("format", format));
        }
        return body;
    }

    private JsonNode post(RestClient client, String feature, String model, String path, MediaType type, Object body) {
        if (!props.hasApiKey()) {
            throw new OpenAiException(0, "OpenAI API 키가 설정되지 않았어요", null);
        }
        long start = System.nanoTime();
        try {
            JsonNode res = client.post().uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + props.getOpenai().getApiKey())
                    .contentType(type)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            if (res == null) {
                throw new OpenAiException(200, "빈 응답", null);
            }
            JsonNode usage = res.path("usage");
            log.info("OpenAI 호출 성공 feature={} model={} elapsedMs={} inputTokens={} outputTokens={}", feature, model,
                    elapsed(start), tokens(usage, "input_tokens"), tokens(usage, "output_tokens"));
            return res;
        } catch (RestClientResponseException e) {
            int status = e.getStatusCode().value();
            String message = shortMessage(e.getResponseBodyAsString());
            log.warn("OpenAI 호출 실패 feature={} model={} elapsedMs={} status={} message={}", feature, model, elapsed(start),
                    status, message);
            throw new OpenAiException(status, "OpenAI 오류 " + status + ": " + message, e);
        } catch (ResourceAccessException e) {
            boolean timeout = isTimeout(e);
            String message = timeout ? "시간 초과" : "연결 실패";
            log.warn("OpenAI 호출 실패 feature={} model={} elapsedMs={} status=0 message={}", feature, model, elapsed(start),
                    message);
            throw new OpenAiException(0, "OpenAI " + message, e);
        }
    }

    /** Responses API 응답에서 output[].content[] 중 output_text 글을 이어 붙인다 */
    private static String outputText(JsonNode res) {
        StringBuilder text = new StringBuilder();
        for (JsonNode item : res.path("output")) {
            if (!"message".equals(item.path("type").asString())) {
                continue;
            }
            for (JsonNode content : item.path("content")) {
                if ("output_text".equals(content.path("type").asString())) {
                    text.append(content.path("text").asString());
                }
            }
        }
        if (text.isEmpty()) {
            throw new OpenAiException(200, "응답에 글이 없어요", null);
        }
        return text.toString();
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException || t instanceof HttpTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /** 오류 응답의 error.message만 한 줄로, 최대 200자 */
    static String shortMessage(String body) {
        String message = body == null ? "" : body;
        try {
            String parsed = JSON.readTree(message).path("error").path("message").asString();
            if (!parsed.isEmpty()) {
                message = parsed;
            }
        } catch (RuntimeException ignored) {
            // JSON이 아니면 본문 앞부분을 그대로 쓴다
        }
        // 401 응답은 키 일부("sk-...abcd")를 돌려주므로 가린다
        message = message.replaceAll("sk-[A-Za-z0-9_*.\\-]+", "sk-***").replaceAll("\\s+", " ").trim();
        return message.length() > MESSAGE_LIMIT ? message.substring(0, MESSAGE_LIMIT) + "…" : message;
    }

    private static String tokens(JsonNode usage, String field) {
        JsonNode n = usage.path(field);
        return n.isMissingNode() || n.isNull() ? "-" : String.valueOf(n.asLong());
    }

    private static long elapsed(long start) {
        return (System.nanoTime() - start) / 1_000_000;
    }
}
