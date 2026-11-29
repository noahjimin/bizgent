package com.bizgent.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.Product;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;

import lombok.RequiredArgsConstructor;

/** 매출 성과 분석 (F09). 프로토타입 store/sales.ts 이식 */
@Service
@RequiredArgsConstructor
public class SalesAnalysisService {

    public static final Map<String, String> PERIOD_LABELS = Map.of("7", "최근 기록된 7일", "30", "최근 기록된 30일", "all", "전체 기간",
            "custom", "직접 선택");
    /** 직접 선택 기간의 최대 길이 */
    public static final int MAX_CUSTOM_DAYS = 366;

    private final RequestData data;

    public record Range(LocalDate start, LocalDate end) {

        public boolean contains(LocalDate d) {
            return !d.isBefore(start) && !d.isAfter(end);
        }

        public long days() {
            return ChronoUnit.DAYS.between(start, end) + 1;
        }
    }

    /**
     * compareLabel: 증감 배지가 무엇과 비교한 값인지 (예: "직전 30일 대비").
     * linked: 캠페인 기간 대상 메뉴 매출 = 선택 기간과 게시 후 7일이 겹치는 캠페인들의 게시 후 7일 대상 메뉴 매출 합계,
     * linkedChange: 같은 캠페인들의 게시 전 7일 대상 메뉴 매출 합계 대비 증감(%)
     */
    /** count: 판매 수량 합계(객단가 계산용), publishedCampaigns: 조회 기간에 게시한 캠페인 수 (채널·시안 수와 무관하게 캠페인당 1) */
    public record Summary(long revenue, Integer revenueChange, String compareLabel, long count, long avg, long linked,
            Integer linkedChange, long publishedCampaigns) {
    }

    /** amount: 그날 매출 기록이 없으면 null (0원으로 보지 않는다) */
    public record DailyPoint(String key, String label, Long amount) {
    }

    /** 간트 막대: x1·x2는 선택 기간 안으로 자른 위치, start·end는 실제 게시 후 7일, result·change는 CampaignRow 값 */
    public record Band(Long campaignId, String title, String x1, String x2, String start, String end, String result,
            Integer change) {

        /** 막대 읽어 주기용 "9월 11일 ~ 9월 17일" (속성 처리기 안에서는 @fmt를 쓸 수 없다) */
        public String periodLabel() {
            LocalDate s = LocalDate.parse(start), e = LocalDate.parse(end);
            return s.getMonthValue() + "월 " + s.getDayOfMonth() + "일 ~ " + e.getMonthValue() + "월 " + e.getDayOfMonth() + "일";
        }
    }

    /** status: 인기 / 보통 / 느리게 팔림, campaignCount: 조회 기간에 게시된 캠페인 중 이 메뉴를 대상으로 한 캠페인 수 */
    public record MenuRow(Product product, long quantity, long amount, int share, Integer change, String status,
            long campaignCount) {
    }

    /** 캠페인 성과 상세의 막대 그래프 데이터 (게시 전 7일 / 게시 후 7일 일별 대상 메뉴 매출) */
    public record CompareChart(Long campaignId, long before, long after, List<Long> beforeDaily, List<Long> afterDaily,
            List<String> beforeDates, List<String> afterDates) {
    }

    /**
     * 캠페인별 성과. before·after는 게시 전 7일 / 게시 후 7일(게시일 포함) 대상 메뉴 매출, result: 좋음 / 보통 / 아쉬움.
     * 캠페인 기간은 게시 후 7일이고, quantity·storeRevenue·share는 그 기간 기준이다.
     */
    public record CampaignRow(Campaign campaign, String menuNames, String channels, LocalDate periodEnd, long before,
            long after, Integer change, String result, long quantity, long storeRevenue, int share,
            CompareChart chart) {
    }

    public record WeekdayRow(String label, long quantity, long amount, int share, long dailyAvg, boolean top) {
    }

    /** campaignRows: 선택 기간에 게시한 캠페인, campaignDetails: 게시한 모든 캠페인 (성과 상세 팝업용) */
    /** lastSaleDate: 마지막 매출 기록일(기간 계산 기준), recordedDays: 선택 기간 중 매출 기록이 있는 날 수 */
    public record View(LocalDate lastSaleDate, int recordedDays, Range range, Summary summary, List<DailyPoint> series, List<Band> bands,
            List<MenuRow> menuRows, List<CampaignRow> campaignRows, List<CampaignRow> campaignDetails,
            List<WeekdayRow> weekdayRows) {

        /** 상품별 '판매량 순' 보기 */
        public List<MenuRow> menuRowsByQuantity() {
            return menuRows.stream().sorted(Comparator.comparingLong(MenuRow::quantity).reversed()).toList();
        }
    }

