# 컨벤션

코드를 추가·변경할 때 지키는 규칙을 이유와 함께 정리. 모듈 구조와 의존 방향은 [ARCHITECTURE.md](ARCHITECTURE.md),
배치 코드 규칙은 [BATCH.md](BATCH.md), HTTP 응답 규약은 [API.md](API.md)가 맡음.

## 결정 요약

| 영역 | 규칙 | 이유 |
|---|---|---|
| 계층 | presentation → application → implementation → domain·infra | 업무 단계를 따라가면 상태 변경과 외부 접근을 찾을 수 있음 |
| Service | implementation 작업만 조립하고 다른 Service를 부르지 않음 | 업무 순서와 트랜잭션 경계가 한곳에 보임 |
| 공개 계약 | usecases의 Command·결과에 도메인 타입을 넣지 않음 | API가 도메인 변경에 끌려가지 않음 |
| 관리자 | landy-admin만 Command·UseCase를 생략 | 관리자 요구로 core·usecases를 넓히지 않음 |
| 연관관계 | JPA 연관관계·물리 FK 없이 ID 필드만 둠 | 지연 로딩·cascade를 피하고 스키마를 자유롭게 고침 |
| ID | `Long` IDENTITY, 컬럼명 `<엔티티>_id` | 조인에서 어느 ID인지 바로 보임 |
| 이름 | 테이블 복수형·컬럼 snake_case, Java 필드 camelCase | RDB·Java 관례, `user` 예약어 회피 |
| 감사 필드 | `BaseEntity`의 `created_at`·`updated_at`·`deleted_at` | 엔티티마다 반복하지 않음 |
| enum | `EnumType.STRING` | 상수 순서가 바뀌어도 저장 값이 깨지지 않음 |
| 인덱스 | 엔티티에 `@Index`를 두지 않고 Flyway로 만듦 | `ddl-auto=validate`라 엔티티 선언은 DB에 반영되지 않음 |
| 삭제 | soft delete 기본, 폐기성 토큰만 물리 삭제 | 이력 보존, 필터와 연쇄 삭제를 코드에 명시 |
| 스키마 | Flyway가 단일 소스, 적용된 파일은 수정하지 않음 | checksum 불일치로 기동이 막힘 |
| 트랜잭션 | `@Transactional`만 쓰고 외부 I/O는 트랜잭션 밖에서 | 경계가 보이고 DB 연결을 외부 지연에 묶지 않음 |
| 현재 시각 | 주입한 `Clock`(Asia/Seoul) | 시간 의존 로직을 고정 시각으로 테스트 |
| 동시성 | 한 사용자·한 기기에서 재현되는 경합만 방어 | 단, 데이터 파손·돈·타인 데이터는 항상 막음 |
| 로그 레벨 | "누가 조치해야 하는가"로 고름 | `error`만 Sentry 이슈가 됨 |
| 예약 작업 | Spring Batch Job, `@Scheduled` 금지 | 실행 이력·재시작·중복 실행 제어 |
| 테스트 | 기존 검증이 놓치는 실패가 있을 때만 추가 | 테스트 수보다 CI 비용 대비 가치 |

## 1. 계층

### 계층 규칙

- **Service는 implementation 작업만 조립.** 단계가 하나뿐이어도, 한 Service에서만 쓰는 조회·검증·저장도 implementation에 둠 — Service를 읽으면 순서와 트랜잭션만 보임.
- **application 빈은 다른 application 빈을 호출하지 않음.** Repository·JPA·JDBC·infra 어댑터에도 직접 접근하지 않음 — 트랜잭션 중첩과 업무 간 순환을 막음.
- **implementation은 application 빈을 역참조하지 않음.** 출력 포트 구현을 거쳐 되돌아가는 우회도 금지 — 숨은 순환을 막음.
- **권한·자격·상태 판정, 공급자별 처리, 외부 실패 해석은 implementation에 둠** — 정책을 소유하는 계층을 하나로 정함.
- **domain은 바깥 계층과 다른 bounded context의 domain·application을 import하지 않음.** `rental` 내부 하위 패키지(property·room·tenant·payment 등)끼리는 허용 — 함께 변하는 개념.
- `@Service`는 application, `@Component`는 implementation에 붙임 — stereotype만 보고 계층을 앎.
- `spring.jpa.open-in-view=false` — 조회와 DTO 조립을 Service 트랜잭션 안에서 끝내 직렬화 단계의 추가 쿼리를 막음.
- 유스케이스마다 Service를 만들 필요는 없음. 같은 컨트롤러가 쓰는 응집된 업무는 한 Service에 묶고 메서드별 트랜잭션을 유지.

