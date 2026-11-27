package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import com.bizgent.domain.Member;
import com.bizgent.mapper.NotificationMapper;
import com.bizgent.mapper.NotificationSettingMapper;

class NotificationServiceTest {

    private final RequestData data = mock(RequestData.class);
    private final NotificationMapper notifications = mock(NotificationMapper.class);
    private final NotificationSettingMapper settings = mock(NotificationSettingMapper.class);
    private final NotificationService service = new NotificationService(data, notifications, settings);

    NotificationServiceTest() {
        Member m = new Member();
        m.setMemberId(5L);
        when(data.member()).thenReturn(m);
    }

    @Test
    void createSkipsDisabledTypeAndTreatsMissingRowAsOn() {
        when(settings.findDisabledTypes(5L)).thenReturn(List.of(NotificationService.TYPE_USAGE_LIMIT));

        assertFalse(service.create(1L, NotificationService.TYPE_USAGE_LIMIT, "끔", null));
        verify(notifications, never()).insert(any(), any(), any(), any(), any());

        assertTrue(service.create(null, NotificationService.TYPE_NEW_INSIGHT, "켬(행 없음)", null));
        verify(notifications).insert(5L, null, NotificationService.TYPE_NEW_INSIGHT, "켬(행 없음)", null);
    }

    @Test
    void settingsListAllTypesAndUpdateRejectsUnknownType() {
        when(settings.findDisabledTypes(5L)).thenReturn(List.of(NotificationService.TYPE_CAMPAIGN_RESULT));
        List<NotificationService.Setting> list = service.settings();
        assertEquals(3, list.size());
        assertFalse(list.get(0).enabled());
        assertTrue(list.get(1).enabled());

        service.updateSetting(NotificationService.TYPE_NEW_INSIGHT, false);
        verify(settings).save(5L, NotificationService.TYPE_NEW_INSIGHT, "N");
        assertThrows(ResponseStatusException.class, () -> service.updateSetting("EMAIL", true));
    }
}
