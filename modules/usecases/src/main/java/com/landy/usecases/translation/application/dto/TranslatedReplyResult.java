package com.landy.usecases.translation.application.dto;

public record TranslatedReplyResult(TranslationLanguage targetLanguage, String replyText) {}