### DTO와 공개 계약

- 요청 DTO와 검증 어노테이션은 `presentation/dto`, Command·결과 DTO는 `application/dto`에 평평하게 둠 — HTTP 표현과 업무 값을 나눔.
- 컨트롤러는 본문 요청의 `toCommand()`로 Command를 만듦. 인증 userId·경로 ID·헤더는 별도 인자로 넘김 — 권한의 출처를 섞지 않음.
- 본문 없는 조회·삭제의 ID나 단순 조회 조건은 Command로 감싸지 않음.
- 공개 Command·결과·enum에는 도메인 엔티티·VO·enum을 넣지 않음. 공개 enum은 `External` 접두사(`ExternalOAuthProvider`)를 붙이고 implementation의 `*ContractMapper`가 switch로 변환.
- Command는 순수 값의 정규화만 함. VO 생성·도메인 검증·권한·조회는 implementation이 함.
- Service는 Command를 분해하지 않고 implementation에 그대로 넘김. 검증이 끝난 결과는 결과 객체로 다음 단계에 넘김 — 필드 추가 때의 기계적 수정과 중복 검증을 줄임.
- 결과 DTO는 정적 팩토리 `of(...)`(구성값)·`from(...)`(원본 변환)로 만듦. 도메인 타입을 받는 팩토리는 금지하고 implementation의 `*ResponseMapper`가 해석.
- 중첩 record는 그 클래스 안에서만 쓸 때 둠. 빈 경계를 넘는 값은 `application/dto`의 별도 파일로 만듦 — 남의 클래스 이름을 import에 끌고 다니지 않음.

### 코드 표현

- 지역 변수는 `var` 대신 타입을 명시.
- 단계의 결과는 의미 있는 이름의 지역 변수로 먼저 받음. `updater.markRead(reader.requireOwned(...))`처럼 다른 단계를 중첩하지 않음 — 단계 경계와 예외 시점이 보임. Builder·Stream·SDK fluent 체인은 예외.
- 주입 필드 이름은 타입 전체의 lowerCamelCase로 씀(`UserReader userReader`). `reader`·`users`처럼 역할을 생략하지 않음.
- `data`·`result`·`items`, 한 글자 람다 인자처럼 대상을 감추는 이름을 피함.
- Service·implementation의 선언 메서드에는 역할과 필요한 이유를 Javadoc 한두 문장으로 씀. 코드에 없는 보장은 쓰지 않음.
- 클래스·record·interface 본문의 여는 중괄호와 첫 멤버 사이에 빈 줄 하나를 둠(빈 본문·enum 제외).
- 포맷은 `./gradlew spotlessApply`(Java는 Palantir Java Format, Gradle Kotlin DSL은 ktlint)로 맞춤.

### implementation 어휘

이름은 실제 책임과 부수효과를 드러냄. 접미사를 맞추려고 계층이나 인터페이스를 추가하지 않음.

