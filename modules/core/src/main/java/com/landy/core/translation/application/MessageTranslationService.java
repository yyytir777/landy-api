package com.landy.core.translation.application;

import org.springframework.stereotype.Service;

import lombok.RequiredArgsConstructor;

import com.landy.core.translation.implementation.TranslationManager;
import com.landy.usecases.translation.application.MessageTranslationUseCase;
import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.MessageAnalysisResult;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;
import com.landy.usecases.translation.application.dto.TranslatedReplyResult;

@Service
@RequiredArgsConstructor
public class MessageTranslationService implements MessageTranslationUseCase {

    private final TranslationManager translationManager;

    @Override
    public MessageAnalysisResult analyze(Long userId, AnalyzeMessageCommand command) {
        return translationManager.analyze(userId, command);
    }

    @Override
    public TranslatedReplyResult reply(Long userId, TranslateReplyCommand command) {
        return translationManager.reply(userId, command);
    }
}
