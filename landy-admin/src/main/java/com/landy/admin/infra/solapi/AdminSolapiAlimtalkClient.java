package com.landy.admin.infra.solapi;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.solapi.sdk.message.dto.request.MultipleDetailMessageSendingRequest;
import com.solapi.sdk.message.dto.request.SendRequestConfig;
import com.solapi.sdk.message.dto.response.MultipleDetailMessageSentResponse;
import com.solapi.sdk.message.exception.SolapiEmptyResponseException;
import com.solapi.sdk.message.exception.SolapiMessageNotReceivedException;
import com.solapi.sdk.message.exception.SolapiUnknownException;
import com.solapi.sdk.message.lib.Authenticator;
import com.solapi.sdk.message.lib.JsonSupport;
import com.solapi.sdk.message.model.FailedMessage;
import com.solapi.sdk.message.model.Message;
import com.solapi.shadow.okhttp3.MediaType;
import com.solapi.shadow.okhttp3.OkHttpClient;
import com.solapi.shadow.okhttp3.Request;
import com.solapi.shadow.okhttp3.RequestBody;
import com.solapi.shadow.okio.BufferedSink;
import com.solapi.shadow.retrofit2.Call;
import com.solapi.shadow.retrofit2.Response;
import com.solapi.shadow.retrofit2.Retrofit;
import com.solapi.shadow.retrofit2.converter.kotlinx.serialization.KotlinSerializationConverterFactory;
import com.solapi.shadow.retrofit2.http.Body;
import com.solapi.shadow.retrofit2.http.POST;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 관리자 테스트 알림톡의 유료 제출 transport다. SDK의 요청·응답·인증 규칙을 재사용하되 HTTP 재제출을 차단한다.
 *
 * <p>SDK의 기본 메시지 서비스({@code DefaultMessageService})는 내부 클라이언트의 연결 재시도를 끌 수 없다. 한 번의 테스트
 * 발송 안에서 POST가 다시 전송되면 이중 과금이므로 SDK 응답 변환기를 사용하는 전용 HTTP 경계를 구성한다. 연결 재시도와 리다이렉트를
 * 끄고, 503 + Retry-After: 0 재전송도 막도록 본문을 재사용 금지로 표시하며, 전체 왕복을 50초로 제한한다. 사용자 경로의 알림톡
 * 제출과 같은 전송 설정이다. SDK가 번들한 transport 타입은 이 어댑터 밖으로 노출하지 않는다.
 */
@Component
public class AdminSolapiAlimtalkClient {

    private static final Set<String> TEMPLATE_OPTION_KEYS = Set.of("title", "buttons", "quickReplies");
    private static final Set<String> BUTTON_KEYS =
            Set.of("buttonType", "buttonName", "linkMo", "linkPc", "linkAnd", "linkIos", "chatExtra", "targetOut");
    private static final Set<String> QUICK_REPLY_KEYS =
            Set.of("linkType", "name", "linkMo", "linkPc", "linkAnd", "linkIos", "chatExtra", "targetOut");

    private final SendHttpService messageHttpService;
    private final ObjectMapper objectMapper;

    @Autowired
    public AdminSolapiAlimtalkClient(
            @Value("${solapi.api-key:}") String apiKey,
            @Value("${solapi.api-secret:}") String apiSecret,
            ObjectMapper objectMapper) {
        this(apiKey, apiSecret, "https://api.solapi.com", objectMapper);
    }