| 이름 | 쓰는 경우 | 예 |
|---|---|---|
| Reader | 조회와 접근·누락 정책. 잠금 조회는 `ForUpdate` 같은 메서드명으로 드러냄 | `UserReader` |
| Loader | 여러 원천을 읽어 다음 계산의 context 준비 | `TenantBillingDataLoader` |
| Appender·Updater·Remover | 생성·기존 상태 변경·삭제 | `PropertyAppender`, `TenantRemover` |
| Writer | 여러 쓰기를 묶는 원자적 저장 | `PaymentWriter`, `UserDeletionWriter` |
| Recorder | 결정·결과·선점 같은 사실 기록 | `NotificationOutboxRecorder` |
| Manager | 한 대상의 준비·전이·종료 수명주기 | `RoomManager`, `MaintenanceRequestManager` |
| Sender·Dispatcher | 메시지 전송 / 선점→전송→결과 반영 조율 | `SilentWakeupSender`, `NotificationOutboxDispatcher` |
| Issuer | 토큰·서명 URL 같은 권한 있는 결과 발급 | `LoginTokenIssuer`, `ContractUploadLinkIssuer` |
| Processor | 한 항목의 여러 단계와 실패 해석 | `ContractStorageProcessor` |

더 정확한 이름이 있으면 그대로 씀: `Validator`·`Policy`(판정), `Calculator`, `Cleaner`(만료 정리), `Store`(세션·영수증 수명주기).
이름은 트랜잭션 전파를 정하지 않으므로 애너테이션과 Javadoc으로 확인. `Handler`는 프레임워크 진입점에만 씀.

## 2. 패키지

패키지는 `com.landy.<모듈>.<업무>.<계층>`. 모듈 루트는 `apis`·`admin`·`batch`·`core`·`usecases`·`web`·`contractocr` — 패키지만 보고 소유 모듈을 앎.

| 대상 | 위치 |
|---|---|
| 컨트롤러, 예약 trigger | `presentation` |
| 요청·HTTP 전용 응답 DTO | `presentation/dto` |
| Command·결과 DTO | `application/dto` (공개 값은 usecases) |
| 공개 enum | usecases의 `application/type` |
| 읽기 전용 투영 | `application/readmodel` |
| 엔티티·enum·VO·이벤트 | `domain/entity`·`domain/type`·`domain/vo`·`domain/event` (이벤트는 과거형 `PaymentRecordedEvent`) |
| Spring Data Repository | `infra/persistence`, 이름은 `*Repository` |
| 외부 어댑터, 이벤트 리스너 | `infra/<system>` (예: `infra/fcm`, `infra/analytics`) |
| 배치 Job | landy-batch의 `<업무>/infra/batch/<job-name>` |
| 모듈 공통 지원 | 각 모듈의 `global` |

- 한 파일에 public 타입 하나, 비어 있는 패키지는 만들지 않음. 파일은 200~400줄을 권장하고 800줄을 넘기지 않음.
- implementation은 업무 패키지 아래에 둠. 전역 `reader`·`manager` 패키지를 만들지 않음.

## 3. 엔티티

```java
@Entity
@Table(name = "fcm_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FcmToken extends BaseEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "fcm_token_id")
    private Long fcmTokenId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false)
    private Platform platform;

    @Builder
    private FcmToken(final Long userId, final Platform platform) { ... }
}
```

