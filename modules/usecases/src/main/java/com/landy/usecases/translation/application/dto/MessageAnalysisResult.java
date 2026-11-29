package com.landy.usecases.translation.application.dto;

public record MessageAnalysisResult(
        TranslationLanguage sourceLanguage,
        String translationKo,
        String explanationKo,
        String draftKo,
        String analysisToken) {}
