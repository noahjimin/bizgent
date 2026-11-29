package com.bizgent.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.Map;

import com.bizgent.domain.InsightReport;
import com.bizgent.domain.Plan;
import com.bizgent.service.CodeService;
import com.bizgent.service.CampaignService;
import com.bizgent.service.InsightService;
import com.bizgent.service.MemberService;

import lombok.RequiredArgsConstructor;

/** AI 캠페인 개선 방향 (SCR-U-011, F19) · 구독 관리 (SCR-U-012, F14·F15) */
@Controller
@RequiredArgsConstructor
public class InsightController {

    private final InsightService insightService;
    private final MemberService memberService;
    private final CampaignService campaignService;
    private final CodeService codes;

    /** @param report 지난 분석 기록 ID (없으면 지금 데이터 기준 분석) */
    @GetMapping("/insights")
    public String insights(@RequestParam(required = false) Long report, Model model) {
        InsightService.Current current = insightService.current();
        InsightReport shown = report == null ? null : insightService.find(report);
        if (report != null && shown == null) {
            model.addAttribute("toast", "분석 기록을 찾을 수 없어 최신 분석을 보여드려요.");
        }
        if (shown == null) {
            shown = current.report();
        }
        // DB에서 다시 읽은 객체라 같은 기록인지 ID로 비교한다.
        boolean latest = shown.getReportId().equals(current.report().getReportId());
        model.addAttribute("report", shown);
        model.addAttribute("result", shown.getResult());
        model.addAttribute("latest", latest);
        model.addAttribute("history", insightService.history());
        model.addAttribute("currentId", current.report().getReportId());
        // 새로 분석했을 때만 "분석 중" 화면을 잠깐 보여 준다.
        model.addAttribute("analyzing", latest && current.created());
        return "insights";
    }

    @GetMapping("/subscription")
    public String subscription(@RequestParam(required = false) Long resume, @RequestParam(required = false) String plan,
            Model model) {
        // 랜딩 "Pro로 시작하기"로 왔을 때: 결제 팝업은 열지 않고 Pro 카드만 강조한다.
        model.addAttribute("highlightPro", "pro".equals(plan));
        // 캠페인 생성 중 '요금제 보기'로 왔으면 작성하던 캠페인으로 돌아가는 버튼을 보여 준다.
        model.addAttribute("resumeCampaign", resume == null ? null : campaignService.findAll().stream()
                .filter(c -> c.getCampaignId().equals(resume) && !c.isPublished()).findFirst().orElse(null));
        return "subscription";
    }

    /**
     * 구독하기 (SCR-U-010 ⑤): 요금제 화면의 모의 결제 팝업이 JSON으로 부른다. 실제 결제는 하지 않고 SUBSCRIPTION만 바꾼다.
     * nextBillingDate는 화면 표시용(오늘부터 한 달 뒤)이며 저장하지 않는다.
     */
    @PostMapping("/subscription")
    @ResponseBody
    public Map<String, Object> subscribe() {
        memberService.subscribe();
        LocalDate next = LocalDate.now().plusMonths(1);
        return Map.of("campaignLimit", codes.pricePlan(Plan.PRO).getMonthlyCampaignLimit(),
                "nextBillingDate", next.getYear() + "년 " + next.getMonthValue() + "월 " + next.getDayOfMonth() + "일");
    }

    /** 결제 관리의 'Free 플랜으로 바꾸기': ACTIVE 구독을 해지한다. 이번 달 사용 횟수(MONTHLY_USAGE)는 그대로 둔다. */
    @PostMapping("/subscription/free")
    public String switchToFree(RedirectAttributes redirect) {
        memberService.cancelSubscription();
        redirect.addFlashAttribute("toast", "Free 플랜으로 바뀌었어요");
        return "redirect:/subscription#billing";
    }
}
