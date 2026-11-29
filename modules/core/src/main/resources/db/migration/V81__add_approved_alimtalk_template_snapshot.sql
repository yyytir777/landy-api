-- 승인 원본은 관리자 동기화로만 채운다. 기존 body로 스냅샷을 만들거나 발송을 활성화하지 않는다.
ALTER TABLE alimtalk_templates ADD COLUMN provider_snapshot TEXT;
ALTER TABLE alimtalk_templates ADD COLUMN synced_at TIMESTAMP(6);
