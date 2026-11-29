package com.landy.core.rental.contract.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;

import com.landy.core.rental.contract.implementation.ContractAdmissionChecker;
import com.landy.core.rental.contract.implementation.ContractDocumentKeyFactory;
import com.landy.core.rental.contract.implementation.ContractIdGenerator;
import com.landy.core.rental.contract.implementation.ContractIdempotencyExecutor;
import com.landy.core.rental.contract.implementation.ContractJobAppender;
import com.landy.core.rental.contract.implementation.ContractJobCreationProcessor;
import com.landy.core.rental.contract.implementation.ContractJobReader;
import com.landy.core.rental.contract.implementation.ContractRequestHasher;
import com.landy.core.rental.contract.implementation.ContractRequestValidator;
import com.landy.core.rental.contract.implementation.ContractSourceVersionValidator;
import com.landy.core.rental.contract.implementation.ContractSubmissionWriter;
import com.landy.core.rental.contract.implementation.ContractUploadCompletionReader;
import com.landy.core.rental.contract.implementation.ContractUploadLinkIssuer;
import com.landy.core.rental.contract.implementation.ContractWorkflowMapper;
import com.landy.core.rental.contract.infra.persistence.ContractDocumentRepository;
import com.landy.core.rental.contract.infra.persistence.ContractJobRepository;
import com.landy.core.rental.contract.infra.persistence.ContractSourceRepository;
import com.landy.core.rental.property.infra.persistence.PropertyRepository;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.rental.contract.application.ContractJobListScope;
import com.landy.usecases.rental.contract.application.ContractJobPage;
import com.landy.usecases.rental.contract.application.dto.CreateContractDocumentCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractJobCommand;
import com.landy.usecases.rental.contract.application.dto.CreateContractSourceCommand;

@ExtendWith(MockitoExtension.class)
class ContractJobServiceScopeTest {

    private static final Instant NOW = Instant.parse("2026-08-02T10:00:00Z");

    @Mock
    private ContractJobRepository jobRepository;

    @Mock
    private ContractDocumentRepository documentRepository;

    @Mock
    private ContractSourceRepository sourceRepository;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private ContractDocumentKeyFactory s3KeyFactory;

    @Mock
    private ContractWorkflowMapper mapper;

    @Mock
    private ContractIdGenerator idGenerator;

    @Mock
    private ContractRequestHasher requestHasher;

    @Mock
    private ContractIdempotencyExecutor idempotencyExecutor;

    @Mock
    private ContractAdmissionChecker contractAdmissionChecker;

    private ContractJobService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        ContractJobReader jobReader =
                new ContractJobReader(jobRepository, documentRepository, sourceRepository, mapper, clock);
        ContractJobAppender jobAppender = new ContractJobAppender(
                org.mockito.Mockito.mock(com.landy.core.usage.implementation.UsageAllowanceManager.class),
                jobRepository,
                documentRepository,
                sourceRepository,
                propertyRepository,
                s3KeyFactory,
                mapper,
                idGenerator,
                contractAdmissionChecker,
                clock);
        ContractJobCreationProcessor creationProcessor = new ContractJobCreationProcessor(
                jobReader,
                jobAppender,
                idGenerator,
                requestHasher,
                idempotencyExecutor,
                new ContractRequestValidator());
        service = new ContractJobService(
                jobReader,
                creationProcessor,
                requestHasher,
                idempotencyExecutor,
                mock(ContractUploadLinkIssuer.class),
                mock(ContractSubmissionWriter.class),
                mock(ContractSourceVersionValidator.class),
                mock(ContractUploadCompletionReader.class));
    }

    @Test
    void activeScopeUsesActiveContractQuery() {
        PageRequest page = PageRequest.of(0, 20);
        given(jobRepository.findActiveJobs(7L, LocalDateTime.ofInstant(NOW, ZoneOffset.UTC), page))
                .willReturn(new SliceImpl<>(List.of()));

        ContractJobPage result = service.getJobs(7L, ContractJobListScope.ACTIVE, 1, 20);

        assertThat(result.items()).isEmpty();
        verify(jobRepository).findActiveJobs(7L, LocalDateTime.ofInstant(NOW, ZoneOffset.UTC), page);
    }

    @Test
    void recentScopeUsesAllRetainedJobsQuery() {
        PageRequest page = PageRequest.of(0, 20);
        given(jobRepository.findAllByUserIdAndDeletedAtIsNullOrderByUpdatedAtDescContractJobIdDesc(7L, page))
                .willReturn(new SliceImpl<>(List.of()));

        ContractJobPage result = service.getJobs(7L, ContractJobListScope.RECENT, 1, 20);

        assertThat(result.items()).isEmpty();
        verify(jobRepository).findAllByUserIdAndDeletedAtIsNullOrderByUpdatedAtDescContractJobIdDesc(7L, page);
    }

    @Test
    void createJobAcceptsBuildingPropertyOnly() {
        UUID jobId = UUID.randomUUID();
        given(idGenerator.generateUuid()).willReturn(jobId);
        given(requestHasher.hashPayload(any())).willReturn("payload-hash");
        given(idempotencyExecutor.execute(anyString(), any(), anyString(), anyString(), any(), any(), any()))
                .willAnswer(invocation -> invocation.<Supplier<?>>getArgument(5).get());
        CreateContractJobCommand command = new CreateContractJobCommand(
                41L,
                List.of(new CreateContractDocumentCommand(
                        List.of(new CreateContractSourceCommand(0, "image/jpeg", 100L, "checksum")))));

        assertThatThrownBy(() -> service.createPutJob(7L, "idempotency-key", command))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PROPERTY_NOT_FOUND);

        verify(propertyRepository).findByPropertyIdAndDeletedAtIsNull(41L);
    }
}
