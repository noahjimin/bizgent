package com.bizgent.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.thymeleaf.standard.serializer.StandardJavaScriptSerializer;

import com.bizgent.domain.AiPlan;
import com.bizgent.domain.Campaign;
import com.bizgent.domain.Draft;
import com.bizgent.domain.Member;
import com.bizgent.domain.Plan;
import com.bizgent.domain.Store;
import com.bizgent.mapper.NotificationMapper;
import com.bizgent.mapper.row.DraftRow;
import com.bizgent.service.CampaignRepository;
import com.bizgent.service.CampaignService;
import com.bizgent.service.FileStorage;
import com.bizgent.service.MemberService;
import com.bizgent.service.NotificationService;
import com.bizgent.service.RequestData;
import com.bizgent.service.StoreService;
import com.bizgent.service.UserSession;
import com.bizgent.service.WizardService;
import com.bizgent.service.ai.AiService;

class WizardDraftAiLimitTest {

    private final CampaignRepository repository = mock(CampaignRepository.class);
    private final Member member = new Member();
    private final Store store = new Store();
    private final Campaign campaign = new Campaign();
    private final AiService ai = mock(AiService.class);
    private final DraftRow a = DraftRow.builder().draftId(10L).draftType("A").build();
    private final DraftRow b = DraftRow.builder().draftId(11L).draftType("B").build();
    private WizardService wizard;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        UserSession session = mock(UserSession.class);
        RequestData data = mock(RequestData.class);
        StoreService stores = mock(StoreService.class);
        MemberService members = mock(MemberService.class);
        wizard = new WizardService(session, data, repository, stores,
                mock(NotificationMapper.class), mock(NotificationService.class));
        mvc = MockMvcBuilders.standaloneSetup(new WizardController(wizard, stores, members, ai,
                mock(CampaignService.class), mock(FileStorage.class))).build();

        campaign.setCampaignId(5L);
        campaign.setGoal("신메뉴 홍보");
        campaign.setProductIds(List.of(1L));
        campaign.setPlan(new AiPlan("방향", "대상", "전략", "기대 효과"));
        campaign.getContent().setChannels(List.of("인스타그램"));
        campaign.getContent().setImageOn(true);
        campaign.getImage().setPurpose("신메뉴 홍보");
        campaign.getImage().setMood("따뜻한");
        campaign.setDrafts(List.of(draft(a), draft(b)));
        member.setPlan(Plan.PRO);

