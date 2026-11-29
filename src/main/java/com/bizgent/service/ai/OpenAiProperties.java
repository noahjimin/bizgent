package com.bizgent.service.ai;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

import lombok.Getter;
import lombok.Setter;

/**
 * bizgent.ai.* 설정. 기본값은 application.yml, API 키는 gitignore된 application-local.yml에만 둔다.
 * 키 값이 로그에 찍히지 않게 toString을 만들지 않는다(@Data 금지).
 */
@Getter
@Setter
@ConfigurationProperties("bizgent.ai")
public class OpenAiProperties {

    /** false면 MockAiService만 쓴다 (기본값) */
    private boolean enabled;

    private final OpenAi openai = new OpenAi();

    public boolean hasApiKey() {
        return openai.apiKey != null && !openai.apiKey.isBlank();
    }

    @Getter
    @Setter
    public static class OpenAi {
        private String apiKey;
        private String baseUrl = "https://api.openai.com/v1";
        /** Responses API reasoning.effort */
        private String reasoningEffort = "low";
        private Duration textTimeout = Duration.ofSeconds(60);
        private Duration imageTimeout = Duration.ofSeconds(120);
        /** 이미지 생성 크기·품질 (화면 표시에 충분한 중간 수준) */
        private String imageSize = "1024x1024";
        private String imageQuality = "medium";
        private final Models models = new Models();
    }

    /** 기능별 모델 이름 */
    @Getter
    @Setter
    public static class Models {
        private String plan = "gpt-5.6-terra";
        private String drafts = "gpt-5.6-terra";
        private String copyAlternatives = "gpt-5.6-terra";
        private String insights = "gpt-5.6-terra";
        private String storeImage = "gpt-image-2.5-flare";
        private String imageEdit = "gpt-image-2.5-flare";
        private String draftImage = "gpt-image-2.5-flare";
    }
}
