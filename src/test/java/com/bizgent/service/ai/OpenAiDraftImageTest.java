package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

/** 4단계 시안 광고 이미지: 문구와 따로, A/B 다른 구도, 원본 사진이 있으면 편집 API (네트워크 없이) */
class OpenAiDraftImageTest {

    private static final String BASE = "https://api.test/v1";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @TempDir
    Path uploads;

    private final Store store = new Store();
    private final Campaign campaign = new Campaign();
    private final Product tea = new Product();
    private MockRestServiceServer text;
    private MockRestServiceServer images;
    private OpenAiService ai;

    @BeforeEach
    void setUp() {
        OpenAiProperties props = new OpenAiProperties();
        props.getOpenai().setApiKey("test-only");
        props.getOpenai().getModels().setDraftImage("img-draft");
        RestClient.Builder textBuilder = RestClient.builder().baseUrl(BASE);
        text = MockRestServiceServer.bindTo(textBuilder).build();
        RestClient.Builder imageBuilder = RestClient.builder().baseUrl(BASE);
        images = MockRestServiceServer.bindTo(imageBuilder).ignoreExpectOrder(true).build(); // A/B는 병렬
        ai = new OpenAiService(new MockAiService(), new OpenAiClient(props, textBuilder.build(), imageBuilder.build()), props,
                new PromptLoader(), new AiContextBuilder(mock(RequestData.class), mock(InsightRepository.class)),
                new FileStorage(uploads.toString()));

        tea.setProductId(7L);
        tea.setProductName("홍차");
        tea.setDescription("향긋한 다즐링");
        store.setStoreName("모먼트 카페");
        store.setCategory("카페·디저트");
        store.setToneManner("따뜻한");
        store.setBrandColor("#C8A27C");
        store.setPhone("010-1234-5678");
        store.setProducts(List.of(tea));

        campaign.setGoal("신메뉴/신상품 홍보");
        campaign.setProductIds(List.of(7L));
        campaign.setPlan(new AiPlan("홍차 소개", "직장인", "향 강조", "방문 관심"));
        campaign.getContent().setChannels(List.of("인스타그램"));
        campaign.getContent().setImageOn(true);
        campaign.getImage().setMood("차분한");
        campaign.getImage().setComposition("사진 느낌");
        campaign.getImage().getRatios().put("인스타그램", "4:5 세로 (추천)");
    }

    @Test
    void 원본_사진이_없으면_AB_서로_다른_구도로_생성하고_uploads에_저장한다() {
        text.expect(requestTo(BASE + "/responses")).andRespond(draftsOk());
        for (String variant : List.of("클로즈업", "넓은 구도")) {
            images.expect(requestTo(BASE + "/images/generations"))
                    .andExpect(jsonPath("$.model").value("img-draft"))
                    .andExpect(jsonPath("$.size").value("1024x1536"))
                    .andExpect(jsonPath("$.n").value(1))
                    .andExpect(jsonPath("$.prompt").value(allOf(containsString(variant), containsString("홍차 - 향긋한 다즐링"),
                            containsString("분위기: 차분한"), containsString("#C8A27C"), containsString("글자"),
                            not(containsString("모먼트 카페")), not(containsString("010-1234-5678")))))
                    .andRespond(withSuccess(OpenAiImageTest.images(1), MediaType.APPLICATION_JSON));
        }

        List<Draft> drafts = ai.generateDrafts(store, campaign);

        assertThat(drafts).extracting(Draft::getText).containsExactly("홍차 한 잔의 여유", "오후의 다즐링");
        assertThat(drafts).allSatisfy(d -> {
            assertThat(d.getImageUrl()).startsWith("/uploads/draft-images/");
            assertThat(d.isSampleImage()).isFalse();
        });
        assertThat(drafts.get(0).getImageUrl()).isNotEqualTo(drafts.get(1).getImageUrl());
        text.verify();
        images.verify();
    }

    @Test
    void 메뉴_사진이_있으면_그_사진을_원본으로_편집_API를_쓴다() {
        tea.setImageUrl("/assets/2d925.png");
        text.expect(requestTo(BASE + "/responses")).andRespond(draftsOk());
        images.expect(ExpectedCount.times(2), requestTo(BASE + "/images/edits"))
                .andExpect(content().string(allOf(containsString("filename=\"2d925.png\""), containsString("img-draft"),
                        containsString("1024x1536"))))
                .andRespond(withSuccess(OpenAiImageTest.images(1), MediaType.APPLICATION_JSON));

        assertThat(ai.generateDrafts(store, campaign)).allSatisfy(d -> assertThat(d.getImageUrl()).startsWith("/uploads/draft-images/"));
        images.verify();
    }

    @Test
    void 이미지만_실패하면_문구는_AI_결과를_쓰고_이미지는_예시_이미지로_표시한다() {
        text.expect(requestTo(BASE + "/responses")).andRespond(draftsOk());
        images.expect(ExpectedCount.times(2), requestTo(BASE + "/images/generations"))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        List<Draft> drafts = ai.generateDrafts(store, campaign);

        assertThat(drafts).extracting(Draft::getText).containsExactly("홍차 한 잔의 여유", "오후의 다즐링");
        assertThat(drafts).extracting(Draft::getImageUrl).containsExactlyElementsOf(Draft.SAMPLE_IMAGES);
        assertThat(drafts).allSatisfy(d -> assertThat(d.isSampleImage()).isTrue());
    }

    @Test
    void 광고_이미지를_끄면_이미지를_호출하지_않는다() {
        campaign.getContent().setImageOn(false);
        text.expect(requestTo(BASE + "/responses")).andRespond(draftsOk());

        assertThat(ai.generateDrafts(store, campaign)).allSatisfy(d -> {
            assertThat(d.getImageUrl()).isEmpty();
            assertThat(d.isSampleImage()).isFalse();
        });
        images.verify(); // 요청 없음
    }

    @Test
    void 채널_비율을_이미지_크기로_바꾼다() {
        assertThat(OpenAiService.imageSize("4:5 세로 (추천)")).isEqualTo("1024x1536");
        assertThat(OpenAiService.imageSize("9:16 세로")).isEqualTo("1024x1536");
        assertThat(OpenAiService.imageSize("16:9 가로")).isEqualTo("1536x1024");
        assertThat(OpenAiService.imageSize("1:1 정사각")).isEqualTo("1024x1024");
        assertThat(OpenAiService.imageSize(null)).isEqualTo("1024x1024");
    }

    private static ResponseCreator draftsOk() {
        String json = JSON.writeValueAsString(Map.of("drafts", List.of(
                Map.of("key", "A", "channel", "인스타그램", "text", "홍차 한 잔의 여유", "hashtags", List.of()),
                Map.of("key", "B", "channel", "인스타그램", "text", "오후의 다즐링", "hashtags", List.of()))));
        String body = JSON.writeValueAsString(Map.of("output", List.of(Map.of("type", "message",
                "content", List.of(Map.of("type", "output_text", "text", json))))));
        return withSuccess(body, MediaType.APPLICATION_JSON);
    }
}
