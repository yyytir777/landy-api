package com.landy.admin.infra.solapi;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.solapi.sdk.message.dto.response.kakao.KakaoAlimtalkTemplateResponse;
import com.solapi.sdk.message.lib.Authenticator;
import com.solapi.sdk.message.lib.JsonSupport;
import com.solapi.sdk.message.lib.MessageServiceHelperKt;
import com.solapi.sdk.message.model.kakao.KakaoAlimtalkLinkType;
import com.solapi.sdk.message.model.kakao.KakaoAlimtalkMessageType;
import com.solapi.sdk.message.model.kakao.KakaoAlimtalkTemplateResponseButton;
import com.solapi.sdk.message.model.kakao.KakaoAlimtalkTemplateResponseQuickReply;
import com.solapi.sdk.message.service.MessageHttpService;
import com.solapi.shadow.okhttp3.MediaType;
import com.solapi.shadow.okhttp3.OkHttpClient;
import com.solapi.shadow.okhttp3.Request;
import com.solapi.shadow.retrofit2.Response;
import com.solapi.shadow.retrofit2.Retrofit;
import com.solapi.shadow.retrofit2.converter.kotlinx.serialization.KotlinSerializationConverterFactory;

import lombok.extern.slf4j.Slf4j;

import com.landy.admin.application.readmodel.AdminAlimtalkRemoteTemplate;

/**
 * 공급자에 등록된 승인 템플릿을 조회하는 관리자 전용 어댑터다.
 *
 * <p>발송 경로는 승인 원본을 읽지 않는다. 관리자 설정 가져오기·명시 동기화·원격 대조만 부르는 조회(GET) 전용 클라이언트다.
 * 유료 발송(POST)은 이 클라이언트를 거치지 않고 재제출을 막은 {@link AdminSolapiAlimtalkClient}로 보낸다.
 *
 * <p>SDK의 예외는 전부 checked인데 Kotlin이라 선언 없이 던진다({@code getKakaoAlimtalkTemplate}이 그렇다).
 * {@code RuntimeException}만 잡으면 자격증명 오류 같은 흔한 실패가 그대로 새어 나가므로 {@code Exception}을 잡는다.
 */
@Slf4j
@Component
public class AdminSolapiTemplateClient {

    private final MessageHttpService messageHttpService;

    @Autowired
    public AdminSolapiTemplateClient(
            @Value("${solapi.api-key:}") String apiKey, @Value("${solapi.api-secret:}") String apiSecret) {
        this(apiKey, apiSecret, "https://api.solapi.com");
    }

