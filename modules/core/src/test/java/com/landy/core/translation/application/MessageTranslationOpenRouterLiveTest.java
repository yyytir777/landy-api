package com.landy.core.translation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import tools.jackson.databind.ObjectMapper;

import com.landy.core.translation.implementation.TranslationAdmission;
import com.landy.core.translation.implementation.TranslationManager;
import com.landy.core.translation.implementation.TranslationTokenManager;
import com.landy.core.translation.infra.openrouter.OpenRouterTranslationClient;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;

@EnabledIfEnvironmentVariable(named = "RUN_LIVE_MESSAGE_TRANSLATION", matches = "true")
class MessageTranslationOpenRouterLiveTest {

    private static final Pattern THREE_KOREAN = Pattern.compile("(오후\\s*(3|세)\\s*시|15\\s*(시|:\\s*00))");
    private static final Pattern AFTER_FIVE_KOREAN =
            Pattern.compile("(?:오후\\s*(?:5|다섯)\\s*시|17\\s*(?:시|:\\s*00))[^.!?\\n]{0,10}(?:이후|후에|후로|지나|넘|부터|\\s후)");
    // Include spelling variants commonly used for 17:00 (17h, 5 giờ chiều, năm giờ chiều).
    private static final Pattern FIVE_VIETNAMESE = Pattern.compile(
            "(?<![0-9])(?:17\\s*(?:h|g|gio|:00)|(?:5|nam)\\s*(?::00|h|g|gio)?\\s*(?:chieu|pm|p\\.m\\.))");
    private static final Pattern THREE_VIETNAMESE = Pattern.compile(
            "(?<![0-9])(?:15\\s*(?:h|g|gio|:00)|(?:3|ba)\\s*(?::00|h|g|gio)?\\s*(?:chieu|pm|p\\.m\\.))");

    private MessageTranslationService service() {
        String key = System.getenv().getOrDefault("MESSAGE_TRANSLATION_OPENROUTER_API_KEY", "");
        assertFalse(key.isBlank(), "실모델 실행에는 MESSAGE_TRANSLATION_OPENROUTER_API_KEY가 필요합니다.");
        String model = System.getenv().getOrDefault("MESSAGE_TRANSLATION_OPENROUTER_MODEL", "");
        var provider = new OpenRouterTranslationClient(
                new ObjectMapper(), URI.create("https://openrouter.ai/api/v1"), key, model, Duration.ofSeconds(25));
        var tokens = new TranslationTokenManager(
                Clock.systemUTC(), "synthetic-local-signing-key-for-live-test-only", "", Duration.ofMinutes(30));
        return new MessageTranslationService(
                new TranslationManager(provider, tokens, mock(TranslationAdmission.class)));
    }

    @Test
    void syntheticVietnameseInquiryBecomesAReviewedFivePmReply() {
        var service = service();
        var analysis = service.analyze(
                42L,
                new AnalyzeMessageCommand(
                        "Ngày mai lúc 3 giờ chiều tôi không có nhà. Anh/chị có thể đến kiểm tra nồi hơi sau 5 giờ chiều không ạ?"));
        String detectedTag = analysis.sourceLanguage().tag();
        assertEquals("vi", Locale.forLanguageTag(detectedTag).getLanguage(), "1차 작업에서 베트남어를 감지해야 합니다.");
        assertTrue(THREE_KOREAN.matcher(analysis.translationKo()).find(), "단순 번역은 오후 3시를 보존해야 합니다.");
        assertTrue(
                Pattern.compile("없|않|부재|외출|비우|비웁|비울|못")
                        .matcher(analysis.translationKo())
                        .find(),
                "단순 번역은 집에 없다는 부정 조건을 보존해야 합니다.");
        assertTrue(AFTER_FIVE_KOREAN.matcher(analysis.translationKo()).find(), "단순 번역은 오후 5시 이후의 조건을 보존해야 합니다.");
        assertTrue(AFTER_FIVE_KOREAN.matcher(analysis.explanationKo()).find(), "핵심 요약은 요청한 방문 시간대를 보존해야 합니다.");
        assertTrue(
                analysis.draftKo()
                        .codePoints()
                        .anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL),
                "편집 가능한 초안은 한국어여야 합니다.");

        var reply = service.reply(
                42L, new TranslateReplyCommand(analysis.analysisToken(), "내일 오후 5시에 방문할 수 있습니다. 괜찮으실까요?"));
        assertEquals(detectedTag, reply.targetLanguage().tag(), "2차 작업도 처음 감지한 베트남어 태그를 유지해야 합니다.");
        String normalized = Normalizer.normalize(reply.replyText().toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd');
        assertTrue(normalized.contains("mai"), "편집한 방문 날짜인 내일을 유지해야 합니다.");
        assertTrue(FIVE_VIETNAMESE.matcher(normalized).find(), "편집한 오후 5시 방문을 제안해야 합니다.");
        assertFalse(THREE_VIETNAMESE.matcher(normalized).find(), "편집본에 없는 오후 3시가 최종 답장에 들어갔습니다.");
        assertTrue(
                Pattern.compile("\\b(den|toi|ghe|sang|qua|tham)\\b")
                        .matcher(normalized)
                        .find(),
                "방문한다는 의사를 보존해야 합니다.");
        assertTrue(normalized.contains("?"), "가능한지 묻는 임대인의 질문을 유지해야 합니다.");
    }

    @Test
    void bilingualEnglishAndChineseInquiryGetsASimplifiedChineseReply() {
        var service = service();
        var analysis = service.analyze(
                42L, new AnalyzeMessageCommand("Could you check the lock tomorrow morning? 明天上午可以来检查门锁吗？"));
        assertEquals("zh-Hans", analysis.sourceLanguage().tag());

        var reply = service.reply(42L, new TranslateReplyCommand(analysis.analysisToken(), "내일 아침에 문을 열어 주세요."));
        assertEquals(analysis.sourceLanguage(), reply.targetLanguage());
        assertTrue(reply.replyText().contains("门"), "답장 본문에서 문(门)을 중국어 간체로 표현해야 합니다.");
    }
}
