package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Product;
import com.bizgent.domain.Store;
import com.bizgent.service.FileStorage;
import com.bizgent.service.InsightRepository;
import com.bizgent.service.RequestData;

import tools.jackson.databind.json.JsonMapper;

class OpenAiDraftTest {

    private static final String BASE = "https://api.test/v1";
    private static final String RESPONSES = BASE + "/responses";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> TAGS = List.of("#모먼트카페", "#아메리카노", "#대덕구");

    private final MockAiService fallback = new MockAiService();
    private final Store store = new Store();
    private final Campaign campaign = new Campaign();
    private MockRestServiceServer server;
    private OpenAiService ai;

    @BeforeEach
    void setUp() {
        OpenAiProperties props = new OpenAiProperties();
        props.getOpenai().setApiKey("test-only");
        props.getOpenai().getModels().setDrafts("test-drafts");
        props.getOpenai().getModels().setCopyAlternatives("test-alternatives");
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient rest = builder.build();
        // 시안 이미지는 따로(병렬) 호출된다: 이 테스트는 문구만 보므로 이미지는 실패시켜 예시 이미지로 둔다
        RestClient.Builder imageBuilder = RestClient.builder().baseUrl(BASE);
        MockRestServiceServer.bindTo(imageBuilder).ignoreExpectOrder(true).build()
                .expect(ExpectedCount.manyTimes(), requestTo(BASE + "/images/generations"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        ai = new OpenAiService(fallback, new OpenAiClient(props, rest, imageBuilder.build()), props, new PromptLoader(),
                new AiContextBuilder(mock(RequestData.class), mock(InsightRepository.class)), new FileStorage("uploads"));

        Product menu = new Product();
        menu.setProductId(1L);
        menu.setProductName("아메리카노");
        menu.setPrice(4500);
        store.setStoreName("모먼트 카페");
        store.setToneManner("따뜻한");
        store.setProducts(List.of(menu));

        campaign.setGoal("신메뉴 홍보");
        campaign.setProductIds(List.of(1L));
        AiPlan plan = new AiPlan("점심 메뉴 소개", "근처 직장인", "메뉴 특징 소개", "방문 관심");
        plan.setReach("동네 단골");
        plan.setUserRequest("점심시간 위주");
        campaign.setPlan(plan);
        campaign.getContent().setChannels(List.of("인스타그램", "기타"));
        campaign.getContent().setCustomChannelName("네이버 스마트플레이스");
        campaign.getContent().setCustomChannelNote("편안한 안내");
        campaign.getContent().setHashtagOn(true);
        campaign.getContent().setImageOn(true);
        campaign.getImage().setMood("차분한");
        campaign.getImage().setComposition("제품 중심");
    }

    @Test
    void 한_번의_호출로_두_채널의_시안을_만들고_이미지가_실패하면_예시_이미지를_붙인다() {
        server.expect(requestTo(RESPONSES))
                .andExpect(jsonPath("$.model").value("test-drafts"))
                .andExpect(jsonPath("$.text.format.name").value("campaign_drafts"))
                .andExpect(jsonPath("$.text.format.strict").value(true))
                .andExpect(jsonPath("$.text.format.schema.properties.drafts.items.additionalProperties").value(false))
                .andExpect(jsonPath("$.input", allOf(containsString("아메리카노 (4,500원)"),
                        containsString("동네 단골"), containsString("점심시간 위주"), containsString("A안 배정: 인스타그램, 해시태그 3개"),
                        containsString("B안 배정: 기타, 해시태그 3개"), containsString("네이버 스마트플레이스"),
                        containsString("편안한 안내"), containsString("차분한"), containsString("제품 중심"))))
                .andRespond(ok(drafts("가".repeat(300), TAGS)));

        List<Draft> result = ai.generateDrafts(store, campaign);

        assertThat(result).extracting(Draft::getKey).containsExactly("A", "B");
        assertThat(result).extracting(Draft::getChannel).containsExactly("인스타그램", "기타");
        assertThat(result.get(0).getText()).isEqualTo("가".repeat(300));
        assertThat(result.get(0).getHashtags()).containsExactly("모먼트카페", "아메리카노", "대덕구");
        assertThat(result).extracting(Draft::getImageUrl)
                .containsExactlyElementsOf(fallback.generateDrafts(store, campaign).stream().map(Draft::getImageUrl).toList());
        server.verify();
    }

    @Test
    void 한_채널이면_같은_채널에_두_시안을_만들고_꺼진_이미지와_태그는_비운다() {
        campaign.getContent().setChannels(List.of("블로그"));
        campaign.getContent().setHashtagOn(false);
        campaign.getContent().setImageOn(false);
        server.expect(requestTo(RESPONSES))
                .andExpect(jsonPath("$.input", not(containsString("이미지 설정 (3-2단계"))))
                .andRespond(ok(Map.of("drafts", List.of(draft("A", "블로그", "메뉴 소개", List.of()),
                        draft("B", "블로그", "한 잔의 분위기", List.of())))));

        assertThat(ai.generateDrafts(store, campaign)).satisfiesExactly(
                a -> assertThat(a.getChannel()).isEqualTo("블로그"),
                b -> {
                    assertThat(b.getChannel()).isEqualTo("블로그");
                    assertThat(b.getHashtags()).isEmpty();
                    assertThat(b.getImageUrl()).isEmpty();
                });
        server.verify();
    }

    @Test
    void 길이_초과와_잘못된_태그와_채널과_호출_실패는_전체_시안을_Mock으로_대체한다() {
        server.expect(requestTo(RESPONSES)).andRespond(ok(drafts("가".repeat(301), TAGS)));
        server.expect(requestTo(RESPONSES)).andRespond(ok(drafts("메뉴 소개", List.of("#모먼트 카페", "#커피", "#대덕구"))));
        server.expect(requestTo(RESPONSES)).andRespond(ok(drafts("메뉴 소개", List.of("#카페", "#카페", "#대덕구"))));
        server.expect(requestTo(RESPONSES)).andRespond(ok(drafts("메뉴 소개", List.of("#카페", "#대덕구"))));
        server.expect(requestTo(RESPONSES)).andRespond(ok(Map.of("drafts", List.of(
                draft("A", "블로그", "메뉴 소개", TAGS), draft("B", "기타", "커피 한 잔", TAGS)))));
        server.expect(requestTo(RESPONSES)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        for (int i = 0; i < 6; i++) {
            assertThat(ai.generateDrafts(store, campaign)).usingRecursiveComparison()
                    .isEqualTo(fallback.generateDrafts(store, campaign));
        }
        server.verify();
    }

    @Test
    void 대안은_현재_문구와_기획_요약과_매장_톤을_사용하고_실패_시_Mock_세_개를_제공한다() {
        Draft current = new Draft("B", "기타", "수정 중인 아메리카노 소개", List.of(), "");
        List<String> alternatives = List.of("산뜻한 한 잔", "고소한 한 잔", "느긋한 한 잔");
        server.expect(requestTo(RESPONSES))
                .andExpect(jsonPath("$.model").value("test-alternatives"))
                .andExpect(jsonPath("$.text.format.name").value("copy_alternatives"))
                .andExpect(jsonPath("$.text.format.strict").value(true))
                .andExpect(jsonPath("$.input", allOf(containsString("[기획안 요약]"), containsString("점심 메뉴 소개"),
                        containsString("톤앤매너: 따뜻한"), containsString("채널: 기타"),
                        containsString("현재 문구: 수정 중인 아메리카노 소개"))))
                .andRespond(ok(Map.of("alternatives", alternatives)));
        server.expect(requestTo(RESPONSES)).andRespond(ok(Map.of("alternatives", List.of("가".repeat(301), "둘", "셋"))));
        server.expect(requestTo(RESPONSES)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertThat(ai.suggestCopyAlternatives(store, campaign, current)).isEqualTo(alternatives);
        assertThat(ai.suggestCopyAlternatives(store, campaign, current))
                .isEqualTo(fallback.suggestCopyAlternatives(store, campaign, current));

        current.setText("가".repeat(300));
        assertThat(ai.suggestCopyAlternatives(store, campaign, current)).hasSize(3)
                .allSatisfy(text -> assertThat(text.length()).isLessThanOrEqualTo(300));
        server.verify();
    }

    private static Map<String, Object> drafts(String text, List<String> tags) {
        return Map.of("drafts", List.of(draft("A", "인스타그램", text, tags),
                draft("B", "기타", "고소한 커피가 떠오르는 오후", TAGS)));
    }

    private static Map<String, Object> draft(String key, String channel, String text, List<String> tags) {
        return Map.of("key", key, "channel", channel, "text", text, "hashtags", tags);
    }

    private static ResponseCreator ok(Map<String, Object> content) {
        String text = JSON.writeValueAsString(content);
        Map<String, Object> body = Map.of("output", List.of(Map.of("type", "message",
                "content", List.of(Map.of("type", "output_text", "text", text)))),
                "usage", Map.of("input_tokens", 300, "output_tokens", 120));
        return withSuccess(JSON.writeValueAsString(body), MediaType.APPLICATION_JSON);
    }
}
