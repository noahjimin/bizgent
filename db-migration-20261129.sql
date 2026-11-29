-- BizGent DB 보완 (2026-11-29, Oracle 11g XE)
-- 원인: 4단계 진입 시 ORA-00904 "COPY_ALT_COUNT": invalid identifier
--   CampaignMapper.xml의 findDraftAiCounts / incrementImageEditCount / incrementCopyAltCount가
--   DRAFT의 시안별 AI 사용 횟수 컬럼 2개를 쓰는데 실제 DB에 없었다.
-- 원칙: 기존 컬럼·테이블은 건드리지 않고 추가(ADD)만 한다.
-- 점검: mapper/*.xml의 모든 SQL(테이블·컬럼·시퀀스)을 USER_TABLES·USER_TAB_COLUMNS·USER_SEQUENCES와 비교,
--   이 2개 외에는 누락 없음 (테이블 26, 시퀀스 15, 매퍼가 쓰는 컬럼 211).

-- 시안별 AI 이미지 수정 횟수 (구독, 시안당 2회 / WizardService.DraftAiAction.IMAGE_EDIT)
ALTER TABLE DRAFT ADD (IMAGE_EDIT_COUNT NUMBER(2) DEFAULT 0 NOT NULL);

-- 시안별 AI 문구 대안 횟수 (구독, 시안당 1회 / WizardService.DraftAiAction.COPY_ALTERNATIVES)
ALTER TABLE DRAFT ADD (COPY_ALT_COUNT NUMBER(2) DEFAULT 0 NOT NULL);
