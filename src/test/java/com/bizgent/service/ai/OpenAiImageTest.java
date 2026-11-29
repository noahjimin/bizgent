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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.bizgent.domain.Product;
import com.bizgent.domain.Store;
import com.bizgent.service.FileStorage;
import com.bizgent.service.InsightRepository;
import com.bizgent.service.RequestData;
import com.bizgent.service.ai.AiService.EditedImage;
import com.bizgent.service.ai.AiService.GeneratedImage;
import com.bizgent.service.ai.AiService.StoreImageRequest;

/** 매장 대표 이미지·시안 이미지 수정의 OpenAI 연동 (네트워크 없이 MockRestServiceServer) */
class OpenAiImageTest {

    private static final String BASE = "https://api.test/v1";
    private static final StoreImageRequest REQUEST = new StoreImageRequest("실사 사진", "따뜻한 감성", "대표 메뉴", 1L, "창가 햇살");

    @TempDir
    Path uploads;

    private final Store store = new Store();
    private MockRestServiceServer server;
    private OpenAiService ai;

    @BeforeEach
    void setUp() {
        OpenAiProperties props = new OpenAiProperties();
        props.getOpenai().setApiKey("test-only");
        props.getOpenai().getModels().setStoreImage("img-store");
        props.getOpenai().getModels().setImageEdit("img-edit");
        RestClient.Builder builder = RestClient.builder().baseUrl(BASE);
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient rest = builder.build();
        ai = new OpenAiService(new MockAiService(), new OpenAiClient(props, rest, rest), props, new PromptLoader(),
                new AiContextBuilder(mock(RequestData.class), mock(InsightRepository.class)),
                new FileStorage(uploads.toString()));

        Product menu = new Product();
        menu.setProductId(1L);
        menu.setProductName("아메리카노");
        menu.setPrice(4500);
        store.setStoreName("모먼트 카페");
        store.setCategory("카페·디저트");
        store.setToneManner("따뜻한");
        store.setBrandColor("#C8A27C");
        store.setPhone("010-1234-5678");
        store.setAddress("대전 대덕구 한밭대로 1000 2층");
        store.setProducts(List.of(menu));
    }

    @Test
    void 대표_이미지_3장을_한_번에_받아_uploads에_저장한다() throws Exception {
        server.expect(requestTo(BASE + "/images/generations"))
                .andExpect(jsonPath("$.model").value("img-store"))
                .andExpect(jsonPath("$.n").value(3))
                .andExpect(jsonPath("$.size").value("1024x1024"))
                .andExpect(jsonPath("$.quality").value("medium"))
                .andExpect(jsonPath("$.prompt").value(allOf(containsString("글자"), containsString("모먼트 카페"),
                        containsString("#C8A27C"), containsString("아메리카노 (4,500원)"), containsString("창가 햇살"),
                        containsString("대전 대덕구"), not(containsString("010-1234-5678")), not(containsString("한밭대로")))))
                .andRespond(withSuccess(images(3), MediaType.APPLICATION_JSON));

        List<GeneratedImage> result = ai.generateStoreImages(store, REQUEST);

        assertThat(result).hasSize(3).allSatisfy(img -> {
            assertThat(img.fallback()).isFalse();
            assertThat(img.imageUrl()).startsWith("/uploads/store-images/").endsWith(".png");
            assertThat(Files.readString(uploads.resolve(img.imageUrl().substring("/uploads/".length())))).isEqualTo("이미지");
        });
        server.verify();
    }

    @Test
    void 일부만_오면_전체를_예시_이미지로_대신한다() {
        server.expect(requestTo(BASE + "/images/generations")).andRespond(withSuccess(images(2), MediaType.APPLICATION_JSON));

        assertFallback(ai.generateStoreImages(store, REQUEST));
    }

    @Test
    void 호출이_실패하면_예시_이미지로_대신한다() {
        server.expect(requestTo(BASE + "/images/generations")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        assertFallback(ai.generateStoreImages(store, REQUEST));
    }

    @Test
    void 시안_이미지는_원본_파일과_요청을_편집_API로_보내고_결과를_uploads에_저장한다() throws Exception {
        server.expect(requestTo(BASE + "/images/edits"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.MULTIPART_FORM_DATA))
                .andExpect(content().string(allOf(containsString("img-edit"), containsString("filename=\"2d925.png\""),
                        containsString("배경을 더 밝게"), containsString("따뜻한"), containsString("#C8A27C"),
                        not(containsString("010-1234-5678")))))
                .andRespond(withSuccess(images(1), MediaType.APPLICATION_JSON));

        EditedImage result = ai.editImage(store, "/assets/2d925.png", " 배경을 더 밝게 ", "차분한");

        assertThat(result.fallback()).isFalse();
        assertThat(result.imageUrl()).startsWith("/uploads/draft-images/").endsWith(".png");
        assertThat(Files.readString(uploads.resolve(result.imageUrl().substring("/uploads/".length())))).isEqualTo("이미지");
        server.verify();
    }

    @Test
    void 시안_이미지_수정이_실패하면_다른_시안이_아니라_원래_이미지를_돌려준다() {
        server.expect(requestTo(BASE + "/images/edits")).andRespond(withStatus(HttpStatus.BAD_REQUEST));

        EditedImage result = ai.editImage(store, "/assets/2d925.png", "더 밝게", "차분한");

        assertThat(result.fallback()).isTrue();
        assertThat(result.imageUrl()).isEqualTo("/assets/2d925.png");
    }

    @Test
    void 외부_주소나_경로_이탈은_읽지_않고_원래_이미지를_돌려준다() {
        for (String url : List.of("https://example.com/a.png", "/uploads/../build.gradle", "/assets/없는파일.png")) {
            EditedImage result = ai.editImage(store, url, "더 밝게", "차분한");
            assertThat(result.fallback()).isTrue();
            assertThat(result.imageUrl()).isEqualTo(url);
        }
        server.verify(); // 요청을 하나도 보내지 않았다
    }

    private void assertFallback(List<GeneratedImage> result) {
        assertThat(result).hasSize(3).allSatisfy(img -> {
            assertThat(img.fallback()).isTrue();
            assertThat(img.imageUrl()).startsWith("https://images.unsplash.com/");
        });
        assertThat(uploads.resolve("store-images")).doesNotExist();
    }

    static String images(int count) {
        String b64 = Base64.getEncoder().encodeToString("이미지".getBytes(StandardCharsets.UTF_8));
        return "{\"data\":[" + String.join(",", Collections.nCopies(count, "{\"b64_json\":\"" + b64 + "\"}")) + "]}";
    }
}
