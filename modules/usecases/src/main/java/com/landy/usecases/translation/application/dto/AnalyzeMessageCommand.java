package com.landy.usecases.translation.application.dto;

public record AnalyzeMessageCommand(String sourceText) {

    public AnalyzeMessageCommand {
        TranslationInput.requireMessage(sourceText);
    }
}
