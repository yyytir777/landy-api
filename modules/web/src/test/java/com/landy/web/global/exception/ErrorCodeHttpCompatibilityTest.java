package com.landy.web.global.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;

/**
 * 사용자 API의 104개 공개 오류 계약을 고정된 fixture와 비교한다. 매퍼로 기대값을 만들지 않는다.
 *
 * <p>관리자·선택 OCR 전용 오류의 같은 계약은 landy-admin의 {@code AdminErrorHttpContractTest}가 고정한다.
 */
class ErrorCodeHttpCompatibilityTest {

    private static MockMvc mvc;

    @BeforeAll
    static void configureHttpBoundary() {
        mvc = MockMvcBuilders.standaloneSetup(new ErrorContractController())
                .setControllerAdvice(new GlobalExceptionHandler(false))
                .build();
    }

    @Test
    void baselineCoversEveryExistingErrorCodeExactlyOnce() throws IOException {
        List<ExpectedProblem> baseline = readBaseline();

        assertThat(baseline.stream().map(ExpectedProblem::code))
                .doesNotHaveDuplicates()
                .containsExactlyInAnyOrder(ErrorCode.values());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("legacyContracts")
    void keepsTheExistingHttpStatusTypeTitleAndDefaultDetail(ExpectedProblem expected) throws Exception {
        ErrorCode code = expected.code();

        mvc.perform(get("/error-contract/{code}", code.name()))
                .andExpect(status().is(expected.status()))
                .andExpect(jsonPath("$.status").value(expected.status()))
                .andExpect(jsonPath("$.type").value(expected.type().toString()))
                .andExpect(jsonPath("$.title").value(expected.title()))
                .andExpect(jsonPath("$.detail").value(expected.detail()))
                .andExpect(jsonPath("$.instance").value("/error-contract/" + code.name()))
                .andExpect(jsonPath("$.*").value(org.hamcrest.Matchers.hasSize(5)));
    }

    private static Stream<ExpectedProblem> legacyContracts() throws IOException {
        return readBaseline().stream();
    }

    private static List<ExpectedProblem> readBaseline() throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                Objects.requireNonNull(
                        ErrorCodeHttpCompatibilityTest.class.getResourceAsStream("/error-code-http-contract.tsv")),
                StandardCharsets.UTF_8))) {
            assertThat(reader.readLine()).isEqualTo("code\tstatus\ttitle\ttype\tdetail");
            return reader.lines()
                    .map(line -> {
                        String[] columns = line.split("\t", -1);
                        assertThat(columns).hasSize(5);
                        return new ExpectedProblem(
                                ErrorCode.valueOf(columns[0]),
                                Integer.parseInt(columns[1]),
                                URI.create(columns[3]),
                                columns[2],
                                columns[4]);
                    })
                    .toList();
        }
    }

    private record ExpectedProblem(ErrorCode code, int status, URI type, String title, String detail) {

        @Override
        public String toString() {
            return code.name();
        }
    }

    @RestController
    private static class ErrorContractController {

        @GetMapping("/error-contract/{code}")
        void fail(@PathVariable("code") ErrorCode code) {
            throw BusinessException.of(code);
        }
    }
}
