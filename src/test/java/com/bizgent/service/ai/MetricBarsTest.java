package com.bizgent.service.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.bizgent.service.ai.AiService.CampaignComparison;
import com.bizgent.service.ai.AiService.MetricBar;

/** 지표 카드의 차이 문구: 증가율은 %p, 나머지는 % · 배수 */
class MetricBarsTest {

    @Test
    void 지표마다_따로_비교한다() {
        CampaignComparison g = new CampaignComparison(1L, "G", "-", "-", 88, 100, 188, 520, 46, 31, 132, 5200, "");
        CampaignComparison b = new CampaignComparison(2L, "B", "-", "-", 1, 100, 101, 190, 15, 7, 32, 1900, "");
        List<MetricBar> bars = AiService.metricBars(g, b);

        assertEquals("Good이 87%p 높음", bars.get(0).diffText());
        assertEquals(100, bars.get(0).goodPct());
        assertEquals("Good이 86% 높음 · 1.9배", bars.get(1).diffText());
        assertEquals("Good이 174% 높음 · 2.7배", bars.get(2).diffText());
    }
}
