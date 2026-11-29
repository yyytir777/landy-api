# API

랜디 HTTP API의 공통 규약과 엔드포인트 목록. 요청·응답 본문은 실행 중인 서버의 Scalar 문서가 제공하고, 이 문서는 어디에 무엇이 있는지만 보여줌.

## 한눈에

| 항목 | 내용 |
|---|---|
| 경로·버전 | 업무 API는 `/v1/**` 하나만 씀. 예외는 `/app/bootstrap`, `/webhooks/**`, `/internal/v1/**`, `/actuator/**` |
| 사용자 인증 | 소셜 로그인으로 받은 JWT access token을 `Authorization: Bearer`로 보냄 |
| 관리자 인증 | 같은 사용자 JWT에 DB의 `role = ADMIN` 확인을 더함 (`/v1/admin/**`) |
| 내부·webhook 인증 | 요청 본문 HMAC-SHA256 서명 헤더 |
| 성공 응답 | 래퍼 없이 데이터를 그대로 반환. `null` 필드는 생략 |
| 오류 응답 | RFC 9457 `ProblemDetail`. 클라이언트는 `type`으로 분기 |
| 대화형 문서 | `/scalar` (Scalar UI), `/v3/api-docs` (OpenAPI JSON). `landy-apis` 실행에서만 열리고 관리자 API는 빠져 있음. 운영은 Nginx가 허용 IP 대역 밖 요청을 404로 막음 |
| 코드 위치 | 사용자 `landy-apis/src/main/java/com/landy/apis/**/presentation/`, 관리자 `landy-admin/src/main/java/com/landy/admin/presentation/`, 공통 HTTP `modules/web/` |

## 인증

보호 API는 `Authorization: Bearer <accessToken>`을 요구. `AuthInterceptor`가 토큰을 검증해 userId를 요청 속성에 두고, 컨트롤러는 `@Auth Long userId`로 받음.
access token은 30분, refresh token은 60일 유효하며 refresh token은 쓸 때마다 회전.

```mermaid
sequenceDiagram
    participant App as 앱
    participant Api as landy-apis
    App->>Api: POST /v1/auth/login 소셜 토큰
    Api-->>App: SUCCESS, accessToken, refreshToken
    App->>Api: 보호 API 호출, Bearer accessToken
    Api-->>App: 401 access-token-expired
    App->>Api: POST /v1/auth/refresh, refreshToken
    Api-->>App: 새 accessToken, refreshToken
    Note over App,Api: refresh도 401이면 재로그인
```

- 전화번호가 없는 신규 사용자는 로그인 응답이 `PHONE_REQUIRED`. `phone-verifications`로 DRAFT 토큰을 받고 `confirm`에서 정식 토큰 쌍을 받음.
- DRAFT 토큰은 `/v1/auth/phone-verifications/confirm`과 `/v1/auth/logout`만 호출할 수 있음. 그 밖은 403 `phone-verification-required`.
- 회전으로 폐기된 refresh token을 다시 쓰면 401 `refresh-token-not-found`. 동시 갱신은 첫 요청만 성공.
- 건물·호실·계약·납부 같은 리소스의 소유권은 서버가 검증. 남의 리소스는 API에 따라 403 또는 404.

공개 경로는 `WebMvcConfig.WHITE_LIST`(`modules/web/src/main/java/com/landy/web/global/config/WebMvcConfig.java`)에만 선언.

- 앱·인증: `/app/bootstrap`, `/v1/auth/login`, `/v1/auth/phone-verifications`, `/v1/auth/refresh`
- 집수리 업체 목록·지도: `/v1/maintenance-vendors`, `/v1/maintenance-vendors/map`, `/v1/maintenance-vendors/map/clusters` (업체 상세는 인증 필요)
- 외부 연동·문서: `/webhooks/revenuecat`(서명으로 자체 인증), `/v3/api-docs/**`, `/scalar/**`, `/error`

`/v1/admin/**`는 landy-admin이 `landy.web.excluded-path-patterns`로 선언해 사용자 인증을 건너뛰고 자기 인증으로 처리.

## 공통 응답 형식

성공·실패는 HTTP 상태 코드로만 판단. 성공 본문은 데이터 객체 그대로이고, 실패 본문은 아래 형태.

