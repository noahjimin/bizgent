package com.bizgent.service.ai;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/** 시스템 프롬프트: classpath:prompts/{이름}.txt (UTF-8)를 읽어 캐시한다 */
@Component
public class PromptLoader {

    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public String load(String name) {
        return cache.computeIfAbsent(name, n -> {
            ClassPathResource file = new ClassPathResource("prompts/" + n + ".txt");
            try {
                return file.getContentAsString(StandardCharsets.UTF_8).trim();
            } catch (IOException e) {
                throw new UncheckedIOException("프롬프트 파일을 읽지 못했어요: prompts/" + n + ".txt", e);
            }
        });
    }
}
