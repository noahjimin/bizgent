package com.bizgent.domain;

import java.time.LocalDateTime;

import lombok.Getter;
import lombok.Setter;

/** 채널 연결 (CHANNEL_CONNECTION). 지금은 인스타그램 '시연용 연결'(CONNECT_METHOD='DEMO')만 있다. */
@Getter
@Setter
public class ChannelConnection {

    private Long connectionId;
    private Long storeId;
    private String channelCode;
    /** @ 없이 저장한다. 화면에는 "@" + accountName */
    private String accountName;
    /** CONNECTED / DISCONNECTED */
    private String connectStatus;
    /** DEMO / API */
    private String connectMethod;
    private LocalDateTime connectedAt;
    private LocalDateTime disconnectedAt;
}
