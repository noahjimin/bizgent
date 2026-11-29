package com.bizgent.web;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Tags;
import com.bizgent.service.CampaignService;
import com.bizgent.service.FileStorage;
import com.bizgent.service.ForbiddenException;
import com.bizgent.service.MemberService;
import com.bizgent.service.NotFoundException;
import com.bizgent.service.StoreService;
import com.bizgent.service.WizardService;
import com.bizgent.service.WizardService.DraftAiAction;
import com.bizgent.service.ai.AiService;

import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;

/** 캠페인 생성 위자드 (SCR-U-007~008, F03~F08, F11, F16) */
@Controller
@RequiredArgsConstructor
public class WizardController {

    private final WizardService wizardService;
    private final StoreService storeService;
    private final MemberService memberService;
    private final AiService aiService;
    private final CampaignService campaignService;
    private final FileStorage fileStorage;

    @GetMapping("/campaigns/new/{step}")
    public String step(@PathVariable String step, Model model) {
        if (!Campaign.STEPS.contains(step)) {
            throw new NotFoundException("없는 단계입니다: " + step);
        }
        Campaign draft = wizardService.activeDraft();
        if (draft == null) {
            return "redirect:/campaigns";
        }
        String redirect = wizardService.redirectFor(draft, step);
        if (redirect != null) {
            return "redirect:/campaigns/new/" + redirect;
        }
        // 앞 단계 입력이 아직 없으면 그 단계부터 진행한다.
        String resume = draft.getResumeStep();
        if (Campaign.STEPS.indexOf(step) > Campaign.STEPS.indexOf(resume)) {
            return "redirect:/campaigns/new/" + resume;
        }
        // 광고 이미지를 끈 캠페인은 이미지 설정을 건너뛴다.
        if ("3-2".equals(step) && !draft.getContent().isImageOn()) {
            return "redirect:/campaigns/new/4";
        }
        draft.setCurrentStep(step);
        wizardService.saveSteps(draft);
        model.addAttribute("draft", draft);
        model.addAttribute("step", step);
        model.addAttribute("stepIndex", Campaign.STEPS.indexOf(step));
        model.addAttribute("menuNames", wizardService.menuNames(draft));
        if ("2".equals(step)) {
            model.addAttribute("reanalyzeRemaining", wizardService.reanalyzeRemaining(draft));
            model.addAttribute("reanalyzeLimit", WizardService.REANALYZE_LIMIT);
        }
        if ("3-2".equals(step)) {
            model.addAttribute("imageSetting", wizardService.imageDefaults(draft));
            // 주인공 상품 후보: 1단계에서 고른 대상 메뉴만
            model.addAttribute("productOptions", wizardService.menuNames(draft));
        }
        if ("4".equals(step)) {
            model.addAttribute("draftAiRemaining", draft.getDrafts().isEmpty() || memberService.current().isFree()
                    ? Map.of() : wizardService.draftAiRemaining(draft));
            model.addAttribute("imageEditLimit", DraftAiAction.IMAGE_EDIT.limit());
            model.addAttribute("copyAltLimit", DraftAiAction.COPY_ALTERNATIVES.limit());
        }
        return "wizard/step" + step;
    }

    /* ---------- 3-1단계: 콘텐츠 설정 ---------- */

