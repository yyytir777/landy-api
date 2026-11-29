package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** 사용자 경로·배포된 Lambda worker와 공유하는 S3 경로가 한 글자도 바뀌지 않는지 고정한다. */
class ContractOcrKeyFactoryTest {

    private static final String JOB = "11111111-1111-1111-1111-111111111111";
    private static final String DOCUMENT = "22222222-2222-2222-2222-222222222222";
    private static final String ATTEMPT = "33333333-3333-3333-3333-333333333333";
    private static final String SOURCE = "44444444-4444-4444-4444-444444444444";
    private static final String DOCUMENT_PREFIX = "temporary/users/7/jobs/" + JOB + "/documents/" + DOCUMENT + "/";

    private final ContractOcrKeyFactory keys = new ContractOcrKeyFactory();

    @Test
    @DisplayName("실행별 산출물은 worker 계약과 같은 문서 경로 아래 attempts/{id}/ 경로를 쓴다")
    void artifactKeysKeepTheWorkerContract() {
        String prefix = DOCUMENT_PREFIX + "attempts/" + ATTEMPT + "/";

        assertThat(keys.attemptPrefix(7L, JOB, DOCUMENT, ATTEMPT)).isEqualTo(prefix);
        assertThat(keys.transcript(7L, JOB, DOCUMENT, ATTEMPT)).isEqualTo(prefix + "ocr/transcript.txt");
        assertThat(keys.normalizedPage(7L, JOB, DOCUMENT, ATTEMPT, SOURCE, 2))
                .isEqualTo(prefix + "ocr/pages/" + SOURCE + "/2.jpg");
        assertThat(keys.llmDraft(7L, JOB, DOCUMENT, ATTEMPT)).isEqualTo(prefix + "llm/draft.json");
    }

    @Test
    @DisplayName("문서 경로와 검수 draft key는 사용자 경로와 같은 형식이다")
    void documentAndReviewDraftKeys() {
        assertThat(keys.documentPrefix(7L, JOB, DOCUMENT)).isEqualTo(DOCUMENT_PREFIX);
        assertThat(keys.reviewDraft(DOCUMENT_PREFIX, 3, "ab01"))
                .isEqualTo(DOCUMENT_PREFIX + "review/revisions/3/ab01.json");
    }

    @Test
    @DisplayName("정해진 문서 경로만 소유자·작업·문서 식별자로 해석한다")
    void parsesOnlyCanonicalDocumentPrefixes() {
        assertThat(keys.parseDocumentPrefix(DOCUMENT_PREFIX))
                .contains(new ContractOcrDocumentPrefix(7L, JOB, DOCUMENT));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                " ",
                "temporary/users/7/jobs/" + JOB + "/documents/" + DOCUMENT,
                "temporary/users/7/jobs/" + JOB + "/documents/" + DOCUMENT + "/review/",
                "temporary/users/x/jobs/" + JOB + "/documents/" + DOCUMENT + "/",
                "temporary/users/7/jobs/not-a-uuid/documents/" + DOCUMENT + "/",
                "temporary/users/07/jobs/" + JOB + "/documents/" + DOCUMENT + "/",
                "temporary/users/7/jobs/" + "11111111-1111-1111-1111-11111111111A" + "/documents/" + DOCUMENT + "/",
                "stored/users/7/jobs/" + JOB + "/documents/" + DOCUMENT + "/"
            })
    @DisplayName("형식이 다르거나 다시 만든 경로가 입력과 다르면 삭제 대상에서 제외한다")
    void rejectsNonCanonicalPrefixes(String prefix) {
        assertThat(keys.parseDocumentPrefix(prefix)).isEmpty();
    }
}