- **`@ManyToOne`·`@OneToMany`를 쓰지 않고 FK를 ID 필드로 둠. 물리 FK 제약도 걸지 않음** — 지연 로딩·cascade를 피하고 스키마·데이터를 자유롭게 고침. 무결성과 연쇄 삭제는 소유 도메인의 implementation이 책임짐. Spring Batch 메타데이터 테이블은 대상이 아님.
- **PK는 `Long` IDENTITY, 컬럼명은 `user_id`처럼 엔티티 prefix를 붙임** — 조인에서 어느 ID인지 바로 보임. 공개 식별자가 필요한 계약서 흐름만 UUID를 함께 씀. ID를 숨기는 것으로 인가를 대신하지 않음.
- **테이블은 복수형(`users`, `payments`), 컬럼은 snake_case, 필드는 camelCase.** 모든 테이블·컬럼명을 `@Table`·`@Column`에 명시. 큐 성격의 테이블은 단수 집합명(`notification_outbox`)을 허용.
- **모든 엔티티는 `BaseEntity`를 상속.** `created_at`·`updated_at`은 JPA auditing이 주입된 `Clock`으로 채우고, `deleted_at`은 `markDeleted(now)`로 채움.
- **enum은 `EnumType.STRING`으로 저장** — `ORDINAL`은 상수 순서가 바뀌면 기존 데이터가 깨짐.
- **엔티티에 `@Index`를 두지 않음.** 인덱스는 실제 쿼리 패턴이 정해진 뒤 Flyway 마이그레이션으로 만듦.
- **Lombok은 `@Getter`와 `@NoArgsConstructor(PROTECTED)`, private 생성자의 `@Builder`만 씀.** `@Setter`·클래스 단위 `@AllArgsConstructor`·`@Builder.Default`를 쓰지 않음 — 상태는 의미 있는 메서드로만 바꾸고 ID·감사 필드를 builder에 노출하지 않음. 기본값은 생성자 안에서 넣음.
- **삭제는 soft delete가 기본.** 조회는 `...AndDeletedAtIsNull`이나 `where deletedAt is null`로 명시적으로 거름. `@SQLDelete`·`@SQLRestriction`은 쓰지 않음 — 동작이 엔티티 뒤에 숨음. FCM token처럼 폐기가 목적인 토큰만 물리 삭제.
- 회원 탈퇴처럼 여러 업무의 데이터를 지울 때는 업무별 `UserDataLifecycle`을 한 트랜잭션에서 실행. 정책은 [ACCOUNT_DELETION.md](ACCOUNT_DELETION.md)에 있음.

### 스키마 마이그레이션

- 스키마의 단일 소스는 `modules/core/src/main/resources/db/migration/`의 `V{n}__설명.sql`. 새 파일을 만들기 전에 최신 버전 번호를 다시 확인.
- **적용된 파일은 수정하지 않고 항상 새 버전을 추가** — Flyway가 checksum을 대조해 기동을 막음. checksum 불일치를 `repair`로 덮지 않음.
- `CREATE INDEX CONCURRENTLY`처럼 트랜잭션 밖에서 돌아야 하는 파일은 같은 이름의 `.sql.conf`에 `executeInTransaction=false`를 둠. 이 파일은 실패 시 통째로 롤백된다고 가정하지 않음.
- 모든 프로파일은 `ddl-auto=validate`. dev·prod는 기동 시 Flyway를 실행하고, local 프로파일 기본값은 꺼져 있음.
- 일반 H2 테스트는 `create-drop`과 Flyway 비활성으로 돎. 그래서 SQL 오류·엔티티와 DDL 불일치는 PostgreSQL Testcontainers 테스트로 확인.

## 4. 도메인 간 접근과 트랜잭션

1. **쓰기**는 다른 도메인 엔티티를 직접 바꾸지 않고 소유 도메인의 implementation 작업을 호출. 비동기 부수효과는 도메인 이벤트로 알림.
2. **읽기**는 Reader·Loader를 거침. Repository 접근은 implementation·infra 안에 한정.
3. **본인 검증은 인증 경계에서 한 번만 함.** `AuthInterceptor`가 활성 사용자를 확인하므로 `@Auth` userId를 Service에서 다시 조회하지 않음. 인증 경계를 거치지 않은 userId(관리자가 본문으로 지정한 ID, DB에서 읽은 소유자 ID, 이벤트 payload)는 쓰는 쪽이 검증. 리소스 소유권은 항상 확인.
4. **외부 I/O(푸시·SMS·S3·웹훅)는 DB 트랜잭션 안에서 호출하지 않음** — 외부 지연이 DB 연결을 붙잡고 롤백과 어긋남.

