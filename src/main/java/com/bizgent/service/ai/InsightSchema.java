package com.bizgent.service.ai;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.bizgent.service.ai.AiService.CampaignComparison;
import com.bizgent.service.ai.AiService.Conclusion;
import com.bizgent.service.ai.AiService.Insights;
import com.bizgent.service.ai.AiService.Suggestion;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * AI 개선 방향의 구조화 출력과 검증. AI는 문장만 쓰고, 숫자·Good/Bad 선정·차트·비교 표·근거 배지는 코드 결과(base)를 그대로 둔다.
 * 검증 실패는 IllegalArgumentException(필드명만) → callOrMock이 Mock 문장으로 대신한다.
 */
final class InsightSchema {

    static final String NAME = "insight_texts";
    static final int TITLE_MAX = 60;
    static final int TEXT_MAX = 300;

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Map<String, Object> STRING = Map.of("type", "string");
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");
    /** 인과를 단정하는 표현 (게시물 하나로 매출이 바뀌었다고 말하지 않는다) */
    private static final Pattern CAUSAL = Pattern.compile("덕분|이끌었|이끌어 냈|때문에 매출|효과가 입증|만들어 냈");

    static final Map<String, Object> SCHEMA = object(Map.of(
            "goodReason", STRING,
            "badReason", STRING,
            "conclusion", STRING,
            "cards", Map.of("type", "array", "items", object(Map.of("id", STRING, "title", STRING, "desc", STRING)))));

    private InsightSchema() {
    }

    /** AI가 바꿀 카드: 예시 반응 데이터(sample) 기반 카드는 보내지도 바꾸지도 않는다 */
    static List<Suggestion> editableCards(Insights base) {
        List<Suggestion> cards = new ArrayList<>();
        for (List<Suggestion> list : List.of(base.strengths(), base.improvements(), base.slowMenus())) {
            list.stream().filter(s -> !s.sample()).forEach(cards::add);
        }
        return cards;
    }

    /**
     * 응답 문장을 base에 덮어쓴다.
     * @param input AI에 보낸 입력 전체. 응답의 숫자는 모두 여기에 있어야 한다 (없는 수치를 지어내면 실패).
     */
    static Insights apply(String json, Insights base, String input) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (RuntimeException e) {
            throw invalid("json");
        }
        if (root == null || !root.isObject()) {
            throw invalid("json");
        }
        Set<String> allowed = numbers(input);
        boolean compare = base.good() != null && base.bad() != null;

        Map<String, JsonNode> byId = new HashMap<>();
        for (JsonNode card : root.path("cards")) {
            if (byId.put(card.path("id").asString(""), card) != null) {
                throw invalid("cards.id");
            }
        }
        List<Suggestion> editable = editableCards(base);
        if (byId.size() != editable.size()) {
            throw invalid("cards");
        }
        Map<String, Suggestion> replaced = new HashMap<>();
        for (Suggestion s : editable) {
            JsonNode card = byId.get(s.id());
            if (card == null) {
                throw invalid("cards." + s.id());
            }
            replaced.put(s.id(), new Suggestion(s.id(), text(card.path("title"), TITLE_MAX, allowed, "cards." + s.id() + ".title"),
                    text(card.path("desc"), TEXT_MAX, allowed, "cards." + s.id() + ".desc"), s.evidence(), s.sample(),
                    s.goal(), s.productId()));
        }

        CampaignComparison good = base.good();
        CampaignComparison bad = base.bad();
        Conclusion conclusion = base.conclusion();
        if (compare) {
            good = withReason(good, text(root.path("goodReason"), TEXT_MAX, allowed, "goodReason"));
            bad = withReason(bad, text(root.path("badReason"), TEXT_MAX, allowed, "badReason"));
            if (conclusion != null) {
                conclusion = new Conclusion(text(root.path("conclusion"), TEXT_MAX, allowed, "conclusion"), conclusion.goal(),
                        conclusion.productId());
            }
        }
        return new Insights(base.view(), base.headline(), base.summary(), base.targets(), base.salesFrom(), base.salesTo(),
                swap(base.strengths(), replaced), swap(base.improvements(), replaced), swap(base.slowMenus(), replaced),
                good, bad, base.metrics(), base.differences(), conclusion);
    }

    private static List<Suggestion> swap(List<Suggestion> list, Map<String, Suggestion> replaced) {
        return list.stream().map(s -> replaced.getOrDefault(s.id(), s)).toList();
    }

    private static CampaignComparison withReason(CampaignComparison c, String reason) {
        return new CampaignComparison(c.campaignId(), c.title(), c.channels(), c.menuNames(), c.salesChange(), c.before(),
                c.after(), c.likes(), c.comments(), c.shares(), c.saves(), c.reach(), reason);
    }

    private static String text(JsonNode node, int max, Set<String> allowed, String field) {
        String value = node.isString() ? node.asString().strip() : "";
        if (value.isEmpty() || value.length() > max || CAUSAL.matcher(value).find() || !allowed.containsAll(numbers(value))) {
            throw invalid(field);
        }
        return value;
    }

    /** 글에 나온 숫자 (쉼표 제거, "4,500" → "4500") */
    static Set<String> numbers(String text) {
        Set<String> found = new HashSet<>();
        Matcher m = NUMBER.matcher(text == null ? "" : text);
        while (m.find()) {
            found.add(m.group().replace(",", ""));
        }
        return found;
    }

    private static IllegalArgumentException invalid(String field) {
        return new IllegalArgumentException("개선 방향 응답 검증 실패: " + field);
    }

    private static Map<String, Object> object(Map<String, Object> properties) {
        return Map.of("type", "object", "properties", properties, "required", List.copyOf(properties.keySet()),
                "additionalProperties", false);
    }
}
