package com.bizgent.service.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Component;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.ContentSetting;
import com.bizgent.domain.Draft;
import com.bizgent.domain.ImageSetting;
import com.bizgent.domain.InsightReport;
import com.bizgent.domain.Product;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.InsightRepository;
import com.bizgent.service.RequestData;
import com.bizgent.service.SalesAnalysisService.CampaignRow;

import lombok.RequiredArgsConstructor;

/**
 * 모든 AI 기능이 함께 쓰는 입력 문장. "항목: 값" 줄로 만들고, 빈 항목은 빼되 마지막에 '정보 없음'으로 알린다
 * (AI가 일반론으로 채우지 않게). 회원 이름·이메일·연락처·매장 전화·상세 주소는 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
public class AiContextBuilder {

    private final RequestData data;
    private final InsightRepository insights;

    /** 기획(2단계): 매장 정보 + 1단계 입력 + 최근 AI 개선 방향의 다음 캠페인 적용점 */
    public String plan(Store store, Campaign campaign) {
        Section s = new Section();
        s.title("매장 정보");
        storeLines(s, store);
        campaignLines(s, store, campaign);
        s.title("최근 AI 개선 방향 (다음 캠페인 적용점)");
        s.line("적용점", latestInsightTip());
        return s.toString();
    }

    public String drafts(Store store, Campaign campaign, List<Draft> expected) {
        Section s = new Section();
        s.title("매장 정보");
        storeLines(s, store);
        campaignLines(s, store, campaign);
        AiPlan plan = campaign.getPlan();
        planLines(s, "확정 기획안", plan);
        s.line("기획 재분석 요청", plan.getUserRequest());

        ContentSetting content = campaign.getContent();
        s.title("콘텐츠 설정 (3-1단계)");
        s.list("선택 채널", content.getChannels());
        s.line("홍보 문구", content.isCaptionOn() ? "사용" : "사용 안 함");
        s.line("해시태그", content.isHashtagOn() ? "사용" : "사용 안 함");
        s.line("광고 이미지", content.isImageOn() ? "사용" : "사용 안 함");
        if (content.getChannels().contains("기타")) {
            s.line("기타 채널명", content.getCustomChannelName());
            s.line("기타 채널 요청 사항", content.getCustomChannelNote());
        }
        for (Draft draft : expected) {
            s.line(draft.getKey() + "안 배정", draft.getChannel() + ", 해시태그 " + draft.getHashtags().size() + "개");
        }

        if (content.isImageOn()) {
            ImageSetting image = campaign.getImage();
            s.title("이미지 설정 (3-2단계, 문구 분위기 참고)");
            s.line("이미지 분위기", image.getMood());
            s.line("이미지 구성", image.getComposition());
        }
        return s.toString();
    }

    public String copyAlternatives(Store store, Campaign campaign, Draft draft) {
        Section s = new Section();
        s.title("매장 정보");
        storeLines(s, store);
        campaignLines(s, store, campaign);
        s.title("기획안 요약");
        AiPlan plan = campaign.getPlan();
        s.line("캠페인 방향", plan.getDirection());
        s.line("타깃 고객 특징", plan.getTargetCustomer());
        s.line("캠페인 전략", plan.getStrategy());
        s.line("콘텐츠 톤", String.join(", ", plan.getTones()));
        s.title("수정 중인 시안");
        s.line("채널", draft.getChannel());
        if ("기타".equals(draft.getChannel())) {
            s.line("기타 채널명", campaign.getContent().getCustomChannelName());
            s.line("기타 채널 요청 사항", campaign.getContent().getCustomChannelNote());
        }
        s.line("현재 문구", draft.getText());
        return s.toString();
    }

    /** 매장 대표 이미지: 매장 정보 + 대표 메뉴 + 팝업 선택 옵션·추가 요청 */
    public String storeImage(Store store, AiService.StoreImageRequest request) {
        Section s = new Section();
        s.title("매장 정보");
        storeLines(s, store);
        s.list("대표 메뉴", store.getProducts().stream().limit(5).map(Product::getProductName).toList());
        s.title("이미지 요청");
        s.line("표현 방식", request.style());
        s.line("분위기", request.mood());
        s.line("장면", request.scene());
        Product menu = request.productId() == null ? null : store.findProduct(request.productId());
        s.line("보여 줄 메뉴", menu == null ? null : menuLine(menu));
        s.line("추가 요청", request.extraRequest());
        return s.toString();
    }

    /**
     * 4단계 시안 광고 이미지: 매장 업종·톤앤매너(·브랜드 색상) + 대상 메뉴 + 3-2 이미지 설정 + 이 시안의 채널·구도.
     * 매장 이름은 이미지 안 글자로 들어가지 않게 보내지 않는다.
     */
    public String draftImage(Store store, Campaign campaign, Draft draft, String variant, String ratio) {
        ImageSetting image = campaign.getImage();
        Section s = new Section();
        s.title("매장 정보");
        s.line("업종", store.getCategory());
        s.line("톤앤매너", join(store.getToneManner(), store.getToneDescription()));
        if (image.isBrandColorOn()) {
            s.line("브랜드 색상", store.getBrandColor());
        }
        s.title("광고 대상 메뉴");
        s.list("메뉴", campaign.getProductIds().stream().map(store::findProduct).filter(Objects::nonNull)
                .map(AiContextBuilder::menuLine).toList());
        s.title("이미지 설정 (3-2단계)");
        s.line("이미지 목적", image.getPurpose());
        s.line("대표 상품", image.getProduct());
        s.line("구성", image.getComposition());
        s.line("분위기", image.getMood());
        s.line("추가 요청", image.getExtraRequest());
        s.title("이번 시안");
        s.line("시안", draft.getKey() + "안");
        s.line("게시 채널", draft.getChannel());
        s.line("이미지 비율", ratio);
        s.line("구도", variant);
        return s.toString();
    }

    /** 시안 이미지 수정: 매장 분위기(업종·톤앤매너·브랜드 색상) + 수정 요청 */
    public String imageEdit(Store store, String instruction, String mood) {
        Section s = new Section();
        s.title("매장 정보");
        s.line("업종", store.getCategory());
        s.line("톤앤매너", join(store.getToneManner(), store.getToneDescription()));
        s.line("브랜드 색상", store.getBrandColor());
        s.title("수정 요청");
        s.line("이미지 분위기", mood);
        s.line("요청", instruction);
        return s.toString();
    }

    /**
     * AI 개선 방향: 코드가 계산한 값만 보낸다 (후보 캠페인, 게시 전후 7일 대상 메뉴 매출·증가율, Good/Bad 선정, 비교 표, 메뉴 순위).
     * 게시물 반응(예시 데이터, COLLECT_METHOD='SAMPLE')은 근거로 보내지 않는다. base: 코드가 만든 결과 (바꿀 문장 목록)
     */
    public String insights(Store store, List<CampaignRow> candidates, List<Sale> sales, AiService.Insights base) {
        Section s = new Section();
        s.title("매장 정보");
        storeLines(s, store);
        s.title("분석 종류");
        s.line("종류", base.good() != null ? "Good/Bad 비교 (대상 메뉴 매출 증가율이 가장 높은 캠페인과 가장 낮은 캠페인)"
                : "초기 분석 (비교할 캠페인이 아직 부족해 최근 캠페인 하나를 분석)");
        s.line("매출 기간", base.salesFrom() == null ? null : base.salesFrom() + " ~ " + base.salesTo());

        s.title("비교 후보 캠페인 (최근 게시 순, 증가율 = 게시 전 7일 대비 게시 후 7일 대상 메뉴 매출)");
        for (CampaignRow r : candidates) {
            Campaign c = r.campaign();
            String role = base.targets().stream().filter(t -> Objects.equals(t.campaignId(), c.getCampaignId()))
                    .map(AiService.CampaignBrief::role).findFirst().orElse("후보");
            Draft shown = c.getDrafts().stream().filter(d -> c.getSelectedDraftKeys().contains(d.getKey()) && d.getText() != null)
                    .findFirst().orElse(null);
            String copy = shown == null ? "없음" : shown.getText().replaceAll("\\s+", " ").trim();
            s.list(c.getTitle() + " (" + role + ")", List.of(
                    "목표: " + Objects.requireNonNullElse(c.getGoal(), "-"),
                    "대상 메뉴: " + r.menuNames(),
                    "채널: " + r.channels(),
                    "게시 시각: " + (c.getPublishedAt() == null ? "-" : c.getPublishedAt().toLocalDate() + " " + c.getPublishedAt().getHour() + "시"),
                    String.format("게시 전 7일 대상 메뉴 매출: %,d원, 게시 후 7일: %,d원, 증가율: %s", r.before(), r.after(),
                            r.change() == null ? "-" : (r.change() >= 0 ? "+" : "") + r.change() + "%"),
                    "광고 이미지: " + (c.getContent().isImageOn() ? "사용" : "사용 안 함")
                            + ", 해시태그: " + (shown == null || !c.getContent().isHashtagOn() ? 0 : shown.getHashtags().size()) + "개",
                    "게시한 문구: " + (copy.length() > 150 ? copy.substring(0, 150) + "…" : copy)));
        }

        if (!base.differences().isEmpty()) {
            s.title("Good/Bad 비교 표 (코드가 정리한 값)");
            base.differences().forEach(d -> s.line(d.item(), "Good " + d.good() + " / Bad " + d.bad()));
        }

        s.title("메뉴별 판매량·매출 순위 (매출 기간 전체)");
        Map<Long, long[]> byMenu = new LinkedHashMap<>();
        for (Sale sale : sales) {
            long[] sum = byMenu.computeIfAbsent(sale.getProductId(), k -> new long[2]);
            sum[0] += sale.getQuantity();
            sum[1] += sale.getAmount();
        }
        List<String> ranking = new ArrayList<>();
        byMenu.entrySet().stream().sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0])).forEach(e -> ranking.add(
                String.format("%d위 %s: %,d개, %,d원", ranking.size() + 1, store.productName(e.getKey()), e.getValue()[0], e.getValue()[1])));
        s.list("순위", ranking);

        s.title("바꿀 문장 (id는 그대로, 근거·숫자는 바꾸지 말 것)");
        List<String> cards = new ArrayList<>();
        for (AiService.Suggestion card : InsightSchema.editableCards(base)) {
            String kind = base.strengths().contains(card) ? "잘된 점" : base.improvements().contains(card) ? "개선할 점" : "비인기 메뉴 조언";
            cards.add(card.id() + " | " + kind + " | 근거: " + card.evidence() + " | 현재 제목: " + card.title() + " | 현재 설명: " + card.desc());
        }
        s.list("카드", cards);
        if (base.good() != null && base.bad() != null) {
            s.line("Good 선정 이유 (현재)", base.good().reason());
            s.line("Bad 선정 이유 (현재)", base.bad().reason());
            s.line("결론·다음 캠페인 적용점 (현재)", base.conclusion() == null ? null : base.conclusion().text());
        }
        return s.toString();
    }

    private static void campaignLines(Section s, Store store, Campaign campaign) {
        s.title("이번 캠페인 (1단계 입력)");
        s.line("마케팅 목표", campaign.getGoal());
        List<String> menus = campaign.getProductIds().stream()
                .map(id -> store.getProducts().stream().filter(p -> Objects.equals(p.getProductId(), id)).findFirst().orElse(null))
                .filter(Objects::nonNull).map(AiContextBuilder::menuLine).toList();
        s.list("대상 메뉴", menus);
        s.line("원하는 타겟 고객", String.join(", ", campaign.getTargetCustomers()));
        s.line("원하는 톤앤매너", String.join(", ", campaign.getToneManners()));
        s.line("추가 요청", campaign.getExtraNote());
    }

    /** 재분석에 함께 보내는 지금 기획안 */
    public static String planText(AiPlan p) {
        Section s = new Section();
        planLines(s, "기존 기획안", p);
        return s.toString();
    }

    private static void planLines(Section s, String title, AiPlan p) {
        s.title(title);
        s.line("캠페인 방향", p.getDirection());
        s.line("타깃 연령대", p.getAgeGroup());
        s.line("타깃 고객 특징", p.getTargetCustomer());
        s.line("캠페인 전략", p.getStrategy());
        s.line("콘텐츠 톤", String.join(", ", p.getTones()));
        s.line("참고 채널", String.join(", ", p.getChannels()));
        s.line("기대 효과", p.getExpectedEffect());
        s.line("예상 도달 대상", p.getReach());
        s.line("추천 게시 빈도", p.getFrequency());
        s.line("추천 진행 기간", p.getDuration());
    }

    private static void storeLines(Section s, Store store) {
        s.line("매장 이름", store.getStoreName());
        s.line("업종", store.getCategory());
        s.line("매장 소개", store.getDescription());
        s.line("주요 고객", join(store.getTargetCustomer(), store.getTargetDescription()));
        s.line("톤앤매너", join(store.getToneManner(), store.getToneDescription()));
        s.line("브랜드 색상", store.getBrandColor());
        s.line("지역", region(store.getAddress()));
    }

    /** 주소는 시·구(앞 두 단어)까지만 */
    static String region(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String[] words = address.trim().split("\\s+");
        return words.length <= 2 ? address.trim() : words[0] + " " + words[1];
    }

    private static String menuLine(Product p) {
        String line = p.getProductName() + (p.getPrice() > 0 ? String.format(" (%,d원)", p.getPrice()) : "");
        return p.getDescription() == null || p.getDescription().isBlank() ? line : line + " - " + p.getDescription().trim();
    }

    /** 최근 분석의 결론(Good/Bad 비교) 또는 개선할 점 제목(초기 분석). 분석이 없으면 null */
    private String latestInsightTip() {
        List<InsightReport> history = insights.findAll(data.store(), data.campaigns());
        if (history.isEmpty() || history.get(0).getResult() == null) {
            return null;
        }
        AiService.Insights r = history.get(0).getResult();
        if (r.conclusion() != null && r.conclusion().text() != null && !r.conclusion().text().isBlank()) {
            return r.conclusion().text();
        }
        List<String> titles = r.improvements() == null ? List.of() : r.improvements().stream().map(AiService.Suggestion::title).toList();
        return titles.isEmpty() ? null : String.join(" / ", titles);
    }

    private static String join(String main, String detail) {
        boolean m = main != null && !main.isBlank(), d = detail != null && !detail.isBlank();
        return m && d ? main.trim() + " (" + detail.trim() + ")" : m ? main.trim() : d ? detail.trim() : null;
    }

    /** "[제목]" + "항목: 값" 줄. 빈 값은 빼고 '정보 없음'에 모은다. */
    static final class Section {
        private final StringBuilder sb = new StringBuilder();
        private final List<String> missing = new ArrayList<>();

        void title(String title) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append('[').append(title).append("]\n");
        }

        void line(String label, String value) {
            if (value == null || value.isBlank()) {
                missing.add(label);
                return;
            }
            sb.append("- ").append(label).append(": ").append(value.trim()).append('\n');
        }

        void list(String label, List<String> values) {
            if (values.isEmpty()) {
                missing.add(label);
                return;
            }
            sb.append("- ").append(label).append(":\n");
            values.forEach(v -> sb.append("  - ").append(v).append('\n'));
        }

        @Override
        public String toString() {
            return missing.isEmpty() ? sb.toString().trim()
                    : sb + "\n[정보 없음] " + String.join(", ", missing) + " (없는 정보는 지어내지 말고 있는 정보만 근거로 쓰세요)";
        }
    }
}