| 상황 | 방식 |
|---|---|
| 커밋된 상태가 필요한 외부 효과 | 트랜잭션 안에서 이벤트 발행, `@Async` + `@TransactionalEventListener(AFTER_COMMIT)` |
| 같은 커밋으로 함께 롤백돼야 하는 정리 | 동기 `@TransactionalEventListener(BEFORE_COMMIT)` |
| 저장 없는 의도 사건 | 트랜잭션 없이 발행, `@Async` + `@EventListener` |
| 결과를 사용자에게 돌려줘야 하는 호출 | 선점 커밋 → 외부 호출 → 결과 기록 (`NotificationOutboxDispatcher`) |

5. **트랜잭션은 `@Transactional`로만 엶.** `TransactionTemplate`을 쓰지 않음. 같은 클래스 안 호출은 프록시를 타지 않으므로 짧은 커밋 구간은 작은 빈(`*Recorder`·`*Writer`·`*Store`)으로 분리하고 Javadoc에 이유를 씀. 배치 Tasklet도 같음.
6. 기본 전파 `REQUIRED`는 바깥 트랜잭션에 합류. "외부 호출 전에 반드시 커밋"이 필요한 경로는 트랜잭션 밖에서 부르고 그 순서를 테스트로 고정.
7. **이벤트 리스너는 효과를 소비하는 도메인의 infra에 둠** — 결제 기록 후 푸시 리스너는 payment가 아니라 notification에 있음.
8. **벤더 SDK 타입은 infra 어댑터에서 끝냄.** 출력 포트(`PushGateway` 등)는 교체 가능성·외부 실패 정책·테스트 대역 가치가 큰 경계에만 둠.
9. **현재 시각은 주입된 `Clock`으로 얻음**(`LocalDateTime.now(clock)`). 엔티티에는 시각을 인자로 넘김. 감사 컬럼은 Asia/Seoul 벽시계, UTC는 계약서 처리 프로토콜 컬럼(`expires_at`·`next_attempt_at` 등)에만 씀 — 한 컬럼에 두 기준을 섞지 않음.

## 5. 모듈 간 규칙

모듈 소유의 원칙은 [ARCHITECTURE.md](ARCHITECTURE.md)에 있음. 코드를 쓸 때 지킬 구체 규칙은 다음과 같음.

- **core에는 사용자 경로 코드만 둠.** 관리자만 쓰는 UseCase·Repository 메서드·엔티티 필드·enum·설정·빈, 관리자 검색·목록·집계 쿼리를 core에 두지 않음 — 관리자 요구가 core를 넓히지 않게 함.
- core Repository 메서드를 배치만 쓰면 landy-batch로 옮김. 같은 행을 직렬화하는 `@Lock` 조회는 공유 규칙이므로 core에 둘 수 있음.
- 관리자와 배치만 함께 쓰는 코드는 두 모듈에 복제하고 parity 테스트로 맞춤. 이를 위해 core에 공용 타입을 만들지 않음.
- 코드를 다른 모듈로 옮기면 테스트와 불필요해진 Gradle 의존성도 함께 옮기거나 지움.

**같은 테이블을 여러 모듈이 매핑할 때** (통합 JVM과 H2 테스트는 모든 매핑을 한 스키마로 합침):

- 엔티티 이름은 `@Entity(name = "AdminFcmToken")`처럼 `Admin`·`ContractOcr`로 시작 — persistence unit 안 이름 충돌을 막음.
- 그 모듈이 쓰는 컬럼만 매핑하고 쓰면 안 되는 컬럼은 `insertable = false, updatable = false`로 둠. 행을 갱신하는 모듈 엔티티는 `@DynamicUpdate`를 붙임.
- 함께 매핑하는 컬럼 정의(nullable·length·enum `STRING`·`@Version`)는 같게 두고, 바꾸면 모든 매핑을 함께 바꿈.
- 같은 행에는 같은 순서로 같은 `PESSIMISTIC_WRITE` 잠금을 걺. 관리자·contract-ocr는 core를 호출하지 않으므로 같은 조건의 `@Lock` 조회를 자기 Repository에 둠.
- 행을 만드는 모듈은 사용자 경로가 만드는 행과 초기 상태·기본값·저장 형식을 같게 만듦. 결과는 `coreContractTest`가 대조.

