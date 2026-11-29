package com.bizgent.service.ai;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.bizgent.domain.Draft;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 4단계 구조화 출력과 저장 전 검증. 예외에는 응답 값 대신 필드명만 담는다. */
final class DraftSchema {

    static final String NAME = "campaign_drafts";
    static final String ALTERNATIVES_NAME = "copy_alternatives";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Pattern HASHTAG = Pattern.compile("#[\\p{L}\\p{M}\\p{N}_]+");

    static final Map<String, Object> DRAFTS = object(Map.of("drafts", array(object(Map.of(
            "key", Map.of("type", "string", "enum", List.of("A", "B")),
            "channel", Map.of("type", "string", "enum", List.of("인스타그램", "블로그", "카카오톡 채널", "당근마켓", "기타")),
            "text", STRING,
            "hashtags", array(STRING))))));
    static final Map<String, Object> ALTERNATIVES = object(Map.of("alternatives", array(STRING)));

    private DraftSchema() {
    }

    static List<Draft> parseDrafts(String json, List<Draft> expected) {
        JsonNode entries = responseArray(json, "drafts", expected.size());
        List<Draft> drafts = new ArrayList<>();
        for (int i = 0; i < expected.size(); i++) {
            Draft template = expected.get(i);
            JsonNode entry = entries.path(i);
            String field = "drafts[" + i + "]";
            if (!entry.isObject() || entry.size() != 4) {
                throw invalid(field);
            }
            if (!template.getKey().equals(entry.path("key").asString(""))) {
                throw invalid(field + ".key");
            }
            if (!template.getChannel().equals(entry.path("channel").asString(""))) {
                throw invalid(field + ".channel");
            }
            String text = copy(entry.path("text"), field + ".text");
            List<String> tags = hashtags(entry.path("hashtags"), template.getHashtags().size(), field + ".hashtags");
            drafts.add(new Draft(template.getKey(), template.getChannel(), text, tags, template.getImageUrl()));
        }
        return drafts;
    }

    static List<String> parseAlternatives(String json) {
        JsonNode entries = responseArray(json, "alternatives", 3);
        List<String> alternatives = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            String value = copy(entries.path(i), "alternatives[" + i + "]");
            if (alternatives.contains(value)) {
                throw invalid("alternatives[" + i + "]");
            }
            alternatives.add(value);
        }
        return alternatives;
    }

    private static List<String> hashtags(JsonNode entries, int count, String field) {
        if (!entries.isArray() || entries.size() != count) {
            throw invalid(field);
        }
        List<String> tags = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            JsonNode entry = entries.path(i);
            String value = entry.isString() ? entry.asString() : "";
            if (!HASHTAG.matcher(value).matches()) {
                throw invalid(field + "[" + i + "]");
            }
            String tag = value.substring(1);
            // 기존 저장 형식은 # 없이 VARCHAR2(100)에 들어간다.
            if (tag.length() > 100 || !seen.add(tag.toLowerCase(Locale.ROOT))) {
                throw invalid(field + "[" + i + "]");
            }
            tags.add(tag);
        }
        return tags;
    }

    private static String copy(JsonNode node, String field) {
        String value = node.isString() ? node.asString() : "";
        if (value.isBlank() || value.length() > Draft.MAX_TEXT_LENGTH) {
            throw invalid(field);
        }
        return value.strip();
    }

    private static JsonNode responseArray(String json, String field, int size) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (RuntimeException e) {
            throw invalid(field);
        }
        if (root == null || !root.isObject() || root.size() != 1) {
            throw invalid(field);
        }
        JsonNode entries = root.path(field);
        if (!entries.isArray() || entries.size() != size) {
            throw invalid(field);
        }
        return entries;
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException(field);
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties, "required", List.copyOf(properties.keySet()),
                "additionalProperties", false);
    }

    private static Map<String, Object> array(Map<String, Object> items) {
        return Map.of("type", "array", "items", items);
    }
}
