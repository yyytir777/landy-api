package com.landy.core.translation.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.ObjectMapper;

import com.landy.core.translation.implementation.TranslationAdmission;
import com.landy.core.translation.implementation.TranslationManager;
import com.landy.core.translation.implementation.TranslationTokenManager;
import com.landy.core.translation.infra.openrouter.OpenRouterTranslationClient;
import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;

@EnabledIfEnvironmentVariable(named = "RUN_LIVE_TRANSLATION_LANGUAGE_EVAL", matches = "true")
class MessageTranslationLanguageDetectionLiveTest {

    private static MessageTranslationService service;

    @BeforeAll
    static void configureProvider() {
        String key = System.getenv().getOrDefault("MESSAGE_TRANSLATION_OPENROUTER_API_KEY", "");
        assertFalse(key.isBlank(), "언어 판별 실측에는 MESSAGE_TRANSLATION_OPENROUTER_API_KEY가 필요합니다.");
        var provider = new OpenRouterTranslationClient(
                new ObjectMapper(),
                URI.create("https://openrouter.ai/api/v1"),
                key,
                System.getenv().getOrDefault("MESSAGE_TRANSLATION_OPENROUTER_MODEL", ""),
                Duration.ofSeconds(25));
        var tokens = new TranslationTokenManager(
                Clock.systemUTC(), "synthetic-language-detection-evaluation-only", "", Duration.ofMinutes(30));
        service = new MessageTranslationService(
                new TranslationManager(provider, tokens, mock(TranslationAdmission.class)));
    }

    static Stream<Arguments> messages() {
        return Stream.of(
                Arguments.of("영어 · 수도 수리", "en", "Water is leaking under the sink. Could you send a plumber tomorrow?"),
                Arguments.of(
                        "베트남어 · 방문 시간",
                        "vi",
                        "Ngày mai lúc 3 giờ chiều tôi không có nhà. Anh/chị có thể đến sau 5 giờ chiều không ạ?"),
                Arguments.of("일본어 · 열쇠 수령", "ja", "週末に鍵を受け取りたいのですが、何時ごろ伺えばよいですか？"),
                Arguments.of("한국어 · 계량기 점검", "ko", "내일 오후에는 집을 비웁니다. 오전에 계량기를 점검해 주실 수 있을까요?"),
                Arguments.of("아랍어 · 온수 장애", "ar", "لا يعمل الماء الساخن منذ الصباح. هل يمكن إرسال فني غدًا؟"),
                Arguments.of("중국어 간체 · 난방 수리", "zh-Hans", "房间里的暖气坏了，请问什么时候能安排师傅维修？"),
                Arguments.of("중국어 번체 · 난방 수리", "zh-Hant", "房間裡的暖氣壞了，請問什麼時候能安排師傅維修？"),
                Arguments.of(
                        "베트남어와 영어 상품명 · 기기 오류",
                        "vi",
                        "Máy giặt LG báo lỗi trên ứng dụng SmartThinQ. Anh/chị có thể đến kiểm tra được không ạ?"),
                Arguments.of(
                        "영·중 병기 · 같은 요청 반복", "zh-Hans", "Could you check the boiler tomorrow morning? 明天上午您能检查一下锅炉吗？"),
                Arguments.of("한·베 병기", "vi", "내일은 집에 있어요. Anh/chị có thể đến sửa máy giặt không ạ?"),
                Arguments.of("한·중 병기 · 간체 기본값", "zh-Hans", "오후에 집에 있어요. 明天可以修水管？"),
                Arguments.of("한·영 병기", "en", "내일 집에 있어요. Could you send a plumber in the morning?"),
                Arguments.of("한국어와 영어 상품명", "ko", "LG SmartThinQ 앱에 오류가 뜨는데 세탁기 점검을 받을 수 있을까요?"),
                Arguments.of("상표와 숫자만 있는 메시지", "und", "LG 1234"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("messages")
    void classifiesSyntheticTenantRequests(String caseName, String expectedTag, String source) {
        Locale detected;
        try {
            var result = service.analyze(42L, new AnalyzeMessageCommand(source));
            detected = Locale.forLanguageTag(result.sourceLanguage().tag());
        } catch (BusinessException rejected) {
            if (rejected.getErrorCode() == ErrorCode.TRANSLATION_LANGUAGE_UNDETERMINED) {
                assertEquals(expectedTag, "und", caseName + " · 답장 언어를 고를 수 있는 표본에서 판별을 보류했습니다.");
                return;
            }
            if (rejected.getErrorCode() == ErrorCode.TRANSLATION_LANGUAGE_UNSUPPORTED) {
                fail(caseName + " · 지원 불가 응답입니다.");
            }
            fail(caseName + " · 처리 실패로 언어 판정을 평가할 수 없습니다. "
                    + rejected.getErrorCode().name());
            return;
        }
        if (expectedTag.equals("und")) {
            fail(caseName + " · 언어를 판별할 수 없는 표본에서 언어를 선택했습니다. " + detected.getLanguage());
        }
        Locale expected = Locale.forLanguageTag(expectedTag);
        assertEquals(expected.getLanguage(), detected.getLanguage(), caseName + " · 기본언어 오분류");
        if (!expected.getScript().isEmpty()) {
            assertEquals(expected.getScript(), detected.getScript(), caseName + " · 문자체계 누락 또는 오분류");
        }
    }
}
