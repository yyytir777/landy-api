-- 현재 users.phone은 발송 후 변경되었을 수 있으므로 기존 코드의 발송 번호를 추정해서 채우지 않는다.
-- 기존 행과 롤링 배포 중 구버전이 저장한 행은 null을 유지하며, 새 버전에서는 재발급을 요구한다.
ALTER TABLE phone_verifications ADD COLUMN phone VARCHAR(255);
