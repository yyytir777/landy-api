# 아키텍처

랜디 백엔드의 모듈 구조, 의존 방향, 실행 단위, 업무 계층과 외부 연동을 설명.
규칙의 세부와 이유는 [CONVENTIONS.md](CONVENTIONS.md)가, 배포 구성은 [DEPLOY.md](DEPLOY.md)가 맡음.

## 한눈에

Gradle 모듈 7개로 이루어짐. 실선은 `implementation`, `runtimeOnly` 라벨은 실행 조립용 의존.

```mermaid
flowchart TD
    apis["landy-apis"] --> usecases["usecases"]
    apis --> web["web"]
    apis -.->|runtimeOnly| core["core"]
    apis -.->|runtimeOnly| admin["landy-admin"]
    apis -.->|runtimeOnly| batch["landy-batch"]
    admin --> ocr["contract-ocr"]
    admin -.->|runtimeOnly 리소스만| core
    batch --> core
    batch --> usecases
    web --> usecases
    core --> usecases
```

- 사용자 경로는 `landy-apis → usecases → core`. API는 UseCase 인터페이스만 컴파일하고, 실행 시 core의 Service가 구현.
- 관리자(`landy-admin`·`contract-ocr`)는 core와 **데이터 모델만** 공유. core는 Flyway SQL·공통 설정·Logback을 읽으려고 `runtimeOnly`로만 둠.
- `landy-batch`는 사용자 경로와 같은 규칙이 필요하면 core를 재사용. usecases는 공통 오류 계약(`BusinessException`·`ErrorCode`)에만 씀.
- `contract-ocr`는 내부 모듈에 의존하지 않음.

## 모듈 책임

| 모듈 | 역할 | 대표 패키지 |
|---|---|---|
| `landy-apis` | 사용자 HTTP presentation, 통합 실행 진입점, HTTP 계약·실행 조립·ArchUnit 테스트 | `com.landy.apis.<업무>.presentation` |
| `landy-admin` | 관리자 API·업무·엔티티·HTTP 인프라·오류, 사용자 대행 업무 | `com.landy.admin.{presentation,application,implementation,domain,infra,global}`, `com.landy.admin.contractocr.presentation` |
| `landy-batch` | Spring Batch Job·Step·예약 trigger, 배치 전용 엔티티·조회·외부 연동 | `com.landy.batch.<업무>.infra.batch.<job>`, `com.landy.batch.global.infra.batch` |
| `modules/core` | 사용자 경로의 Service 구현·implementation·domain·infra, 공통 설정·Logback·Flyway SQL | `com.landy.core.<업무>.{application,implementation,domain,infra}` |
| `modules/usecases` | UseCase 인터페이스, 공개 Command·결과·enum, 사용자 경로 오류 계약 | `com.landy.usecases.<업무>.application.{dto,type}` |
| `modules/web` | 사용자 인증 인터셉터·`@Auth`, 오류의 `ProblemDetail` 변환, 페이징, 요청 로그, OpenAPI·Scalar | `com.landy.web.{auth,global}` |
| `modules/contract-ocr` | 관리자 실행의 계약서 데이터 모델·S3 파일 작업 | `com.landy.contractocr.{application,implementation,domain,infra}` |

core의 업무 패키지: `auth`·`user`·`rental`(property·room·tenant·contract·billing·payment·expense·alimtalk·contact)·
`notification`·`sms`·`maintenance`·`subscription`·`usage`·`translation`·`feedback`·`bootstrap`. 업무별 의미는 [DOMAIN.md](DOMAIN.md)에 있음.

## 실행 단위

| 실행 | 진입점 | 스캔 범위 | HTTP | 산출물 |
|---|---|---|---|---|
| API (현재 배포본) | `com.landy.apis.Application` | 실행 클래스패스의 `com.landy` 전체 | 있음 | `./gradlew :landy-apis:bootJar` |
| 관리자 단독 | `com.landy.admin.AdminApplication` | `com.landy.admin`·`com.landy.contractocr`만 | 있음 | `./gradlew :landy-admin:bootJar` |
| 배치 단독 | `com.landy.batch.BatchApplication` | 실행 클래스패스의 `com.landy` 전체 | 없음 (`web-application-type: none`) | `./gradlew :landy-batch:bootJar` |

