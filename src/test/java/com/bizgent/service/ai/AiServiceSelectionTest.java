package com.bizgent.service.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.bizgent.service.FileStorage;

/** bizgent.ai.enabled에 따라 어떤 AiService가 주입되는지 (DB 없이 AI 빈만 띄운다) */
class AiServiceSelectionTest {

    // 실제 앱처럼 RestClient.Builder 빈 없이 띄운다
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(MockAiService.class, OpenAiService.class, OpenAiClient.class, PromptLoader.class)
            .withBean(AiContextBuilder.class, () -> mock(AiContextBuilder.class)) // 매장·캠페인 조회(DB)는 빼고 띄운다
            .withBean(FileStorage.class, () -> new FileStorage("uploads"));

    @Test
    void 설정이_없거나_false면_MockAiService만_쓴다() {
        runner.run(ctx -> {
            assertThat(ctx.getBean(AiService.class)).isInstanceOf(MockAiService.class);
            assertThat(ctx).doesNotHaveBean(OpenAiService.class);
        });
        runner.withPropertyValues("bizgent.ai.enabled=false").run(ctx -> {
            assertThat(ctx.getBean(AiService.class)).isInstanceOf(MockAiService.class);
            assertThat(ctx).doesNotHaveBean(OpenAiService.class);
        });
    }

    @Test
    void true면_OpenAiService가_주입되고_키가_없어도_서버가_뜬다() {
        runner.withPropertyValues("bizgent.ai.enabled=true").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(AiService.class)).isInstanceOf(OpenAiService.class);
            OpenAiService ai = ctx.getBean(OpenAiService.class);
            // 키가 없으면 실제 호출을 시도하지 않고 Mock 결과
            assertThat(ai.<String>callOrMock("plan", () -> { throw new AssertionError("호출하면 안 됨"); }, () -> "mock"))
                    .isEqualTo("mock");
        });
    }

    @Test
    void 키가_있으면_실제_호출을_쓰고_실패하면_Mock으로_대신한다() {
        runner.withPropertyValues("bizgent.ai.enabled=true", "bizgent.ai.openai.api-key=dummy").run(ctx -> {
            OpenAiService ai = ctx.getBean(OpenAiService.class);
            assertThat(ai.<String>callOrMock("plan", () -> "real", () -> "mock")).isEqualTo("real");
            assertThat(ai.<String>callOrMock("plan", () -> { throw new OpenAiException(500, "OpenAI 오류 500", null); }, () -> "mock"))
                    .isEqualTo("mock");
            assertThat(ctx.getBean(OpenAiProperties.class).getOpenai().getModels().getStoreImage()).isEqualTo("gpt-image-2.5-flare");
        });
    }
}
