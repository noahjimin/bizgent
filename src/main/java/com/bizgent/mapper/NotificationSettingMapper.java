package com.bizgent.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** 알림 유형별 켜기/끄기: NOTIFICATION_SETTING (행이 없으면 켜진 것) */
@Mapper
public interface NotificationSettingMapper {

    /** 꺼 둔(ENABLED_YN='N') 알림 유형 */
    List<String> findDisabledTypes(Long memberId);

    /** 있으면 고치고 없으면 넣는다 */
    void save(@Param("memberId") Long memberId, @Param("type") String type, @Param("enabledYn") String enabledYn);

    /** 시연 데이터 초기화에서만 쓴다 */
    void deleteByMember(Long memberId);
}
