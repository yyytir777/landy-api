-- 반려 문구는 문서별로 보관해 나머지 문서 검수가 끝난 뒤에도 지정한 내용을 보낸다.
-- 기존 문서·구 writer의 insert는 NULL을 유지하며 종전 결과 문구를 사용한다.
ALTER TABLE contract_documents
    ADD COLUMN rejection_notification_message VARCHAR(255);