**통합 JAR.** 운영은 API JAR 하나로 배포. `landy-apis`가 admin·batch의 일반 JAR(`plain`)를 `runtimeOnly`로 담고,
`Application`이 `com.landy` 전체를 스캔하므로 관리자 컨트롤러와 배치 예약도 같은 JVM에서 뜸.
`AdminApplication`·`BatchApplication`은 스캔에서 제외. 같은 JVM·DB를 쓰므로 메모리·장애·배포는 격리되지 않음.

```mermaid
flowchart LR
    subgraph jvm["통합 JVM - landy-apis JAR"]
        apiRt["사용자 API"]
        adminRt["관리자 API"]
        batchRt["배치 예약"]
    end
    appUser["사용자 앱"] --> apiRt
    adminWeb["관리자 웹"] --> adminRt
    jvm --> db[("PostgreSQL")]
    jvm --> s3[("S3")]
```

**서로 호출하지 않음.** API·관리자·배치는 언제든 별도 프로세스로 나눌 수 있어야 하므로 서로의 타입·빈을 참조하지 않음.
공유 채널은 DB뿐. 관리자 배치 화면은 DB의 실행 이력을 읽고 예약 설정을 저장하며, 배치가 기동 시와 1분 주기 동기화로 반영.
JVM 내 이벤트는 프로세스를 넘지 않으므로 실행 모듈 사이 연결에 쓰지 않고, core에 포트를 만들어 우회 연결하지도 않음.

**설정 파일.** 공통 설정은 core의 `landy-runtime.yml`·`application-{profile}.yml`·`logback-spring.xml`,
관리자·contract-ocr 설정은 `landy-admin.yml`, 배치 설정은 `landy-batch.yml`이 소유.
통합 JAR에서는 `landy-apis`의 `application.yml`이 두 모듈 파일을 `optional`로 import하며 배치 파일을 마지막에 둠.

**같은 JVM의 공존.** 관리자·contract-ocr 빈은 `admin*`·`contractOcr*` 이름, 엔티티는 `Admin*`·`ContractOcr*` 이름을 쓰고,
`Clock`·`S3Client` 같은 공유 타입 빈은 기본 후보에서 빼 `@Qualifier`로만 주입. 규칙은 [CONVENTIONS.md](CONVENTIONS.md)에 있음.

## 업무 계층

각 업무 패키지 안에서 다섯 계층으로 나눔. 계층은 패키지 규칙이며 Gradle 모듈이 아님.

```mermaid
flowchart LR
    pres["presentation<br/>Controller · 요청 DTO"] --> app["application<br/>Service · 트랜잭션"]
    app --> impl["implementation<br/>Reader · Writer · Manager"]
    impl --> infra["infra<br/>Repository · 외부 어댑터"]
    impl --> dom["domain<br/>entity · vo · type · event"]
    infra --> dom
```

| 계층 | 맡는 일 |
|---|---|
| presentation | 요청 검증, `toCommand()`, UseCase 호출, 응답 변환 |
| application | implementation 단계의 호출 순서·결과 조립·트랜잭션 경계. 다른 Service를 부르지 않음 |
| implementation | 조회·권한 확인·생성·변경·선점·발송 같은 실제 업무 단계 |
| domain | 엔티티의 상태 전이와 불변식. 바깥 계층에 의존하지 않음 |
| infra | Spring Data Repository, SDK·HTTP·S3·FCM 어댑터, 이벤트 리스너 |

사용자 경로에서는 한 업무가 세 모듈에 걸침. 로그인을 예로 들면 다음과 같음.

```text
landy-apis/.../apis/auth/presentation/     AuthController, dto/*Request
modules/usecases/.../usecases/auth/application/   AuthUseCase, dto/*Command, dto/*Response
modules/core/.../core/auth/
  application/      AuthService implements AuthUseCase
  implementation/   OAuthAuthenticator, LoginAccountPreparer, LoginTokenIssuer, RefreshTokenStore
  domain/           entity/RefreshToken, entity/PhoneVerification
  infra/            persistence/*Repository, jwt/JwtUtils, oauth/*OauthClient
```

공개 Command·결과에는 도메인 타입을 넣지 않음. 도메인 enum에 대응하는 공개 enum은 `External` 접두사를 붙이고(`ExternalOAuthProvider`),
implementation의 `*ContractMapper`가 변환. `@Transactional`은 core의 Service 구현 메서드에 둠.

### 관리자 계층의 예외