**통합 실행에서 공존할 때** (관리자·contract-ocr 코드):

- 빈 이름은 `admin*`·`contractOcr*`로 시작 — Boot는 같은 이름의 빈 정의가 있으면 기동을 실패시킴.
- `Clock`·`S3Client`·`FirebaseMessaging`·`RestClient`·`Executor` 같은 공유 타입 빈은 `@Bean(defaultCandidate = false)`로 만들고 `@Qualifier`로만 주입 — 기본 후보면 Boot의 `@ConditionalOnMissingBean` 자동 구성이 꺼져 사용자 API 동작이 바뀜.
- ObjectMapper는 새로 만들지 않고 Boot 매퍼를 주입.
- Spring Data auditing을 쓰지 않고 `AdminBaseEntity`·`ContractOcrBaseEntity`의 JPA 콜백 리스너가 자기 Clock으로 감사 시각을 채움 — 통합 실행에서는 core 선언과 충돌하고 단독 실행에서는 선언이 없음.
- 관리자·contract-ocr가 발행하는 이벤트는 자기 record로 둠. core 리스너가 관리자 행위에 반응하지 않게 함.
- 관리자 오류는 `AdminErrorCode`, `CONTRACT_OCR_*`는 `ContractOcrErrorCode`에 둠. 사용자 경로에도 있는 오류는 이름·메시지·HTTP 상태를 공용 오류와 같게 복제 — problem type이 상수 이름에서 나옴.

## 6. 동시성 방어의 범위

개인 임대인 한 명이 한 기기로 쓰는 서비스. **방어를 넣기 전에 "한 사용자·한 기기의 일반 흐름에서 재현되는가"를 물음.**
재현되지 않으면 넣지 않고, 감수한 결과를 클래스 주석에 남김 — 읽는 사람이 빠뜨린 것과 빼기로 한 것을 구분할 수 있어야 함.

| 구분 | 예 |
|---|---|
| 감수하고 주석에 남김 | 준비와 저장 사이의 상태 변경, 탈퇴와 알림 발송의 순서, 조회 트랜잭션의 기본 격리 수준(목록과 개수가 한 건 어긋날 수 있음) |
| 범위와 무관하게 막음 | 유료 알림톡 이중 제출(`READY` 선점), outbox 이중 발송(claim 선커밋), 다중 인스턴스의 같은 Job 중복 시작(advisory lock), 타인 리소스 접근(소유권 검사) |

데이터가 영구히 깨지거나, 돈이 나가거나, 남의 데이터에 닿는 경합은 "드물다"가 근거가 되지 않음.
집수리 조회만 `REPEATABLE_READ`를 씀 — 한 응답의 요청·견적·사진이 서로 다른 스냅샷이면 자기모순 행이 업체 선택 근거가 됨. 다른 곳에 넣으려면 같은 수준의 근거와 PostgreSQL 테스트를 함께 둠.

## 7. 로깅

각 도메인은 "무엇이 일어났는가"만 남김. 요청 문맥은 web·landy-admin, 비동기 문맥은 core, 배치 문맥은 landy-batch의 `global/logging`이 맡음.

### 실행 문맥

- 모든 줄은 `시각 LEVEL [thread] [traceId/userId] logger : message` 형식. **메시지에 traceId·userId를 직접 넣지 않음.** 값이 없으면 `-`로 남음.
- traceId는 `RequestLoggingFilter`가 Nginx의 request ID(32자리 hex)를 승계하고, 없으면 UUID를 만들어 응답 `X-Request-Id`에 넣음. 클라이언트가 보낸 request ID는 신뢰하지 않음.
- userId는 인증이 끝난 시점에만 MDC에 넣음. 배치는 `BatchLogContext.putJobTrace(...)`로 문맥을 걺.
- HTTP 필터는 `finally`에서 MDC를 지우고, `@Async`는 core의 `MdcTaskDecorator`가 호출자 문맥을 전달·복원 — 스레드 재사용으로 문맥이 새지 않게 함.

