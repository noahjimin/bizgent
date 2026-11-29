package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Product;
import com.bizgent.domain.Store;
import com.bizgent.service.FileStorage;
import com.bizgent.service.InsightRepository;
import com.bizgent.service.RequestData;

import tools.jackson.databind.json.JsonMapper;

/** generatePlan·reanalyzePlan: 실제 네트워크 없이 정상 변환과 Mock 대체를 확인한다 */
class OpenAiPlanTest {

    private static final String BASE = "https://api.test/v1";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockAiService mockAi = new MockAiService();
    private MockRestServiceServer server;
    private OpenAiService ai;
    private Store store;
    private Campaign campaign;

    @BeforeEach
    void setUp() {
        OpenAiProperties props = new OpenAiProperties();
        props.setEnabled(true);
        props.getOpenai().setApiKey("test-key");
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient rest = builder.build();
        OpenAiClient client = new OpenAiClient(props, rest, rest);

        store = store();
        campaign = campaign();
        RequestData data = mock(RequestData.class);
        when(data.store()).thenReturn(store);
        when(data.campaigns()).thenReturn(List.of());
        InsightRepository insights = mock(InsightRepository.class);
        when(insights.findAll(store, List.of())).thenReturn(List.of());
        ai = new OpenAiService(mockAi, client, props, new PromptLoader(), new AiContextBuilder(data, insights), new FileStorage("uploads"));
    }

    @Test
    void 정상_JSON은_AiPlan으로_바꾸고_입력에는_개인정보가_없다() {
        server.expect(requestTo(BASE + "/responses"))
                .andExpect(jsonPath("$.model").value("gpt-5.6-terra"))
                .andExpect(jsonPath("$.text.format.name").value("campaign_plan"))
                .andExpect(jsonPath("$.text.format.schema.required.length()").value(10))
                .andExpect(jsonPath("$.instructions", containsString("AI 마케팅 에이전트")))
                .andExpect(jsonPath("$.input", allOf(containsString("모먼트 카페"), containsString("대전광역시 대덕구"),
                        containsString("아메리카노 (4,500원) - 고소한 원두"), containsString("가을 시즌 메뉴 알리기"),
                        containsString("[정보 없음]"), not(containsString("한남로")), not(containsString("042-123")))))
                .andRespond(ok(planJson()));

        AiPlan plan = ai.generatePlan(store, campaign);

        assertThat(plan.getDirection()).isEqualTo("가을 아메리카노로 단골을 다시 부르는 캠페인");
        assertThat(plan.getAgeGroup()).isEqualTo("20-30대");
        assertThat(plan.getTones()).containsExactly("따뜻한", "친근한");
        assertThat(plan.getChannels()).containsExactly("인스타그램", "당근마켓");
        assertThat(plan.getReach()).isEqualTo("근처 직장인·동네 단골");
        assertThat(plan.getDuration()).isEqualTo("2주");
        server.verify();
    }

    @Test
    void 필수_값이_비면_Mock으로_대신한다() {
        Map<String, Object> p = planJson();
        p.put("direction", "");
        server.expect(requestTo(BASE + "/responses")).andRespond(ok(p));

        assertThat(ai.generatePlan(store, campaign).getReach()).isEqualTo("2,000~3,000명"); // Mock 값
    }

    @Test
    void 예상_도달에_숫자가_있거나_바이트_한도를_넘으면_Mock() {
        Map<String, Object> withNumber = planJson();
        withNumber.put("reach", "약 2,000명");
        Map<String, Object> tooLong = planJson();
        tooLong.put("ageGroup", "이십대에서삼십대까지직장인"); // 13자 = 39바이트 > AGE_GROUP 30
        server.expect(requestTo(BASE + "/responses")).andRespond(ok(withNumber));
        server.expect(requestTo(BASE + "/responses")).andRespond(ok(tooLong));

        assertThat(ai.generatePlan(store, campaign).getReach()).isEqualTo("2,000~3,000명");
        assertThat(ai.generatePlan(store, campaign).getReach()).isEqualTo("2,000~3,000명");
    }

    @Test
    void 형식_오류나_호출_실패도_Mock() {
        server.expect(requestTo(BASE + "/responses")).andRespond(withSuccess(
                "{\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"기획안입니다\"}]}]}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/responses")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(ai.generatePlan(store, campaign).getReach()).isEqualTo("2,000~3,000명");
        assertThat(ai.generatePlan(store, campaign).getReach()).isEqualTo("2,000~3,000명");
    }

    @Test
    void 재분석은_기존_기획안과_수정_요청을_나눠_보내고_요청을_기록한다() {
        AiPlan current = new AiPlan("지금 방향", "지금 고객", "지금 전략", "지금 효과");
        campaign.setPlan(current);
        server.expect(requestTo(BASE + "/responses"))
                .andExpect(jsonPath("$.input", allOf(containsString("[기존 기획안]"), containsString("- 캠페인 방향: 지금 방향"),
                        containsString("[수정 요청]\n직장인 점심 방문을 늘리고 싶어요"))))
                .andRespond(ok(planJson()));

        AiPlan plan = ai.reanalyzePlan(store, campaign, " 직장인 점심 방문을 늘리고 싶어요 ");

        assertThat(plan.getDirection()).isEqualTo("가을 아메리카노로 단골을 다시 부르는 캠페인");
        assertThat(plan.getUserRequest()).isEqualTo("직장인 점심 방문을 늘리고 싶어요");
        server.verify();
    }

    private static Map<String, Object> planJson() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("direction", "가을 아메리카노로 단골을 다시 부르는 캠페인");
        p.put("ageGroup", "20-30대");
        p.put("targetCustomer", "출근길에 커피를 사는 근처 직장인이에요.");
        p.put("strategy", "아침 시간 아메리카노와 크루아상 조합을 알려 출근길 방문 이유를 만들어요.");
        p.put("expectedEffect", "아침 시간대 재방문을 기대할 수 있어요.");
        p.put("reach", "근처 직장인·동네 단골");
        p.put("frequency", "주 2~3회");
        p.put("duration", "2주");
        p.put("tones", List.of("따뜻한", "친근한"));
        p.put("channels", List.of("인스타그램", "당근마켓"));
        return p;
    }

    /** Responses API 응답 모양: output_text에 JSON 문자열 */
    private static org.springframework.test.web.client.ResponseCreator ok(Map<String, Object> plan) {
        String text = JSON.writeValueAsString(plan);
        Map<String, Object> body = Map.of("output", List.of(Map.of("type", "message",
                "content", List.of(Map.of("type", "output_text", "text", text)))),
                "usage", Map.of("input_tokens", 300, "output_tokens", 120));
        return withSuccess(JSON.writeValueAsString(body), MediaType.APPLICATION_JSON);
    }

    private static Store store() {
        Store s = new Store();
        s.setStoreName("모먼트 카페");
        s.setCategory("카페·디저트");
        s.setPhone("042-123-4567");
        s.setAddress("대전광역시 대덕구 한남로 70 1층");
        s.setTargetCustomer("20대, 직장인");
        s.setToneManner("따뜻한");
        Product p = new Product();
        p.setProductId(1L);
        p.setProductName("아메리카노");
        p.setPrice(4500);
        p.setDescription("고소한 원두");
        s.setProducts(List.of(p));
        return s;
    }

    private static Campaign campaign() {
        Campaign c = new Campaign();
        c.setGoal("가을 시즌 메뉴 알리기");
        c.setProductIds(new ArrayList<>(List.of(1L)));
        return c;
    }
}
