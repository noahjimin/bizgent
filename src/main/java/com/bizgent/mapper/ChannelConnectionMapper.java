package com.bizgent.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.bizgent.domain.ChannelConnection;

/** 채널 연결: CHANNEL_CONNECTION */
@Mapper
public interface ChannelConnectionMapper {

    /** 매장의 그 채널 CONNECTED 행 (없으면 null) */
    ChannelConnection findConnected(@Param("storeId") Long storeId, @Param("channelCode") String channelCode);

    void insert(ChannelConnection connection);

    /** CONNECTED → DISCONNECTED. 바뀐 행 수 */
    int disconnect(@Param("storeId") Long storeId, @Param("channelCode") String channelCode);

    /** 시연 데이터 초기화: 매장을 지우기 전에 (FK) */
    void deleteByStore(Long storeId);
}
