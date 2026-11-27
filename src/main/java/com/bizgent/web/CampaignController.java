package com.bizgent.web;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.util.UriComponentsBuilder;

import com.bizgent.domain.Campaign;
import com.bizgent.service.CampaignService;
import com.bizgent.service.SalesAnalysisService;
import com.bizgent.service.StoreService;

import lombok.RequiredArgsConstructor;

/** 캠페인 보관함 (SCR-U-009, F13) */
@Controller
@RequiredArgsConstructor
public class CampaignController {

    private final CampaignService campaignService;
    private final StoreService storeService;
    private final SalesAnalysisService salesAnalysisService;

    @GetMapping("/campaigns")
    public String list(@RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "all") String status,
            @RequestParam(defaultValue = "newest") String sort, @RequestParam(defaultValue = "grid") String view,
            @RequestParam(required = false) Long campaign, Model model) {
        model.addAttribute("campaigns", campaignService.search(q, status, sort));
        model.addAttribute("noCampaignYet", campaignService.findAll().isEmpty());
        model.addAttribute("q", q);
        model.addAttribute("status", status);
        model.addAttribute("sort", sort);
        model.addAttribute("view", view);
        model.addAttribute("stepCount", Campaign.STEPS.size());
        if (campaign != null) {
            Campaign opened = campaignService.find(campaign);
            model.addAttribute("opened", opened);
            model.addAttribute("openedMenus", String.join(" · ",
                    opened.getProductIds().stream().map(storeService.get()::productName).filter(n -> !n.isEmpty()).toList()));
            // 자세히 보기의 '게시 후 성과': 성과분석·개선 방향과 같은 계산 (게시 전 7일 / 게시 후 7일 대상 메뉴 매출)
            model.addAttribute("openedResult", opened.isPublished() ? salesAnalysisService.campaignResult(opened) : null);
        }
        return "campaigns";
    }

    /** 작성 중인 캠페인을 마지막 단계부터 이어서 만든다. */
    @PostMapping("/campaigns/{id}/resume")
    public String resume(@PathVariable Long id) {
        Campaign campaign = campaignService.resume(id);
        return "redirect:/campaigns/new/" + campaign.getContinueStep();
    }

    /** 즉시 영구 삭제 (휴지통 없음). AI 개선 방향 분석에 쓰인 캠페인은 지난 분석 기록을 지키려고 지우지 않는다. */
    @PostMapping("/campaigns/{id}/delete")
    public String delete(@PathVariable Long id, @RequestParam(defaultValue = "") String q,
            @RequestParam(defaultValue = "all") String status, @RequestParam(defaultValue = "newest") String sort,
            @RequestParam(defaultValue = "grid") String view, RedirectAttributes redirect) {
        boolean deleted = campaignService.delete(id);
        redirect.addFlashAttribute("toast",
                deleted ? "캠페인을 삭제했어요" : "AI 개선 방향 분석에 쓰인 캠페인이라 삭제할 수 없어요");
        return "redirect:" + UriComponentsBuilder.fromPath("/campaigns").queryParam("q", q).queryParam("status", status)
                .queryParam("sort", sort).queryParam("view", view).encode().build().toUriString();
    }
}
