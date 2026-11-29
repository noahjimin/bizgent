package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.Product;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.FileStorage;
import com.bizgent.service.InsightRepository;
import com.bizgent.service.RequestData;
import com.bizgent.service.SalesAnalysisService.CampaignRow;
import com.bizgent.service.ai.AiService.CampaignBrief;
import com.bizgent.service.ai.AiService.CampaignComparison;
import com.bizgent.service.ai.AiService.Conclusion;
import com.bizgent.service.ai.AiService.Difference;
import com.bizgent.service.ai.AiService.Insights;
import com.bizgent.service.ai.AiService.Suggestion;

import tools.jackson.databind.json.JsonMapper;

/** AI 개선 방향: 숫자·선정은 코드 결과 그대로, 문장만 OpenAI (네트워크 없이 MockRestServiceServer) */
class OpenAiInsightTest {

    private static final String BASE = "https://api.test/v1";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final MockAiService codeResult = mock(MockAiService.class);
    private final Store store = new Store();
    private List<CampaignRow> candidates;
    private List<Sale> sales;
    private Insights base;
    private MockRestServiceServer server;
    private OpenAiService ai;

    @BeforeEach
    void setUp() {
        OpenAiProperties props = new OpenAiProperties();
        props.getOpenai().setApiKey("test-only");
        props.getOpenai().getModels().setInsights("test-insights");
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient rest = builder.build();
        ai = new OpenAiService(codeResult, new OpenAiClient(props, rest, rest), props, new PromptLoader(),
                new AiContextBuilder(mock(RequestData.class), mock(InsightRepository.class)), new FileStorage("uploads"));

        Product latte = new Product();
        latte.setProductId(1L);
        latte.setProductName("바닐라 라떼");
        Product scone = new Product();
        scone.setProductId(2L);
        scone.setProductName("스콘");
        store.setStoreName("모먼트 카페");
        store.setPhone("010-1234-5678");
        store.setProducts(List.of(latte, scone));

        candidates = List.of(row(1L, "주말 라떼 할인", 100_000, 125_000, 25), row(2L, "스콘 소개", 60_000, 57_000, -5));
        sales = List.of(new Sale(1L, LocalDate.of(2026, 10, 5), 1L, 30, 135_000, "CSV"),
                new Sale(2L, LocalDate.of(2026, 10, 5), 2L, 12, 42_000, "CSV"));

        CampaignComparison good = new CampaignComparison(1L, "주말 라떼 할인", "인스타그램", "바닐라 라떼", 25, 100_000, 125_000,
                50, 4, 2, 120, 900, "게시 후 7일 대상 메뉴 매출이 게시 전보다 +25% 변했어요.");
        CampaignComparison bad = new CampaignComparison(2L, "스콘 소개", "블로그", "스콘", -5, 60_000, 57_000,
                10, 1, 0, 3, 200, "게시 후 7일 대상 메뉴 매출 변화가 -5%에 그쳤어요.");
        base = new Insights("enough", "모먼트 카페의 잘된 캠페인과 아쉬운 캠페인을 비교했어요", "최근 게시한 캠페인 2개 중 비교했어요.",
                List.of(new CampaignBrief(1L, "주말 라떼 할인", null, "인스타그램", null, "Good", "바닐라 라떼", 25, 125_000),
                        new CampaignBrief(2L, "스콘 소개", null, "블로그", null, "Bad", "스콘", -5, 57_000)),
                LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 20),
                List.of(new Suggestion("g-1", "첫 문장에 혜택을 먼저 적었어요", "코드 설명", "Good 매출 +25%", false, "할인/이벤트 홍보", 1L),
                        new Suggestion("s-3", "게시물 저장이 많았어요", "예시 데이터 설명", "저장 120회", true, "재방문 유도", 1L)),
                List.of(new Suggestion("b-1", "첫 문장에 혜택을 적어보세요", "코드 설명", "Bad 첫 문장 혜택 없음", false, "할인/이벤트 홍보", null)),
                List.of(new Suggestion("slow-1", "스콘, 함께 먹기 좋은 조합으로 소개해 보세요", "코드 설명", "판매 12개 · 메뉴 중 가장 적음",
                        false, "비인기 메뉴 살리기", 2L)),
                good, bad, AiService.metricBars(good, bad),
                List.of(new Difference("게시 시간대", "저녁 (19시)", "오전 (9시)")),
                new Conclusion("코드 결론", "할인/이벤트 홍보", 1L));
        when(codeResult.generateInsights(any(), any(), anyInt(), any())).thenReturn(base);
    }

    @Test
    void 문장만_AI로_바꾸고_숫자_선정_근거는_코드_값을_유지한다() {
        server.expect(requestTo(BASE + "/responses"))
                .andExpect(jsonPath("$.model").value("test-insights"))
                .andExpect(jsonPath("$.instructions").value(containsString("인과를 단정하지 않습니다")))
                .andExpect(jsonPath("$.input").value(allOf(containsString("주말 라떼 할인 (Good)"), containsString("+25%"),
                        containsString("1위 바닐라 라떼: 30개, 135,000원"), containsString("slow-1 | 비인기 메뉴 조언"),
                        not(containsString("s-3")), not(containsString("저장 120회")), not(containsString("010-1234-5678")))))
                .andRespond(reply(texts("Good 캠페인은 게시 후 7일 대상 메뉴 매출이 +25%로 가장 높았어요.")));

        Insights r = ai.generateInsights(store, candidates, 0, sales);

        assertThat(r.strengths().get(0).title()).isEqualTo("첫 문장의 혜택 표시를 다음에도 시험해 보세요");
        assertThat(r.strengths().get(0).evidence()).isEqualTo("Good 매출 +25%");
        assertThat(r.strengths().get(1)).isEqualTo(base.strengths().get(1)); // 예시 데이터 카드는 그대로
        assertThat(r.slowMenus().get(0).desc()).isEqualTo("바닐라 라떼와 묶은 세트로 소개해 보세요.");
        assertThat(r.good().reason()).contains("+25%");
        assertThat(r.good().salesChange()).isEqualTo(25);
        assertThat(r.good().likes()).isEqualTo(50);
        assertThat(r.conclusion().text()).isEqualTo("저녁 게시와 첫 문장 혜택을 다음 캠페인에서 시험해 보세요.");
        assertThat(r.conclusion().goal()).isEqualTo("할인/이벤트 홍보");
        assertThat(r.metrics()).isEqualTo(base.metrics());
        assertThat(r.differences()).isEqualTo(base.differences());
        assertThat(r.headline()).isEqualTo(base.headline());
        server.verify();
    }

    @Test
    void 입력에_없는_숫자를_쓰면_코드_문장으로_대신한다() {
        server.expect(requestTo(BASE + "/responses")).andRespond(reply(texts("Good 캠페인은 매출이 87% 올랐어요.")));

        assertThat(ai.generateInsights(store, candidates, 0, sales)).isSameAs(base);
    }

    @Test
    void 인과를_단정하면_코드_문장으로_대신한다() {
        server.expect(requestTo(BASE + "/responses")).andRespond(reply(texts("첫 문장 혜택 덕분에 매출이 올랐어요.")));

        assertThat(ai.generateInsights(store, candidates, 0, sales)).isSameAs(base);
    }

    @Test
    void 카드가_빠지거나_필수_문장이_비면_코드_문장으로_대신한다() {
        Map<String, Object> missingCard = texts("이유");
        missingCard.put("cards", List.of(card("g-1", "제목", "설명"), card("b-1", "제목", "설명")));
        server.expect(requestTo(BASE + "/responses")).andRespond(reply(missingCard));
        assertThat(ai.generateInsights(store, candidates, 0, sales)).isSameAs(base);

        server.reset();
        Map<String, Object> blank = texts("이유");
        blank.put("conclusion", " ");
        server.expect(requestTo(BASE + "/responses")).andRespond(reply(blank));
        assertThat(ai.generateInsights(store, candidates, 0, sales)).isSameAs(base);
    }

    @Test
    void 분석할_캠페인이_없으면_호출하지_않는다() {
        Insights empty = new Insights("early", "아직 분석할 캠페인이 없어요", "요약", List.of(), null, null, List.of(), List.of(),
                List.of(), null, null, List.of(), List.of(), null);
        when(codeResult.generateInsights(any(), any(), anyInt(), any())).thenReturn(empty);

        assertThat(ai.generateInsights(store, List.of(), 4, sales)).isSameAs(empty);
        server.verify(); // 요청 없음
    }

    private static Map<String, Object> texts(String goodReason) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("goodReason", goodReason);
        out.put("badReason", "Bad 캠페인은 대상 메뉴 매출 증가율이 가장 낮았어요.");
        out.put("conclusion", "저녁 게시와 첫 문장 혜택을 다음 캠페인에서 시험해 보세요.");
        out.put("cards", List.of(card("g-1", "첫 문장의 혜택 표시를 다음에도 시험해 보세요", "Good 캠페인에는 첫 문장에 혜택이 있었어요."),
                card("b-1", "첫 문장에 혜택을 적어 보세요", "Bad 캠페인에는 첫 문장 혜택이 없었어요."),
                card("slow-1", "스콘을 세트로 알려 보세요", "바닐라 라떼와 묶은 세트로 소개해 보세요.")));
        return out;
    }

    private static Map<String, String> card(String id, String title, String desc) {
        return Map.of("id", id, "title", title, "desc", desc);
    }

    /** Responses API 응답 모양: output_text에 JSON 문자열 */
    private static org.springframework.test.web.client.ResponseCreator reply(Map<String, Object> body) {
        String text = JSON.writeValueAsString(body);
        String res = JSON.writeValueAsString(Map.of("output", List.of(Map.of("type", "message",
                "content", List.of(Map.of("type", "output_text", "text", text))))));
        return withSuccess(res, MediaType.APPLICATION_JSON);
    }

    private static CampaignRow row(Long id, String title, long before, long after, int change) {
        Campaign c = new Campaign();
        c.setCampaignId(id);
        c.setTitle(title);
        c.setGoal("할인/이벤트 홍보");
        c.setPublishedAt(LocalDateTime.of(2026, 10, 3, 19, 0));
        return new CampaignRow(c, title.contains("라떼") ? "바닐라 라떼" : "스콘", title.contains("라떼") ? "인스타그램" : "블로그",
                LocalDate.of(2026, 10, 9), before, after, change, "", 0, 0, 0, null);
    }
}
