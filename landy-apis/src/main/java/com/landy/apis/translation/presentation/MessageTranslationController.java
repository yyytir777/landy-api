package com.landy.apis.translation.presentation;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import lombok.RequiredArgsConstructor;

import com.landy.apis.translation.presentation.dto.AnalyzeMessageRequest;
import com.landy.apis.translation.presentation.dto.TranslateReplyRequest;
import com.landy.usecases.translation.application.MessageTranslationUseCase;
import com.landy.usecases.translation.application.dto.MessageAnalysisResult;
import com.landy.usecases.translation.application.dto.TranslatedReplyResult;
import com.landy.web.auth.presentation.Auth;

@RestController
@RequiredArgsConstructor
@RequestMapping("/v1/message-translations")
public class MessageTranslationController {

    private final MessageTranslationUseCase translations;

    @PostMapping("/analyze")
    public ResponseEntity<MessageAnalysisResult> analyze(
            @Auth Long userId, @RequestBody AnalyzeMessageRequest request) {
        MessageAnalysisResult analysis = translations.analyze(userId, request.toCommand());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(analysis);
    }

    @PostMapping("/reply")
    public ResponseEntity<TranslatedReplyResult> reply(@Auth Long userId, @RequestBody TranslateReplyRequest request) {
        TranslatedReplyResult reply = translations.reply(userId, request.toCommand());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(reply);
    }
}
