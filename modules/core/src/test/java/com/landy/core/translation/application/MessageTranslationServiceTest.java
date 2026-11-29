package com.landy.core.translation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.landy.core.translation.implementation.TranslationAdmission;
import com.landy.core.translation.implementation.TranslationManager;
import com.landy.core.translation.implementation.TranslationProvider;
import com.landy.core.translation.implementation.TranslationTokenManager;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.TranslationRateLimitException;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;

class MessageTranslationServiceTest {

    private static final Long OWNER = 42L;
    private static final Instant START = Instant.parse("2026-11-21T02:00:00Z");
    private static final Duration VALIDITY = Duration.ofMinutes(30);
    private static final String SIGNING_SECRET = "synthetic-test-only-translation-context-key";
    private final TranslationProvider provider = mock(TranslationProvider.class);
    private final TranslationAdmission admission = mock(TranslationAdmission.class);

    private TranslationTokenManager tokenManagerAt(Instant time) {
        return new TranslationTokenManager(Clock.fixed(time, ZoneOffset.UTC), SIGNING_SECRET, "", VALIDITY);
    }

    private MessageTranslationService serviceAt(Instant time) {
        return new MessageTranslationService(new TranslationManager(provider, tokenManagerAt(time), admission));
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "vi|Ngày mai lúc 3 giờ chiều được không?|Ngày mai tôi có thể đến lúc 5 giờ chiều. Giờ đó có tiện cho bạn không?",
                "zh-Hant|明天下午三點可以檢查鍋爐嗎？|我明天下午五點可以過去，您方便嗎？",
                "zh-Hans|明天下午三点可以检查锅炉吗？|我明天下午五点可以过去，您方便吗？",
                "ar|هل يمكن فحص المرجل غدًا الساعة الثالثة؟|أستطيع الحضور غدًا الساعة الخامسة مساءً. هل يناسبك ذلك؟"
            })
    void convertsOnlyTheReviewedReplyIntoTheDetectedLanguageAndScript(
            String language, String source, String translated) {
        String revised = "내일 오후 5시에 방문할 수 있습니다.\n괜찮으실까요?";
        when(provider.analyze(source))
                .thenReturn(new TranslationProvider.Analysis(
                        List.of(language), "내일 오후 3시에 방문해 주실 수 있나요?", "세입자가 오후 3시 방문을 요청했어요.", "방문 일정을 확인해 볼게요."));
        when(provider.translate(language, revised)).thenReturn(translated);
        MessageTranslationService service = serviceAt(START);
        var analysis = service.analyze(OWNER, new AnalyzeMessageCommand(source));
        var reply = service.reply(OWNER, new TranslateReplyCommand(analysis.analysisToken(), revised));

        assertThat(analysis.sourceLanguage().tag()).isEqualTo(language);
        assertThat(analysis.sourceLanguage().nameKo()).isNotBlank();
        assertThat(analysis.translationKo()).isEqualTo("내일 오후 3시에 방문해 주실 수 있나요?");
        assertThat(analysis.explanationKo()).isEqualTo("세입자가 오후 3시 방문을 요청했어요.");
        assertThat(analysis.draftKo()).isEqualTo("방문 일정을 확인해 볼게요.");
        assertThat(reply.targetLanguage()).isEqualTo(analysis.sourceLanguage());
        assertThat(reply.replyText()).isEqualTo(translated);
        verify(provider).analyze(source);
        verify(provider).translate(language, revised);
    }

    @Test
    void directKoreanTranslationRetainsSourcePunctuationWhitespaceAndLineBreaks() {
        String original = " 내일 오후 3시에는 집에 없습니다.\n오후 5시 이후에 방문해 주실 수 있나요? ";
        when(provider.analyze(original))
                .thenReturn(new TranslationProvider.Analysis(
                        List.of("ko-KR"), "다듬은 표현", "오후 5시 이후 방문을 요청해요.", "일정을 확인해 보겠습니다."));

        var result = serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand(original));

        assertThat(result.translationKo()).isEqualTo(original);
        assertThat(result.explanationKo()).isEqualTo("오후 5시 이후 방문을 요청해요.");
        verify(provider).analyze(original);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "영어와 중국어가 섞이면 중국어|en,zh-Hans|zh-Hans",
                "한국어와 베트남어가 섞이면 베트남어|ko,vi|vi",
                "한국어와 문자체계 없는 중국어가 섞이면 간체 중국어|ko,zh|zh-Hans",
                "한국어와 영어가 섞이면 영어|ko-KR,en-GB|en-GB",
                "세 언어를 섞으면 한국어와 영어 이외의 언어|en-US,ko,vi|vi",
                "한국어만 쓰면 한국어|ko|ko",
                "같은 우선순위에서는 주된 요청에 쓰인 언어|ko,ja,vi|ja",
                "문자체계 없는 중국어는 간체|zh|zh-Hans",
                "번체 표시는 유지|en,zh-Hant|zh-Hant",
                "판별 불가 표식은 후보에서 제외|ko,und|ko"
            })
    void analyzeAndReplyUseTheHighestPriorityWrittenLanguage(
            String caseName, String writtenLanguages, String expected) {
        String source = "synthetic mixed message";
        String revised = "내일 오후 5시에 방문할 수 있습니다.";
        when(provider.analyze(source))
                .thenReturn(new TranslationProvider.Analysis(
                        List.of(writtenLanguages.split(",")), "내일 방문해 주실 수 있나요?", "방문을 요청해요.", "확인해 볼게요."));
        when(provider.translate(expected, revised)).thenReturn("translated reply");
        MessageTranslationService service = serviceAt(START);

        var analysis = service.analyze(OWNER, new AnalyzeMessageCommand(source));
        var reply = service.reply(OWNER, new TranslateReplyCommand(analysis.analysisToken(), revised));

        assertThat(analysis.sourceLanguage().tag()).isEqualTo(expected);
        assertThat(analysis.translationKo()).isEqualTo(expected.equals("ko") ? source : "내일 방문해 주실 수 있나요?");
        assertThat(reply.targetLanguage().tag()).isEqualTo(expected);
        assertThat(reply.replyText()).isEqualTo(expected.equals("ko") ? revised : "translated reply");
    }

    @ParameterizedTest
    @CsvSource({
        "und,TRANSLATION_LANGUAGE_UNDETERMINED",
        "zh_Hans,TRANSLATION_UNAVAILABLE",
        "qaa,TRANSLATION_LANGUAGE_UNSUPPORTED"
    })
    void cannotIssueATokenWithoutAUsableReplyLanguage(String tag, ErrorCode errorCode) {
        when(provider.analyze("문의"))
                .thenReturn(new TranslationProvider.Analysis(List.of(tag), "문의", "문의해요.", "확인할게요."));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("문의")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(errorCode);
    }

    @Test
    void legitimateTranslationExpansionIsIndependentOfTheSummaryAndDraftLimit() {
        String direct = "문의".repeat(6000);
        when(provider.analyze("Hello"))
                .thenReturn(new TranslationProvider.Analysis(List.of("en"), direct, "방문을 요청해요.", "확인해 볼게요."));
        var result = serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("Hello"));
        assertThat(result.translationKo()).isEqualTo(direct);

        when(provider.analyze("Hello"))
                .thenReturn(new TranslationProvider.Analysis(List.of("en"), direct + "끝", "방문을 요청해요.", "확인해 볼게요."));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("Hello")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
    }

    @Test
    void reviewedKoreanReplyPreservesEvenWhitespaceWithoutAnotherPaidCall() {
        String token = tokenManagerAt(START).issue(OWNER, "ko-KR");
        String reviewed = " 오늘은 어렵습니다.\n내일 다시 연락 주시겠어요? ";
        var result = serviceAt(START).reply(OWNER, new TranslateReplyCommand(token, reviewed));

        assertThat(result.replyText()).isEqualTo(reviewed);
        assertThat(result.targetLanguage().tag()).isEqualTo("ko-KR");
        verifyNoInteractions(provider, admission);
    }

    @Test
    void contextFromAnotherAccountCannotTranslateOrConsumeAPermit() {
        String token = tokenManagerAt(START).issue(OWNER, "zh-Hant");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).reply(OWNER + 1, new TranslateReplyCommand(token, "확인해 볼게요.")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_CONTEXT_INVALID);
        verifyNoInteractions(provider, admission);
    }

    @Test
    void alteredContextIsNotAcceptedEvenForItsOwner() {
        String token = tokenManagerAt(START).issue(OWNER, "ar");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).reply(OWNER, new TranslateReplyCommand("x" + token, "아니요.")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_CONTEXT_INVALID);
        verifyNoInteractions(provider, admission);
    }

    @Test
    void atExpirationTheEditedDraftNeedsAFreshAnalysis() {
        String token = tokenManagerAt(START).issue(OWNER, "vi");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(
                        () -> serviceAt(START.plus(VALIDITY)).reply(OWNER, new TranslateReplyCommand(token, "늦겠습니다.")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_CONTEXT_EXPIRED);
        verifyNoInteractions(provider, admission);
    }

    @Test
    void usesUnicodeCodePointsForBothSourceAndReviewedReply() {
        String exact = "𠀋".repeat(3000);
        String tooLong = exact + "!";
        assertThat(new AnalyzeMessageCommand(exact).sourceText()).isEqualTo(exact);
        assertThat(new TranslateReplyCommand("context", exact).reviewedReplyKo())
                .isEqualTo(exact);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> new AnalyzeMessageCommand(tooLong))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> new TranslateReplyCommand("context", tooLong))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.REQUEST_BODY_INVALID);
    }

    @Test
    void digitsAndEmojiCannotEstablishAReplyLanguage() {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("3:00 🕒")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_LANGUAGE_UNDETERMINED);
        verifyNoInteractions(provider, admission);
    }

    @Test
    void releasesTheConcurrencyPermitWhenTheProviderCannotSupplyADraft() {
        UUID permit = UUID.randomUUID();
        when(admission.acquire(OWNER)).thenReturn(permit);
        when(provider.analyze("こんにちは"))
                .thenReturn(new TranslationProvider.Analysis(List.of("ja"), "안녕하세요.", "인사를 건네요.", ""));
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("こんにちは")))
                .extracting(BusinessException::getErrorCode)
                .isEqualTo(ErrorCode.TRANSLATION_UNAVAILABLE);
        verify(admission).release(permit);
    }

    @Test
    void rejectedAccountPermitDoesNotStartAProviderCall() {
        when(admission.acquire(OWNER)).thenThrow(new TranslationRateLimitException(20));
        assertThatExceptionOfType(TranslationRateLimitException.class)
                .isThrownBy(() -> serviceAt(START).analyze(OWNER, new AnalyzeMessageCommand("Hello")))
                .extracting(TranslationRateLimitException::getRetryAfterSeconds)
                .isEqualTo(20L);
        verify(provider, never()).analyze("Hello");
    }
}
