package com.bizgent.web;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.bizgent.demo.DemoSeed;
import com.bizgent.service.UserSession;
import com.bizgent.domain.Campaign;
import com.bizgent.service.CampaignService;
import com.bizgent.service.CampaignService.CampaignPrefill;
import com.bizgent.service.InsightService;
import com.bizgent.service.MemberService;
import com.bizgent.service.SalesAnalysisService;
import com.bizgent.service.StoreService;
import com.bizgent.service.ai.OpenAiClient;
import com.bizgent.service.ai.OpenAiException;
import com.bizgent.service.ai.OpenAiProperties;

import lombok.RequiredArgsConstructor;

/** 홈 대시보드(F10), 새 캠페인 시작, 계정 관리, 개발 바로가기 */
@Controller
@RequiredArgsConstructor
public class HomeController {

    private final CampaignService campaignService;
    private final MemberService memberService;
    private final UserSession session;
    private final StoreService storeService;
    private final InsightService insightService;
    private final DemoSeed demoSeed;
    private final SalesAnalysisService salesAnalysisService;
    private final OpenAiProperties aiProps;
    private final OpenAiClient openAiClient;

    @GetMapping("/")
    public String home(Model model) {
        List<Campaign> all = campaignService.findAll();
        // 최근 게시 캠페인: 게시 완료만, 최근 게시 순
        model.addAttribute("recent", all.stream().filter(Campaign::isPublished)
                .sorted(Comparator.comparing(Campaign::getPublishedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(10).toList());
        // 빠른 작업: 가장 최근에 수정한 작성 중 캠페인 (findAll은 최근 수정 순), 최근 기록된 7일 매출 요약
        model.addAttribute("resumeDraft", all.stream().filter(c -> !c.isPublished()).findFirst().orElse(null));
        model.addAttribute("weekSales", salesAnalysisService.weekSummary());
        model.addAttribute("stepCount", Campaign.STEPS.size());
        return "home";
    }

    /** 사이드바 "만들기", 홈 버튼, 개선 방향 제안 등 모든 새 캠페인의 시작점 */
    @PostMapping("/campaigns/new")
    public String startCampaign(@RequestParam(required = false) String goal,
            @RequestParam(required = false) Long productId, @RequestParam(required = false) String channels,
            @RequestParam(required = false) String source,
            @RequestHeader(value = "Referer", required = false) String referer, RedirectAttributes redirect) {
        // 매장 필수 정보가 빠졌으면 캠페인을 만들지 않고(이용 횟수 차감 없음) 안내 팝업과 함께 돌려보낸다
        if (!StoreService.missingRequired(storeService.get()).isEmpty()) {
            redirect.addFlashAttribute("storeRequired", true);
            return "redirect:" + backPath(referer);
        }
        List<String> channelList = channels == null || channels.isBlank() ? List.of()
                : Arrays.stream(channels.split(",")).map(String::trim).toList();
        Campaign campaign = campaignService.start(new CampaignPrefill(goal, productId, channelList, source));
        if (campaign == null) {
            redirect.addFlashAttribute("upgradeNotice", true);
            return "redirect:" + backPath(referer);
        }
        return "redirect:/campaigns/new/1";
    }

    @PostMapping("/account")
    public String updateAccount(@RequestParam String memberName, @RequestParam(required = false) String phone,
            @RequestHeader(value = "Referer", required = false) String referer, RedirectAttributes redirect) {
        if (!memberName.isBlank()) {
            memberService.updateAccount(memberName, phone);
            redirect.addFlashAttribute("toast", "계정 정보가 저장되었어요");
        }
        return "redirect:" + backPath(referer);
    }

    /**
     * 계정 관리 팝업의 행 편집 저장 (팝업을 닫지 않는다). 이름은 필수·50자 이하, 연락처는 숫자와 -만 20자 이하 (MEMBERS 칸 길이).
     * 실패하면 400과 안내 문구({message}).
     */
    @PostMapping("/api/account")
    @ResponseBody
    public ResponseEntity<Map<String, String>> saveAccount(@RequestBody Map<String, String> body) {
        String name = body.get("memberName") == null ? "" : body.get("memberName").trim();
        String phone = body.get("phone") == null ? "" : body.get("phone").trim();
        String problem = name.isEmpty() ? "이름을 입력해주세요"
                : name.length() > 50 ? "이름은 50자까지 입력할 수 있어요"
                : !phone.matches("[0-9-]{0,20}") ? "연락처는 숫자와 -만 20자까지 입력할 수 있어요" : null;
        if (problem != null) {
            return ResponseEntity.badRequest().body(Map.of("message", problem));
        }
        memberService.updateAccount(name, phone);
        return ResponseEntity.ok(Map.of("memberName", name, "phone", phone));
    }

    /* ---------- 개발 바로가기 (시연 계정 전용: LoginCheckInterceptor가 그 밖에는 403) ---------- */

    /** 이번 달 캠페인 이용 횟수(MONTHLY_USAGE)와 매장 이미지 생성 횟수(STORE_IMAGE)를 함께 소진하거나 초기화한다. */
    @PostMapping("/dev/usage")
    public String devUsage(@RequestParam int used, @RequestHeader(value = "Referer", required = false) String referer) {
        demoSeed.setUsage(memberService.current(), storeService.get(), Math.max(0, used));
        return "redirect:" + backPath(referer);
    }

    /** 결제 없이 무료 ↔ 구독 플랜 전환 (SUBSCRIPTION 추가·해지) */
    @PostMapping("/dev/plan")
    public String devPlan(@RequestParam String plan, @RequestHeader(value = "Referer", required = false) String referer) {
        if ("pro".equals(plan)) {
            memberService.subscribe();
        } else {
            memberService.cancelSubscription();
        }
        return "redirect:" + backPath(referer);
    }

    /** AI 개선 방향 데이터 양: 바꾸면 바로 새로 분석해서 기록으로 남긴다. */
    @PostMapping("/dev/insights-view")
    public String devInsightsView(@RequestParam String view,
            @RequestHeader(value = "Referer", required = false) String referer) {
        session.setInsightsView("enough".equals(view) ? "enough" : "early");
        insightService.reanalyze();
        return "redirect:" + backPath(referer);
    }

    /** 시연 계정의 데이터만 지우고 처음 상태로 되돌린 뒤 로그아웃한다. */
    @PostMapping("/dev/reset")
    public String devReset() {
        demoSeed.reset();
        memberService.logout();
        return "redirect:/landing";
    }

    /**
     * OpenAI 연결 확인 (시연 계정 전용, /dev/*는 LoginCheckInterceptor가 그 밖에는 403).
     * 키 값은 보여 주지 않고 있는지만 알려 준다. 꺼져 있거나 키가 없으면 호출하지 않는다.
     */
    @GetMapping("/dev/ai-check")
    @ResponseBody
    public Map<String, Object> devAiCheck() {
        String model = aiProps.getOpenai().getModels().getPlan();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("enabled", aiProps.isEnabled());
        result.put("apiKeyPresent", aiProps.hasApiKey());
        result.put("model", model);
        if (!aiProps.isEnabled() || !aiProps.hasApiKey()) {
            result.put("called", false);
            result.put("reason", !aiProps.isEnabled() ? "bizgent.ai.enabled=false" : "bizgent.ai.openai.api-key가 비어 있어요");
            return result;
        }
        long start = System.nanoTime();
        try {
            result.put("answer", openAiClient.callText("ai-check", model, null, "연결 확인용입니다. '연결됨'이라고만 답하세요."));
            result.put("ok", true);
        } catch (OpenAiException e) {
            result.put("ok", false);
            result.put("status", e.getStatus());
            result.put("error", e.getMessage());
        }
        result.put("called", true);
        result.put("elapsedMs", (System.nanoTime() - start) / 1_000_000);
        return result;
    }

    /** 같은 사이트의 이전 화면 경로 (없으면 홈) */
    static String backPath(String referer) {
        if (referer == null) {
            return "/";
        }
        int start = referer.indexOf('/', referer.indexOf("//") + 2);
        return start < 0 ? "/" : referer.substring(start);
    }
}
