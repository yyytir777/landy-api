package com.landy.admin.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

import org.hibernate.query.SemanticException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.data.core.TypeInformation;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.HandlerTypePredicate;

import com.landy.admin.AdminApplication;
import com.landy.admin.contractocr.presentation.ContractOcrCallbackController;
import com.landy.admin.contractocr.presentation.ContractOcrTaskController;
import com.landy.admin.global.exception.AdminErrorCode;
import com.landy.admin.global.exception.AdminErrorCodeHttpMapper;
import com.landy.admin.global.exception.AdminException;
import com.landy.admin.global.exception.AdminExceptionHandler;
import com.landy.contractocr.global.exception.ContractOcrErrorCode;
import com.landy.contractocr.global.exception.ContractOcrException;
import com.landy.contractocr.global.exception.ContractOcrRetryableException;
import com.landy.contractocr.global.exception.ContractStorageUnavailableException;

/**
 * 관리자·계약서 OCR 오류가 공용 {@code ErrorCode}로 내던 때와 같은 HTTP 상태·title·type·detail을 내는지 고정한다.
 *
 * <p>기대값은 web의 공용 오류 fixture에서 그대로 옮긴 표이며 매퍼로 만들지 않는다. 같은 이름 행이 web fixture와 같은지는
 * {@code AdminErrorCodeWebContractParityTest}가 대조한다. 처리기는 관리자 컨트롤러 패키지에만 적용되므로 시험용 컨트롤러도
 * 그 패키지에 둔다.
 */
class AdminErrorHttpContractTest {

    private static final String ADMIN_OWNER = "landy-admin";
    private static final String CONTRACT_OCR_OWNER = "contract-ocr";

    private static MockMvc mvc;

    @BeforeAll
    static void configureHttpBoundary() {
        // 관리자 handler의 예외는 다른 실행 모듈의 처리기 없이 관리자 처리기만으로 공용 problem과 같은 응답이 된다.
        mvc = MockMvcBuilders.standaloneSetup(new AdminErrorContractController())
                .setControllerAdvice(new AdminExceptionHandler(false))
                .build();
    }

