package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.CampaignStatus;
import com.bizgent.domain.Sale;
import com.bizgent.domain.Store;
import com.bizgent.service.SalesAnalysisService.Range;
import com.bizgent.service.SalesAnalysisService.View;

/** 캠페인 기간 대상 메뉴 매출: 선택 기간과 겹치는 캠페인의 게시 후 7일 전체 합계, 게시 전 7일 합계 대비 증감 */
class SalesAnalysisLinkedTest {

    private final RequestData data = mock(RequestData.class);
    private final SalesAnalysisService service = new SalesAnalysisService(data);

    @Test
    void 기간_경계에_걸친_캠페인도_게시_후_7일_전체로_더하고_게시_전_7일과_비교한다() {
        LocalDate d0 = LocalDate.of(2026, 9, 1);
        List<Sale> sales = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            LocalDate d = d0.plusDays(i);
            // 9/11부터 대상 메뉴(1번)가 하루 2,000원 → 게시 전 7일 1,000원/일
            sales.add(new Sale((long) i, d, 1L, 1, d.isBefore(d0.plusDays(10)) ? 1000 : 2000, "manual"));
        }
        Campaign c = new Campaign();
        c.setCampaignId(7L);
        c.setStatus(CampaignStatus.PUBLISHED);
        c.setPublishedAt(d0.plusDays(10).atTime(9, 0)); // 9/11 게시 → 게시 후 7일 9/11~9/17
        c.setProductIds(List.of(1L));
        Store store = new Store();
        when(data.sales()).thenReturn(sales);
        when(data.campaigns()).thenReturn(List.of(c));
        when(data.store()).thenReturn(store);

        // 9/14~9/30: 게시 후 7일 중 9/14~9/17만 기간 안이지만 7일 전체를 더한다
        View v = service.analyze("custom", new Range(d0.plusDays(13), d0.plusDays(29)));
        assertEquals(14_000, v.summary().linked());
        assertEquals(100, v.summary().linkedChange(), "게시 전 7일 7,000원 대비 +100%");
        assertEquals("좋음", v.bands().get(0).result());
        assertEquals("2026-09-14", v.bands().get(0).x1(), "막대 위치는 기간 안으로 자른다");

        // 게시 후 7일이 끝난 뒤의 기간: 겹치는 캠페인 없음
        View later = service.analyze("custom", new Range(d0.plusDays(20), d0.plusDays(29)));
        assertEquals(0, later.summary().linked());
        assertEquals(null, later.summary().linkedChange());
        assertEquals(0, later.bands().size());
    }

    @Test
    void 기록이_없는_날은_0원이_아니라_빈_값이고_요일_평균에서도_뺀다() {
        LocalDate mon = LocalDate.of(2026, 9, 7); // 월요일
        // 9/7(월) 7,000원, 9/14(월) 기록 없음, 9/20(일)까지 → 최근 기록된 7일은 9/14~9/20, 9/14는 비어 있다
        List<Sale> sales = List.of(
                new Sale(1L, mon, 1L, 1, 7000, "manual"),
                new Sale(2L, mon.plusDays(8), 1L, 1, 3000, "manual"),   // 9/15(화)
                new Sale(3L, mon.plusDays(13), 1L, 1, 5000, "manual")); // 9/20(일)
        when(data.sales()).thenReturn(sales);
        when(data.campaigns()).thenReturn(List.of());
        when(data.store()).thenReturn(new Store());

        View v = service.analyze("7", null);
        assertEquals(LocalDate.of(2026, 9, 20), v.lastSaleDate());
        assertEquals(2, v.recordedDays());
        assertEquals(null, v.series().get(0).amount(), "9/14 기록 없음");
        assertEquals(3000L, v.series().get(1).amount());

        View all = service.analyze("all", null);
        // 월요일은 9/7(7,000원)만 기록이 있다: 9/14를 0원으로 세면 3,500원이 된다
        assertEquals(7000, all.weekdayRows().get(0).dailyAvg());
    }

    @Test
    void 조회_기간에_게시한_캠페인과_메뉴별_대상_캠페인을_캠페인당_한_번씩_센다() {
        LocalDate d0 = LocalDate.of(2026, 9, 1);
        List<Sale> sales = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            sales.add(new Sale((long) i, d0.plusDays(i), 1L, 1, 1000, "manual"));
        }
        com.bizgent.domain.Product p1 = new com.bizgent.domain.Product();
        p1.setProductId(1L);
        p1.setProductName("아메리카노");
        com.bizgent.domain.Product p2 = new com.bizgent.domain.Product();
        p2.setProductId(2L);
        p2.setProductName("크루아상");
        Store store = new Store();
        store.setProducts(List.of(p1, p2));
        when(data.sales()).thenReturn(sales);
        when(data.store()).thenReturn(store);
        when(data.campaigns()).thenReturn(List.of(
                published(1L, d0.plusDays(25), List.of(1L, 2L)), // 9/26: 메뉴 1·2 대상
                published(2L, d0.plusDays(28), List.of(1L)),     // 9/29: 메뉴 1 대상
                published(3L, d0.plusDays(5), List.of(1L))));    // 9/6: 최근 7일 밖

        View week = service.analyze("7", null); // 9/24~9/30
        assertEquals(2, week.summary().publishedCampaigns());
        assertEquals(2, row(week, 1L).campaignCount());
        assertEquals(1, row(week, 2L).campaignCount());
        assertEquals(1000, week.summary().avg(), "객단가는 매출 ÷ 판매 수량 그대로");

        View all = service.analyze("all", null);
        assertEquals(3, all.summary().publishedCampaigns());
        assertEquals(3, row(all, 1L).campaignCount());
    }

    private static Campaign published(long id, LocalDate date, List<Long> products) {
        Campaign c = new Campaign();
        c.setCampaignId(id);
        c.setStatus(CampaignStatus.PUBLISHED);
        c.setPublishedAt(date.atTime(9, 0));
        c.setProductIds(products);
        return c;
    }

    private static SalesAnalysisService.MenuRow row(View v, long productId) {
        return v.menuRows().stream().filter(r -> r.product().getProductId() == productId).findFirst().orElseThrow();
    }
}