        when(session.getActiveDraftId()).thenReturn(5L);
        when(data.campaigns()).thenReturn(List.of(campaign));
        when(stores.get()).thenReturn(store);
        when(members.current()).thenReturn(member);
        when(repository.findDraftAiCounts(5L)).thenReturn(List.of(a, b));
    }

    @Test
    void 이미지_수정은_시안별로_두_번까지_허용한다() throws Exception {
        when(repository.incrementImageEditCount(5L, 10L, 2)).thenAnswer(invocation -> incrementImage(a));
        when(repository.incrementImageEditCount(5L, 11L, 2)).thenAnswer(invocation -> incrementImage(b));
        when(ai.editImage(store, "/original.png", "더 밝게", "따뜻한"))
                .thenReturn(new AiService.EditedImage("/edited.png", "수정 이미지", false));

        mvc.perform(image("A")).andExpect(status().isOk())
                .andExpect(jsonPath("$.imageUrl").value("/edited.png")).andExpect(jsonPath("$.remaining").value(1));
        mvc.perform(image("A")).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(0));
        mvc.perform(image("A")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("이 시안은 이미지 수정을 2회까지 할 수 있어요"));
        mvc.perform(image("B")).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(1));
        verify(ai, times(3)).editImage(store, "/original.png", "더 밝게", "따뜻한");
        assertThat(wizard.draftAiRemaining(campaign).get("A").getCopyAlternatives()).isEqualTo(1);
    }

    @Test
    void 이미지_수정이_AI_실패로_원래_이미지면_횟수를_차감하지_않는다() throws Exception {
        when(ai.editImage(store, "/original.png", "더 밝게", "따뜻한"))
                .thenReturn(new AiService.EditedImage("/original.png", "이미지를 수정하지 못했어요", true));

        mvc.perform(image("A")).andExpect(status().isOk()).andExpect(jsonPath("$.imageUrl").value("/original.png"))
                .andExpect(jsonPath("$.fallback").value(true)).andExpect(jsonPath("$.remaining").value(2));
        verify(repository, never()).incrementImageEditCount(5L, 10L, 2);
    }

    @Test
    void 이미지_수정_원본은_이_시안의_이미지나_직전_AI_결과만_쓴다() {
        Draft d = new Draft("A", "인스타그램", "원문", List.of(), "/assets/2d925.png");
        String edited = "/uploads/draft-images/123e4567-e89b-12d3-a456-426614174000.png";
        assertThat(WizardService.imageEditSource(d, "/assets/2d925.png")).isEqualTo("/assets/2d925.png");
        assertThat(WizardService.imageEditSource(d, edited)).isEqualTo(edited);
        assertThat(WizardService.imageEditSource(d, "/assets/d26d2.png")).isEqualTo("/assets/2d925.png");
        assertThat(WizardService.imageEditSource(d, "/uploads/store/../../secret.png")).isEqualTo("/assets/2d925.png");
        assertThat(WizardService.imageEditSource(d, "https://example.com/a.png")).isEqualTo("/assets/2d925.png");
    }

    @Test
    void 문구_대안은_시안마다_한_번이며_원문의_줄바꿈을_유지한다() throws Exception {
        when(repository.incrementCopyAltCount(5L, 10L, 1)).thenAnswer(invocation -> incrementCopy(a));
        when(repository.incrementCopyAltCount(5L, 11L, 1)).thenAnswer(invocation -> incrementCopy(b));
        when(ai.suggestCopyAlternatives(eq(store), eq(campaign), argThat(d -> "첫 줄\n\n둘째 줄".equals(d.getText()))))
                .thenReturn(List.of("첫 문단\n\n다음 문단", "둘", "셋"));

        mvc.perform(copy("A")).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(0))
                .andExpect(jsonPath("$.alternatives[0]").value("첫 문단\n\n다음 문단"));
        mvc.perform(copy("A")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("이 시안은 문구 대안을 1회까지 볼 수 있어요"));
        mvc.perform(copy("B")).andExpect(status().isOk()).andExpect(jsonPath("$.remaining").value(0));
        verify(ai, times(2)).suggestCopyAlternatives(eq(store), eq(campaign), argThat(d -> d.getText().contains("\n\n")));
        assertThat(wizard.draftAiRemaining(campaign).get("A").getImageEdits()).isEqualTo(2);
    }

    @Test
    void 무료_요청과_없는_시안은_횟수를_차감하지_않는다() throws Exception {
        member.setPlan(Plan.FREE);
        mvc.perform(image("A")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Pro 플랜에서 사용할 수 있어요"));
        mvc.perform(copy("A")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Pro 플랜에서 사용할 수 있어요"));

        member.setPlan(Plan.PRO);
        mvc.perform(image("C")).andExpect(status().isNotFound());
        mvc.perform(copy("C")).andExpect(status().isNotFound());
        verifyNoInteractions(ai, repository);
    }

    @Test
    void 남은_횟수를_Thymeleaf_스크립트에서_읽을_수_있다() {
        a.setImageEditCount(2);
        Map<String, WizardService.DraftAiRemaining> remaining = wizard.draftAiRemaining(campaign);
        StringWriter json = new StringWriter();
        new StandardJavaScriptSerializer(false).serializeValue(remaining, json);
        assertThat(json.toString()).contains("\"A\"", "\"imageEdits\":0", "\"copyAlternatives\":1");
    }

    private static Draft draft(DraftRow row) {
        Draft draft = new Draft(row.getDraftType(), "인스타그램", "원문", List.of(), "/original.png");
        draft.setDraftId(row.getDraftId());
        return draft;
    }

    private static MockHttpServletRequestBuilder image(String key) {
        return post("/api/wizard/drafts/{key}/image", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"imageUrl\":\"/original.png\",\"instruction\":\"더 밝게\"}");
    }

    private static MockHttpServletRequestBuilder copy(String key) {
        return post("/api/wizard/drafts/{key}/alternatives", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"text\":\"첫 줄\\n\\n둘째 줄\"}");
    }

    private static boolean incrementImage(DraftRow row) {
        if (row.getImageEditCount() == 2) return false;
        row.setImageEditCount(row.getImageEditCount() + 1);
        return true;
    }

    private static boolean incrementCopy(DraftRow row) {
        if (row.getCopyAltCount() == 1) return false;
        row.setCopyAltCount(row.getCopyAltCount() + 1);
        return true;
    }
}
