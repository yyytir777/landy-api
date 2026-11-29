# 배치

`landy-batch`가 소유하는 Spring Batch Job 목록과, Job·Step·Reader·Processor·Writer를 쓰는 규칙.
배치는 API 통합 JAR 안에서도, `com.landy.batch.BatchApplication` 단독 실행(HTTP 없음)으로도 같은 방식으로 돎.

## 한눈에

시각은 `BatchScheduleKey`의 기본 cron(Asia/Seoul). 실제 값은 DB `batch_schedules`가 소유하며 관리자가 바꿀 수 있음.

| Job 이름 | 언제 실행 | 하는 일 | 소유 모듈 |
|---|---|---|---|
| `refreshTokenHistoryCleanupJob` | 매일 03:00 | 만료된 refresh token 이력을 실행당 500행 × 20회까지 삭제 | landy-batch `auth` |
| `maintenanceRequestExpiryJob` | 매일 03:30 | 견적 모집 기한이 지난 집수리 요청의 만료를 DB에 확정 | landy-batch `maintenance` |
| `maintenancePhotoCleanupJob` | 매일 04:00 | 업로드 중단·삭제 대기 사진을 S3에서 지우고 완료 기록 | landy-batch `maintenance` |
| `silentWakeupJob` | 매일 05:00 (재시작 없음) | Android 무음 웨이크업 토픽 푸시 | landy-batch `notification` |
| `dueAlimtalkJob` | 매일 08:20, 재시작 08:30, 마감 08:55 | 세입자 납부일 알림톡 생성 → 발송 | landy-batch `rental.alimtalk` |
| `dailyNotificationJob` | 매일 09:00, 재시작 09:10 | 임대인 예약 알림 생성 → outbox 발송 | landy-batch `notification` |
| `dailyDispatchAuditJob` | 매일 10:00 | 알림·알림톡의 미해결 발송 건수를 세고 있으면 `FAILED` | landy-batch `notification` |
| `subscriptionReconciliationJob` | 5분마다 30초 (`30 */5 * * * *`) | 구독 재확인 큐 처리, 실행당 60명·2분 한도 | landy-batch `subscription` |

- `subscriptionReconciliationJob`은 `revenuecat.enabled=true`일 때만 예약됨. 나머지는 아래 환경 스위치와 DB `enabled`로 끔.
- Step 이름은 `landy-batch/src/main/java/com/landy/batch/global/domain/batch/BatchStepMetadata.java`가 한곳에서 가짐.
- 알림 Job의 업무 규칙은 [NOTIFICATIONS.md](NOTIFICATIONS.md), 집수리 업무 규칙은 [DOMAIN.md](DOMAIN.md)를 따름.

## Job이 시작되는 방식

```mermaid
flowchart LR
    admin["landy-admin<br/>예약 변경 저장"] --> sched[("batch_schedules")]
    sync["BatchScheduleSyncScheduler<br/>1분 고정 지연"] -->|읽기| sched
    sync --> trigger["BatchTriggerScheduler<br/>바뀐 cron만 재예약"]
    trigger -->|발화| launcher["DateBasedBatchJobLauncher<br/>targetDate와 jobVersion"]
    launcher -->|Job별 advisory lock| meta[("BATCH_ 메타데이터")]
    launcher --> exec["batchTaskExecutor<br/>worker 1 대기열 0"]
    exec --> job["Job 실행"]
    adminRead["landy-admin<br/>이력 조회"] -->|읽기| meta
```