```json
{
  "type": "/problems/tenant-not-found",
  "title": "Not Found",
  "status": 404,
  "detail": "임차인을 찾을 수 없습니다."
}
```

`type`은 화면별 분기 기준, `title`은 HTTP 표준 문구, `detail`은 사용자에게 그대로 보여줘도 되는 문구.
모든 응답에 추적용 `X-Request-Id` 헤더가 붙음. 지원 문의 때 전달하는 값이며 멱등 키가 아님. 중복 실행을 막는 API는 `Idempotency-Key` 헤더를 따로 받음.

| 상태 | 쓰임 |
|---|---|
| 200 · 201 · 202 · 204 | 조회·수정 · 생성 · 비동기 작업 접수 · 본문 없는 성공 |
| 400 | 요청 형식·필수값·타입 오류 |
| 401 | 토큰 없음·무효·만료, webhook 서명 실패 |
| 403 | 소유자가 아님, 전화번호 인증 전, 관리자 아님 |
| 404 · 410 | 대상 없음 · 만료된 번역 문맥 |
| 409 | 상태 충돌·중복, 무료 이용 횟수 소진 |
| 422 | 형식은 맞지만 업무 규칙 위반 (종료일이 시작일보다 빠름, 미래 납부일 등) |
| 429 | 처리 한도 초과 (계약서 업로드·번역 호출 한도, Nginx 요청 제한) |
| 500 · 502 · 503 | 내부 오류 · 외부 공급자 호출 실패 · 일시 중단, 외부 저장소 장애, DB 일시 충돌 |

**오류 코드 규칙**

- 사용자 경로의 오류는 usecases `ErrorCode` enum 상수 하나이고 기본 `detail` 메시지를 가짐 (`modules/usecases/src/main/java/com/landy/usecases/global/exception/ErrorCode.java`). HTTP 상태는 web `ErrorCodeHttpMapper`가 `switch`로 빠짐없이 매핑 — 상수를 추가하면 상태를 정해야 컴파일됨.
- `type`은 `/problems/` + 상수 이름 소문자에서 `_`를 `-`로 바꾼 값 (`TENANT_NOT_FOUND` → `/problems/tenant-not-found`). 이름을 바꾸면 계약이 바뀜.
- 이름은 `<도메인>_NOT_FOUND`(404), `<도메인>_FORBIDDEN`(403), `..._DUPLICATED`·`..._CONFLICT`(409), `..._INVALID`(400 또는 422) 패턴을 따름.
- landy-admin은 `AdminErrorCode`·`ContractOcrErrorCode`로 같은 이름·메시지·상태의 같은 본문을 만듦.

| type | 상태 | 뜻 |
|---|---|---|
| `/problems/request-body-invalid` | 400 | 본문을 읽을 수 없거나 필드 검증 실패 |
| `/problems/query-param-invalid` | 400 | 쿼리 파라미터 누락·변환·검증 실패 |
| `/problems/access-token-missing` | 401 | 토큰이 없거나 `Bearer` 형식이 아님 |
| `/problems/access-token-invalid` | 401 | 서명 무효·파싱 실패·refresh token을 access로 사용 |
| `/problems/access-token-expired` | 401 | access token 만료. refresh로 갱신 |
| `/problems/refresh-token-expired` | 401 | refresh token 만료. 재로그인 |
| `/problems/refresh-token-not-found` | 401 | 회전·로그아웃으로 폐기된 refresh token |
| `/problems/phone-verification-required` | 403 | DRAFT 사용자의 보호 API 호출 |
| `/problems/usage-allowance-exhausted` | 409 | 알림톡·계약서 무료 이용 횟수 소진 |
| `/problems/internal-error` | 500 | 서버 내부 오류 (`detail`은 일반 문구) |
| `/problems/transient-conflict` | 503 | DB 데드락·락 타임아웃. 같은 요청을 재시도 |

## 페이징과 값 형식

목록은 `items` 배열을 담은 객체. 페이징 목록은 전체 건수 없이 `page`·`size`·`hasNext`를 함께 줌.
`page`는 1부터(생략하면 1), `size` 기본값과 상한은 API마다 다름(대부분 기본 10). 컨트롤러는 `@Pagination PaginationRequest`로 받음.

