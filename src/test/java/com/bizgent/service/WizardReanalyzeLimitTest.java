package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;

import com.bizgent.domain.Campaign;
import com.bizgent.mapper.NotificationMapper;

/** Pro 2단계 '다시 분석하기': 캠페인 1개당 REANALYZE_LIMIT(2)회. AI_PLAN의 REANALYZE 행 수로 센다 */
class WizardReanalyzeLimitTest {

    private final CampaignRepository repository = mock(CampaignRepository.class);
    private final WizardService service = new WizardService(mock(UserSession.class), mock(RequestData.class), repository,
            mock(StoreService.class), mock(NotificationMapper.class), mock(NotificationService.class));

    @Test
    void 두_번까지_허용하고_세_번째는_403_안내() {
        Campaign draft = new Campaign();
        draft.setCampaignId(5L);

        when(repository.countReanalyzed(5L)).thenReturn(0);
        assertEquals(2, service.reanalyzeRemaining(draft));
        assertDoesNotThrow(() -> service.checkReanalyze(draft));

        when(repository.countReanalyzed(5L)).thenReturn(1);
        assertEquals(1, service.reanalyzeRemaining(draft));
        assertDoesNotThrow(() -> service.checkReanalyze(draft));

        when(repository.countReanalyzed(5L)).thenReturn(2);
        assertEquals(0, service.reanalyzeRemaining(draft));
        ForbiddenException e = assertThrows(ForbiddenException.class, () -> service.checkReanalyze(draft));
        assertEquals("이 캠페인은 다시 분석을 2회까지 할 수 있어요", e.getMessage());
    }
}
