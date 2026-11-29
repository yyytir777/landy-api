-- AI 공급자 입구를 인스턴스 간에 직렬화한다. 공급자 호출 시점에는 잠금이 해제되어 있다.
CREATE TABLE translation_admission_lock (
    id SMALLINT PRIMARY KEY CHECK (id = 1)
);
INSERT INTO translation_admission_lock (id) VALUES (1);

-- 본문·언어·결과는 저장하지 않는다. 다음 입장 검사 때 지난 24시간 밖의 호출 표식을 삭제한다.
CREATE TABLE translation_provider_call (
    id UUID PRIMARY KEY,
    account_id BIGINT NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    leased_until TIMESTAMPTZ
);
CREATE INDEX ix_translation_call_started ON translation_provider_call (started_at);
