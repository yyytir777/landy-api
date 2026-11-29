package com.landy.apis.translation.presentation;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.landy.usecases.auth.application.AuthUseCase;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.MessageTranslationUseCase;
import com.landy.usecases.translation.application.TranslationRateLimitException;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.MessageAnalysisResult;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;
import com.landy.usecases.translation.application.dto.TranslatedReplyResult;
import com.landy.usecases.translation.application.dto.TranslationLanguage;
import com.landy.web.auth.presentation.AuthArgumentResolver;
import com.landy.web.auth.presentation.AuthInterceptor;
import com.landy.web.global.exception.GlobalExceptionHandler;

class MessageTranslationControllerTest {

    private final MessageTranslationUseCase translations = mock(MessageTranslationUseCase.class);
    private final TranslationLanguage vietnamese = new TranslationLanguage("vi", "베트남어");
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        AuthUseCase auth = mock(AuthUseCase.class);
        when(auth.authenticate("owner-access", false)).thenReturn(42L);
        mvc = MockMvcBuilders.standaloneSetup(new MessageTranslationController(translations))
                .setCustomArgumentResolvers(new AuthArgumentResolver())
                .addInterceptors(new AuthInterceptor(auth))
                .setControllerAdvice(new MessageTranslationErrorHandler(), new GlobalExceptionHandler(false))
                .build();
    }

    private MockHttpServletRequestBuilder request(String step, String body) {
        return post("/v1/message-translations/" + step)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    @Test
    void analyzeReturnsDirectTranslationSummaryAndEditableDraftInSameResponse() throws Exception {
        String original = "Ngày mai lúc 3 giờ chiều tôi không có nhà. Anh/chị có thể đến sau 5 giờ chiều không ạ?";
        String direct = "내일 오후 3시에는 집에 없습니다. 오후 5시 이후에 오실 수 있나요?";
        when(translations.analyze(42L, new AnalyzeMessageCommand(original)))
                .thenReturn(new MessageAnalysisResult(
                        vietnamese, direct, "오후 5시 이후 방문을 요청해요.", "일정을 확인해 보겠습니다.", "context"));
        mvc.perform(request("analyze", "{\"sourceText\":\"" + original + "\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.sourceLanguage.tag").value("vi"))
                .andExpect(jsonPath("$.sourceLanguage.nameKo").value("베트남어"))
                .andExpect(jsonPath("$.translationKo").value(direct))
                .andExpect(jsonPath("$.explanationKo").value("오후 5시 이후 방문을 요청해요."))
                .andExpect(jsonPath("$.draftKo").value("일정을 확인해 보겠습니다."))
                .andExpect(jsonPath("$.analysisToken").value("context"));
    }

    @Test
    void replyAcceptsReviewedKoreanAndReturnsTheCopyableBody() throws Exception {
        String finalText = "Ngày mai, 5 giờ chiều.\nAnh/chị thấy được không?";
        when(translations.reply(42L, new TranslateReplyCommand("context", "내일 오후 5시는 어떠세요?")))
                .thenReturn(new TranslatedReplyResult(vietnamese, finalText));
        mvc.perform(request("reply", """
                {"analysisToken":"context","reviewedReplyKo":"내일 오후 5시는 어떠세요?"}
                """).header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(jsonPath("$.targetLanguage.tag").value("vi"))
                .andExpect(jsonPath("$.targetLanguage.nameKo").value("베트남어"))
                .andExpect(jsonPath("$.replyText").value(finalText));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "analyze|{}", "analyze|{\"sourceText\":\"   \"}",
                "reply|{\"analysisToken\":\"t\",\"reviewedReplyKo\":\" \"}", "reply|{\"reviewedReplyKo\":\"안녕하세요\"}"
            })
    void invalidInputDoesNotReachTranslation(String step, String body) throws Exception {
        mvc.perform(request(step, body).header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(translations);
    }

    @ParameterizedTest
    @CsvSource({
        "TRANSLATION_LANGUAGE_UNDETERMINED,422,translation-language-undetermined",
        "TRANSLATION_UNAVAILABLE,503,translation-unavailable"
    })
    void analysisFailuresProvideTypesForMobileRecovery(ErrorCode code, int statusCode, String type) throws Exception {
        when(translations.analyze(42L, new AnalyzeMessageCommand("2020"))).thenThrow(BusinessException.of(code));
        mvc.perform(request("analyze", "{\"sourceText\":\"2020\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.type").value("/problems/" + type));
    }

    @Test
    void expiredContextTellsTheAppToReanalyzeTheSameMessage() throws Exception {
        when(translations.reply(42L, new TranslateReplyCommand("context", "안녕하세요")))
                .thenThrow(BusinessException.of(ErrorCode.TRANSLATION_CONTEXT_EXPIRED));
        mvc.perform(request("reply", "{\"analysisToken\":\"context\",\"reviewedReplyKo\":\"안녕하세요\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.type").value("/problems/translation-context-expired"));
    }

    @Test
    void accountLimitGivesTheAppTheEarliestRetryTime() throws Exception {
        when(translations.analyze(42L, new AnalyzeMessageCommand("hello")))
                .thenThrow(new TranslationRateLimitException(21));
        mvc.perform(request("analyze", "{\"sourceText\":\"hello\"}")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer owner-access"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "21"))
                .andExpect(jsonPath("$.type").value("/problems/translation-rate-limited"));
    }
}