### 레벨 — 누가 조치해야 하는가

| 레벨 | 대상 |
|---|---|
| `error` | 서버·외부 연동 실패(5xx). prod에서 독립 Sentry 이슈가 됨 |
| `warn` | 조치가 필요할 수 있는 이상 징후: 배치 발송 실패, 파싱 실패, 일시 장애(503) |
| `info` | 사건의 발생: 접근 로그, 배치 결과 요약, 관리자 열람·대리 로그인 감사, 설계된 거절, 4xx |
| `debug` | 정상 흐름의 상세: 반복 성공 경로, 설정에 의한 생략 사유. prod에서는 나오지 않음 |

- **4xx를 `warn`으로 남기지 않음** — 토큰 만료 같은 정상 사건이 진짜 경고를 묻음.
- 사용자 수·요청량에 비례하는 성공 로그는 `debug`로 둠. 부팅 시 확정되는 설정 누락은 기동 시 한 번만 `warn`함.
- `Sentry.captureException`을 직접 부르지 않음. 예외 객체는 `log.error("...", e)`의 마지막 인자로 넘김 — 같은 예외가 두 건으로 올라가지 않음.

### 개인정보

- **`e.getMessage()` 원문을 그대로 찍지 않음** — 검증 실패·JSON 파싱 오류 메시지에 거부된 값과 본문이 들어감. 필드명·제약명·원인 타입까지만 남김.
- 거부된 값은 `landy.logging.include-rejected-values`가 true인 local·dev에서만 남김. prod는 항상 false.
- 접근 로그의 query는 핸들러가 선언한 파라미터만 길이 제한을 두고 재구성. Nginx edge 로그는 query를 남기지 않음.

### 무성 실패 금지

- 예외를 삼키고 기본값을 반환하는 경로는 최소 `warn`을 남김 — 외부 포맷 변경처럼 조용히 깨지는 변화를 알 유일한 신호.
- 상태를 DB(outbox 등)에만 기록하는 실패도 로그를 함께 남김 — 장애 조사 때 DB를 열지 않고 원인을 앎.
- 예약 콜백은 예외를 직접 잡아 문맥과 함께 남기고, 삼키기 전에 `ScheduledFailureRecorder.record(e)`를 한 번 호출 — 그러지 않으면 실패 실행이 `SUCCESS`로 집계됨.

## 8. 테스트

### 어디에 두나

| 검증 대상 | 소유 모듈 |
|---|---|
| HTTP 입력 변환·응답·오류 계약 | landy-apis (공개 UseCase mock), 관리자 HTTP는 landy-admin |
| DB·트랜잭션·상태 전이·멱등성 | 구현을 소유한 모듈 |
| 마이그레이션 | 업무를 소유한 모듈 |
| 배치 Job, 관리자 계약서 처리 | landy-batch, contract-ocr |
| 관리자·contract-ocr 데이터가 사용자 경로와 같은지 | 해당 모듈의 `coreContractTest` |
| 실행 조립, 독립 기동, 설정 우선순위 | `*ApplicationBootTest`·`ApplicationTests`, `*StandaloneRuntimeTest`, `IntegratedConfigurationTest` |

- landy-apis는 core·admin·batch·contract-ocr의 `testImplementation`·`testFixtures`를 추가하지 않음 — API는 공개 계약만 앎.
- landy-admin·contract-ocr의 일반 `test`는 core 없이 자기 타입과 SQL 시드로 준비. 실제 core 유스케이스가 필요한 검증만 `coreContractTest`에 둠.
- 공유 fixture·외부 연동 대역은 `modules/core/src/testFixtures`에 두고, 가져가는 모듈에 복사하지 않음.
- 코드를 옮기면 테스트도 새 소유 모듈로 옮김. 이동을 위해 검증을 지우거나 금지된 의존성을 추가하지 않음.