    /**
     * @param period 7 / 30 / all / custom
     * @param custom period가 custom일 때의 기간 (검증된 값)
     * @return 매출 데이터가 없으면 null
     */
    public View analyze(String period, Range custom) {
        List<Sale> sales = data.sales();
        if (sales.isEmpty()) {
            return null;
        }
        LocalDate first = sales.stream().map(Sale::getSaleDate).min(Comparator.naturalOrder()).orElseThrow();
        LocalDate last = sales.stream().map(Sale::getSaleDate).max(Comparator.naturalOrder()).orElseThrow();

        // 기간은 마지막 매출일 기준으로 잡아 시연 데이터가 항상 꽉 찬 화면이 되게 한다.
        Range current;
        Range previous = null;
        String compareLabel = null;
        if ("custom".equals(period)) {
            current = custom;
            LocalDate prevEnd = custom.start().minusDays(1);
            if (!prevEnd.isBefore(first)) {
                previous = new Range(custom.start().minusDays(custom.days()), prevEnd);
            }
            compareLabel = "직전 같은 기간(" + custom.days() + "일) 대비";
        } else if ("all".equals(period)) {
            current = new Range(first, last);
        } else {
            int days = "7".equals(period) ? 7 : 30;
            LocalDate start = last.minusDays(days - 1);
            current = new Range(start.isBefore(first) ? first : start, last);
            LocalDate prevEnd = start.minusDays(1);
            if (!prevEnd.isBefore(first)) {
                LocalDate prevStart = start.minusDays(days);
                previous = new Range(prevStart.isBefore(first) ? first : prevStart, prevEnd);
            }
            compareLabel = "직전 " + days + "일 대비";
        }

        List<Campaign> published = data.campaigns().stream()
                .filter(c -> c.isPublished() && c.getPublishedAt() != null)
                .toList();
        Range cur = current;
        List<Campaign> inPeriod = published.stream().filter(c -> {
            LocalDate p = c.getPublishedAt().toLocalDate();
            return !p.isBefore(cur.start().minusDays(1)) && !p.isAfter(cur.end().plusDays(1));
        }).toList();

        List<CampaignRow> details = campaignRows(data.store(), sales, published);
        List<CampaignRow> rows = details.stream().filter(r -> inPeriod.contains(r.campaign())).toList();
        // 게시 후 7일이 선택 기간과 겹치는 캠페인: 간트 막대와 '캠페인 기간 대상 메뉴 매출' 카드가 같은 목록을 쓴다.
        List<CampaignRow> overlapping = details.stream().filter(r -> {
            LocalDate p = r.campaign().getPublishedAt().toLocalDate();
            return !r.periodEnd().isBefore(cur.start()) && !p.isAfter(cur.end());
        }).toList();
        int recordedDays = (int) in(sales, current).stream().map(Sale::getSaleDate).distinct().count();
        // 조회 기간 안에 게시한 캠페인 (게시일 기준, 캠페인 ID로 한 번씩)
        List<Campaign> postedInRange = published.stream()
                .filter(c -> !c.getPublishedAt().toLocalDate().isBefore(cur.start()) && !c.getPublishedAt().toLocalDate().isAfter(cur.end()))
                .filter(distinctBy(Campaign::getCampaignId))
                .toList();
        return new View(last, recordedDays, current, summary(sales, overlapping, current, previous, compareLabel, postedInRange.size()),
                dailySeries(sales, current), bands(overlapping, current), menuRows(sales, current, previous, postedInRange), rows,
                details, weekdayRows(sales, current));
    }

    private Summary summary(List<Sale> sales, List<CampaignRow> campaigns, Range current, Range previous,
            String compareLabel, long publishedCampaigns) {
        List<Sale> cur = in(sales, current);
        long revenue = sum(cur, Sale::getAmount);
        long count = sum(cur, Sale::getQuantity);
        long linked = campaigns.stream().mapToLong(CampaignRow::after).sum();
        long linkedBefore = campaigns.stream().mapToLong(CampaignRow::before).sum();
        Integer change = previous == null ? null : pct(revenue, sum(in(sales, previous), Sale::getAmount));
        return new Summary(revenue, change, compareLabel, count, count == 0 ? 0 : Math.round((double) revenue / count), linked,
                pct(linked, linkedBefore), publishedCampaigns);
    }