값 형식: 금액은 정수 원화(`Long`), 날짜 `yyyy-MM-dd`, 월 `yyyy-MM`, 시각은 ISO-8601(오프셋 없는 값은 Asia/Seoul 기준), ID는 숫자(`Long`)이고 계약서 업로드·파일·문서만 UUID.

## 사용자 API

경로의 `{tenantId}`는 임대계약(Tenant) ID. 공개 경로 외에는 모두 access token이 필요.

### 앱·인증·내 계정

| Method | Path | 설명 |
|---|---|---|
| POST | `/app/bootstrap` | 앱 버전으로 강제·권장 업데이트 여부를 판정 |
| POST | `/v1/auth/login` | 카카오·구글·Apple 토큰으로 로그인 |
| POST | `/v1/auth/phone-verifications` | 가입 초안(DRAFT)을 만들고 인증번호를 보냄 |
| POST | `/v1/auth/phone-verifications/confirm` | 인증번호를 확인해 가입을 마침 |
| POST | `/v1/auth/refresh` | refresh token을 회전해 새 토큰 쌍을 받음 |
| DELETE | `/v1/auth/logout` | refresh token과 기기 FCM 토큰을 지움 |
| GET | `/v1/me` | 내 정보 |
| PATCH | `/v1/me/onboarding` | 온보딩 완료 기록 |
| GET | `/v1/me/notification` | 알림 수신 설정 조회 |
| PATCH | `/v1/me/notification` | 납부일·미납 알림, 알림톡 전체 토글 변경 |
| POST | `/v1/me/fcm-tokens` | 기기 FCM 토큰 등록 |
| POST | `/v1/me/withdrawal` | 탈퇴 사유와 함께 회원 탈퇴 |
| DELETE | `/v1/me` | 사유 없이 회원 탈퇴. 데이터 처리는 [ACCOUNT_DELETION.md](ACCOUNT_DELETION.md) |

### 건물·호실·임대계약

| Method | Path | 설명 |
|---|---|---|
| GET | `/v1/properties` | 내 건물 목록 |
| POST | `/v1/properties` | 건물 추가 |
| GET | `/v1/properties/{propertyId}` | 건물 상세 |
| PATCH | `/v1/properties/{propertyId}` | 건물 이름·주소 수정 |
| DELETE | `/v1/properties/{propertyId}` | 건물 삭제. 계약이 남았거나 마지막 건물이면 거절 |
| GET | `/v1/properties/{propertyId}/billing-summary` | 선택 월의 수납 상태별 금액 |
| GET | `/v1/properties/{propertyId}/rooms` | 호실 목록과 현재 세입자 요약 |
| POST | `/v1/properties/{propertyId}/rooms` | 공실 호실 추가 |
| GET | `/v1/rooms/{roomId}` | 호실 상세 |
| PATCH | `/v1/rooms/{roomId}` | 호실 이름 수정 |
| DELETE | `/v1/rooms/{roomId}` | 호실 삭제. 계약이 있으면 거절 |
| GET | `/v1/rooms/{roomId}/rental-contracts` | 호실의 과거·현재·미래 임대계약 |
| GET | `/v1/rooms/{roomId}/memos` | 호실 메모 목록 (고정 메모 먼저) |
| POST | `/v1/rooms/{roomId}/memos` | 메모 작성. 세입자 스냅샷 첨부 가능 |
| PATCH | `/v1/rooms/{roomId}/memos/{roomMemoId}` | 메모 내용 수정 |
| PATCH | `/v1/rooms/{roomId}/memos/{roomMemoId}/pin` | 메모 고정·해제 |
| DELETE | `/v1/rooms/{roomId}/memos/{roomMemoId}` | 메모 삭제 |
| GET | `/v1/rental-contracts` | 임대계약 목록 |
| POST | `/v1/rental-contracts` | 주거·상가·주차 계약 등록 |
| GET | `/v1/rental-contracts/room-availability` | 호실·계약 기간이 기존 계약과 겹치는지 확인 |
| GET | `/v1/rental-contracts/{tenantId}` | 임대계약 상세 |
| PATCH | `/v1/rental-contracts/{tenantId}` | 임대계약 수정 |
| DELETE | `/v1/rental-contracts/{tenantId}` | 임대계약 삭제 |
| GET | `/v1/rental-contracts/{tenantId}/summary` | 선택 월의 납부 상태와 금액 |
| GET | `/v1/rental-contracts/{tenantId}/billings` | 청구 월과 실제 납부를 합친 월별 목록 |
| GET | `/v1/rental-contracts/{tenantId}/collection` | 계약 전 기간의 미정산 회차와 금액 |
| PATCH | `/v1/rental-contracts/{tenantId}/notification` | 이 계약의 납부 알림 수신 여부 |
| GET | `/v1/rental-contracts/{tenantId}/contract.pdf` | 계약 값을 채운 표준계약서 PDF |