    AdminSolapiTemplateClient(String apiKey, String apiSecret, String baseUrl) {
        // 발송 클라이언트와 같은 전송 설정을 쓴다. 전체 왕복 상한이 없으면 공급자 지연이 관리자 요청 스레드를 붙든다.
        OkHttpClient client = new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(50, TimeUnit.SECONDS)
                .connectTimeout(50, TimeUnit.SECONDS)
                .readTimeout(50, TimeUnit.SECONDS)
                .writeTimeout(50, TimeUnit.SECONDS)
                .addNetworkInterceptor(chain -> {
                    com.solapi.shadow.okhttp3.Response response = chain.proceed(chain.request());
                    // 503 + Retry-After: 0 후속 GET은 연결 재시도 설정과 별개다. 설정·동기화당 조회 한 번을 유지한다.
                    return response.code() == 503
                            ? response.newBuilder().removeHeader("Retry-After").build()
                            : response;
                })
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    return chain.proceed(request.newBuilder()
                            .addHeader("Authorization", new Authenticator(apiKey, apiSecret).generateAuthInfo())
                            .build());
                })
                .build();
        messageHttpService = new Retrofit.Builder()
                .baseUrl(baseUrl)
                .addConverterFactory(KotlinSerializationConverterFactory.create(
                        JsonSupport.INSTANCE.getJson(), MediaType.get("application/json")))
                .client(client)
                .build()
                .create(MessageHttpService.class);
    }

    /** 승인 템플릿을 지금 조회한다. 없거나 조회에 실패하면 비어 있다. */
    public Optional<AdminAlimtalkRemoteTemplate> findRemoteTemplate(String templateId) {
        try {
            Response<KakaoAlimtalkTemplateResponse> response =
                    messageHttpService.getKakaoAlimtalkTemplate(templateId).execute();
            KakaoAlimtalkTemplateResponse template = MessageServiceHelperKt.handleApiResponse(response, "승인 템플릿 조회 실패");
            if (template == null) {
                return Optional.empty();
            }
            List<String> variableNames = template.getVariables() == null
                    ? List.of()
                    : template.getVariables().stream()
                            .map(KakaoAlimtalkTemplateResponse.KakaoAlimtalkTemplateVariable::getName)
                            .filter(Objects::nonNull)
                            // 조회 API는 bare name을 반환한다. 발송·미리보기 API의 #{...} 키로 통일한다.
                            .map(AdminSolapiTemplateClient::variableKey)
                            .toList();
            return Optional.of(new AdminAlimtalkRemoteTemplate(
                    template.getTemplateId(),
                    template.getName(),
                    template.getContent() == null ? "" : template.getContent(),
                    variableNames,
                    template.getStatus() == null ? null : template.getStatus().name(),
                    template.getEmphasizeType() == null
                            ? null
                            : template.getEmphasizeType().name(),
                    template.getEmphasizeTitle(),
                    template.getEmphasizeSubtitle(),
                    template.getChannelId(),
                    messageType(template.getMessageType()),
                    template.getExtra(),
                    template.getAd(),
                    template.getButtons() == null
                            ? List.of()
                            : template.getButtons().stream()
                                    .map(AdminSolapiTemplateClient::button)
                                    .toList(),
                    template.getQuickReplies() == null
                            ? List.of()
                            : template.getQuickReplies().stream()
                                    .map(AdminSolapiTemplateClient::quickReply)
                                    .toList(),
                    template.getDateUpdated()));
        } catch (Exception exception) {
            log.warn(
                    "승인 템플릿 조회 실패: templateId={}, exceptionType={}",
                    templateId,
                    exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private static String variableKey(String name) {
        return name.startsWith("#{") && name.endsWith("}") ? name : "#{" + name + "}";
    }

    /** SDK enum 이름은 BASIC 등이지만 저장 계약과 공급자 값은 BA/EX/AD/MI다. */
    private static String messageType(KakaoAlimtalkMessageType type) {
        if (type == null) return null;
        return switch (type) {
            case BASIC -> "BA";
            case EXTRA_INFO -> "EX";
            case CHANNEL_ADD -> "AD";
            case MIXED -> "MI";
        };
    }

    private static Map<String, Object> button(KakaoAlimtalkTemplateResponseButton button) {
        Map<String, Object> fields = actionLinks(
                button.getLinkMo(),
                button.getLinkPc(),
                button.getLinkAnd(),
                button.getLinkIos(),
                button.getChatExtra(),
                button.getTargetOut());
        put(
                fields,
                "buttonType",
                button.getButtonType() == null ? null : button.getButtonType().name());
        put(fields, "buttonName", button.getButtonName());
        return Map.copyOf(fields);
    }

    private static Map<String, Object> quickReply(KakaoAlimtalkTemplateResponseQuickReply reply) {
        Map<String, Object> fields = actionLinks(
                reply.getLinkMo(),
                reply.getLinkPc(),
                reply.getLinkAnd(),
                reply.getLinkIos(),
                reply.getChatExtra(),
                reply.getTargetOut());
        put(fields, "linkType", linkType(reply.getLinkType()));
        put(fields, "name", reply.getName());
        return Map.copyOf(fields);
    }

    private static Map<String, Object> actionLinks(
            String linkMo, String linkPc, String linkAnd, String linkIos, String chatExtra, Boolean targetOut) {
        Map<String, Object> fields = new LinkedHashMap<>();
        put(fields, "linkMo", linkMo);
        put(fields, "linkPc", linkPc);
        put(fields, "linkAnd", linkAnd);
        put(fields, "linkIos", linkIos);
        put(fields, "chatExtra", chatExtra);
        put(fields, "targetOut", targetOut);
        return fields;
    }

    private static void put(Map<String, Object> fields, String key, Object value) {
        if (value != null) fields.put(key, value);
    }

    private static String linkType(KakaoAlimtalkLinkType type) {
        if (type == null) return null;
        return switch (type) {
            case WEB_LINK -> "WL";
            case APP_LINK -> "AL";
            case BOT_KEYWORD -> "BK";
            case MESSAGE_DELIVERY -> "MD";
            case BUSINESS_CHANNEL -> "BC";
            case BOT_TRANSFER -> "BT";
        };
    }
}