    @Test
    void baselineCoversEveryAdminAndContractOcrErrorCodeExactlyOnce() throws IOException {
        List<ExpectedProblem> baseline = readBaseline();

        assertThat(baseline).hasSize(AdminErrorCode.values().length + ContractOcrErrorCode.values().length);
        assertThat(baseline.stream()
                        .filter(problem -> problem.owner().equals(ADMIN_OWNER))
                        .map(ExpectedProblem::code))
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(
                        Stream.of(AdminErrorCode.values()).map(Enum::name).toList());
        assertThat(baseline.stream()
                        .filter(problem -> problem.owner().equals(CONTRACT_OCR_OWNER))
                        .map(ExpectedProblem::code))
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrderElementsOf(
                        Stream.of(ContractOcrErrorCode.values()).map(Enum::name).toList());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyContracts")
    void keepsTheExistingHttpStatusTypeTitleAndDefaultDetail(ExpectedProblem expected) throws Exception {
        ProblemDetail problem = expected.toProblemDetail();

        ProblemDetail legacy =
                ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(expected.status()), expected.detail());
        legacy.setType(expected.type());
        assertThat(problem).isEqualTo(legacy);
        assertThat(problem.getTitle()).isEqualTo(expected.title());
        assertThat(problem.getProperties()).isNullOrEmpty();

        mvc.perform(get("/admin-error-contract/{owner}/{code}", expected.owner(), expected.code()))
                .andExpect(status().is(expected.status()))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(expected.status()))
                .andExpect(jsonPath("$.type").value(expected.type().toString()))
                .andExpect(jsonPath("$.title").value(expected.title()))
                .andExpect(jsonPath("$.detail").value(expected.detail()));
    }

    @Test
    void callerSelectedMessageBecomesTheDetailLikeSharedBusinessErrors() throws Exception {
        mvc.perform(get("/admin-error-contract/custom-detail"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value("/problems/alimtalk-template-variable-missing"))
                .andExpect(jsonPath("$.detail").value("값이 필요한 변수: #{납부액}"));
    }

    @Test
    void wrappedCauseKeepsTheDefaultDetail() throws Exception {
        mvc.perform(get("/admin-error-contract/with-cause"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.type").value("/problems/release-policy-invalid"))
                .andExpect(jsonPath("$.detail").value("릴리즈 정책 값이 올바르지 않습니다."));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("requestErrors")
    void requestErrorsOfAdminHandlersKeepTheCommonProblem(
            String description, RequestBuilder request, int status, String type, String detail) throws Exception {
        mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.type").value(type))
                .andExpect(jsonPath("$.detail").value(detail))
                .andExpect(jsonPath("$.errors").doesNotExist());
    }

    private static Stream<Arguments> requestErrors() {
        return Stream.of(
                Arguments.of(
                        "필수 query 누락",
                        get("/admin-error-contract/request/query"),
                        400,
                        "/problems/query-param-invalid",
                        "쿼리 파라미터 값이 올바르지 않습니다."),
                Arguments.of(
                        "query 타입 변환 실패",
                        get("/admin-error-contract/request/query").param("value", "abc"),
                        400,
                        "/problems/query-param-invalid",
                        "쿼리 파라미터 값이 올바르지 않습니다."),
                Arguments.of(
                        "경로 변수 타입 변환 실패",
                        get("/admin-error-contract/request/path/abc"),
                        400,
                        "/problems/path-variable-invalid",
                        "경로 변수 값이 올바르지 않습니다."),
                Arguments.of(
                        "query Bean Validation 실패",
                        get("/admin-error-contract/request/positive").param("size", "0"),
                        400,
                        "/problems/query-param-invalid",
                        "쿼리 파라미터 값이 올바르지 않습니다."),
                Arguments.of(
                        "필수 header 누락",
                        get("/admin-error-contract/request/header"),
                        400,
                        "/problems/invalid-request",
                        "요청이 올바르지 않습니다."),
                Arguments.of(
                        "본문 필드 검증 실패",
                        post("/admin-error-contract/request/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"),
                        400,
                        "/problems/request-body-invalid",
                        "요청 본문이 올바르지 않습니다."),
                Arguments.of(
                        "본문 JSON 파싱 실패",
                        post("/admin-error-contract/request/body")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{"),
                        400,
                        "/problems/request-body-invalid",
                        "요청 본문이 올바르지 않습니다."),
                Arguments.of(
                        "지원하지 않는 요청 본문 형식",
                        post("/admin-error-contract/request/body")
                                .contentType(MediaType.TEXT_PLAIN)
                                .content("name"),
                        415,
                        "/problems/unsupported-media-type",
                        "지원하지 않는 요청 본문 형식입니다."),
                Arguments.of(
                        "제공할 수 없는 응답 형식",
                        get("/admin-error-contract/request/query")
                                .param("value", "1")
                                .accept(MediaType.TEXT_PLAIN),
                        406,
                        "/problems/not-acceptable",
                        "요청한 응답 형식을 제공할 수 없습니다."),
                Arguments.of(
                        "공백 경로 변수",
                        get("/admin-error-contract/request/path/{id}", " "),
                        400,
                        "/problems/path-variable-invalid",
                        "경로 변수 값이 올바르지 않습니다."),
                Arguments.of(
                        "Spring Data가 해석하지 못한 정렬 속성",
                        get("/admin-error-contract/request/sort-property").param("sort", "nope"),
                        400,
                        "/problems/query-param-invalid",
                        "쿼리 파라미터 값이 올바르지 않습니다."),
                Arguments.of(
                        "JPQL 정렬에 붙은 속성 경로 해석 실패",
                        get("/admin-error-contract/request/sort-path").param("sort", "nope,desc"),
                        400,
                        "/problems/query-param-invalid",
                        "쿼리 파라미터 값이 올바르지 않습니다."),
                Arguments.of(
                        "정렬 입력이 없는 저장소 사용 오류",
                        get("/admin-error-contract/request/sort-path"),
                        500,
                        "/problems/internal-error",
                        "서버 내부에 오류가 발생했습니다"),
                Arguments.of(
                        "DB 일시 충돌",
                        get("/admin-error-contract/request/concurrency"),
                        503,
                        "/problems/transient-conflict",
                        "일시적인 처리 충돌이 발생했습니다. 잠시 후 다시 시도해주세요."),
                Arguments.of(
                        "처리되지 않은 예외",
                        get("/admin-error-contract/request/unhandled"),
                        500,
                        "/problems/internal-error",
                        "서버 내부에 오류가 발생했습니다"));
    }

    @Test
    void admissionSaturationKeepsTheCodeDetailAndRoundsRetryAfterUp() throws Exception {
        // web ContractOcrExceptionHandler와 같은 응답: 예외 메시지(코드 이름)가 아니라 코드 기본 메시지, 1.5초는 2초.
        mvc.perform(get("/admin-error-contract/admission-saturated"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "2"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("/problems/contract-ocr-global-contract-capacity-exceeded"))
                .andExpect(jsonPath("$.title").value("Too Many Requests"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.detail").value("계약서 분석 대기 용량이 가득 찼습니다."))
                .andExpect(jsonPath("$.instance").value("/admin-error-contract/admission-saturated"));
        mvc.perform(get("/admin-error-contract/admission-closed"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                .andExpect(jsonPath("$.type").value("/problems/contract-ocr-admission-closed"))
                .andExpect(jsonPath("$.detail").value("계약서 분석 접수가 일시 중단되었습니다."));
    }

    @Test
    void storageOutageUsesTheStorageCodeDetailInsteadOfTheExceptionMessage() throws Exception {
        mvc.perform(get("/admin-error-contract/storage-unavailable"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "7"))
                .andExpect(jsonPath("$.type").value("/problems/contract-ocr-storage-unavailable"))
                .andExpect(jsonPath("$.title").value("Service Unavailable"))
                .andExpect(jsonPath("$.detail").value("계약서 분석 저장소를 일시적으로 사용할 수 없습니다."));
    }

    @Test
    void retryableFailuresStayOutsideTheBusinessRejectionHierarchy() {
        // 자동 등록은 업무 거절만 잡아 종결하므로, 재시도 실패가 거절로 분류되면 재시도 없이 검수 대기에 남는다.
        assertThat(ContractOcrRetryableException.class.getSuperclass()).isEqualTo(RuntimeException.class);
        assertThat(new ContractStorageUnavailableException(Duration.ofSeconds(5), new IllegalStateException()))
                .hasMessage("계약서 저장소를 일시적으로 사용할 수 없습니다.")
                .extracting(exception -> exception.getClass().getSimpleName())
                .isEqualTo("ContractStorageUnavailableException");
    }

    @Test
    void handlerOnlyAppliesToControllersServedByLandyAdmin() {
        RestControllerAdvice advice = AdminExceptionHandler.class.getAnnotation(RestControllerAdvice.class);
        HandlerTypePredicate scope = HandlerTypePredicate.forBasePackage(advice.basePackages());

        assertThat(advice.basePackages())
                .containsExactlyInAnyOrder("com.landy.admin.presentation", "com.landy.admin.contractocr.presentation");
        assertThat(scope.test(AdminUserController.class)).isTrue();
        assertThat(scope.test(ContractOcrCallbackController.class)).isTrue();
        assertThat(scope.test(ContractOcrTaskController.class)).isTrue();
        // 관리자 presentation 밖의 타입(통합 실행의 사용자 경로 handler 포함)에는 관리자 오류 변환을 적용하지 않는다.
        assertThat(scope.test(AdminApplication.class)).isFalse();
    }

    private static Stream<ExpectedProblem> legacyContracts() throws IOException {
        return readBaseline().stream();
    }

    private static List<ExpectedProblem> readBaseline() throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(
                        AdminErrorHttpContractTest.class.getResourceAsStream("/admin-error-code-http-contract.tsv")),
                StandardCharsets.UTF_8))) {
            assertThat(reader.readLine()).isEqualTo("owner\tcode\tstatus\ttitle\ttype\tdetail");
            return reader.lines()
                    .map(line -> {
                        String[] columns = line.split("\t", -1);
                        assertThat(columns).hasSize(6);
                        assertThat(columns[0]).isIn(ADMIN_OWNER, CONTRACT_OCR_OWNER);
                        return new ExpectedProblem(
                                columns[0],
                                columns[1],
                                Integer.parseInt(columns[2]),
                                URI.create(columns[4]),
                                columns[3],
                                columns[5]);
                    })
                    .toList();
        }
    }

    private record ExpectedProblem(String owner, String code, int status, URI type, String title, String detail) {

        ProblemDetail toProblemDetail() {
            if (owner.equals(ADMIN_OWNER)) {
                AdminErrorCode errorCode = AdminErrorCode.valueOf(code);
                assertThat(errorCode.getMessage()).isEqualTo(detail);
                return AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
            }
            ContractOcrErrorCode errorCode = ContractOcrErrorCode.valueOf(code);
            assertThat(errorCode.getMessage()).isEqualTo(detail);
            return AdminErrorCodeHttpMapper.toProblemDetail(errorCode, errorCode.getMessage());
        }

        @Override
        public String toString() {
            return code;
        }
    }

    @RestController
    private static class AdminErrorContractController {

        @GetMapping("/admin-error-contract/{owner}/{code}")
        void fail(@PathVariable("owner") String owner, @PathVariable("code") String code) {
            if (owner.equals(ADMIN_OWNER)) {
                throw AdminException.of(AdminErrorCode.valueOf(code));
            }
            throw ContractOcrException.of(ContractOcrErrorCode.valueOf(code));
        }

        @GetMapping("/admin-error-contract/custom-detail")
        void failWithCustomDetail() {
            throw AdminException.of(AdminErrorCode.ALIMTALK_TEMPLATE_VARIABLE_MISSING, "값이 필요한 변수: #{납부액}");
        }

        @GetMapping("/admin-error-contract/with-cause")
        void failWithCause() {
            throw AdminException.of(AdminErrorCode.RELEASE_POLICY_INVALID, new IllegalArgumentException("invalid"));
        }

        @GetMapping("/admin-error-contract/admission-saturated")
        void failWithAdmissionSaturation() {
            throw new ContractOcrRetryableException(
                    ContractOcrErrorCode.CONTRACT_OCR_GLOBAL_CONTRACT_CAPACITY_EXCEEDED, Duration.ofMillis(1_500));
        }

        @GetMapping("/admin-error-contract/admission-closed")
        void failWithClosedAdmission() {
            throw new ContractOcrRetryableException(ContractOcrErrorCode.CONTRACT_OCR_ADMISSION_CLOSED, Duration.ZERO);
        }

        @GetMapping("/admin-error-contract/storage-unavailable")
        void failWithStorageOutage() {
            throw new ContractStorageUnavailableException(Duration.ofSeconds(7), new IllegalStateException("s3"));
        }

        @GetMapping("/admin-error-contract/request/query")
        Long query(@RequestParam Long value) {
            return value;
        }

        @GetMapping("/admin-error-contract/request/path/{id}")
        Long path(@PathVariable("id") Long id) {
            return id;
        }

        @GetMapping("/admin-error-contract/request/positive")
        int positive(@RequestParam @Positive int size) {
            return size;
        }

        @GetMapping("/admin-error-contract/request/header")
        String header(@RequestHeader("X-Probe") String probe) {
            return probe;
        }

        @PostMapping("/admin-error-contract/request/body")
        String body(@Valid @RequestBody ProbeBody body) {
            return body.name();
        }

        @GetMapping("/admin-error-contract/request/sort-property")
        void sortProperty() {
            throw new PropertyReferenceException("nope", TypeInformation.of(ProbeBody.class), List.of());
        }

        @GetMapping("/admin-error-contract/request/sort-path")
        void sortPath() {
            throw new InvalidDataAccessApiUsageException(
                    "Could not resolve attribute 'nope'", new SemanticException("Could not resolve attribute 'nope'"));
        }

        @GetMapping("/admin-error-contract/request/concurrency")
        void concurrency() {
            throw new CannotAcquireLockException("lock timeout");
        }

        @GetMapping("/admin-error-contract/request/unhandled")
        void unhandled() {
            throw new IllegalStateException("unexpected");
        }
    }

    private record ProbeBody(@NotBlank String name) {}
}