### 청구·납부·지출·임대 현황

| Method | Path | 설명 |
|---|---|---|
| GET | `/v1/payments` | 납부 내역 목록. `tenantId`로 한 계약만 조회 |
| POST | `/v1/payments` | 납부 등록 |
| POST | `/v1/payments/batch` | 여러 납부를 한 트랜잭션으로 등록 |
| POST | `/v1/payments/settlements` | 도래한 미납 월을 한 번에 완납 처리 |
| PATCH | `/v1/payments/{paymentId}` | 납부 수정 |
| DELETE | `/v1/payments/{paymentId}` | 납부 삭제 |
| GET | `/v1/expenses` | 월·기간 지출 목록. `expenseId`·`scheduledDate`를 주면 일회성 지출 또는 정기 회차 상세 |
| POST | `/v1/expenses` | 일회성·정기 지출 등록 |
| PUT | `/v1/expenses` | 이번만 또는 이번 및 이후 회차 수정 (`scope`) |
| DELETE | `/v1/expenses` | 이번만 또는 이번 및 이후 회차 삭제 |
| GET | `/v1/rental/summary` | 수입·지출·순수익, 수납 상태별 금액, 전월 비교와 추이 |
| GET | `/v1/rental/calendar` | 월별 납부 예정일·계약 만기 달력 |

### 알림·알림톡·문자·연락처 ([NOTIFICATIONS.md](NOTIFICATIONS.md))

| Method | Path | 설명 |
|---|---|---|
| GET | `/v1/notifications` | 인앱 알림 목록 |
| GET | `/v1/notifications/unread-count` | 읽지 않은 알림 수 |
| GET | `/v1/notifications/{notificationId}` | 알림 상세 (읽음 처리하지 않음) |
| PATCH | `/v1/notifications/{notificationId}/read` | 한 건 읽음 |
| PATCH | `/v1/notifications/read` | 일괄 읽음 |
| DELETE | `/v1/notifications/{notificationId}` | 알림 삭제 |
| PATCH | `/v1/rental-contracts/{tenantId}/alimtalk` | 이 계약의 납부일 알림톡 수신 여부 |
| PATCH | `/v1/rental-contracts/alimtalk` | 모든 계약의 납부일 알림톡 일괄 변경 |
| GET | `/v1/rental-contracts/{tenantId}/alimtalk/preview` | 지금 보낼 내용 또는 보낼 수 없는 사유 |
| POST | `/v1/rental-contracts/{tenantId}/alimtalk/overdue` | 미납 안내 알림톡 발송 |
| GET | `/v1/sms-templates` | 문자 템플릿 목록 |
| POST | `/v1/sms-templates` | 템플릿 생성 |
| PATCH | `/v1/sms-templates/{smsTemplateId}` | 템플릿 수정 |
| DELETE | `/v1/sms-templates/{smsTemplateId}` | 템플릿 삭제 |
| POST | `/v1/sms-histories` | 단말 문자 앱 발송 이력·수신자 스냅샷 저장 (서버는 문자를 보내지 않음) |
| GET | `/v1/sms-histories` | 발송 이력 목록 |
| GET | `/v1/sms-histories/{smsHistoryId}` | 발송 이력 상세 |
| GET | `/v1/contacts` | 건물별 세입자·관리 연락처와 현재 수납 상태 |
| POST | `/v1/management-contacts` | 관리 연락처(기사·업체 등) 등록 |
| GET | `/v1/management-contacts/{managementContactId}` | 관리 연락처 상세 |
| PATCH | `/v1/management-contacts/{managementContactId}` | 관리 연락처 부분 수정 |
| DELETE | `/v1/management-contacts/{managementContactId}` | 관리 연락처 삭제 |

