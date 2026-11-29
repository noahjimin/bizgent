package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** OpenAiClient: 실제 네트워크 없이 MockRestServiceServer로 성공·오류·타임아웃 처리를 확인한다 */
@ExtendWith(OutputCaptureExtension.class)
class OpenAiClientTest {

    private static final String BASE = "https://api.test/v1";
    private static final String KEY = "test-key-should-never-be-logged";

    private final OpenAiProperties props = new OpenAiProperties();
    private MockRestServiceServer server;
    private OpenAiClient client;

    @BeforeEach
    void setUp() {
        props.getOpenai().setApiKey(KEY);
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient rest = builder.build();
        client = new OpenAiClient(props, rest, rest);
    }

    @Test
    void callJson은_json_schema_strict로_보내고_output_text를_돌려준다(CapturedOutput output) {
        server.expect(requestTo(BASE + "/responses"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer " + KEY))
                .andExpect(jsonPath("$.model").value("gpt-test"))
                .andExpect(jsonPath("$.instructions").value("시스템"))
                .andExpect(jsonPath("$.input").value("사용자 입력"))
                .andExpect(jsonPath("$.reasoning.effort").value("low"))
                .andExpect(jsonPath("$.text.format.type").value("json_schema"))
                .andExpect(jsonPath("$.text.format.name").value("plan"))
                .andExpect(jsonPath("$.text.format.strict").value(true))
                .andRespond(withSuccess("""
                        {"output":[{"type":"reasoning","summary":[]},
                                   {"type":"message","content":[{"type":"output_text","text":"{\\"a\\":1}"}]}],
                         "usage":{"input_tokens":12,"output_tokens":5}}""", MediaType.APPLICATION_JSON));

        String json = client.callJson("plan", "gpt-test", "시스템", "사용자 입력", "plan", Map.of("type", "object"));

        assertThat(json).isEqualTo("{\"a\":1}");
        assertThat(output).contains("OpenAI 호출 성공 feature=plan model=gpt-test", "inputTokens=12", "outputTokens=5")
                .doesNotContain(KEY);
        server.verify();
    }

    @Test
    void generateImages는_b64_json을_바이트로_바꾼다() {
        String b64 = Base64.getEncoder().encodeToString("이미지".getBytes(StandardCharsets.UTF_8));
        server.expect(requestTo(BASE + "/images/generations"))
                .andExpect(jsonPath("$.model").value("img-test"))
                .andExpect(jsonPath("$.size").value("1024x1024"))
                .andExpect(jsonPath("$.n").value(2))
                .andRespond(withSuccess("{\"data\":[{\"b64_json\":\"" + b64 + "\"},{\"b64_json\":\"" + b64 + "\"}]}",
                        MediaType.APPLICATION_JSON));

        List<byte[]> images = client.generateImages("store-image", "img-test", "카페", "1024x1024", "medium", 2);

        assertThat(images).hasSize(2);
        assertThat(new String(images.get(0), StandardCharsets.UTF_8)).isEqualTo("이미지");
    }

    @Test
    void 오류_응답은_상태코드와_짧은_메시지로_예외를_던지고_키_조각은_가린다(CapturedOutput output) {
        server.expect(requestTo(BASE + "/responses")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"error\":{\"message\":\"Incorrect API key provided: sk-proj-abc123XYZ.\",\"type\":\"invalid_request_error\"}}"));

        assertThatThrownBy(() -> client.callText("ai-check", "gpt-test", null, "안녕"))
                .isInstanceOfSatisfying(OpenAiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(401);
                    assertThat(e.getMessage()).contains("401", "sk-***").doesNotContain("abc123");
                });
        assertThat(output).contains("OpenAI 호출 실패 feature=ai-check", "status=401")
                .doesNotContain(KEY, "abc123", "사용자", "안녕");
    }

    @Test
    void 서버_오류도_예외로_던진다() {
        server.expect(requestTo(BASE + "/responses")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("upstream down"));

        assertThatThrownBy(() -> client.callText("plan", "gpt-test", null, "x"))
                .isInstanceOfSatisfying(OpenAiException.class, e -> assertThat(e.getStatus()).isEqualTo(500));
    }

    @Test
    void 타임아웃은_상태_0과_시간_초과로_던진다(CapturedOutput output) {
        server.expect(requestTo(BASE + "/responses")).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(() -> client.callText("plan", "gpt-test", null, "x"))
                .isInstanceOfSatisfying(OpenAiException.class, e -> {
                    assertThat(e.getStatus()).isZero();
                    assertThat(e.getMessage()).contains("시간 초과");
                });
        assertThat(output).contains("status=0 message=시간 초과");
    }

    @Test
    void 키가_없으면_요청하지_않고_예외() {
        props.getOpenai().setApiKey(" ");

        assertThatThrownBy(() -> client.callText("plan", "gpt-test", null, "x")).isInstanceOf(OpenAiException.class);
        server.verify(); // 기대한 요청이 없으므로 아무 요청도 나가지 않았다
    }
}