- **시각은 DB가 소유** — 관리자는 `batch_schedules`에 저장만 하고 배치 빈을 호출하지 않음. 배치가 기동 시와 1분 동기화(`batch.operations.schedule-sync-delay`)에서 반영하므로 다른 인스턴스·직접 SQL 변경까지 같은 값으로 수렴.
- **`@Scheduled`·`@EnableScheduling`을 쓰지 않음** — 시각이 기동 시점에 고정돼 관리자 변경을 반영할 수 없음. 두 스케줄러는 `SmartLifecycle`로 전용 `TaskScheduler`에 직접 예약.
- **동기화 실패 시 기존 예약을 유지** — 조회 실패를 빈 DB로 보면 꺼 둔 예약이 기본값으로 다시 켜짐. 정상 조회에서 행이 없을 때만 enum 기본 cron을 씀.
- **날짜가 실행 식별자** — launcher는 `targetDate`(식별)와 `jobVersion`(비식별)으로 시작. 같은 날짜가 `RUNNING`·`COMPLETED`면 no-op, `FAILED`·`STOPPED`면 같은 instance를 재시작.
- **다중 JVM 경합은 advisory lock으로 막음** — "실행 중 아님" 판정과 execution 생성 사이만 Job별 PostgreSQL lock으로 직렬화. lock 키는 롤링 배포의 구·신 인스턴스가 같아야 하므로 바꾸지 않음.
- **재시작 trigger는 두 개뿐** — `DAILY_NOTIFICATION_RETRY`(09:10)·`DUE_ALIMTALK_RETRY`(08:30). 그 밖의 Job은 실패하면 다음 실행이 남은 대상을 처리.
- **worker 1개·대기열 0** — 실행 중 들어온 다른 Job은 즉시 거절돼 `FAILED`로 남고 다음 trigger가 재시작. 종료 시 실행되지 않은 `STARTING` execution이 남지 않게 하기 위함.
- **trigger는 예외를 밖으로 던지지 않음** (`ScheduledBatchTrigger`) — 스케줄러 스레드로 예외가 올라가면 그 trigger의 다음 발화가 취소됨.
- **관리자는 조회와 예약 변경만 함** (`/v1/admin/batch/executions`·`schedules`) — 수동 실행·재시작·강제 복구는 없음. API·관리자·배치가 별도 프로세스로 실행될 수 있어야 하기 때문.
- **자동 보충·복구는 없음** — 발화를 놓친 날짜를 기동 시 보충하지 않고, 강제 종료로 `STARTED`에 남은 execution도 자동 복구하지 않음(실제 실행 중인 다른 JVM을 오판할 수 있음).

| 환경 스위치 (trigger 등록) | 끄는 Job |
|---|---|
| `notification.schedule.enabled` | `dailyNotificationJob`, `silentWakeupJob` |
| `fcm.silent-wakeup.enabled` | `silentWakeupJob` |
| `alimtalk.schedule.enabled` | `dueAlimtalkJob` |
| `jwt.refresh-cleanup.enabled` | `refreshTokenHistoryCleanupJob` |
| `revenuecat.enabled` (기본 off) | `subscriptionReconciliationJob` |

집수리 두 Job과 `dailyDispatchAuditJob`은 환경 스위치가 없고 DB `enabled`로만 끔. 배포 시 발화 시각을 피하는 절차와 `batchactivity` 엔드포인트는 [DEPLOY.md](DEPLOY.md)를 따름.

### Job 정의 버전 (`jobVersion`)

`DateBasedBatchJobLauncher.LAUNCH_SPECS`가 Job별 lock 키와 버전을 한곳에서 가짐. 버전은 비식별 파라미터로 실행마다 남아 관리자 이력에서 "어느 정의로 돈 실행인지"를 읽게 함.

| 올림 | 올리지 않음 |
|---|---|
| Step 추가·제거·순서 변경 | 이름 변경·리팩토링 |
| 대상 선정·발송 조건 같은 처리 규칙 변경 | 로그·주석·테스트 |
| Reader/Processor/Writer 교체, chunk 전략 변경 | 결과가 같은 성능 튜닝 |

버전을 식별 파라미터로 바꾸지 않음 — 버전을 올린 배포 뒤 같은 날짜가 새 JobInstance로 한 번 더 돌아 알림·알림톡이 두 번 나감. 새 날짜 기반 Job은 `LAUNCH_SPECS`에 한 줄을 추가해야 시작됨.

## 배치 코드 규칙

기준 구현은 `landy-batch/src/main/java/com/landy/batch/notification/infra/batch/dailynotification/`.