### 계약서 업로드 ([CONTRACTS.md](CONTRACTS.md))

| Method | Path | 설명 |
|---|---|---|
| POST | `/v1/contract-uploads` | 업로드 생성, 파일별 S3 직접 PUT descriptor 발급 (`Idempotency-Key` 필수) |
| GET | `/v1/contract-uploads` | 내 업로드 목록 (`scope=ACTIVE` 또는 `RECENT`) |
| GET | `/v1/contract-uploads/{uploadId}` | 업로드와 문서 상태 |
| POST | `/v1/contract-uploads/{uploadId}/files/{fileId}/upload-descriptor` | PUT descriptor 재발급 |
| POST | `/v1/contract-uploads/{uploadId}/files/{fileId}/complete` | S3 저장 확인 |
| POST | `/v1/contract-uploads/{uploadId}/submit` | 확인한 파일 전체를 검수에 제출 |
| GET | `/v1/contract-uploads/{uploadId}/documents/{documentId}/draft` | 검수값 초안과 revision 조회 |
| PUT | `/v1/contract-uploads/{uploadId}/documents/{documentId}/draft` | 검수값 초안 저장 |
| POST | `/v1/contract-uploads/{uploadId}/documents/{documentId}/registration` | 검수값으로 임대계약 등록 (`Idempotency-Key` 필수) |
| POST | `/v1/contract-uploads/{uploadId}/documents/{documentId}/discard` | 문서 제외 |
| POST | `/v1/contract-uploads/{uploadId}/documents/{documentId}/retry` | 검수 재요청 (`Idempotency-Key` 필수) |
| GET | `/v1/contract-documents` | 보관 계약서 목록 |
| GET | `/v1/contract-documents/{documentId}` | 보관 계약서 상세 |
| DELETE | `/v1/contract-documents/{documentId}` | 보관 파일 삭제 접수 (202) |

### 집수리

| Method | Path | 설명 |
|---|---|---|
| GET | `/v1/maintenance-vendors` | 업체 목록. 분야·좌표·검색어 필터 (공개) |
| GET | `/v1/maintenance-vendors/map` | 지도 영역 안의 업체 (공개) |
| GET | `/v1/maintenance-vendors/map/clusters` | 지도 클러스터 (공개) |
| GET | `/v1/maintenance-vendors/{vendorId}` | 업체 상세 |
| POST | `/v1/maintenance-requests` | 견적 요청 초안 생성 |
| GET | `/v1/maintenance-requests` | 내 요청 목록 (초안 포함) |
| GET | `/v1/maintenance-requests/{requestId}` | 요청 상세와 업체별 현황 |
| PATCH | `/v1/maintenance-requests/{requestId}` | 초안 편집 필드 전체 교체 |
| DELETE | `/v1/maintenance-requests/{requestId}` | 초안 폐기 |
| POST | `/v1/maintenance-requests/{requestId}/submit` | 제출. 대상 업체 1~5곳의 견적 행 생성 |
| POST | `/v1/maintenance-requests/{requestId}/close` | 모집 수동 마감 |
| GET | `/v1/maintenance-requests/{requestId}/quotes` | 업체별 견적 비교 |
| GET | `/v1/maintenance-quotes/{quoteId}` | 견적 상세 |
| POST | `/v1/maintenance-requests/{requestId}/photos/upload-url` | 사진 업로드 URL 발급 |
| POST | `/v1/maintenance-requests/{requestId}/photos/{photoId}/complete` | 사진 업로드 완료 확인 |
| GET | `/v1/maintenance-requests/{requestId}/photos/{photoId}/view-url` | 사진 열람 URL |
| DELETE | `/v1/maintenance-requests/{requestId}/photos/{photoId}` | 사진 삭제 |

### 구독·이용 횟수·번역·피드백

