package com.landy.contractocr.infra.lambda;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvocationType;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import com.landy.contractocr.application.ContractOcrAnalysisInvoker;
import com.landy.contractocr.application.ContractOcrAnalysisTask;

/**
 * AWS Lambda async invoke로 Contract OCR worker를 호출하는 구현체다.
 */
@Component("contractOcrAwsAnalysisInvoker")
@ConditionalOnProperty(name = "contract-ocr.analysis.enabled", havingValue = "true")
@RequiredArgsConstructor
public class AwsContractOcrAnalysisInvoker implements ContractOcrAnalysisInvoker {

    private static final int ACCEPTED = 202;

    private final LambdaClient lambdaClient;
    private final ObjectMapper objectMapper;
    private final ContractOcrLambdaProperties properties;

    @Override
    public void invoke(ContractOcrAnalysisTask task) {
        InvokeResponse response = lambdaClient.invoke(builder -> {
            builder.functionName(properties.getAnalysisFunctionName()).invocationType(InvocationType.EVENT);
            byte[] taskPayload = serialize(task);
            builder.payload(SdkBytes.fromByteArray(taskPayload));
        });
        if (response.statusCode() != ACCEPTED) {
            throw new IllegalStateException("계약서 OCR Lambda async invoke가 수락되지 않았습니다.");
        }
    }

    private byte[] serialize(ContractOcrAnalysisTask task) {
        try {
            return objectMapper.writeValueAsBytes(task);
        } catch (JacksonException exception) {
            throw new IllegalStateException("계약서 OCR worker event를 직렬화할 수 없습니다.", exception);
        }
    }
}