| 규칙 | 이유 |
|---|---|
| 빈 이름은 맥락 있는 상수로 두고 정체성을 가진 쪽이 소유 (Job → JobConfig, Step → `BatchStepMetadata`, Reader·Processor·Writer·Tasklet → 자기 클래스). 호출부는 static import | 문자열 오타와 `JOB_NAME` 같은 일반명 충돌을 막음 |
| 클래스는 역할로 이름 지음 (`DailyNotificationOutboxDispatchTasklet`, `<도메인>JobConfig`). 주입 파라미터도 타입명 대신 역할로 (`globalOutcomeLoggingListener`) | 프레임워크 어휘만으로는 파일명이 하는 일을 말하지 못함 |
| exit status 분기가 있으면 `JobBuilder.flow(step)`로 시작하고, 전이는 `flow.from(step).on(...)` 문장 단위로 쓰고 `.end().build()`로 닫음 | `start()`는 `.on()`에서 조용히 다른 빌더로 바뀌고, `FlowBuilder`는 가변이라 출발 노드를 명시해야 간선이 엉키지 않음 |
| 정상 종료를 모두 받을 때 `on("COMPLETED*")`, `*`는 마지막 fallback | `on("COMPLETED")`는 `COMPLETED_WITH_USER_FAILURES`를 받지 않음 |
| 실패한 Step을 다른 Step으로 보내지 않음 | 실패 Step이 `ABANDONED`가 되면 그 instance의 재시작이 영구히 막힘 |
| 재생 Job은 Step `allowStartIfComplete(true)` + Reader `saveState(false)` + `@StepScope`를 한 세트로 둠 | 재시작 = 그 날짜를 처음부터 멱등 재생하는 모델. 하나라도 빠지면 "이어서 재개" 모델과 섞임 |
| DB 트랜잭션은 application 서비스의 `@Transactional`이 사용자·세입자 단위로 엶 | Batch 6의 chunk 트랜잭션은 기본이 no-op(`ResourcelessTransactionManager`) |
| Reader·Processor·Writer는 별도 파일로 두고, Reader는 `JpaPagingItemReader`를 상속해 생성자에서 이름·쿼리·페이지·`saveState`를 정함 | Config에는 얇은 `@Bean`만 남아 Job 구조가 한눈에 보임 |
| Reader·Processor·Writer에 `@StepScope`, 클래스는 `final` 금지, `@Bean` 반환 타입은 구체 클래스 | `jobParameters` 늦은 바인딩과 실행 간 커서·카운터 격리. 인터페이스로 선언하면 JDK 프록시가 돼 `ItemStream` 등록이 빠짐 |
| chunk Step의 Writer 리스너는 자동 등록에 맡기고 주석으로 밝힘. tasklet Step은 `.listener(tasklet)`을 명시 | chunk 빌더만 reader·writer를 리스너로 자동 등록 |
| Processor는 부수효과 없이 준비·검증만 함. 부분 실패는 Processor·Writer가 항목마다 잡고 `faultTolerant`·skip은 쓰지 않음 | skip은 실패 chunk를 롤백 후 item 단위로 재실행해 유료 발송을 다시 제출할 수 있음 |
| 일부 실패는 `COMPLETED_WITH_*` exit status로 끝내고 다음 Step이 성공분을 처리한 뒤 Job을 `FAILED`로 남김 | 성공분은 내보내고 실패는 알람과 재시작 경로에 태움 |
| 외부 발송은 리스너·주기 스케줄러가 아니라 Step으로 둠 | 건수·소요·실패가 `BATCH_STEP_EXECUTION`과 알람 경로에 남음 |
| 사람을 불러야 하면 `error`로 남김. Job 실패 요약은 `BatchJobOutcomeListener`가 맡고 실행 이력 주기 감시는 두지 않음 | `error`만 Sentry → Slack으로 감. flow `fail()`은 Step exit description을 Job에 넘기지 않음 |
| 필수 파라미터 검사는 `DefaultJobParametersValidator`를 씀 | 표준 클래스로 되는 일에 커스텀 코드를 만들지 않음 |
| Config는 `@Configuration(proxyBeanMethods = false)`, `@Bean` 메서드끼리 직접 호출하지 않고 파라미터·`@Qualifier`로 주입받음 | lite mode에서 직접 호출하면 싱글턴도 StepScope도 아닌 객체가 만들어짐 |
| Job 하나만 쓰는 코드는 `<domain>/infra/batch/<job>`에, 공용은 `global/infra/batch`의 `launch`·`schedule`·`operations`에만 둠 | 공용 패키지가 Job별 코드의 저장소가 되지 않게 함 |
| 체인이 88열을 넘으면 긴 표현식을 상수로 뽑고 `// spotless:off`는 쓰지 않음 | palantir 포매터가 체인을 전부 쪼개 전이 정렬이 깨짐 |