### 언제 추가하나

- **기존 검증이 놓치는 사용자 계약·업무 불변식·운영 실패가 있을 때만 추가.** 커버리지나 테스트 수를 목표로 삼지 않음.
- getter·생성자, 구현을 그대로 복제한 기대값, mock이 돌려준 값으로 계산·저장을 검증했다고 보는 테스트는 근거가 되지 않음.
- 공통 입력 해석의 경계값은 소유 테스트에 두고, 각 진입점은 자기 기본값·옵션 연결만 확인.
- 모듈 간 비교는 로직이 아니라 결과 데이터를 봄. "관리자 로직 = core 로직" 테스트는 두지 않음.
- **새 Boot 컨텍스트·DB 컨테이너·마이그레이션·외부 JVM의 비용을 먼저 검토.** 호환되는 기존 준비에 사례를 넣고, PostgreSQL 컨테이너는 JVM당 하나(`SharedPostgres`)를 공유하며 클래스마다 새 database를 받음.
- 잠금·rollback·개인정보 삭제·유료 발송 검증을 mock이나 H2로 바꿔 비용을 숨기지 않음. 필수 검증을 skip·태그 제외로 미루지 않음.
- 테스트가 호출하는 overload·Reader·Repository가 현재 운영 경로인지 확인. 테스트만 쓰는 이전 경로로 새 동작을 검증하지 않음.

## 9. 설정과 의존성

- 모든 실행이 쓰는 설정은 core의 `landy-runtime.yml`·`application-{profile}.yml`·`logback-spring.xml`에 둠. 관리자·contract-ocr는 `landy-admin.yml`, 배치는 `landy-batch.yml`.
- 각 실행 모듈의 `application.yml`은 이름·설정 import(배치는 HTTP 비활성화까지)만 담당 — 통합 JAR에서 landy-apis 파일이 다른 모듈의 `application.yml`을 가림.
- 관리자는 core와 같은 키(`jwt.*`·`firebase.*`·`solapi.*` 등)를 그대로 읽고 `landy-admin.yml`에 복사하지 않음 — 키를 나누면 값이 어긋날 경로만 생김. 관리자 전용 새 값만 `admin.*`로 만듦.
- 관리자와 배치가 함께 읽는 키는 두 파일에 같은 값으로 둠. core 프로파일 파일은 모든 import보다 우선하므로 모듈 소유 키를 넣지 않음. 코드가 읽지 않는 키는 지움.
- 외부 의존성 좌표·버전은 루트 `libs.versions.toml`에 용도 주석과 함께 두고 모듈은 `libs` alias를 씀. Boot BOM이 관리하는 라이브러리에 개별 버전을 다시 적지 않음.
- 의존성은 소유 모듈이 실제로 쓸 때만 선언. `api`·`compileOnlyApi`·`testFixturesApi`로 재공개하지 않음 — 금지된 구현 타입이 상위 컴파일 경로로 새어 나감.
- 새 주기 작업은 Spring Batch Job과 landy-batch의 trigger로 만들고 `@Scheduled`·`@EnableScheduling`을 쓰지 않음. 세부는 [BATCH.md](BATCH.md)에 있음.

## 10. Git

- `develop`에서 리니어 이슈 키를 소문자로 쓴 브랜치(`ld-<번호>`)를 만듦. `develop`·`main`에 직접 커밋하지 않음.
- 커밋은 `<type>: <한글 설명>` 형식. type은 `feat`·`fix`·`refactor`·`docs`·`test`·`chore`. 한 커밋에는 함께 되돌릴 수 있는 변경만 담음.
- PR 제목은 `[LD-<번호>] 설명`, 본문은 `## 작업 내용`·`## 변경 사항`으로 씀.
- 기능 PR은 `develop`으로 **squash merge**. `main` 반영과 배포는 [DEPLOY.md](DEPLOY.md)의 절차를 따름.
