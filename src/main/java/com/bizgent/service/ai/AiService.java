package com.bizgent.service.ai;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.SalesAnalysisService.CampaignRow;

/**
 * AI 기능 모음 (LLM: 기획·문구·개선 방향, 이미지 생성: 광고·대표 이미지).
 * 지금은 {@link MockAiService}가 정해진 응답을 돌려주고, 실제 API 연동 시 이 인터페이스의 구현체를 추가한다.
 */
public interface AiService {

    /** 2단계 AI 기획 (F04) */
    AiPlan generatePlan(Store store, Campaign campaign);

    /** 구독 사용자의 방향 직접 입력 재분석 (F04) */
    AiPlan reanalyzePlan(Store store, Campaign campaign, String feedback);

    /** 4단계 시안 A/B 생성 (F05, F07, F11) */
    List<Draft> generateDrafts(Store store, Campaign campaign);

    /** 시안 수정 모달의 AI 문구 대안 (구독, F16) */
    List<String> suggestCopyAlternatives(Store store, Campaign campaign, Draft draft);

    /** 시안 수정 모달의 AI 이미지 수정 (구독, F16). imageUrl: 고칠 원본 (/assets/… 또는 /uploads/…) */
    EditedImage editImage(Store store, String imageUrl, String instruction, String mood);

    /** AI 매장 대표 이미지 3장 생성 (F02) */
    List<GeneratedImage> generateStoreImages(Store store, StoreImageRequest request);

    /**
     * AI 캠페인 개선 방향 (F19).
     * @param candidates 비교 후보 캠페인 (최근 게시 순, 게시 전후 매출이 있는 것)
     * @param moreNeeded Good/Bad 비교까지 더 필요한 캠페인 수. 0이면 비교, 아니면 초기 분석
     * @param sales 분석에 사용하는 매출
     */
    Insights generateInsights(Store store, List<CampaignRow> candidates, int moreNeeded, List<Sale> sales);

    /** fallback: 실제 AI가 실패해 원래 이미지를 그대로 돌려준 경우 (이용 횟수를 차감하지 않는다) */
    record EditedImage(String imageUrl, String description, boolean fallback) {
    }

    /** fallback: 실제 AI가 실패해 예시(Mock) 이미지로 대신한 경우 (저장·차감하지 않는다) */
    record GeneratedImage(String id, String imageUrl, String alt, boolean fallback) {
    }

    /** style: 표현 방식 (실사 사진 / 일러스트) */
    record StoreImageRequest(String style, String mood, String scene, Long productId, String extraRequest) {
    }

    /**
     * 개선 제안 카드. evidence: 근거 수치 배지 (sample이면 예시 데이터 기반),
     * goal·productId는 "캠페인으로 만들기" 시 1단계에 미리 선택된다.
     */
    record Suggestion(String id, String title, String desc, String evidence, boolean sample, String goal,
            Long productId) {
    }

    /** 분석 대상 캠페인. role: 대상 / Good / Bad / 후보. salesChange·after: 대상 메뉴 매출 증가율·게시 후 7일 대상 메뉴 매출 */
    record CampaignBrief(Long campaignId, String title, LocalDateTime publishedAt, String channels, String imageUrl,
            String role, String menuNames, Integer salesChange, long after) {

        /** 게시 후 7일 기간의 마지막 날 */
        public LocalDateTime getPeriodEnd() {
            return publishedAt == null ? null : publishedAt.plusDays(6);
        }
    }

    /** Good/Bad 카드. salesChange: 대상 메뉴 매출 증가율(게시 전 7일 대비 게시 후 7일), 반응 수치는 예시 데이터 */
    record CampaignComparison(Long campaignId, String title, String channels, String menuNames, Integer salesChange,
            long before, long after, int likes, int comments, int shares, int saves, int reach, String reason) {
    }