`spring.batch.job.enabled=false`는 지우지 않음. `DefaultBatchConfiguration`을 상속해 `spring.batch.jdbc.*`는 무시되지만 이 키는 별도 auto-config가 읽음.

### Job 정의를 바꿀 때

메타데이터는 Job 이름 + 식별 파라미터(JobInstance)와 Step 이름(StepExecution)으로만 과거 실행과 이어짐.

| 변경 | 조치 |
|---|---|
| Step 추가·제거·순서, flow 전이 수정 | 재시작 흐름을 검증하고 `jobVersion`을 올림 |
| Reader·Processor·Writer 교체, chunk 크기 변경 | 처리·재생을 검증. `saveState(false)`라 옛 상태를 이어받지 않음 |
| 비식별 파라미터 추가 | 조치 없음 |
| 식별 파라미터 추가·제거·의미 변경 | 이관 계획이 필요. JOB_KEY가 바뀌면 같은 날짜가 한 번 더 돎 |
| Job·Step 이름 변경 | 기존 instance·step execution 이름을 마이그레이션하고 `BatchScheduleKey`·관리자 목록·운영 계약 파일을 함께 바꿈 |

## 테스트

- 배치 실행·Job 조립·메타데이터·마이그레이션 테스트는 `landy-batch/src/test/java/`에 둠. 진입점 기동은 `BatchApplicationBootTest`, 단독 실행은 `BatchStandaloneRuntimeTest`, 기본 cron과 배포 창은 `BatchDeployWindowTest`가 봄.
- 관리자 이력 조회·예약 변경은 `landy-admin/src/test/java/`에 둠. 두 모듈이 각자 가진 예약 키·Job·Step 이름은 `landy-batch/src/test/resources/batch-operations-contract.tsv`를 기준으로 양쪽 테스트가 대조.
- 업무 DB 상태 전이는 구현 소유 모듈이 검증. 배치 테스트를 위해 batch에 usecases·web 운영 의존을 추가하지 않음.

## 기능별 메모

- **집수리 정리** — 두 Job이 `MaintenanceSweepTasklet`을 공유하고 페이지 처리 함수만 다름. 50건 × 20페이지로 실행당 최대 1,000건을 시도하며, 항목 실패나 처리 상한 초과는 끝까지 처리한 뒤 `FAILED`로 알리고 다음 날 다시 시도. Step은 `JdbcTransactionManager` + `NOT_SUPPORTED`로 항목별 트랜잭션을 쓰고, 사진은 준비 커밋 → S3 삭제 → 완료 커밋 순서. 사용자에게 보이는 마감은 `closesAt`으로 계산하므로 배치를 기다리지 않음.
- **구독 재확인** — 날짜 대신 5분 UTC 구간(`windowStartEpochSecond`)이 식별자이고 자체 `SubscriptionReconciliationJobLauncher`로 시작. worker가 바쁘면 `FAILED` 없이 그 구간을 건너뛰고 다음 구간이 같은 DB 큐를 이어 처리. RevenueCat HTTP는 트랜잭션 밖에서 호출하며, 재확인 정책은 core `SubscriptionSyncDispatcher`가 단일 소유(배치는 대상 선택만). 30일 지난 실행 이력은 trigger마다 20개씩 지움.
- **납부일 알림톡** — 생성 Step(세입자별 이력·outbox 독립 커밋) → 발송 Step. 마감 08:55를 실행 중에도 지키고, 제출한 `PENDING`·`UNKNOWN`은 재전송하지 않음. 상세는 [NOTIFICATIONS.md](NOTIFICATIONS.md).
- **refresh token 정리** — Cleaner가 삭제 묶음마다 `REQUIRES_NEW`로 커밋. 한도 뒤에도 대상이 남으면 `FAILED`이며 다음 날짜의 더 넓은 cutoff가 함께 지움.