    AdminSolapiAlimtalkClient(String apiKey, String apiSecret, String baseUrl, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        OkHttpClient client = new OkHttpClient.Builder()
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .followSslRedirects(false)
                // 소켓별 timeout만으로는 전체 왕복 시간이 제한되지 않는다. 관리자 요청 스레드를 붙드는 실제 상한이다.
                .callTimeout(50, TimeUnit.SECONDS)
                .connectTimeout(50, TimeUnit.SECONDS)
                .readTimeout(50, TimeUnit.SECONDS)
                .writeTimeout(50, TimeUnit.SECONDS)
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    return chain.proceed(request.newBuilder()
                            .method(request.method(), oneShot(request.body()))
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
                .create(SendHttpService.class);
    }

    /** 503 + Retry-After: 0 재전송은 retryOnConnectionFailure와 별개여서 본문도 재사용 금지로 표시한다. */
    private static RequestBody oneShot(RequestBody body) {
        if (body == null) {
            return null;
        }
        return new RequestBody() {
            @Override
            public MediaType contentType() {
                return body.contentType();
            }

            @Override
            public long contentLength() throws IOException {
                return body.contentLength();
            }

            @Override
            public void writeTo(BufferedSink sink) throws IOException {
                body.writeTo(sink);
            }

            @Override
            public boolean isOneShot() {
                return true;
            }
        };
    }

    /** 메시지 1건을 그룹 요청으로 한 번만 제출한다. SDK는 오류를 선언되지 않은 checked 예외로 던진다. */
    /** 기존 일반 메시지는 추가 제목·액션 없이 SDK 직렬화 결과로 제출한다. */
    public MultipleDetailMessageSentResponse send(Message message, SendRequestConfig config) throws Exception {
        return send(message, config, null, Map.of());
    }

    /** 승인된 강조 제목을 요청별 JSON에 넣고 메시지 한 건을 재제출 없이 보낸다. null 제목은 wire에서 생략한다. */
    public MultipleDetailMessageSentResponse send(Message message, SendRequestConfig config, String title)
            throws Exception {
        return send(message, config, title, Map.of());
    }

    /** 승인 스냅샷에서 렌더링한 제목·공통 액션만 이번 요청의 카카오 옵션으로 보낸다. */
    public MultipleDetailMessageSentResponse send(
            Message message, SendRequestConfig config, String title, Map<String, Object> templateOptions)
            throws Exception {
        MultipleDetailMessageSendingRequest request = new MultipleDetailMessageSendingRequest(
                List.of(message), config.getScheduledDate(), Boolean.TRUE.equals(config.getShowMessageList()));
        request.setAllowDuplicates(Boolean.TRUE.equals(config.getAllowDuplicates()));
        return processResponse(messageHttpService
                .send(requestBody(request, title, templateOptions))
                .execute());
    }

    /** SDK의 채널·템플릿·변수 직렬화를 보존하고 허용된 추가 옵션만 요청 로컬 JSON에 반영한다. */
    private RequestBody requestBody(
            MultipleDetailMessageSendingRequest request, String title, Map<String, Object> templateOptions) {
        Map<String, Object> extras = templateOptions == null ? Map.of() : templateOptions;
        if (!TEMPLATE_OPTION_KEYS.containsAll(extras.keySet())
                || (extras.containsKey("title") && !Objects.equals(extras.get("title"), title))) {
            throw new IllegalArgumentException("승인 제목·버튼·바로연결 외의 카카오 옵션은 변경할 수 없습니다.");
        }
        String json = JsonSupport.INSTANCE
                .getJson()
                .encodeToString(MultipleDetailMessageSendingRequest.Companion.serializer(), request);
        if (title != null || !extras.isEmpty()) {
            JsonNode payload = objectMapper.readTree(json);
            JsonNode kakaoOptions = payload.path("messages").path(0).path("kakaoOptions");
            if (!(kakaoOptions instanceof ObjectNode options)) {
                throw new IllegalArgumentException("승인 제목·액션에는 카카오 메시지 옵션이 필요합니다.");
            }
            if (title != null) options.put("title", title);
            for (String key : List.of("buttons", "quickReplies")) {
                if (extras.containsKey(key)) putActions(options, key, extras.get(key));
            }
            json = objectMapper.writeValueAsString(payload);
        }
        return RequestBody.create(json, MediaType.get("application/json"));
    }

    /** 공식 공급자 응답과 발송 API가 공유하는 액션 필드만 복사하고 없는 배열은 wire에서 생략한다. */
    private void putActions(ObjectNode options, String key, Object value) {
        if (value == null) {
            options.remove(key);
            return;
        }
        if (!(value instanceof List<?> actions)) {
            throw new IllegalArgumentException("승인 액션은 배열이어야 합니다.");
        }
        if (actions.isEmpty()) {
            options.remove(key);
            return;
        }
        Set<String> allowedKeys = "buttons".equals(key) ? BUTTON_KEYS : QUICK_REPLY_KEYS;
        ArrayNode payload = objectMapper.createArrayNode();
        for (Object action : actions) {
            if (!(action instanceof Map<?, ?> fields) || !allowedKeys.containsAll(fields.keySet())) {
                throw new IllegalArgumentException("공식 발송 계약에 없는 액션 필드입니다.");
            }
            ObjectNode mapped = objectMapper.createObjectNode();
            for (Map.Entry<?, ?> field : fields.entrySet()) {
                Object fieldValue = field.getValue();
                if (fieldValue == null) continue;
                String fieldName = (String) field.getKey();
                if ("targetOut".equals(fieldName)
                        ? !(fieldValue instanceof Boolean)
                        : !(fieldValue instanceof String)) {
                    throw new IllegalArgumentException("승인 액션 필드의 형식이 올바르지 않습니다.");
                }
                mapped.set(fieldName, objectMapper.valueToTree(fieldValue));
            }
            String name = "buttons".equals(key) ? "buttonName" : "name";
            String type = "buttons".equals(key) ? "buttonType" : "linkType";
            if (!mapped.hasNonNull(name) || !mapped.hasNonNull(type)) {
                throw new IllegalArgumentException("승인 액션의 이름과 유형이 필요합니다.");
            }
            payload.add(mapped);
        }
        options.set(key, payload);
    }

    /** raw 본문에서도 SDK processSendRequest의 전체 거절·빈 응답·HTTP 오류 예외 계약을 유지한다. */
    private MultipleDetailMessageSentResponse processResponse(Response<MultipleDetailMessageSentResponse> response)
            throws Exception {
        if (!response.isSuccessful()) {
            String error = response.errorBody() == null
                    ? "Server error encountered"
                    : response.errorBody().string();
            throw new SolapiUnknownException(error);
        }
        MultipleDetailMessageSentResponse body = response.body();
        if (body == null) {
            throw new SolapiEmptyResponseException("서버로부터 아무 응답을 받지 못했습니다.");
        }
        Integer total = body.getGroupInfo() == null || body.getGroupInfo().getCount() == null
                ? null
                : body.getGroupInfo().getCount().getTotal();
        List<FailedMessage> failures = body.getFailedMessageList();
        if (!failures.isEmpty() && (total == null ? 0 : total) == failures.size()) {
            SolapiMessageNotReceivedException rejection = new SolapiMessageNotReceivedException("메시지 발송 접수에 실패했습니다.");
            rejection.setFailedMessageList(failures);
            throw rejection;
        }
        return body;
    }

    /** SDK 응답 변환기는 재사용하고 발송 본문만 요청별 raw JSON으로 받는다. */
    private interface SendHttpService {
        /** SDK 1.2.0과 같은 고속 접수 경로로 준비한 본문을 한 번 실행할 Call을 만든다. */
        @POST("/messages/v4/send-many/fast")
        Call<MultipleDetailMessageSentResponse> send(@Body RequestBody request);
    }
}
