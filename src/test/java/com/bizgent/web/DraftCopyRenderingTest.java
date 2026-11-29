package com.bizgent.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.StringTemplateResolver;

class DraftCopyRenderingTest {

    private static final Pattern COPY_PARAGRAPH = Pattern.compile("<p\\b[^>]*th:text=\"\\$\\{d\\.text\\}\"[^>]*></p>");

    @Test
    void 각_시안_본문은_줄바꿈을_보존하고_사용자_HTML을_이스케이프한다() throws IOException {
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(new StringTemplateResolver());
        Context context = new Context();
        context.setVariable("d", Map.of("text", "첫 문단\n\n둘째 문단 <script>alert(1)</script>"));

        assertCopy(engine, context, "wizard/step4.html", 1);
        assertCopy(engine, context, "wizard/step5.html", 2);
        assertCopy(engine, context, "campaigns.html", 1);
    }

    private static void assertCopy(SpringTemplateEngine engine, Context context, String template, int count) throws IOException {
        try (var input = new ClassPathResource("templates/" + template).getInputStream()) {
            String html = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            var paragraphs = COPY_PARAGRAPH.matcher(html).results().map(result -> result.group()).toList();
            assertThat(paragraphs).hasSize(count).allSatisfy(paragraph -> {
                String rendered = engine.process(paragraph, context);
                assertThat(rendered).contains("whitespace-pre-line", "첫 문단\n\n둘째 문단",
                        "&lt;script&gt;alert(1)&lt;/script&gt;").doesNotContain("<script>", "line-clamp");
            });
        }
    }
}
