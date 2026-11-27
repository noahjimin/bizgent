package com.bizgent.domain;

import java.time.LocalDateTime;
import java.util.List;

import com.bizgent.service.ai.AiService.Insights;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * AI 개선 방향 분석 기록 (INSIGHT + INSIGHT_ITEM, INSIGHT_DIFF, INSIGHT_CAMPAIGN).
 * baseUploadId: 분석할 때 마지막 매출 업로드. 그 뒤로 새 업로드가 없으면 저장된 분석을 그대로 보여 준다.
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class InsightReport {

    private Long reportId;
    private LocalDateTime createdAt;
    private Long baseUploadId;
    private Insights result;
    /** 분석에 쓴 비교 후보 수 (INSIGHT.CANDIDATE_COUNT) */
    private int candidateCount;
    /** 비교 후보 (INSIGHT_CAMPAIGN, 증가율 높은 순). role: Good / Bad / 후보 */
    private List<Candidate> candidates;

    public record Candidate(Long campaignId, String title, Integer salesChange, String role) {
    }

    /** Good·Bad 비교까지 더 필요한 후보 수 */
    public int getMoreNeeded() {
        return Math.max(0, COMPARE_MIN - candidateCount);
    }

    /** Good·Bad 비교에 필요한 후보 수 (InsightService.COMPARE_MIN과 같은 값) */
    public static final int COMPARE_MIN = 4;

    public String getTypeLabel() {
        return result != null && "enough".equals(result.view()) ? "Good·Bad 비교" : "초기 분석";
    }

    public String getTargetLabel() {
        if (result == null || result.targets().isEmpty()) {
            return "분석한 캠페인 없음";
        }
        return String.join(" vs ", result.targets().stream().map(t -> t.title()).toList());
    }
}
