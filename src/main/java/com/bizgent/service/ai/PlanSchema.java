package com.bizgent.service.ai;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.bizgent.domain.AiPlan;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 2단계 AI 기획의 JSON 스키마(strict)와 응답 검사. 필드는 AiPlan과 1:1이고 화면(2단계·요약 패널)이 모두 쓴다.
 * 길이 한도는 AI_PLAN 칸 크기(바이트)다. Oracle VARCHAR2는 바이트 단위라 한글 1자 = 3바이트로 센다.
 * 길이를 넘거나 필수 값이 비면 잘라내지 않고 실패로 본다(OpenAiService가 Mock 결과로 대신한다).
 */
final class PlanSchema {

    static final String NAME = "campaign_plan";
    /** 3-1단계에서 고를 수 있는 채널 중 '기타'를 뺀 값 (참고용 추천) */
    static final List<String> CHANNELS = List.of("인스타그램", "블로그", "카카오톡 채널", "당근마켓");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** 필드: {AI_PLAN 칸 바이트 한도, 스키마 설명} */
    private static final Map<String, Object[]> TEXT_FIELDS = new LinkedHashMap<>();
    static {
        TEXT_FIELDS.put("direction", new Object[] {1000, "캠페인 방향을 한 문장으로. 60자 이내."});
        TEXT_FIELDS.put("ageGroup", new Object[] {30, "핵심 타깃 연령대. 예: 20-30대. 8자 이내."});
        TEXT_FIELDS.put("targetCustomer", new Object[] {1000, "타깃 고객의 특징을 한두 문장으로. 100자 이내."});
        TEXT_FIELDS.put("strategy", new Object[] {1000, "매장 정보와 대상 메뉴에 근거한 구체적인 캠페인 전략. 특정 게시 채널을 전제하지 않는다. 2~3문장, 200자 이내."});
        TEXT_FIELDS.put("expectedEffect", new Object[] {1000, "기대 효과. 확정적 표현과 수치 없이 '~을 기대할 수 있어요' 형태. 150자 이내."});
        TEXT_FIELDS.put("reach", new Object[] {50, "누구에게 닿을지 대상 범위. 숫자를 쓰지 않는다. 예: 근처 직장인·동네 단골. 15자 이내."});
        TEXT_FIELDS.put("frequency", new Object[] {50, "추천 게시 빈도. 예: 주 2~3회. 15자 이내."});
        TEXT_FIELDS.put("duration", new Object[] {50, "추천 진행 기간. 예: 2주. 15자 이내."});
    }
    private static final int LIST_BYTES = 300; // TONES, RECOMMENDED_CHANNELS (", "로 이어 붙여 저장)

    static final Map<String, Object> SCHEMA = schema();

    private PlanSchema() {
    }

    private static Map<String, Object> schema() {
        Map<String, Object> props = new LinkedHashMap<>();
        TEXT_FIELDS.forEach((name, v) -> props.put(name, Map.of("type", "string", "description", v[1])));
        props.put("tones", Map.of("type", "array", "description", "콘텐츠 톤 1~4개. 각각 8자 이내 형용사. 예: 따뜻한, 친근한",
                "items", Map.of("type", "string")));
        props.put("channels", Map.of("type", "array",
                "description", "타깃 고객이 주로 머무는 채널 1~3개 (참고용 추천, 게시 채널 확정은 다음 단계)",
                "items", Map.of("type", "string", "enum", CHANNELS)));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", new ArrayList<>(props.keySet()));
        schema.put("additionalProperties", false);
        return schema;
    }

    /** 응답 JSON → AiPlan. 문제가 있으면 문제 필드 이름만 담은 예외 */
    static AiPlan parse(String json) {
        JsonNode root;
        try {
            root = JSON.readTree(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("기획 응답이 JSON 형식이 아니에요");
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("기획 응답이 JSON 객체가 아니에요");
        }
        List<String> problems = new ArrayList<>();
        AiPlan plan = new AiPlan();
        TEXT_FIELDS.forEach((name, v) -> {
            String value = root.path(name).isString() ? root.path(name).asString().trim() : "";
            if (value.isEmpty()) {
                problems.add(name + "(비어 있음)");
            } else if (bytes(value) > (int) v[0]) {
                problems.add(name + "(길이 초과)");
            }
            set(plan, name, value);
        });
        if (problems.stream().noneMatch(p -> p.startsWith("reach")) && plan.getReach().matches(".*\\d.*")) {
            problems.add("reach(숫자 포함)");
        }
        List<String> tones = strings(root.path("tones"));
        if (tones.isEmpty() || tones.size() > 4) {
            problems.add("tones(1~4개 아님)");
        } else if (bytes(String.join(", ", tones)) > LIST_BYTES) {
            problems.add("tones(길이 초과)");
        }
        List<String> channels = strings(root.path("channels"));
        if (channels.isEmpty() || channels.size() > 3 || !CHANNELS.containsAll(channels)) {
            problems.add("channels(1~3개 선택지 아님)");
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("기획 응답 검사 실패: " + String.join(", ", problems));
        }
        plan.setTones(new ArrayList<>(tones));
        plan.setChannels(new ArrayList<>(channels.stream().distinct().toList()));
        return plan;
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array.isArray()) {
            for (JsonNode n : array) {
                String v = n.isString() ? n.asString().trim() : "";
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
        }
        return out;
    }

    private static void set(AiPlan p, String name, String v) {
        switch (name) {
            case "direction" -> p.setDirection(v);
            case "ageGroup" -> p.setAgeGroup(v);
            case "targetCustomer" -> p.setTargetCustomer(v);
            case "strategy" -> p.setStrategy(v);
            case "expectedEffect" -> p.setExpectedEffect(v);
            case "reach" -> p.setReach(v);
            case "frequency" -> p.setFrequency(v);
            case "duration" -> p.setDuration(v);
            default -> throw new IllegalStateException(name);
        }
    }

    static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }
}
