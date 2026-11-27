package com.bizgent.web;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.bizgent.service.NotificationService;

import lombok.RequiredArgsConstructor;

/** 알림 목록 (SCR-U-COM ⑧): 항목을 누르면 읽음 처리. 계정 메뉴의 알림 설정(유형별 켜기/끄기) */
@RestController
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService notificationService;

    @PostMapping("/api/notifications/{id}/read")
    public Map<String, Boolean> read(@PathVariable Long id) {
        notificationService.markRead(id);
        return Map.of("read", true);
    }

    @GetMapping("/api/notifications/settings")
    public List<NotificationService.Setting> settings() {
        return notificationService.settings();
    }

    public record SettingRequest(String type, boolean enabled) {
    }

    @PostMapping("/api/notifications/settings")
    public Map<String, Object> updateSetting(@RequestBody SettingRequest body) {
        notificationService.updateSetting(body.type(), body.enabled());
        return Map.of("type", body.type(), "enabled", body.enabled());
    }
}
