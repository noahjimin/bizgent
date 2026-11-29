package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.bizgent.domain.Product;
import com.bizgent.domain.Store;
import com.bizgent.service.StoreService.RequiredItem;

/** 캠페인 만들기 전 매장 필수 정보: 매장 소개·주요 고객·톤앤매너·판매 중인 메뉴 1개 이상 */
class StoreRequiredInfoTest {

    @Test
    void 가입_직후_매장은_네_항목이_모두_빠졌다() {
        Store s = new Store();
        s.setStoreName("QA 카페");
        s.setCategory("카페·디저트");
        s.setPhone("010-1234-5678"); // 선택 항목은 판정에 쓰지 않는다

        assertEquals(List.of("매장 소개", "주요 고객", "톤앤매너", "메뉴 1개 이상"),
                StoreService.missingRequired(s).stream().map(RequiredItem::label).toList());
        assertEquals("store-description", StoreService.missingRequired(s).get(0).anchor());
    }

    @Test
    void 공백만_있으면_빠진_것으로_보고_모두_채우면_빈_목록() {
        Store s = new Store();
        s.setDescription("  ");
        s.setTargetCustomer("20대");
        s.setToneManner("친근한");
        Product p = new Product();
        p.setProductName("아메리카노");
        s.setProducts(List.of(p));
        assertEquals(List.of("매장 소개"), StoreService.missingRequired(s).stream().map(RequiredItem::label).toList());

        s.setDescription("작은 동네 카페예요");
        assertTrue(StoreService.missingRequired(s).isEmpty());
    }
}
