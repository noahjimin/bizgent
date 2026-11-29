package com.bizgent.service.ai;

import java.util.List;
import java.util.function.Supplier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.SalesAnalysisService.CampaignRow;

import lombok.extern.slf4j.Slf4j;

/**
 * bizgent.ai.enabled=true일 때 AiService로 주입된다(@Primary, MockAiService 빈은 그대로 남는다).
 * AI 기획·재분석, 시안 문구·해시태그, 문구 대안은 OpenAI를 호출한다. 기능을 하나씩 OpenAI로 바꿀 때는
 * {@code callOrMock("기능", () -> 실제 호출, () -> mock.같은메서드(...))}로 감싸 실패 시 Mock 결과로 대신한다.
 */
@Slf4j
@Service
@Primary
@ConditionalOnProperty(prefix = "bizgent.ai", name = "enabled", havingValue = "true")
public class OpenAiService implements AiService {

    private final MockAiService mock;
    private final OpenAiClient client;
    private final OpenAiProperties props;
    private final PromptLoader prompts;
    private final AiContextBuilder context;

    public OpenAiService(MockAiService mock, OpenAiClient client, OpenAiProperties props, PromptLoader prompts,
            AiContextBuilder context) {
        this.mock = mock;
        this.client = client;
        this.props = props;
        this.prompts = prompts;
        this.context = context;
        if (props.hasApiKey()) {
            log.info("AI: OpenAiService 사용 (연동하지 않은 기능은 MockAiService에 위임)");
        } else {
            // 서버는 계속 뜨고, 모든 기능이 Mock 결과를 쓴다
            log.warn("AI: bizgent.ai.enabled=true인데 bizgent.ai.openai.api-key가 비어 있어요. MockAiService로 동작합니다.");
        }
    }

    /** 2단계 AI 기획: 매장·1단계 입력·최근 개선 방향 → strict JSON → AiPlan (검사 실패·호출 실패면 Mock) */
    @Override
    public AiPlan generatePlan(Store store, Campaign campaign) {
        return callOrMock("plan", () -> requestPlan("plan", context.plan(store, campaign)),
                () -> mock.generatePlan(store, campaign));
    }

    /** 재분석: 같은 입력 + '기존 기획안' + '수정 요청'을 나눠 보낸다. 프롬프트는 plan.txt 재사용 */
    @Override
    public AiPlan reanalyzePlan(Store store, Campaign campaign, String feedback) {
        String request = feedback == null ? "" : feedback.trim();
        return callOrMock("plan-reanalyze", () -> {
            String input = context.plan(store, campaign) + "\n\n" + AiContextBuilder.planText(campaign.getPlan())
                    + "\n\n[수정 요청]\n" + request;
            AiPlan plan = requestPlan("plan-reanalyze", input);
            plan.setUserRequest(request);
            return plan;
        }, () -> mock.reanalyzePlan(store, campaign, feedback));
    }

    private AiPlan requestPlan(String feature, String input) {
        String json = client.callJson(feature, props.getOpenai().getModels().getPlan(), prompts.load("plan"), input,
                PlanSchema.NAME, PlanSchema.SCHEMA);
        return PlanSchema.parse(json);
    }

    @Override
    public List<Draft> generateDrafts(Store store, Campaign campaign) {
        List<Draft> fallback = mock.generateDrafts(store, campaign);
        return callOrMock("drafts", () -> {
            String json = client.callJson("drafts", props.getOpenai().getModels().getDrafts(),
                    prompts.load("drafts"), context.drafts(store, campaign, fallback),
                    DraftSchema.NAME, DraftSchema.DRAFTS);
            return DraftSchema.parseDrafts(json, fallback);
        }, () -> fallback);
    }

    @Override
    public List<String> suggestCopyAlternatives(Store store, Campaign campaign, Draft draft) {
        return callOrMock("copy-alternatives", () -> {
            String json = client.callJson("copy-alternatives", props.getOpenai().getModels().getCopyAlternatives(),
                    prompts.load("copy-alternatives"), context.copyAlternatives(store, campaign, draft),
                    DraftSchema.ALTERNATIVES_NAME, DraftSchema.ALTERNATIVES);
            return DraftSchema.parseAlternatives(json);
        }, () -> mock.suggestCopyAlternatives(store, campaign, draft));
    }

    @Override
    public EditedImage editImage(String imageUrl, String instruction, String mood) {
        return mock.editImage(imageUrl, instruction, mood);
    }

    @Override
    public List<GeneratedImage> generateStoreImages(Store store, StoreImageRequest request) {
        return mock.generateStoreImages(store, request);
    }

    @Override
    public Insights generateInsights(Store store, List<CampaignRow> candidates, int moreNeeded, List<Sale> sales) {
        return mock.generateInsights(store, candidates, moreNeeded, sales);
    }

    /**
     * 실제 호출을 시도하고, 키가 없거나 실패하면 경고 로그 후 Mock 결과로 대신한다.
     * 로그에는 기능 이름과 짧은 실패 이유만 남긴다 (OpenAiException 메시지는 키·요청 본문을 담지 않는다).
     */
    <T> T callOrMock(String feature, Supplier<T> real, Supplier<T> fallback) {
        if (!props.hasApiKey()) {
            return fallback.get();
        }
        try {
            return real.get();
        } catch (RuntimeException e) {
            log.warn("AI: {} OpenAI 호출 실패, Mock 결과로 대신합니다 ({})", feature, e.getMessage());
            return fallback.get();
        }
    }
}