관리자 로직이 core 업무·엔티티·usecases 공개 계약을 오염시키지 않는 것이 최우선. 그래서 `landy-admin`만 계층을 줄일 수 있음.

- Command·UseCase 인터페이스 없이 presentation에서 관리자 implementation·Repository를 직접 호출.
- 요청 DTO에서 값 객체·enum을 직접 만듦.
- 역방향 의존 금지, Service끼리 조립 금지, 실행 모듈 간 연결 금지는 그대로 지킴.

core·contract-ocr·web·usecases는 엄격한 계층을 유지하고, landy-batch는 Tasklet·Reader·Writer와 application·implementation 구조를 유지.

## 모듈 소유 규칙

코드는 **그 코드를 실제로 쓰는 실행 경로**가 소유.

| 코드를 쓰는 곳 | 둘 곳 | 예 |
|---|---|---|
| 사용자 경로 (배치가 함께 써도) | 구현은 core, 공개 계약은 usecases | `MaintenanceRequestManager`, `NotificationOutboxDispatcher` |
| 배치만 | landy-batch | `RefreshTokenHistoryCleaner`, `MaintenancePhotoCleanupTarget` |
| 관리자 (사용자 경로에 같은 업무가 있어도) | landy-admin | `AdminUserDeletionWriter`, `AdminTenantRegistrar`, `AdminErrorCode` |
| 관리자 실행의 계약서 데이터 | contract-ocr | `ContractOcrRecoveryService`, `ContractOcrErrorCode` |
| 관리자와 배치만 | 두 모듈에 복제하고 parity 테스트 | `BatchScheduleKey` ↔ `AdminBatchScheduleKey` |

**관리자가 core와 공유하는 것은 데이터 모델뿐.** Flyway 스키마, enum으로 저장하는 값의 어휘, 같은 행에 같은 순서로 거는 잠금,
JSON·outbox payload·S3 key 같은 저장 형식, `jwt.*` 키로 만든 토큰 형식. 엔티티·enum·오류·Clock·외부 클라이언트는 각자 소유.
회원 삭제·Apple 토큰 철회·계약서로 임차인 등록·대리 로그인·알림 발송처럼 사용자 대신 하는 업무도 관리자에 다시 구현.
이유는 관리자 요구로 core가 넓어지거나 core 변경이 관리자 동작을 조용히 바꾸는 일을 막고, 관리자를 core 없이 실행하기 위함.

**같은 테이블, 모듈별 엔티티.** 한 테이블을 core 엔티티와 관리자·배치·contract-ocr 엔티티가 함께 매핑할 수 있음.
각 모듈은 자기가 쓰는 컬럼만 매핑하고, 공유 컬럼 정의와 잠금 순서는 core와 같게 둠. 예: `users.role`은 `AdminUserAccount`만 매핑.

**contract-ocr의 포트.** contract-ocr가 관리자 기능(결과 알림)을 써야 하면 contract-ocr에 포트를 두고
landy-admin이 구현(`ContractOcrResultNotificationPort`). 의존 방향은 `landy-admin → contract-ocr` 하나로 유지됨.

**데이터 계약 검증.** 규칙을 두 벌로 두는 대가인 어긋남은 `coreContractTest`가 잡음. landy-admin·contract-ocr에 별도 Gradle
`JvmTestSuite`로 등록되어 `check`에 연결되며, 이 suite만 core·usecases·core testFixtures에 의존.
관리자가 쓴 데이터를 사용자 경로가 그대로 읽는지, 대행 업무 결과가 사용자 경로 결과와 같은지를 대조. 로직이 아니라 결과 데이터를 비교.

## HTTP 경계

- 사용자 경로: web의 `AuthInterceptor`가 JWT를 검증하고 활성 사용자를 확인한 뒤 `@Auth`로 userId를 넘김.
  인증 없는 공개 경로는 `WebMvcConfig.WHITE_LIST`에 정확한 경로로만 둠.
- 관리자 경로(`/v1/admin/**`): `landy-admin.yml`이 `landy.web.excluded-path-patterns`로 선언해
  web이 건너뜀. `AdminAuthenticationInterceptor`(ADMIN 역할 확인)·`AdminExceptionHandler`·`AdminRequestLoggingFilter`가 맡음.
- 오류: usecases의 `ErrorCode`를 web의 `ErrorCodeHttpMapper`가 HTTP 상태와 `ProblemDetail`로 바꿈.
  관리자의 `AdminErrorCode`·`ContractOcrErrorCode`는 공용 오류와 같은 이름·메시지·상태를 씀. 응답 규약은 [API.md](API.md)에 있음.

