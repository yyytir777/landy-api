package com.landy.core.translation.implementation;

import java.util.Comparator;
import java.util.IllformedLocaleException;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;

import com.landy.usecases.global.exception.BusinessException;
import com.landy.usecases.global.exception.ErrorCode;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.MessageAnalysisResult;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;
import com.landy.usecases.translation.application.dto.TranslatedReplyResult;
import com.landy.usecases.translation.application.dto.TranslationLanguage;

@Component
@RequiredArgsConstructor
public class TranslationManager {

    // Locale은 und를 빈 기본 언어로 표현한다. mul과 zxx도 답장에 쓸 개별 언어가 아니다.
    private static final Set<String> NON_SPECIFIC_LANGUAGES = Set.of("", "mul", "zxx");

    private final TranslationProvider provider;
    private final TranslationTokenManager tokens;
    private final TranslationAdmission admission;

    public MessageAnalysisResult analyze(Long userId, AnalyzeMessageCommand command) {
        if (command.sourceText().codePoints().noneMatch(Character::isLetter)) {
            throw BusinessException.of(ErrorCode.TRANSLATION_LANGUAGE_UNDETERMINED);
        }
        tokens.requireConfigured();
        provider.requireConfigured();
        UUID permit = admission.acquire(userId);
        try {
            TranslationProvider.Analysis analysis = provider.analyze(command.sourceText());
            Locale target = selectReplyLocale(analysis.languageTags());
            TranslationLanguage language = language(target);
            requireTranslationText(analysis.translationKo());
            requireKorean(analysis.explanationKo());
            requireKorean(analysis.draftKo());
            String translationKo = target.getLanguage().equals("ko") ? command.sourceText() : analysis.translationKo();
            String token = tokens.issue(userId, language.tag());
            return new MessageAnalysisResult(
                    language, translationKo, analysis.explanationKo(), analysis.draftKo(), token);
        } finally {
            admission.release(permit);
        }
    }

    public TranslatedReplyResult reply(Long userId, TranslateReplyCommand command) {
        Locale target = parseTag(tokens.verify(userId, command.analysisToken()));
        TranslationLanguage language = language(target);
        if (target.getLanguage().equals("ko")) {
            return new TranslatedReplyResult(language, command.reviewedReplyKo());
        }
        provider.requireConfigured();
        UUID permit = admission.acquire(userId);
        try {
            String reply = provider.translate(language.tag(), command.reviewedReplyKo());
            requireTranslationText(reply);
            return new TranslatedReplyResult(language, reply);
        } finally {
            admission.release(permit);
        }
    }

    private static Locale selectReplyLocale(List<String> tags) {
        // 정렬은 같은 우선순위 안에서 공급자가 보고한 요청 비중 순서를 유지한다.
        Locale selected = tags.stream()
                .map(TranslationManager::parseTag)
                .filter(locale -> !NON_SPECIFIC_LANGUAGES.contains(locale.getLanguage()))
                .sorted(Comparator.comparingInt(TranslationManager::replyPriority))
                .findFirst()
                .orElseThrow(() -> BusinessException.of(ErrorCode.TRANSLATION_LANGUAGE_UNDETERMINED));
        if (selected.getLanguage().equals("zh") && selected.getScript().isEmpty()) {
            return new Locale.Builder().setLocale(selected).setScript("Hans").build();
        }
        return selected;
    }

    private static int replyPriority(Locale locale) {
        return switch (locale.getLanguage()) {
            case "ko" -> 2;
            case "en" -> 1;
            default -> 0;
        };
    }

    private static Locale parseTag(String tag) {
        if (tag == null || tag.isBlank() || tag.length() > 64) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
        try {
            Locale locale = new Locale.Builder().setLanguageTag(tag).build();
            if (locale.hasExtensions()) {
                throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
            }
            return locale;
        } catch (IllformedLocaleException ignored) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
    }

    private static TranslationLanguage language(Locale locale) {
        if (locale.getDisplayLanguage(Locale.KOREAN).equals(locale.getLanguage())) {
            throw BusinessException.of(ErrorCode.TRANSLATION_LANGUAGE_UNSUPPORTED);
        }
        return new TranslationLanguage(locale.toLanguageTag(), locale.getDisplayName(Locale.KOREAN));
    }

    private static void requireTranslationText(String text) {
        if (text == null
                || text.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || text.codePointCount(0, text.length()) > 12000) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
    }

    private static void requireKorean(String text) {
        if (text == null
                || text.codePointCount(0, text.length()) > 3000
                || text.codePoints().noneMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HANGUL)) {
            throw BusinessException.of(ErrorCode.TRANSLATION_UNAVAILABLE);
        }
    }
}
