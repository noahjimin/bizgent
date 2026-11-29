package com.bizgent.service.ai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Product;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.FileStorage;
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

    /** 시안 이미지 병렬 호출용 (요청 스레드를 막지 않게 따로 둔다, 데몬 스레드) */
    private static final ExecutorService IMAGE_POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "openai-image");
        t.setDaemon(true);
        return t;
    });

    /** 대표 이미지 한 번 만들기 = 3장 */
    static final int STORE_IMAGE_COUNT = 3;

    private final MockAiService mock;
    private final OpenAiClient client;
    private final OpenAiProperties props;
    private final PromptLoader prompts;
    private final AiContextBuilder context;
    private final FileStorage files;

    public OpenAiService(MockAiService mock, OpenAiClient client, OpenAiProperties props, PromptLoader prompts,
            AiContextBuilder context, FileStorage files) {
        this.mock = mock;
        this.client = client;
        this.props = props;
        this.prompts = prompts;
        this.context = context;
        this.files = files;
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

    /**
     * 4단계 시안: 문구·해시태그(Responses)와 A/B 광고 이미지(Images)를 동시에 따로 만든다.
     * 문구가 실패하면 문구만 Mock, 이미지가 실패하면 그 시안 이미지만 예시 이미지(Draft.SAMPLE_IMAGES)로 대신한다.
     */
    @Override
    public List<Draft> generateDrafts(Store store, Campaign campaign) {
        List<Draft> fallback = mock.generateDrafts(store, campaign);
        List<CompletableFuture<String>> images = campaign.getContent().isImageOn() ? startDraftImages(store, campaign, fallback)
                : fallback.stream().map(d -> CompletableFuture.completedFuture(d.getImageUrl())).toList();
        List<Draft> drafts = callOrMock("drafts", () -> {
            String json = client.callJson("drafts", props.getOpenai().getModels().getDrafts(),
                    prompts.load("drafts"), context.drafts(store, campaign, fallback),
                    DraftSchema.NAME, DraftSchema.DRAFTS);
            return DraftSchema.parseDrafts(json, fallback);
        }, () -> fallback);
        for (int i = 0; i < drafts.size(); i++) {
            drafts.get(i).setImageUrl(images.get(i).join());
        }
        return drafts;
    }

    /** A/B 시안마다 다른 구도 (같은 사진 2장이 되지 않게) */
    static final String[] DRAFT_IMAGE_VARIANTS = {
            "메뉴를 가까이에서 크게 보여 주는 클로즈업 구도, 배경은 부드럽게 흐리게",
            "메뉴와 함께 테이블·매장 공간이 보이는 넓은 구도, 자연스러운 생활 장면" };

    /**
     * 시안 이미지 작업을 시작한다(시안마다 1장, 병렬). 참고 이미지(구독) → 대상 메뉴 사진 순으로 읽을 수 있는 원본이 있으면
     * Images edits, 없으면 Images generations. 실패하면 그 시안의 Mock 예시 이미지.
     */
    List<CompletableFuture<String>> startDraftImages(Store store, Campaign campaign, List<Draft> fallback) {
        OpenAiProperties.OpenAi o = props.getOpenai();
        String model = o.getModels().getDraftImage();
        String sourceUrl = null;
        byte[] source = null;
        List<String> candidates = new ArrayList<>();
        candidates.add(campaign.getImage().getReferenceImageUrl());
        campaign.getProductIds().stream().map(store::findProduct).filter(java.util.Objects::nonNull)
                .map(Product::getImageUrl).forEach(candidates::add);
        for (String url : candidates) {
            if (url == null || url.isBlank()) {
                continue;
            }
            try {
                source = readImage(url);
                sourceUrl = url;
                break;
            } catch (OpenAiException e) {
                // 외부 주소·없는 파일은 원본으로 쓰지 않는다
            }
        }
        List<CompletableFuture<String>> jobs = new ArrayList<>();
        for (int i = 0; i < fallback.size(); i++) {
            Draft d = fallback.get(i);
            String ratio = campaign.getImage().getRatios().get(d.getChannel());
            String size = imageSize(ratio);
            String prompt = prompts.load("draft-image") + "\n\n"
                    + context.draftImage(store, campaign, d, DRAFT_IMAGE_VARIANTS[i % DRAFT_IMAGE_VARIANTS.length], ratio);
            byte[] src = source;
            String srcName = sourceUrl == null ? null : sourceUrl.substring(sourceUrl.lastIndexOf('/') + 1);
            jobs.add(CompletableFuture.supplyAsync(() -> callOrMock("draft-image", () -> {
                byte[] image = src == null
                        ? client.generateImages("draft-image", model, prompt, size, o.getImageQuality(), 1).get(0)
                        : client.editImage("draft-image", model, src, srcName, prompt, o.getImageQuality(), size);
                return files.saveBytes(image, "draft-images");
            }, d::getImageUrl), IMAGE_POOL));
        }
        return jobs;
    }

    /** 3-2단계 채널 비율 → 이미지 API 크기 (세로 4:5·9:16, 가로 16:9, 나머지 정사각) */
    static String imageSize(String ratio) {
        String r = ratio == null ? "" : ratio;
        return r.startsWith("4:5") || r.startsWith("9:16") ? "1024x1536" : r.startsWith("16:9") ? "1536x1024" : "1024x1024";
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

    /**
     * 시안 이미지 수정: 원본 파일 + 수정 요청·분위기·매장 톤앤매너 → Images edits → uploads/draft-images/.
     * 실패하면 Mock(다른 시안 이미지)이 아니라 원래 이미지를 그대로 돌려준다(fallback=true → 이용 횟수 차감 안 함).
     */
    @Override
    public EditedImage editImage(Store store, String imageUrl, String instruction, String mood) {
        String request = instruction == null ? "" : instruction.trim();
        return callOrMock("image-edit", () -> {
            OpenAiProperties.OpenAi o = props.getOpenai();
            byte[] edited = client.editImage("image-edit", o.getModels().getImageEdit(), readImage(imageUrl),
                    imageUrl.substring(imageUrl.lastIndexOf('/') + 1),
                    prompts.load("image-edit") + "\n\n" + context.imageEdit(store, request, mood), o.getImageQuality(), null);
            return new EditedImage(files.saveBytes(edited, "draft-images"), "“" + request + "” 요청을 반영해 이미지를 수정했어요.", false);
        }, () -> new EditedImage(imageUrl, "이미지를 수정하지 못했어요. 이용 횟수는 차감되지 않았으니 잠시 후 다시 시도해 주세요.", true));
    }

    /** 원본 이미지 바이트: /uploads/…는 업로드 폴더, /assets/…는 classpath:static. 그 밖의 주소는 읽지 않는다(외부 URL 금지). */
    byte[] readImage(String imageUrl) {
        if (imageUrl == null || imageUrl.contains("..") || !imageUrl.matches("/(uploads|assets)/[\\w./-]+\\.(png|jpe?g|webp)")) {
            throw new OpenAiException(0, "고칠 수 있는 이미지 주소가 아니에요", null);
        }
        try {
            if (imageUrl.startsWith("/uploads/")) {
                Path file = files.getRoot().resolve(imageUrl.substring("/uploads/".length())).normalize();
                if (!file.startsWith(files.getRoot())) {
                    throw new OpenAiException(0, "고칠 수 있는 이미지 주소가 아니에요", null);
                }
                return Files.readAllBytes(file);
            }
            return new ClassPathResource("static" + imageUrl).getContentAsByteArray();
        } catch (IOException e) {
            throw new OpenAiException(0, "원본 이미지를 읽지 못했어요", e);
        }
    }

    /**
     * 매장 대표 이미지 3장: 한 번 호출(n=3)로 받아 uploads/store-images/에 저장한다.
     * 3장이 다 오지 않거나 실패하면 이번 생성 전체를 Mock 이미지(fallback=true)로 대신한다 → StoreService가 저장·차감하지 않는다.
     */
    @Override
    public List<GeneratedImage> generateStoreImages(Store store, StoreImageRequest request) {
        return callOrMock("store-image", () -> {
            OpenAiProperties.OpenAi o = props.getOpenai();
            List<byte[]> images = client.generateImages("store-image", o.getModels().getStoreImage(),
                    prompts.load("store-image") + "\n\n" + context.storeImage(store, request), o.getImageSize(),
                    o.getImageQuality(), STORE_IMAGE_COUNT);
            if (images.size() < STORE_IMAGE_COUNT) {
                throw new OpenAiException(200, "이미지가 " + images.size() + "장만 왔어요", null);
            }
            long now = System.currentTimeMillis();
            String alt = store.getStoreName() + " 대표 이미지 ";
            List<GeneratedImage> saved = new ArrayList<>();
            for (int i = 0; i < STORE_IMAGE_COUNT; i++) {
                saved.add(new GeneratedImage(now + "-" + i, files.saveBytes(images.get(i), "store-images"), alt + (i + 1), false));
            }
            return saved;
        }, () -> mock.generateStoreImages(store, request).stream()
                .map(i -> new GeneratedImage(i.id(), i.imageUrl(), i.alt(), true)).toList());
    }

    /**
     * AI 개선 방향: 선정·숫자·차트는 Mock(코드 계산) 결과를 그대로 쓰고, 문장(선정 이유·잘된 점/개선할 점·결론·비인기 메뉴 조언)만
     * OpenAI가 다시 쓴다. 문장이 비거나 입력에 없는 숫자·인과 단정이 있으면 코드 문장을 그대로 둔다.
     */
    @Override
    public Insights generateInsights(Store store, List<CampaignRow> candidates, int moreNeeded, List<Sale> sales) {
        Insights base = mock.generateInsights(store, candidates, moreNeeded, sales);
        if (candidates.isEmpty()) {
            return base; // 분석할 캠페인이 없으면 쓸 문장이 없다
        }
        return callOrMock("insights", () -> {
            String input = context.insights(store, candidates, sales, base);
            String json = client.callJson("insights", props.getOpenai().getModels().getInsights(), prompts.load("insights"),
                    input, InsightSchema.NAME, InsightSchema.SCHEMA);
            return InsightSchema.apply(json, base, input);
        }, () -> base);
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
