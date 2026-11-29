package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.ImageSetting;
import com.bizgent.domain.Member;
import com.bizgent.domain.Product;
import com.bizgent.domain.Store;
import com.bizgent.mapper.NotificationMapper;

/** 3-2단계: 이미지 목적은 1단계 목표, 주인공 상품은 대상 메뉴 안에서만 */
class WizardImageSettingTest {

    private final RequestData data = mock(RequestData.class);
    private final CampaignRepository repository = mock(CampaignRepository.class);
    private final WizardService service = new WizardService(mock(UserSession.class), data, repository,
            mock(StoreService.class), mock(NotificationMapper.class), mock(NotificationService.class));

    @Test
    void 저장된_상품이_지금_대상_메뉴에_없으면_첫_대상_메뉴로_맞추고_목적은_1단계_목표() {
        when(data.store()).thenReturn(store());
        Campaign draft = draft(List.of(2L, 3L));
        draft.getImage().setPurpose("신메뉴 홍보");
        draft.getImage().setProduct("아메리카노"); // 예전에 고른 메뉴 (지금 대상 메뉴가 아님)

        ImageSetting s = service.imageDefaults(draft);
        assertEquals("가을 시즌 메뉴 알리기", s.getPurpose());
        assertEquals("크루아상", s.getProduct());
    }

    @Test
    void 저장할_때도_대상_메뉴_밖의_상품과_화면의_목적은_받지_않는다() {
        when(data.store()).thenReturn(store());
        Member m = new Member();
        when(data.member()).thenReturn(m);
        Campaign draft = draft(List.of(2L, 3L));

        service.saveImage(draft, "아무 목적", "아메리카노", "사진 느낌", "따뜻한", true, List.of(), null, "");
        assertEquals("가을 시즌 메뉴 알리기", draft.getImage().getPurpose());
        assertEquals("크루아상", draft.getImage().getProduct());

        service.saveImage(draft, "아무 목적", "케이크", "사진 느낌", "따뜻한", true, List.of(), null, "");
        assertEquals("케이크", draft.getImage().getProduct(), "대상 메뉴 안의 값은 그대로");
    }

    private static Campaign draft(List<Long> productIds) {
        Campaign c = new Campaign();
        c.setGoal("가을 시즌 메뉴 알리기");
        c.setProductIds(new ArrayList<>(productIds));
        return c;
    }

    private static Store store() {
        Store s = new Store();
        s.setProducts(List.of(product(1L, "아메리카노"), product(2L, "크루아상"), product(3L, "케이크")));
        return s;
    }

    private static Product product(long id, String name) {
        Product p = new Product();
        p.setProductId(id);
        p.setProductName(name);
        return p;
    }
}
