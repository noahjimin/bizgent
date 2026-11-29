package com.bizgent.web;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.bizgent.domain.ChannelConnection;
import com.bizgent.service.ChannelService;

import lombok.RequiredArgsConstructor;

/** 사이드바 '채널 연결' 팝업의 인스타그램 시연용 연결·해제 */
@RestController
@RequiredArgsConstructor
public class ChannelController {

    private final ChannelService channelService;
    private final Fmt fmt;

    @PostMapping("/api/channels/instagram/connect")
    public Map<String, String> connect(@RequestBody Map<String, String> body) {
        ChannelConnection c = channelService.connectInstagram(body.get("accountName"));
        return Map.of("accountName", c.getAccountName(), "connectedDate", fmt.dotDate(c.getConnectedAt()));
    }

    @PostMapping("/api/channels/instagram/disconnect")
    public Map<String, Boolean> disconnect() {
        channelService.disconnectInstagram();
        return Map.of("ok", true);
    }

    /** 계정명 형식 오류(400)·이미 연결(409): 안내 문구를 {message}로 */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
    }
}