    @PostMapping("/campaigns/new/3-1")
    public String saveContent(@RequestParam(defaultValue = "") String channels,
            @RequestParam(defaultValue = "false") boolean hashtagOn, @RequestParam(defaultValue = "true") boolean captionOn,
            @RequestParam(defaultValue = "false") boolean imageOn, @RequestParam(defaultValue = "") String customChannelName,
            @RequestParam(defaultValue = "") String customChannelNote, @RequestParam(defaultValue = "") String exit) {
        Campaign draft = requireDraft("3-1");
        List<String> list = Arrays.stream(channels.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        if (!exit.isEmpty()) {
            return saveAndLeave(draft, "3-1", exit, () -> wizardService.saveContent(draft, list, hashtagOn, captionOn, imageOn,
                    customChannelName, customChannelNote));
        }
        if (list.isEmpty() || (list.contains("기타") && customChannelName.isBlank())) {
            return "redirect:/campaigns/new/3-1";
        }
        wizardService.saveContent(draft, list, hashtagOn, captionOn, imageOn, customChannelName, customChannelNote);
        return "redirect:/campaigns/new/" + (draft.getContent().isImageOn() ? "3-2" : "4");
    }

    /* ---------- 3-2단계: 이미지 설정 ---------- */

    @PostMapping("/campaigns/new/3-2")
    public String saveImage(@RequestParam(defaultValue = "") String purpose, @RequestParam(defaultValue = "") String product,
            @RequestParam(defaultValue = "") String composition, @RequestParam(defaultValue = "") String mood,
            @RequestParam(defaultValue = "true") boolean brandColorOn, @RequestParam(defaultValue = "") String extraRequest,
            @RequestParam(required = false) MultipartFile referenceImageFile, @RequestParam(defaultValue = "") String exit,
            HttpServletRequest request) {
        Campaign draft = requireDraft("3-2");
        if (exit.isEmpty() && (composition.isBlank() || mood.isBlank())) {
            return "redirect:/campaigns/new/3-2";
        }
        List<String> ratios = new ArrayList<>();
        for (int i = 0; i < draft.getContent().getChannels().size(); i++) {
            ratios.add(request.getParameter("ratio_" + i));
        }
        String reference = fileStorage.saveImage(referenceImageFile, "reference");
        Runnable save = () -> wizardService.saveImage(draft, purpose, product, composition, mood, brandColorOn, ratios,
                reference, extraRequest);
        if (!exit.isEmpty()) {
            return saveAndLeave(draft, "3-2", exit, save);
        }
        save.run();
        return "redirect:/campaigns/new/4";
    }

    /* ---------- 4단계: 시안 비교 ---------- */

    @PostMapping("/api/wizard/drafts")
    @ResponseBody
    public List<Draft> generateDrafts() {
        Campaign draft = requireDraft("4");
        if (draft.getDrafts().isEmpty()) {
            draft.setDrafts(new ArrayList<>(aiService.generateDrafts(storeService.get(), draft)));
            draft.setSelectedDraftKeys(new ArrayList<>());
            wizardService.touch(draft);
        }
        return draft.getDrafts();
    }

    public record DraftUpdate(String text, List<String> hashtags, String imageUrl) {
    }

    @PostMapping("/api/wizard/drafts/{key}")
    @ResponseBody
    public Draft updateDraft(@PathVariable String key, @RequestBody DraftUpdate body) {
        Campaign draft = requireDraft("4");
        return wizardService.updateDraft(draft, key, body.text(),
                body.hashtags() == null ? List.of() : body.hashtags(), body.imageUrl());
    }

    public record TextRequest(String text) {
    }

    public record CopyAlternativesResult(List<String> alternatives, int remaining) {
    }

    /** 구독: AI 문구 대안 3가지 */
    @PostMapping("/api/wizard/drafts/{key}/alternatives")
    @ResponseBody
    public ResponseEntity<?> alternatives(@PathVariable String key, @RequestBody TextRequest body) {
        try {
            requirePro();
            Campaign campaign = requireDraft("4");
            Draft d = campaign.findDraft(key);
            int remaining = wizardService.reserveDraftAiUse(campaign, d, DraftAiAction.COPY_ALTERNATIVES);
            Draft current = new Draft(d.getKey(), d.getChannel(), body.text(), d.getHashtags(), d.getImageUrl());
            return ResponseEntity.ok(new CopyAlternativesResult(
                    aiService.suggestCopyAlternatives(storeService.get(), campaign, current), remaining));
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    public record ImageEditRequest(String imageUrl, String instruction) {
    }

    /** fallback: AI가 실패해 원래 이미지 그대로 (횟수 차감 안 함) */
    public record ImageEditResult(String imageUrl, String description, int remaining, boolean fallback) {
    }

    /** 구독: AI 이미지 수정 (저장은 모달의 "저장하기"에서). 남은 횟수 확인 → AI → 성공했을 때만 차감 */
    @PostMapping("/api/wizard/drafts/{key}/image")
    @ResponseBody
    public ResponseEntity<?> editImage(@PathVariable String key, @RequestBody ImageEditRequest body) {
        try {
            requirePro();
            Campaign draft = requireDraft("4");
            Draft target = draft.findDraft(key);
            int left = wizardService.checkDraftAiUse(draft, target, DraftAiAction.IMAGE_EDIT);
            AiService.EditedImage image = aiService.editImage(storeService.get(),
                    WizardService.imageEditSource(target, body.imageUrl()), body.instruction(), draft.getImage().getMood());
            int remaining = image.fallback() ? left : wizardService.reserveDraftAiUse(draft, target, DraftAiAction.IMAGE_EDIT);
            return ResponseEntity.ok(new ImageEditResult(image.imageUrl(), image.description(), remaining, image.fallback()));
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
    }

    @PostMapping("/campaigns/new/4")
    public String saveSelection(@RequestParam(defaultValue = "") String selectedKeys,
            @RequestParam(defaultValue = "") String exit) {
        Campaign draft = requireDraft("4");
        List<String> keys = Arrays.stream(selectedKeys.split(",")).map(String::trim).toList();
        if (!exit.isEmpty()) {
            return saveAndLeave(draft, "4", exit, () -> wizardService.saveSelection(draft, keys));
        }
        boolean ok = wizardService.saveSelection(draft, keys);
        return "redirect:/campaigns/new/" + (ok ? "5" : "4");
    }

    /* ---------- 5단계: 게시 ---------- */

    /** 5단계는 입력값이 없어 저장 없이 떠난다 (보던 단계는 화면을 열 때 기록됨). */
    @PostMapping("/campaigns/new/5")
    public String leaveStep5(@RequestParam(defaultValue = "home") String exit) {
        return leave(requireDraft("5"), "5", exit);
    }

    @PostMapping("/api/wizard/publish")
    @ResponseBody
    public Map<String, Long> publish() {
        Campaign campaign = wizardService.publish(requireDraft("5"));
        return Map.of("campaignId", campaign.getCampaignId());
    }

    /** 게시 완료 카드 */
    @GetMapping("/campaigns/new/done")
    public String published(@RequestParam("campaign") Long campaignId, Model model) {
        Campaign campaign = campaignService.find(campaignId);
        if (!campaign.isPublished()) {
            return "redirect:/campaigns/new/5";
        }
        model.addAttribute("draft", campaign);
        model.addAttribute("step", "5");
        model.addAttribute("stepIndex", 5);
        model.addAttribute("menuNames", wizardService.menuNames(campaign));
        model.addAttribute("published", true);
        return "wizard/step5";
    }

    public record ReminderRequest(boolean on) {
    }

    @PostMapping("/api/campaigns/{id}/reminder")
    @ResponseBody
    public Map<String, Object> reminder(@PathVariable Long id, @RequestBody ReminderRequest body) {
        Campaign campaign = campaignService.find(id);
        if (wizardService.setReminder(campaign, body.on())) {
            return Map.of("on", false, "message", "알림 설정에서 성과 입력 알림이 꺼져 있어요");
        }
        return Map.of("on", campaign.getReminderAt() != null);
    }

    /* ---------- 1단계: 목표 설정 ---------- */

    @PostMapping("/campaigns/new/1")
    public String saveGoal(@RequestParam(defaultValue = "") String goalOption,
            @RequestParam(defaultValue = "") String customGoal, @RequestParam(defaultValue = "") String productIds,
            @RequestParam(defaultValue = "") String newMenuNames, @RequestParam(defaultValue = "") String targetCustomers,
            @RequestParam(defaultValue = "") String toneManners, @RequestParam(defaultValue = "") String extraNote,
            @RequestParam(defaultValue = "") String exit, RedirectAttributes redirect) {
        Campaign draft = requireDraft();
        boolean charged = CampaignService.isCharged(draft);
        // 아직 이용 횟수를 차감하지 않은 캠페인의 ✕(중단): 캠페인과 관련 기록을 지운다. 횟수는 그대로.
        if ("discard".equals(exit) && !charged) {
            campaignService.delete(draft.getCampaignId());
            redirect.addFlashAttribute("toast", "캠페인 생성을 중단했어요");
            return "redirect:/";
        }
        List<Long> ids = Arrays.stream(productIds.split(",")).map(String::trim).filter(s -> !s.isEmpty())
                .map(Long::valueOf).toList();
        List<String> newMenus = Arrays.stream(newMenuNames.split("\\|")).toList();
        Runnable save = () -> wizardService.saveGoal(draft, goalOption, customGoal, ids, newMenus, targetCustomers,
                toneManners, extraNote);
        // SCR-U-004-1 ⑧: ✕로 나가면 입력값만 작성 중 상태로 저장하고 1단계는 잠그지 않는다 (예전에 시작 때 차감한 캠페인).
        if (!exit.isEmpty()) {
            return saveAndLeave(draft, "1", exit, save);
        }
        // 2단계로 넘어가며 차감하므로, 그 사이 이번 달 한도가 찼으면 저장(1단계 잠금) 전에 돌려보낸다.
        if (!charged && memberService.current().isCampaignLimitReached()) {
            redirect.addFlashAttribute("upgradeNotice", true);
            return "redirect:/";
        }
        save.run();
        if (draft.getGoal().isEmpty() || draft.getProductIds().isEmpty()) {
            draft.setLockedStep(null);
            wizardService.saveSteps(draft);
            return "redirect:/campaigns/new/1";
        }
        if (!campaignService.chargeUsage(draft)) {
            redirect.addFlashAttribute("upgradeNotice", true);
            return "redirect:/";
        }
        return "redirect:/campaigns/new/2";
    }

    /* ---------- 2단계: AI 기획 ---------- */

    /** 처음 들어왔을 때 AI 기획 생성 */
    @PostMapping("/api/wizard/plan")
    @ResponseBody
    public AiPlan generatePlan() {
        Campaign draft = requireDraft("2");
        if (draft.getPlan().isEmpty()) {
            draft.setPlan(aiService.generatePlan(storeService.get(), draft));
            wizardService.touch(draft);
        }
        return draft.getPlan();
    }

    public record ReanalyzeRequest(String feedback) {
    }

    /** 구독 사용자: 원하는 방향을 적고 다시 분석 */
    @PostMapping("/api/wizard/plan/reanalyze")
    @ResponseBody
    public ResponseEntity<?> reanalyzePlan(@RequestBody ReanalyzeRequest request) {
        Campaign draft = requireDraft("2");
        // 403은 화면이 안내 문구를 보여 줄 수 있게 {message}로 돌려준다
        try {
            if (memberService.current().isFree()) {
                throw new ForbiddenException("Pro 플랜에서 사용할 수 있어요");
            }
            wizardService.checkReanalyze(draft);
        } catch (ForbiddenException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
        }
        draft.setPlan(aiService.reanalyzePlan(storeService.get(), draft, request.feedback()));
        draft.getPlan().setSource("REANALYZE");
        wizardService.touch(draft);
        return ResponseEntity.ok(draft.getPlan());
    }

    /** 사장님이 고친 기획을 확정 */
    @PostMapping("/campaigns/new/2")
    public String savePlan(@RequestParam(defaultValue = "") String ageGroup,
            @RequestParam(defaultValue = "") String targetCustomer, @RequestParam(defaultValue = "") String strategy,
            @RequestParam(defaultValue = "") String tones, @RequestParam(defaultValue = "") String channels,
            @RequestParam(defaultValue = "") String exit) {
        Campaign draft = requireDraft("2");
        AiPlan plan = draft.getPlan();
        if (plan.isEmpty()) {
            return exit.isEmpty() ? "redirect:/campaigns/new/2" : leave(draft, "2", exit);
        }
        plan.setAgeGroup(ageGroup.trim());
        plan.setTargetCustomer(targetCustomer.trim());
        if (!strategy.isBlank()) {
            plan.setStrategy(strategy.trim());
        }
        plan.setTones(Tags.split(tones));
        plan.setChannels(Tags.split(channels));
        if (!exit.isEmpty()) {
            wizardService.touch(draft);
            return leave(draft, "2", exit);
        }
        wizardService.lock(draft, "2");
        return "redirect:/campaigns/new/3-1";
    }

    /**
     * ✕·나가기·요금제 보기로 떠날 때: 보던 단계의 입력값을 저장하되 그 단계는 확정(잠금)하지 않는다.
     * 캠페인은 '작성 중' 그대로 보관함에 남고, 이어서 작성하면 이 단계로 돌아온다.
     */
    private String saveAndLeave(Campaign draft, String step, String exit, Runnable save) {
        String locked = draft.getLockedStep();
        save.run();
        draft.setLockedStep(locked);
        return leave(draft, step, exit);
    }

    /** 떠나는 단계를 기록하고, exit=plans면 요금제 화면으로(돌아가기 버튼용 캠페인 ID 전달), 그 밖에는 홈으로 */
    private String leave(Campaign draft, String step, String exit) {
        draft.setCurrentStep(step);
        wizardService.saveSteps(draft);
        return "plans".equals(exit) ? "redirect:/subscription?resume=" + draft.getCampaignId() : "redirect:/";
    }

    private void requirePro() {
        if (memberService.current().isFree()) {
            throw new ForbiddenException("Pro 플랜에서 사용할 수 있어요");
        }
    }

    /** 앞 단계를 마치지 않은 캠페인에는 이 단계의 요청을 받지 않는다 (화면을 거치지 않은 API 호출 방지). */
    private Campaign requireDraft(String step) {
        Campaign draft = requireDraft();
        if (Campaign.STEPS.indexOf(draft.getResumeStep()) < Campaign.STEPS.indexOf(step)) {
            throw new ForbiddenException("이전 단계를 먼저 완료해 주세요");
        }
        return draft;
    }

    private Campaign requireDraft() {
        Campaign draft = wizardService.activeDraft();
        if (draft == null) {
            throw new NotFoundException("작성 중인 캠페인이 없습니다");
        }
        return draft;
    }
}
