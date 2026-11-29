package com.landy.usecases.translation.application;

import com.landy.usecases.translation.application.dto.AnalyzeMessageCommand;
import com.landy.usecases.translation.application.dto.MessageAnalysisResult;
import com.landy.usecases.translation.application.dto.TranslateReplyCommand;
import com.landy.usecases.translation.application.dto.TranslatedReplyResult;

public interface MessageTranslationUseCase {

    MessageAnalysisResult analyze(Long userId, AnalyzeMessageCommand command);

    TranslatedReplyResult reply(Long userId, TranslateReplyCommand command);
}
