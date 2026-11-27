package com.bizgent.service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.bizgent.domain.Campaign;
import com.bizgent.domain.Notification;
import com.bizgent.mapper.NotificationMapper;
import com.bizgent.mapper.NotificationSettingMapper;

import lombok.RequiredArgsConstructor;

/**
 * 앱 안 알림 (F18): NOTIFICATION. 사이드바·상단바 알림 목록에 보여준다.
 * 알림은 모두 create()로 만들고, 회원이 알림 설정(NOTIFICATION_SETTING)에서 끈 유형은 만들지 않는다.
 */
@Service
@RequiredArgsConstructor
public class NotificationService {

    /** 게시 7일 뒤 캠페인 성과·매출 입력 알림 */
    public static final String TYPE_CAMPAIGN_RESULT = "CAMPAIGN_RESULT";
    /** 이번 달 캠페인 이용 횟수를 다 썼을 때 */
    public static final String TYPE_USAGE_LIMIT = "USAGE_LIMIT";
    /** 새 매출 업로드로 AI 개선 방향을 다시 볼 수 있을 때 */
    public static final String TYPE_NEW_INSIGHT = "NEW_INSIGHT";

    /** 알림 설정 팝업에 보이는 순서 */
    public static final List<Setting> SETTING_TYPES = List.of(
            new Setting(TYPE_CAMPAIGN_RESULT, "성과 입력 알림", "게시하고 7일 뒤에 캠페인 성과와 매출을 입력하라고 알려 드려요", true),
            new Setting(TYPE_USAGE_LIMIT, "이용 횟수 알림", "이번 달 캠페인 이용 횟수를 모두 쓰면 알려 드려요", true),
            new Setting(TYPE_NEW_INSIGHT, "개선 방향 알림", "새 매출 데이터로 AI 개선 방향을 다시 볼 수 있으면 알려 드려요", true));
    private static final Set<String> TYPES = Set.of(TYPE_CAMPAIGN_RESULT, TYPE_USAGE_LIMIT, TYPE_NEW_INSIGHT);

    private static final DateTimeFormatter DUE_DATE = DateTimeFormatter.ofPattern("MM.dd");

    private final RequestData data;
    private final NotificationMapper notificationMapper;
    private final NotificationSettingMapper settingMapper;

    /** 알림 목록 한 줄. due: 알림 날짜가 지났는지, href: 누르면 갈 곳 */
    public record Item(Long notificationId, String title, String message, boolean due, String dueLabel,
            boolean read, String href) {
    }

    /** 알림 설정 한 항목 */
    public record Setting(String type, String label, String description, boolean enabled) {
    }

    /**
     * 로그인 회원에게 알림을 만든다. 그 유형을 꺼 두었으면 만들지 않는다.
     *
     * @return 만들었으면 true
     */
    public boolean create(Long campaignId, String type, String message, LocalDateTime dueAt) {
        Long memberId = data.member().getMemberId();
        if (settingMapper.findDisabledTypes(memberId).contains(type)) {
            return false;
        }
        notificationMapper.insert(memberId, campaignId, type, message, dueAt);
        return true;
    }

    /** 이미 안 읽은 같은 유형 알림이 있는지 (같은 안내를 겹쳐 쌓지 않으려고) */
    public boolean hasUnread(String type) {
        return data.notifications().stream().anyMatch(n -> !n.isRead() && type.equals(n.getType()));
    }

    /** 알림 설정 팝업 값 (행이 없으면 켜짐) */
    public List<Setting> settings() {
        List<String> disabled = settingMapper.findDisabledTypes(data.member().getMemberId());
        return SETTING_TYPES.stream()
                .map(s -> new Setting(s.type(), s.label(), s.description(), !disabled.contains(s.type())))
                .toList();
    }

    public void updateSetting(String type, boolean enabled) {
        if (!TYPES.contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "알 수 없는 알림 유형입니다: " + type);
        }
        settingMapper.save(data.member().getMemberId(), type, enabled ? "Y" : "N");
    }

    /** 때가 된 알림을 위에, 예정 알림은 날짜가 가까운 순으로 */
    public List<Item> findAll() {
        LocalDateTime now = LocalDateTime.now();
        return data.notifications().stream()
                .sorted(Comparator.comparing((Notification n) -> !isDue(n, now))
                        .thenComparing(Notification::getDueAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(n -> toItem(n, now))
                .toList();
    }

    private Item toItem(Notification n, LocalDateTime now) {
        boolean due = isDue(n, now);
        String dueText = n.getDueAt() == null ? "" : n.getDueAt().format(DUE_DATE);
        return switch (n.getType() == null ? TYPE_CAMPAIGN_RESULT : n.getType()) {
            case TYPE_USAGE_LIMIT -> new Item(n.getNotificationId(), "이번 달 이용 횟수", n.getMessage(), due, dueText,
                    n.isRead(), "/subscription");
            case TYPE_NEW_INSIGHT -> new Item(n.getNotificationId(), "AI 캠페인 개선 방향", n.getMessage(), due, dueText,
                    n.isRead(), "/insights");
            default -> new Item(n.getNotificationId(), campaignTitle(n.getCampaignId()), n.getMessage(), due,
                    due ? "지금 입력할 수 있어요" : dueText + " 예정", n.isRead(), "/performance?upload=open");
        };
    }

    /** 종 아이콘의 빨간 점: 때가 됐는데 아직 읽지 않은 알림이 있을 때만 */
    public boolean hasUnreadDue() {
        LocalDateTime now = LocalDateTime.now();
        return data.notifications().stream().anyMatch(n -> !n.isRead() && isDue(n, now));
    }

    public void markRead(Long notificationId) {
        if (notificationMapper.markRead(data.member().getMemberId(), notificationId) == 0) {
            throw new NotFoundException("알림을 찾을 수 없습니다: " + notificationId);
        }
    }

    private static boolean isDue(Notification n, LocalDateTime now) {
        return n.getDueAt() == null || !n.getDueAt().isAfter(now);
    }

    private String campaignTitle(Long campaignId) {
        return data.campaigns().stream()
                .filter(c -> c.getCampaignId().equals(campaignId))
                .map(Campaign::getTitle)
                .findFirst()
                .orElse("");
    }
}