| Method | Path | 설명 |
|---|---|---|
| GET | `/v1/me/subscription/identity` | RevenueCat SDK에 쓸 계정 UUID |
| GET | `/v1/me/subscription` | 현재 Pro 혜택과 근거 (스토어 구독·서버 지급) |
| POST | `/v1/me/subscription/sync` | 구매·복원 뒤 스토어 상태 확인. 대기 중이면 202와 `Retry-After` |
| GET | `/v1/me/usage-allowances` | 알림톡·계약서 무료 이용 횟수와 예약량 |
| POST | `/v1/message-translations/analyze` | 세입자 원문의 한국어 번역·요약·답장 초안 |
| POST | `/v1/message-translations/reply` | 검토한 한국어 답장을 원문 언어로 번역 |
| POST | `/v1/feedbacks/intents` | 문의·피드백 채널 진입 알림 |
| POST | `/v1/feedbacks/contract-registration-cancellations` | 계약 등록 취소 사유 보관 |

## 관리자 API

`/v1/admin/**`는 landy-admin이 소유. 관리자 웹이 호출하며 Scalar 문서에 나오지 않으므로 상세는 컨트롤러 코드를 봄.

| Prefix | 용도 | 개수 |
|---|---|---|
| `/v1/admin/dashboard` | 일별 신규 가입자 집계 | 1 |
| `/v1/admin/users` | 회원 조회·역할·알림 설정·삭제, 대리 로그인 토큰 발급, Pro 혜택 지급·회수·스토어 대조 | 14 |
| `/v1/admin/properties` | 건물 조회·수정·삭제, 주소 좌표 일괄 변환 | 5 |
| `/v1/admin/tenants` | 임대계약 조회·수정·삭제 | 4 |
| `/v1/admin/payments` | 납부 조회와 중복 납부 탐지 (읽기 전용) | 3 |
| `/v1/admin/notifications` | 알림·outbox 조회, 재적재, 수동 dispatch, 직접 작성 발송 | 5 |
| `/v1/admin/fcm-tokens`, `/v1/admin/fcm` | 기기 토큰 관리, 토픽·사일런트 푸시 테스트 발송 | 9 |
| `/v1/admin/alimtalks` | 알림톡 이력·미완료 처리, 템플릿 관리·동기화, 테스트 발송 | 7 |
| `/v1/admin/batch` | 배치 실행 이력 조회, 예약 설정 저장 (배치가 DB로 반영) | 5 |
| `/v1/admin/release-policies` | 앱 강제·권장 업데이트 정책 | 2 |
| `/v1/admin/contract-documents`, `/v1/admin/contract-uploads` | 계약서 검수(등록·반려), 저장소 작업 회수 | 7 |
| `/v1/admin/maintenance-requests`, `/v1/admin/maintenance-quotes` | 집수리 요청 운영, 견적 전달·회신 등록·처리 상태·정정, 사진 열람 | 9 |
| `/v1/admin/integrations/google-ads` | 관리자 Next.js 서버용 Google Ads 연결 정보 저장 | 2 |

사용자 API와 다른 점:

- 운영자도 소셜 로그인한 앱 사용자라 같은 access token을 씀. `AdminAuthenticationInterceptor`가 요청마다 DB에서 역할을 읽어 `ADMIN`이 아니면 403 `admin-forbidden` — 토큰에 역할을 넣지 않아 권한 회수가 즉시 반영됨.
- 인증·오류 변환·접근 로그를 web 모듈이 아니라 landy-admin이 소유. 응답 본문 형식은 사용자 API와 같음.
- 목록은 `{<자원명>: [...], page, size, totalElements}` Page 형태. 요청 `page`는 1부터, 응답 `page`는 0부터 (계약서 문서 목록은 둘 다 0부터).
- Google Ads 연결 정보는 관리자 토큰에 더해 `X-Google-Ads-Store-Secret` 헤더가 서버 설정과 일치해야 함.

## 내부·외부 연동 API

앱이 호출하지 않는 서버 간 경로. 사용자 토큰 대신 요청 본문 HMAC-SHA256 서명으로 인증.

| Method | Path | 호출자 | 설명 |
|---|---|---|---|
| POST | `/webhooks/revenuecat` | RevenueCat | 구독 이벤트 수신 |

- RevenueCat webhook은 core가 `Authorization` 고정 값과 `X-RevenueCat-Webhook-Signature`(`t`·`v1`) 서명을 확인. 실패는 401 `revenuecat-webhook-unauthorized`.
