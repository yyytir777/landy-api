-- 인앱 피드백 제출이 카카오 채널 문의로 대체되면서 feedbacks의 쓰기 경로(POST /v1/feedbacks)와
-- 읽기 경로(GET /v1/admin/feedbacks)가 모두 제거됐다. 과거 제출분은 삭제하지 않고
-- 애플리케이션이 참조하지 않는 DB 차원의 아카이브로만 보존한다.

ALTER TABLE feedbacks RENAME TO legacy_feedbacks;
