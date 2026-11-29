package com.bizgent.service;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.bizgent.domain.ChannelConnection;
import com.bizgent.mapper.ChannelConnectionMapper;

import lombok.RequiredArgsConstructor;

/**
 * 채널 연결 (사이드바 '채널 연결' 팝업). 실제 SNS API는 연동하지 않고, 인스타그램만 '시연용 연결'로 기록한다.
 * 블로그·카카오톡 채널·당근마켓은 공식 게시 API가 없어 연결 대상이 아니다(직접 게시).
 */
@Service
@RequiredArgsConstructor
public class ChannelService {

    public static final String INSTAGRAM = "INSTAGRAM";
    /** 인스타그램 사용자 이름 규칙: 영문·숫자·마침표·밑줄 30자 이내 */
    private static final Pattern ACCOUNT_NAME = Pattern.compile("[A-Za-z0-9._]{1,30}");

    private final RequestData data;
    private final ChannelConnectionMapper mapper;

    /** 로그인 회원 매장의 인스타그램 연결 (없으면 null) */
    public ChannelConnection instagram() {
        return data.store() == null ? null : mapper.findConnected(data.store().getStoreId(), INSTAGRAM);
    }

    public ChannelConnection connectInstagram(String rawAccountName) {
        String name = rawAccountName == null ? "" : rawAccountName.strip();
        if (name.startsWith("@")) {
            name = name.substring(1);
        }
        if (!ACCOUNT_NAME.matcher(name).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "계정명은 영문·숫자·마침표(.)·밑줄(_)로 30자 이내로 입력해 주세요");
        }
        if (instagram() != null) {
            throw alreadyConnected();
        }
        ChannelConnection c = new ChannelConnection();
        c.setStoreId(data.store().getStoreId());
        c.setChannelCode(INSTAGRAM);
        c.setAccountName(name);
        c.setConnectMethod("DEMO");
        c.setConnectedAt(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS));
        try {
            mapper.insert(c); // 동시에 두 번 눌러도 유니크 인덱스(UK_CHANNEL_CONNECTION_1)가 하나만 남긴다
        } catch (DuplicateKeyException e) {
            throw alreadyConnected();
        }
        return c;
    }

    public void disconnectInstagram() {
        if (data.store() != null) {
            mapper.disconnect(data.store().getStoreId(), INSTAGRAM);
        }
    }

    private static ResponseStatusException alreadyConnected() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "이미 연결된 인스타그램 계정이 있어요");
    }
}