    /**
     * 두 캠페인 지표 카드. goodPct·badPct: 둘 중 큰 값을 100으로 본 막대 길이,
     * diffText: Good이 Bad보다 얼마나 다른지 (예: "Good이 42% 높음 · 1.4배", 증가율은 "%p")
     */
    record MetricBar(String label, String goodText, String badText, int goodPct, int badPct, boolean sample,
            String diffText) {
    }

    /** "무엇이 달랐나요?" 표의 한 줄 */
    record Difference(String item, String good, String bad) {
    }

    /** 결론 문장과 "이 내용으로 캠페인 만들기"에 넘길 목표·메뉴 */
    record Conclusion(String text, String goal, Long productId) {
    }

    /** view: early(초기 분석) / enough(Good·Bad 비교). targets가 비면 분석할 캠페인이 없는 상태 */
    record Insights(String view, String headline, String summary, List<CampaignBrief> targets,
            LocalDate salesFrom, LocalDate salesTo, List<Suggestion> strengths, List<Suggestion> improvements,
            List<Suggestion> slowMenus, CampaignComparison good,
            CampaignComparison bad, List<MetricBar> metrics, List<Difference> differences, Conclusion conclusion) {
    }

    /** Good/Bad 두 캠페인의 지표 막대. 저장된 분석(INSIGHT_CAMPAIGN)을 다시 보여 줄 때도 같은 값으로 그린다. */
    static List<MetricBar> metricBars(CampaignComparison g, CampaignComparison b) {
        return List.of(
                rateBar(g.salesChange(), b.salesChange()),
                bar("게시 후 7일 매출", String.format("%,d원", g.after()), String.format("%,d원", b.after()), g.after(), b.after(), false),
                bar("좋아요", String.format("%,d", g.likes()), String.format("%,d", b.likes()), g.likes(), b.likes(), true),
                bar("저장", String.format("%,d", g.saves()), String.format("%,d", b.saves()), g.saves(), b.saves(), true),
                bar("도달", String.format("%,d", g.reach()), String.format("%,d", b.reach()), g.reach(), b.reach(), true));
    }

    private static MetricBar bar(String label, String goodText, String badText, long good, long bad, boolean sample) {
        long max = Math.max(good, bad);
        String diff;
        if (bad <= 0 || good == bad) {
            diff = good == bad ? "차이 없음" : "Bad 값이 없어 비교할 수 없음";
        } else {
            long pct = Math.round((good - bad) * 100.0 / bad);
            // 차이가 10% 미만이면 배수가 "1.0배"로 보여 헷갈리므로 %만 쓴다.
            diff = "Good이 " + Math.abs(pct) + "% " + (pct >= 0 ? "높음" : "낮음")
                    + (Math.abs(pct) >= 10 ? " · " + String.format("%.1f", (double) good / bad) + "배" : "");
        }
        return new MetricBar(label, goodText, badText, max == 0 ? 0 : (int) Math.round(good * 100.0 / max),
                max == 0 ? 0 : (int) Math.round(bad * 100.0 / max), sample, diff);
    }

    /** 증가율끼리는 배수 대신 %p 차이로 비교한다 (음수 증가율도 있어서). 막대는 0 미만을 0으로 본다. */
    private static MetricBar rateBar(Integer g, Integer b) {
        long gv = Math.max(0, g == null ? 0 : g), bv = Math.max(0, b == null ? 0 : b), max = Math.max(gv, bv);
        String diff = g == null || b == null ? "비교할 수 없음"
                : g.equals(b) ? "차이 없음" : "Good이 " + Math.abs(g - b) + "%p " + (g > b ? "높음" : "낮음");
        return new MetricBar("대상 메뉴 매출 증가율", signed(g), signed(b), max == 0 ? 0 : (int) Math.round(gv * 100.0 / max),
                max == 0 ? 0 : (int) Math.round(bv * 100.0 / max), false, diff);
    }

    private static String signed(Integer pct) {
        return pct == null ? "-" : (pct >= 0 ? "+" : "") + pct + "%";
    }
}