    private List<DailyPoint> dailySeries(List<Sale> sales, Range r) {
        Map<LocalDate, Long> byDay = in(sales, r).stream()
                .collect(Collectors.groupingBy(Sale::getSaleDate, Collectors.summingLong(Sale::getAmount)));
        List<DailyPoint> out = new ArrayList<>();
        for (LocalDate d = r.start(); !d.isAfter(r.end()); d = d.plusDays(1)) {
            out.add(new DailyPoint(d.toString(), d.getMonthValue() + "월 " + d.getDayOfMonth() + "일", byDay.get(d)));
        }
        return out;
    }

    /** 그래프 아래 간트에 표시할 캠페인 진행 기간 (게시일부터 7일, 선택 기간과 겹치는 캠페인) */
    private static List<Band> bands(List<CampaignRow> campaigns, Range r) {
        return campaigns.stream().map(row -> {
            LocalDate start = row.campaign().getPublishedAt().toLocalDate();
            LocalDate end = row.periodEnd();
            return new Band(row.campaign().getCampaignId(), row.campaign().getTitle(),
                    (start.isBefore(r.start()) ? r.start() : start).toString(),
                    (end.isAfter(r.end()) ? r.end() : end).toString(), start.toString(), end.toString(), row.result(),
                    row.change());
        }).sorted(Comparator.comparing(Band::start)).toList();
    }

    private static <T> java.util.function.Predicate<T> distinctBy(java.util.function.Function<T, Object> key) {
        Set<Object> seen = new HashSet<>();
        return t -> seen.add(key.apply(t));
    }

    private List<MenuRow> menuRows(List<Sale> sales, Range current, Range previous, List<Campaign> postedInRange) {
        List<Product> products = data.store().getProducts();
        List<Sale> cur = in(sales, current);
        List<Sale> prev = previous == null ? List.of() : in(sales, previous);
        long total = sum(cur, Sale::getAmount);

        record Base(Product p, long amount, long quantity, Integer change) {
        }
        List<Base> rows = products.stream().map(p -> {
            List<Sale> mine = cur.stream().filter(s -> s.getProductId().equals(p.getProductId())).toList();
            long amount = sum(mine, Sale::getAmount);
            Integer change = previous == null ? null
                    : pct(amount, sum(prev.stream().filter(s -> s.getProductId().equals(p.getProductId())).toList(), Sale::getAmount));
            return new Base(p, amount, sum(mine, Sale::getQuantity), change);
        }).sorted(Comparator.comparingLong(Base::amount).reversed()).toList();

        Set<Long> popular = new HashSet<>();
        rows.stream().limit(rows.size() >= 5 ? 2 : 1).filter(b -> b.amount() > 0).forEach(b -> popular.add(b.p().getProductId()));
        Long lowest = rows.size() > 2 ? rows.get(rows.size() - 1).p().getProductId() : null;

        return rows.stream().map(b -> {
            String status = popular.contains(b.p().getProductId()) ? "인기"
                    : b.p().getProductId().equals(lowest) ? "느리게 팔림" : "보통";
            long campaignCount = postedInRange.stream().filter(c -> c.getProductIds().contains(b.p().getProductId())).count();
            return new MenuRow(b.p(), b.quantity(), b.amount(), total == 0 ? 0 : (int) Math.round(b.amount() * 100.0 / total),
                    b.change(), status, campaignCount);
        }).toList();
    }

    /** 홈 '최근 기록된 7일 매출': 마지막 매출 기록일까지 7일(from~to) 매출과 그 전 7일 대비 증감(%) */
    public record WeekSummary(long amount, Integer change, LocalDate from, LocalDate to) {
    }

    /** 성과분석 '최근 기록된 7일'과 같은 기준. 매출 데이터가 없으면 null */
    public WeekSummary weekSummary() {
        List<Sale> sales = data.sales();
        if (sales.isEmpty()) {
            return null;
        }
        LocalDate last = sales.stream().map(Sale::getSaleDate).max(Comparator.naturalOrder()).orElseThrow();
        Range week = new Range(last.minusDays(6), last);
        Range prev = new Range(last.minusDays(13), last.minusDays(7));
        long amount = sum(in(sales, week), Sale::getAmount);
        return new WeekSummary(amount, pct(amount, sum(in(sales, prev), Sale::getAmount)), week.start(), week.end());
    }

    /** 게시한 캠페인별 대상 메뉴 매출 성과 (최근 게시 순). 개선 방향 분석에서 쓴다. */
    public List<CampaignRow> campaignResults(Store store, List<Campaign> campaigns, List<Sale> sales) {
        return campaignRows(store, sales, campaigns.stream().filter(c -> c.isPublished() && c.getPublishedAt() != null).toList());
    }

