package com.bizgent.web;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.bizgent.domain.Tags;
import com.bizgent.service.ForbiddenException;
import com.bizgent.service.StoreService;
import com.bizgent.service.ai.AiService.GeneratedImage;
import com.bizgent.service.ai.AiService.StoreImageRequest;
import com.bizgent.web.form.StoreForm;

import lombok.RequiredArgsConstructor;

/** 매장 정보 관리 (SCR-U-004~006, F02) */
@Controller
@RequiredArgsConstructor
public class StoreController {

    static final List<String> CATEGORIES = List.of("카페/베이커리", "카페·디저트", "한식", "양식", "일식", "중식", "분식", "주점/바", "기타");
    static final List<String> TARGET_PRESETS = List.of("10대", "20대", "30대", "40대 이상", "직장인", "학생", "가족 단위", "1인 가구");
    static final List<String> TONE_PRESETS = List.of("친근한", "전문적인", "트렌디한", "감성적인", "신뢰감있는", "유쾌한");

    private final StoreService storeService;

    @GetMapping("/store")
    public String store(@RequestParam(required = false) String imageCard, Model model) {
        var store = storeService.get();
        model.addAttribute("categories", CATEGORIES.contains(store.getCategory()) || store.getCategory() == null
                ? CATEGORIES : prepend(store.getCategory(), CATEGORIES));
        model.addAttribute("targetPresets", TARGET_PRESETS);
        model.addAttribute("tonePresets", TONE_PRESETS);
        model.addAttribute("targets", Tags.split(store.getTargetCustomer()));
        model.addAttribute("tones", Tags.split(store.getToneManner()));
        model.addAttribute("openImageCard", "open".equals(imageCard));
        return "store";
    }

    @PostMapping("/store")
    public String save(@ModelAttribute StoreForm form, RedirectAttributes redirect) {
        if (form.getStoreName() == null || form.getStoreName().isBlank()) {
            redirect.addFlashAttribute("toast", "매장명을 입력해주세요");
            return "redirect:/store";
        }
        storeService.save(form);
        redirect.addFlashAttribute("toast", "매장 정보가 저장되었어요");
        return "redirect:/store";
    }

    /** AI 매장 대표 이미지 3장 생성 */
    @PostMapping("/api/store/hero-images")
    @ResponseBody
    public List<GeneratedImage> generateHeroImages(@RequestBody StoreImageRequest request) {
        return storeService.generateHeroImages(request);
    }

    /** 생성 횟수를 다 쓴 경우: 팝업이 보여 줄 안내 문구를 함께 돌려준다. 이 컨트롤러 요청에만 적용된다. */
    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<Map<String, String>> forbidden(ForbiddenException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("message", e.getMessage()));
    }

    /** 주요 고객·톤앤매너 미입력(400) 등: 안내 문구를 {message}로 돌려준다. */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> rejected(ResponseStatusException e) {
        return ResponseEntity.status(e.getStatusCode()).body(Map.of("message", String.valueOf(e.getReason())));
    }

    @PostMapping("/api/store/hero-image")
    @ResponseBody
    public Map<String, String> applyHeroImage(@RequestBody Map<String, String> body) {
        storeService.setHeroImage(body.get("imageUrl"));
        return Map.of("imageUrl", body.get("imageUrl"));
    }

    private static List<String> prepend(String first, List<String> rest) {
        return Stream.concat(Stream.of(first), rest.stream()).toList();
    }
}
