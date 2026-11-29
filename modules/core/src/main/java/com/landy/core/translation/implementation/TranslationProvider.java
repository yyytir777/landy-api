package com.landy.core.translation.implementation;

import java.util.List;

/** 공급자에 대화 내용과 검토된 답장을 독립적으로 전달한다. */
public interface TranslationProvider {

    /** 언어 목록은 주된 요청에 쓰인 순서로 정렬하며, 비중이 같으면 원문에 먼저 나온 언어가 앞선다. */
    record Analysis(List<String> languageTags, String translationKo, String explanationKo, String draftKo) {}

    /** 설정이 필요한 공급자는 요청 횟수를 차감하기 전에 준비 상태를 확인한다. */
    default void requireConfigured() {}

    Analysis analyze(String sourceText);

    String translate(String languageTag, String reviewedReplyKo);
}