    /** 보관함 자세히 보기: 게시한 캠페인 하나의 게시 전후 7일 대상 메뉴 매출. 게시하지 않았으면 null */
    public CampaignRow campaignResult(Campaign campaign) {
        List<CampaignRow> rows = campaignResults(data.store(), List.of(campaign), data.sales());
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static List<CampaignRow> campaignRows(Store store, List<Sale> sales, List<Campaign> campaigns) {
        return campaigns.stream()
                .sorted(Comparator.comparing(Campaign::getPublishedAt).reversed())
                .map(c -> {
                    LocalDate p = c.getPublishedAt().toLocalDate();
                    Range beforeRange = new Range(p.minusDays(7), p.minusDays(1));
                    Range afterRange = new Range(p, p.plusDays(6));
                    List<Sale> mine = sales.stream().filter(s -> c.getProductIds().contains(s.getProductId())).toList();
                    List<Sale> after = in(mine, afterRange);
                    long beforeAmount = sum(in(mine, beforeRange), Sale::getAmount);
                    long afterAmount = sum(after, Sale::getAmount);
                    long storeRevenue = sum(in(sales, afterRange), Sale::getAmount);
                    Integer change = pct(afterAmount, beforeAmount);
                    String result = change == null ? "보통" : change >= 20 ? "좋음" : change >= 5 ? "보통" : "아쉬움";
                    String names = String.join(", ", c.getProductIds().stream().map(store::productName)
                            .filter(n -> !n.isEmpty()).toList());
                    List<String> channels = c.getContent().getChannels();
                    CompareChart chart = new CompareChart(c.getCampaignId(), beforeAmount, afterAmount,
                            dailyAmounts(mine, beforeRange), dailyAmounts(mine, afterRange),
                            dates(beforeRange), dates(afterRange));
                    return new CampaignRow(c, names.isEmpty() ? "-" : names,
                            channels.isEmpty() ? "-" : String.join(", ", channels), afterRange.end(), beforeAmount,
                            afterAmount, change, result, sum(after, Sale::getQuantity), storeRevenue,
                            storeRevenue == 0 ? 0 : (int) Math.round(afterAmount * 100.0 / storeRevenue), chart);
                }).toList();
    }

    private static List<Long> dailyAmounts(List<Sale> sales, Range r) {
        return r.start().datesUntil(r.end().plusDays(1))
                .map(d -> sum(sales.stream().filter(s -> s.getSaleDate().equals(d)).toList(), Sale::getAmount))
                .toList();
    }

    private static List<String> dates(Range r) {
        return r.start().datesUntil(r.end().plusDays(1)).map(LocalDate::toString).toList();
    }

    private List<WeekdayRow> weekdayRows(List<Sale> sales, Range r) {
        List<Sale> cur = in(sales, r);
        long total = sum(cur, Sale::getAmount);
        String[] labels = {"월요일", "화요일", "수요일", "목요일", "금요일", "토요일", "일요일"};
        List<WeekdayRow> rows = new ArrayList<>();
        long max = 0;
        for (DayOfWeek dow : DayOfWeek.values()) {
            List<Sale> mine = cur.stream().filter(s -> s.getSaleDate().getDayOfWeek() == dow).toList();
            long amount = sum(mine, Sale::getAmount);
            long dayCount = mine.stream().map(Sale::getSaleDate).distinct().count();
            rows.add(new WeekdayRow(labels[dow.getValue() - 1], sum(mine, Sale::getQuantity), amount,
                    total == 0 ? 0 : (int) Math.round(amount * 100.0 / total), dayCount == 0 ? 0 : Math.round((double) amount / dayCount), false));
            max = Math.max(max, amount);
        }
        long top = max;
        return rows.stream().map(w -> new WeekdayRow(w.label(), w.quantity(), w.amount(), w.share(), w.dailyAvg(),
                top > 0 && w.amount() == top)).toList();
    }

    private static List<Sale> in(List<Sale> sales, Range r) {
        return sales.stream().filter(s -> r.contains(s.getSaleDate())).toList();
    }

    private static long sum(List<Sale> sales, ToLongFunction<Sale> f) {
        return sales.stream().mapToLong(f).sum();
    }

    private static Integer pct(long cur, long prev) {
        return prev > 0 ? (int) Math.round((cur - prev) * 100.0 / prev) : null;
    }
}