## 외부 연동

| 연동 | 용도 | 위치 |
|---|---|---|
| Firebase Cloud Messaging | 푸시 알림, silent wakeup topic | core `notification/infra/fcm`, admin `infra/fcm`, batch `notification/infra/batch/fcm` |
| Apple 로그인 | 로그인, refresh token 보관·철회 | core `auth/infra/apple`·`auth/infra/oauth`, admin `infra/apple` |
| Google·Kakao 로그인 | OAuth 사용자 정보 조회 | core `auth/infra/oauth` |
| Solapi | 전화 인증 SMS, 납부일 알림톡, 관리자 알림톡 | core `auth/infra/solapi`·`rental/alimtalk/infra/solapi`, admin `infra/solapi` |
| Naver Maps Geocoding | 건물 주소의 좌표 변환 | core `rental/property/infra/naver`, admin `infra/geocoding` |
| AWS S3 (SSE-KMS) | 계약서 원본 presigned PUT·draft·보존 태그, 집수리 사진 | core `rental/contract/infra/s3`·`maintenance/infra/s3`, contract-ocr `infra/s3`, admin `infra/s3`, batch `maintenance/infra/s3` |
| OpenRouter | 세입자 메시지 해석·답장 번역 | core `translation/infra/openrouter` |
| RevenueCat | 구독 상태 조회, 웹훅 인증·파싱 | core `subscription/infra/revenuecat` |
| PostHog | 서버 제품 분석 이벤트(계약 등록·세입자 수) | core `global/infra/analytics`·`rental/tenant/infra/analytics`, admin `infra/analytics` |
| Slack Webhook | 계약서 검수 요청, 피드백 | core `feedback/infra/slack`·`rental/contract/infra/slack`, contract-ocr `infra/slack` |
| Sentry | `error` 로그의 오류 수집 | 실행 모듈 3개의 Gradle 플러그인 |
| Google Ads | 관리자 웹 서버용 자격 증명의 암호화 보관 (외부 호출 없음) | admin `infra/googleads` |

벤더 SDK 타입은 infra 어댑터 안에서 끝냄. 관리자·배치·contract-ocr가 core와 같은 SDK를 쓰면 각자 의존성을 선언하고 클라이언트를 소유.

## 경계 검증

`./gradlew check`가 아래를 모두 실행. 규칙을 어기는 코드는 리뷰 전에 테스트에서 실패.

- `landy-apis/src/test/java/com/landy/apis/architecture/ModuleDependencyRulesTest.java`: 모듈 허용 의존표, 소스 소유 모듈과
  bytecode 대조, API presentation이 공개 계약만 쓰는지, usecases 공개 값의 순수성, core에 사용자 경로 밖 코드가 없는지,
  공유 모듈의 `Admin*` 타입, landy-batch 밖 Spring Batch 참조, `@Scheduled` 사용, 관리자·contract-ocr의 빈 이름·`@Qualifier`·엔티티 이름·auditing.
- 같은 디렉터리의 `LayerDependencyRulesTest.java`: 계층 방향, Service 사이 조립 금지, Service가 implementation만 주입하는지,
  진입점의 Repository 직접 접근, core 업무 컨텍스트 순환. landy-admin은 단계 생략 규칙만 면제.
- `ApplicationTests`(API 통합 조립)·`AdminApplicationBootTest`·`BatchApplicationBootTest`: 각 진입점으로 컨텍스트를 띄워 빈 구성을 확인.
- `ApiStandaloneRuntimeTest`·`AdminStandaloneRuntimeTest`·`BatchStandaloneRuntimeTest`: 각 모듈의 운영 runtimeClasspath와 prod 프로파일·H2로
  실제 main을 별도 JVM에서 띄움. API는 admin·batch·contract-ocr JAR를 빼고, 관리자는 web과 core 빈·엔티티 없이 기동.
- `IntegratedConfigurationTest`: 통합 실행의 설정 우선순위와 관리자·배치가 함께 읽는 키의 값 일치.
- `coreContractTest`: 관리자·contract-ocr가 쓴 데이터와 사용자 경로의 데이터 계약.

Gradle 선언의 불필요한 의존·`api` 재공개는 ArchUnit이 잡지 못하므로 리뷰에서 확인.
