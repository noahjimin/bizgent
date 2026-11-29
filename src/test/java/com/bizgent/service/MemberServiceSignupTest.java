package com.bizgent.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.bizgent.domain.Member;
import com.bizgent.domain.Store;
import com.bizgent.mapper.MemberMapper;
import com.bizgent.mapper.StoreMapper;

class MemberServiceSignupTest {

    private final UserSession session = new UserSession();
    private final MemberMapper members = mock(MemberMapper.class);
    private final StoreMapper stores = mock(StoreMapper.class);
    private final MemberService service = new MemberService(session, members, stores, mock(RequestData.class));

    @Test
    void signupSavesHashedPasswordAndStoreTogether() {
        doAnswer(inv -> {
            inv.<Member>getArgument(0).setMemberId(7L);
            return null;
        }).when(members).insert(any());
        service.rememberStartIntent("unknown"); // 알 수 없는 값은 무시
        service.rememberStartIntent(MemberService.INTENT_HERO_IMAGE);

        service.signup(" 홍길동 ", "gd@ex.com", "abcd1234", "길동 분식", "분식", "010-1234-5678",
                " 대전 대덕구 한남로 70 ", " 1층 ");

        ArgumentCaptor<Member> member = ArgumentCaptor.forClass(Member.class);
        verify(members).insert(member.capture());
        assertEquals("홍길동", member.getValue().getMemberName());
        assertNotEquals("abcd1234", member.getValue().getPassword(), "비밀번호는 해시로 저장");
        assertTrue(MemberService.PASSWORDS.matches("abcd1234", member.getValue().getPassword()));
        assertNotNull(member.getValue().getTermsAgreedAt());

        ArgumentCaptor<Store> store = ArgumentCaptor.forClass(Store.class);
        verify(stores).insertStore(eq(7L), store.capture());
        assertEquals("길동 분식", store.getValue().getStoreName());
        assertEquals("대전 대덕구 한남로 70 1층", store.getValue().getAddress());
        assertEquals("010-1234-5678", store.getValue().getPhone(), "가입 연락처를 매장 연락처 초기값으로");
        // 자동 로그인하지 않고, 랜딩에서 받은 intent는 로그인할 때까지 세션에 남긴다
        assertNull(session.getMemberId());
        assertEquals(MemberService.INTENT_HERO_IMAGE, session.getStartIntent());
    }

    @Test
    void 가입_후_로그인하면_세션의_intent_목적지로_간다() {
        Member saved = new Member();
        saved.setMemberId(9L);
        saved.setMemberStatus("ACTIVE");
        saved.setPassword(MemberService.PASSWORDS.encode("abcd1234"));
        when(members.findByEmail("gd@ex.com")).thenReturn(saved);
        service.rememberStartIntent(MemberService.INTENT_SUBSCRIBE);
        service.signup("홍길동", "gd@ex.com", "abcd1234", "길동 분식", "분식", "", "대전 대덕구 한남로 70", "");

        assertEquals("/subscription?plan=pro", service.login("gd@ex.com", "abcd1234"));
        assertEquals(9L, session.getMemberId());
        assertNull(session.getStartIntent(), "목적지로 간 뒤에는 intent를 지운다");
    }

    @Test
    void addressRules() {
        assertEquals("매장 주소를 검색해 주세요", MemberService.addressProblem(" ", "1층"));
        assertNull(MemberService.addressProblem("대전 대덕구 한남로 70", ""));
        assertEquals("대전 대덕구 한남로 70", MemberService.fullAddress("대전 대덕구 한남로 70", " "));
        assertNull(MemberService.addressProblem("가".repeat(100), "나".repeat(99)), "공백 포함 200자까지 허용");
        assertNotNull(MemberService.addressProblem("가".repeat(100), "나".repeat(100)));
    }

    @Test
    void loginChecksPasswordAndRejectsWithdrawnMember() {
        Member m = new Member();
        m.setMemberId(3L);
        m.setPassword(MemberService.PASSWORDS.encode("abcd1234"));
        m.setMemberStatus("ACTIVE");
        when(members.findByEmail("a@b.kr")).thenReturn(m);

        assertNull(service.login("a@b.kr", "wrong999"));
        assertFalse(session.isLoggedIn());
        assertEquals("/", service.login(" a@b.kr ", "abcd1234"));
        assertEquals(3L, session.getMemberId());

        session.logout();
        m.setMemberStatus("WITHDRAWN");
        assertNull(service.login("a@b.kr", "abcd1234"), "탈퇴한 회원은 로그인할 수 없다");
    }

    @Test
    void phoneFormat() {
        assertTrue(MemberService.isValidPhone("010-1234-5678"));
        assertFalse(MemberService.isValidPhone("01012345678"));
        assertFalse(MemberService.isValidPhone("011-1234-5678"));
        assertFalse(MemberService.isValidPhone("010-123-5678"));
    }
}
