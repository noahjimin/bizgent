package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.Member;
import com.bizgent.domain.PricePlan;
import com.bizgent.domain.Store;
import com.bizgent.mapper.CampaignMapper;
import com.bizgent.mapper.InsightMapper;
import com.bizgent.mapper.MemberMapper;

class CampaignResumeTest {

    private static final String THIS_MONTH = java.time.LocalDate.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMM"));

    @Test
    void startDoesNotChargeChargeUsageChargesOnceResumeDoesNotCharge() {
        UserSession session = new UserSession();
        RequestData data = mock(RequestData.class);
        CampaignRepository repository = mock(CampaignRepository.class);
        CampaignMapper campaigns = mock(CampaignMapper.class);
        MemberMapper members = mock(MemberMapper.class);
        Member member = member(0, 4);
        Store store = new Store();
        store.setStoreId(10L);
        when(data.member()).thenReturn(member);
        when(data.store()).thenReturn(store);
        AtomicLong ids = new AtomicLong(100);
        doAnswer(inv -> {
            inv.<Campaign>getArgument(0).setCampaignId(ids.incrementAndGet());
            return null;
        }).when(repository).insert(any(), eq(10L));
        CampaignService service = new CampaignService(session, data, repository, campaigns, members,
                mock(InsightMapper.class), mock(NotificationService.class));

        Campaign first = service.start(null);
        verify(members, never()).addUsage(any(), any());
        assertNull(first.getUsageMonth(), "시작 때는 차감하지 않는다");
        assertEquals(first.getCampaignId(), session.getActiveDraftId());

        assertTrue(service.chargeUsage(first));
        assertTrue(service.chargeUsage(first), "이미 차감한 캠페인은 다시 차감하지 않는다");
        verify(members, times(1)).addUsage(1L, THIS_MONTH);
        verify(campaigns).updateUsageMonth(first.getCampaignId(), THIS_MONTH);
        assertEquals(THIS_MONTH, first.getUsageMonth(), "차감한 달을 캠페인에 남긴다 (CAMPAIGN.USAGE_MONTH)");

        first.setCurrentStep("3-1");
        when(data.campaigns()).thenReturn(List.of(first));
        Campaign resumed = service.resume(first.getCampaignId());
        verify(members, times(1)).addUsage(any(), any());
        assertEquals("3-1", resumed.getContinueStep(), "마지막으로 보던 단계로 돌아온다");
    }

    @Test
    void chargeUsageRefusesWhenLimitFilledInTheMeantime() {
        RequestData data = mock(RequestData.class);
        when(data.member()).thenReturn(member(4, 4));
        MemberMapper members = mock(MemberMapper.class);
        CampaignService service = new CampaignService(new UserSession(), data, mock(CampaignRepository.class),
                mock(CampaignMapper.class), members, mock(InsightMapper.class), mock(NotificationService.class));
        Campaign c = new Campaign();
        c.setCampaignId(7L);
        assertFalse(service.chargeUsage(c));
        verify(members, never()).addUsage(any(), any());
        assertNull(c.getUsageMonth());
    }

    @Test
    void startRemovesUnchargedLeftoversAndListsHideThem() {
        RequestData data = mock(RequestData.class);
        Store store = new Store();
        store.setStoreId(10L);
        when(data.store()).thenReturn(store);
        when(data.member()).thenReturn(member(1, 4));
        Campaign charged = new Campaign();
        charged.setCampaignId(1L);
        charged.setUsageMonth(THIS_MONTH);
        Campaign leftover = new Campaign();
        leftover.setCampaignId(2L);
        when(data.campaigns()).thenReturn(List.of(charged, leftover));
        CampaignMapper campaigns = mock(CampaignMapper.class);
        CampaignService service = new CampaignService(new UserSession(), data, mock(CampaignRepository.class),
                campaigns, mock(MemberMapper.class), mock(InsightMapper.class), mock(NotificationService.class));

        assertEquals(List.of(charged), service.findAll(), "1단계를 마치지 않은 캠페인은 목록에 보이지 않는다");
        assertEquals(List.of(charged), service.search("", "all", ""));

        service.start(null);
        verify(campaigns).deleteCampaign(10L, 2L);
        verify(campaigns, never()).deleteCampaign(10L, 1L);
    }

    @Test
    void startReturnsNullWhenMonthlyLimitReached() {
        RequestData data = mock(RequestData.class);
        when(data.member()).thenReturn(member(4, 4));
        MemberMapper members = mock(MemberMapper.class);
        CampaignService service = new CampaignService(new UserSession(), data, mock(CampaignRepository.class),
                mock(CampaignMapper.class), members, mock(InsightMapper.class), mock(NotificationService.class));
        assertNull(service.start(null));
        verify(members, never()).addUsage(any(), any());
    }

    @Test
    void usageLimitNotificationOnlyWhenThisChargeReachesLimit() {
        RequestData data = mock(RequestData.class);
        NotificationService notifications = mock(NotificationService.class);
        CampaignService service = new CampaignService(new UserSession(), data, mock(CampaignRepository.class),
                mock(CampaignMapper.class), mock(MemberMapper.class), mock(InsightMapper.class), notifications);

        when(data.member()).thenReturn(member(2, 4));
        service.chargeUsage(new Campaign());
        verify(notifications, never()).create(any(), eq(NotificationService.TYPE_USAGE_LIMIT), anyString(), any());

        when(data.member()).thenReturn(member(3, 4)); // 4번째 차감 → 한도 도달
        service.chargeUsage(new Campaign());
        verify(notifications).create(any(), eq(NotificationService.TYPE_USAGE_LIMIT), anyString(), any());
    }

    @Test
    void continueStepFallsBackToDataWhenNoStepRecorded() {
        Campaign campaign = new Campaign();
        assertEquals("1", campaign.getContinueStep());
    }

    private static Member member(int used, int limit) {
        PricePlan plan = new PricePlan();
        plan.setMonthlyCampaignLimit(limit);
        Member m = new Member();
        m.setMemberId(1L);
        m.setPricePlan(plan);
        m.setCampaignsUsedThisMonth(used);
        return m;
    }
}
