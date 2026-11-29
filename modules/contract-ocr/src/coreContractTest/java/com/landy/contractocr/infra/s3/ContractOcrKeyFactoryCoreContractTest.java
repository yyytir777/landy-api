package com.landy.contractocr.infra.s3;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;

/**
 * contract-ocr의 S3 key 규칙이 사용자 경로(core)의 문서 경로·검수 draft 경로와 같은지 대조한다.
 *
 * <p>사용자 경로는 이 경로 아래의 원본을 보존·삭제하고, 보관 문서 컬럼으로 {@code PROMOTE:DRAFT} 작업 키를 SQL에서 다시 만들며,
 * 삭제 작업의 prefix를 같은 규칙으로 검증한다. 한 글자라도 다르면 관리자가 만든 파일이 사용자 탈퇴·삭제에서 회수되지 않는다.
 */
class ContractOcrKeyFactoryCoreContractTest {

    private static final String JOB_ID = "22222222-2222-2222-2222-222222222222";
    private static final String DOCUMENT_ID = "11111111-1111-1111-1111-111111111111";

    private final ContractOcrKeyFactory contractOcr = new ContractOcrKeyFactory();
    private final ContractDocumentKeyFactory core = new ContractDocumentKeyFactory();

    @Test
    void documentPrefixAndReviewDraftKeyMatchCore() {
        String prefix = contractOcr.documentPrefix(7L, JOB_ID, DOCUMENT_ID);

        assertThat(prefix)
                .isEqualTo(core.documentPrefix(7L, JOB_ID, DOCUMENT_ID))
                .isEqualTo("temporary/users/7/jobs/" + JOB_ID + "/documents/" + DOCUMENT_ID + "/");
        assertThat(contractOcr.reviewDraft(prefix, 3, "abcdef0123"))
                .isEqualTo(core.reviewDraft(prefix, 3, "abcdef0123"))
                .isEqualTo(prefix + "review/revisions/3/abcdef0123.json");
    }
}
