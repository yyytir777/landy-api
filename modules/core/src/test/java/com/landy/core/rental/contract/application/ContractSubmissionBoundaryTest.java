package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractJobReader;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractSubmissionWriter;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.dto.CommitContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CommitContractSourceCommand;
import com.landy.usecases.rental.contract.application.readmodel.ContractDocumentSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractJobSnapshot;
import com.landy.usecases.rental.contract.application.readmodel.ContractSourceSnapshot;
import com.landy.usecases.rental.contract.application.type.ExternalContractJobStatus;
import com.landy.usecases.rental.contract.application.type.ExternalContractSourceStatus;

/** 원본 검증은 멱등 replay 뒤, 저장 트랜잭션 앞에 있어야 한다. */
class ContractSubmissionBoundaryTest {

    private final UUID jobId = UUID.randomUUID();
    private final ContractJobReader reader = mock(ContractJobReader.class);
    private final ContractSubmissionWriter writer = mock(ContractSubmissionWriter.class);
    private final ContractSourceVerifier verifier = mock(ContractSourceVerifier.class);
    private final ContractRequestHasher hasher = mock(ContractRequestHasher.class);
    private final ContractIdempotencyExecutor receipts = mock(ContractIdempotencyExecutor.class);
    private final ContractJobService service = new ContractJobService(
            reader,
            mock(com.landy.core.rental.contract.implementation.ContractJobCreationProcessor.class),
            hasher,
            receipts,
            mock(com.landy.core.rental.contract.implementation.ContractUploadLinkIssuer.class),
            writer,
            new com.landy.core.rental.contract.implementation.ContractSourceVersionValidator(verifier),
            mock(com.landy.core.rental.contract.implementation.ContractUploadCompletionReader.class));
    private final CommitContractJobCommand command =
            new CommitContractJobCommand(List.of(new CommitContractSourceCommand("source", "pinned-v1")));

    @BeforeEach
    void setUp() {
        when(hasher.hashPayload(any())).thenReturn("payload");
    }

    @Test
    void receiptReplaySkipsStorageVerificationAndWritesAfterOwnershipRead() {
        ContractJobSnapshot existing = upload();
        when(reader.loadOwnedJob(1L, jobId)).thenReturn(existing);
        doReturn(Optional.of(existing))
                .when(receipts)
                .replayIfPresent(eq("JOB_COMMIT"), eq(1L), eq("key"), eq("payload"), any());

        assertThat(service.submit(1L, jobId.toString(), "key", command)).isSameAs(existing);
        verifyNoInteractions(verifier, writer);
    }

    @Test
    void failedObjectVerificationNeverRecordsSubmission() {
        ContractJobSnapshot upload = upload();
        when(reader.loadOwnedJob(1L, jobId)).thenReturn(upload);
        doThrow(new IllegalStateException("missing pinned object"))
                .when(verifier)
                .verifyAll(upload, Map.of("source", "pinned-v1"));

        assertThatThrownBy(() -> service.submit(1L, jobId.toString(), "key", command))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("missing pinned object");
        verifyNoInteractions(writer);
        org.mockito.Mockito.verify(receipts, org.mockito.Mockito.never())
                .execute(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void writesOnlyInsideIdempotencyActionAfterObjectVerification() {
        ContractJobSnapshot upload = upload();
        when(reader.loadOwnedJob(1L, jobId)).thenReturn(upload);
        when(writer.commit(1L, jobId, Map.of("source", "pinned-v1"))).thenReturn(upload);
        doAnswer(call -> ((Supplier<?>) call.getArgument(5)).get())
                .when(receipts)
                .execute(eq("JOB_COMMIT"), eq(1L), eq("key"), eq("payload"), eq(jobId), any(), any());

        assertThat(service.submit(1L, jobId.toString(), "key", command)).isSameAs(upload);
        var order = inOrder(verifier, receipts, writer);
        order.verify(verifier).verifyAll(upload, Map.of("source", "pinned-v1"));
        order.verify(receipts).execute(eq("JOB_COMMIT"), eq(1L), eq("key"), eq("payload"), eq(jobId), any(), any());
        order.verify(writer).commit(1L, jobId, Map.of("source", "pinned-v1"));
    }

    @Test
    void submittedSameVersionsReplaysWithoutExternalVerificationOrWrite() {
        ContractJobSnapshot submitted = submittedUpload();
        when(reader.loadOwnedJob(1L, jobId)).thenReturn(submitted);

        assertThat(service.submit(1L, jobId.toString(), "new-key", command)).isSameAs(submitted);
        verifyNoInteractions(verifier, writer, receipts);
    }

    @Test
    void submittedDifferentVersionsCannotOverwriteTheRecordedUpload() {
        when(reader.loadOwnedJob(1L, jobId)).thenReturn(submittedUpload());
        CommitContractJobCommand changed =
                new CommitContractJobCommand(List.of(new CommitContractSourceCommand("source", "different-version")));

        assertThatThrownBy(() -> service.submit(1L, jobId.toString(), "new-key", changed))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.CONTRACT_OCR_JOB_NOT_COMMITTABLE);
        verifyNoInteractions(verifier, writer, receipts);
    }

    private ContractJobSnapshot submittedUpload() {
        ContractSourceSnapshot source = new ContractSourceSnapshot(
                "source",
                0,
                ExternalContractSourceStatus.COMMITTED,
                "image/jpeg",
                100,
                "checksum",
                "object",
                "pinned-v1");
        ContractDocumentSnapshot document = new ContractDocumentSnapshot(
                "document", 0, null, null, null, null, null, null, List.of(source), null, null);
        return new ContractJobSnapshot(
                jobId.toString(),
                1L,
                2L,
                ExternalContractJobStatus.PROCESSING,
                List.of(document),
                null,
                null,
                null,
                null,
                null);
    }

    private ContractJobSnapshot upload() {
        var source = new ContractSourceSnapshot(
                "source",
                0,
                ExternalContractSourceStatus.AWAITING_UPLOAD,
                "image/jpeg",
                100,
                "checksum",
                "object",
                null);
        var document = new ContractDocumentSnapshot(
                "document", 0, null, null, null, null, null, null, List.of(source), null, null);
        return new ContractJobSnapshot(
                jobId.toString(),
                1L,
                2L,
                ExternalContractJobStatus.UPLOADING,
                List.of(document),
                null,
                null,
                null,
                null,
                null);
    }
}
