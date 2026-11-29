# 알림

어떤 알림이 언제 누구에게 어느 채널로 나가는지, 그리고 발송·재시도가 어떻게 동작하는지 정리.
실행 시각·재시작 같은 Job 공통 규칙은 [BATCH.md](BATCH.md), 계약서 검수 결과의 문구·집계는 [CONTRACTS.md](CONTRACTS.md)가 소유.

## 한눈에

| type | 언제 | 대상 | 채널 | 만드는 곳 |
|---|---|---|---|---|
| `DUE` | 매일 09:00, 오늘이 실제 납부 예정일이고 그 회차 잔액이 남음 | 임대인 | inbox + push | batch `dailyNotificationJob` |
| `OVERDUE` | 매일 09:00, 가장 오래된 미납 회차를 완납 전까지 매일 | 임대인 | inbox + push | batch `dailyNotificationJob` |
| `CONTRACT_EXPIRING` | 계약 종료일 3개월 전 날 | 임대인 | inbox + push | batch `dailyNotificationJob` |
| `CONTRACT_STARTING` | 계약 시작일 3일 전 날 (계정 토글 기본 OFF) | 임대인 | inbox + push | batch `dailyNotificationJob` |
| `PAYMENT_RECORDED` | `BANK_AUTO` 납부가 커밋된 직후 | 임대인 | inbox + push | API (커밋 후 비동기 이벤트) |
| `CONTRACT_REGISTERED` · `CONTRACT_FAILED` | 업로드 묶음의 모든 계약서 검수가 끝났을 때 | 임대인 | inbox + push | admin (관리자 등록·반려), API (미적재 결과 회수) |
| `CUSTOM` | 관리자 수동 발송 · 등록 토큰 테스트 | 지정 사용자 | inbox + push | admin |
| `SILENT_WAKEUP` | 매일 05:00 | `silent-wakeup` 토픽을 구독한 Android 기기 | data-only push | batch `silentWakeupJob` |
| 알림톡 `DUE` | 매일 08:20 (재시작 08:30, 마감 08:55) | 세입자 | alimtalk | batch `dueAlimtalkJob` |
| 알림톡 `OVERDUE` | 임대인이 미리보기를 확인하고 요청할 때 | 세입자 | alimtalk | API |

- `NotificationType` enum은 위 표의 앞 여덟 값(`SILENT_WAKEUP` 제외). `SILENT_WAKEUP`은 FCM data의 `type` 값일 뿐 알림 행을 만들지 않음.
- 알림톡 유형은 별도 enum `AlimtalkType`(`DUE`·`OVERDUE`). 수신자·과금·중복 규칙이 달라 아래 "세입자 알림톡"에서 따로 다룸.
- 코드: 사용자 경로는 `modules/core/src/main/java/com/landy/core/notification/`, 예약 생성은 `landy-batch/.../notification/`, 관리자 발송은 `landy-admin/.../admin/`.

## 공통 발송 게이트

- **계정 토글** — `notifyDue`·`notifyOverdue`·`notifyContractExpiry`·`notifyContractStart`가 유형별로 예약 알림을 켜고 끔. `notifyContractStart`만 기본 OFF.
- **임차인 토글** — `tenant.notifyEnabled`가 꺼진 계약은 예약 알림과 `PAYMENT_RECORDED`를 만들지 않음. 월주차도 Tenant라 같은 규칙.
- **미삭제** — 사용자와 임차인이 삭제되지 않았어야 함.
- **미납 게이트** (`DUE`·`OVERDUE`만) — 계약 기간 안의 청구이고, 그 귀속월 누적 납부액이 청구 합계보다 작아야 함. 계약 알림은 납부 상태를 보지 않음.
- **중복 아님** — `tenantId + type + targetDate`로 검사하며 soft delete된 알림도 이력으로 봄. `OVERDUE`는 `(tenantId, 생성일)` DB 유니크 인덱스로 하루 한 건을 강제.
- **FCM 토큰** — 활성 토큰이 없으면 인앱 알림만 남고 outbox를 만들지 않음.
- **발송 직전 재확인** — 알림이 삭제됐거나 토큰이 비활성·소유자 변경이면 `SKIPPED`. 예약 알림은 안내 날짜가 지나도 `SKIPPED`(`TARGET_DATE_PASSED`).
- `CUSTOM`은 위 게이트를 거치지 않고 대상 사용자 존재만 확인.

## 발송·재시도 파이프라인

알림 하나(예약 알림은 사용자 실행 하나)마다 사용자의 **FCM 토큰별 outbox 행**(`NotificationOutboxEvent`)을 같은 트랜잭션에 적재하고,
디스패처가 claim → FCM → 결과 기록 3단계로 보냄.

```mermaid
flowchart LR
    gen["Notification 저장"] --> token{"활성 FCM 토큰"}
    token -->|없음| inbox["인앱 알림만 남음"]
    token -->|있음| pending["토큰별 outbox PENDING"]
    pending --> claim["claim 트랜잭션<br/>SENDING 선점 후 커밋"]
    claim -->|알림 삭제 토큰 변경 날짜 경과| skipped["SKIPPED"]
    claim --> fcm["FCM sendEach<br/>트랜잭션 밖"]
    fcm -->|성공| sent["SENT"]
    fcm -->|무효 토큰| invalid["SKIPPED 후 토큰 행 삭제"]
    fcm -->|일시 오류| failed["FAILED"]
    failed -->|5분 경과 후 다음 drain| claim
    failed -->|2회 소진| audit["10시 점검 Job이 집계"]
```

| 누가 outbox를 비우나 | 방식 |
|---|---|
| 예약 알림 | `dailyNotificationJob`의 발송 Step이 공용 대기열을 빌 때까지 처리 (09:00, 재시작 09:10) |
| `PAYMENT_RECORDED` | 커밋 후 `dispatchSpecific`으로 방금 만든 outbox만 지목해 보냄 |
| 계약서 결과 | 커밋 후 `dispatchBatch(100)`을 한 번 요청 |
| `CUSTOM`·수동 처리 | landy-admin의 `AdminNotificationOutboxDispatcher`가 같은 대기열을 같은 규칙으로 처리 |

- **3단계 분리** — 선점 커밋 → 트랜잭션 밖 FCM 호출 → 결과 커밋. FCM 왕복 동안 DB 커넥션을 잡지 않고, 선점 커밋 덕에 여러 발송기가 겹쳐도 같은 행을 이중 발송하지 않음.
- **claim 대상** — `PENDING`과 `attempts < max`이고 `lastAttemptedAt`이 5분 이전인 `FAILED`·`SENDING`. `SENDING` 포함은 크래시로 방치된 행의 회수(mark 전 크래시는 재발송될 수 있음).
- **재시도 설정** — `notification.retry.max-attempts=2`, `delay-minutes=5`. 실제 시도 기회가 09:00·09:10 두 번이라 한도를 맞췄고, 간격은 재시작 간격(10분)보다 짧아야 09:10이 다시 집음.
- **주기 dispatcher는 없음** — 남은 재시도는 다음 일일 Job이나 관리자 수동 dispatch·requeue가 처리.
- **영구 실패 분류** (`FcmSender`) — `UNREGISTERED`·`SENDER_ID_MISMATCH`는 토큰 행을 지움(지우지 않으면 같은 실패가 반복됨). `INVALID_ARGUMENT`·`THIRD_PARTY_AUTH_ERROR`는 토큰을 두고 error 로그로 올림.
- **예약 알림만 날짜로 만료** — 발송일(`OVERDUE`=`targetDate + daysAfterDueDate`, `DUE`=`targetDate`, 만료=종료일−3개월, 시작=시작일−3일)이 오늘보다 이전이면 보내지 않음. 어제 납부일 안내가 오늘 나가면 오작동이기 때문.
- **관리자 발송기는 core를 호출하지 않음** — 같은 테이블·초기 상태·`payload_json` 형식·선점·결과 분류를 landy-admin이 다시 구현하고 `coreContractTest`로 대조. 규칙이 어긋나면 두 발송기가 같은 행을 이중 발송하거나 놓침.
- **판정 위치** — 발송 Step은 이번 실행이 실패시킨 건만 세서 `COMPLETED_WITH_DISPATCH_FAILURES` → Job `FAILED`로 남김. "아직 남은 건"은 발송 창이 닫힌 10:00 `dailyDispatchAuditJob`만 셈(09:00 실패분은 09:10이 처리할 몫).

## 예약 알림 생성 (사용자별)

`dailyNotificationJob` = 생성 Step(Reader → Processor → Writer) → 발송 Step. 판정은 `BillingNotificationPolicy`, 준비·저장은 `DailyNotificationGenerator`가 함.

- **Reader** — 계정 토글이 하나라도 켜지고 알림 ON 임차인이 있는 미삭제 사용자 ID만 `JpaPagingItemReader`로 100명씩 읽음.
- **Processor** — 사용자마다 읽기 전용 트랜잭션에서 설정·청구·납부·중복을 확인해 신규 알림 결정을 불변 값으로 만듦. 무대상은 `null`로 거름.
- **Writer** — `createPrepared`를 사용자마다 호출해 그 사용자의 인앱 알림 N건과 토큰별 outbox를 한 트랜잭션으로 커밋. chunk(10명)는 메타데이터 갱신 단위일 뿐.
- **푸시 집계** — 한 사용자에서 새 알림이 2건 이상이면 기기당 푸시 1건(`새 알림이 N건 있어요`)으로 묶음. 대표 알림은 `OVERDUE > DUE > CONTRACT_STARTING > CONTRACT_EXPIRING`이고 data에 `aggregated=true`·`notificationCount`를 더함. outbox는 대표 알림에 연결되므로 대표 알림을 지우면 그 푸시는 `SKIPPED`.
- **부분 실패** — Processor·Writer가 사용자마다 예외를 잡고 다음 사용자로 감(호실 없는 임차인은 준비 실패). 생성 Step은 `COMPLETED_WITH_USER_FAILURES`로 끝나고, 발송 Step이 성공분을 보낸 뒤 Job을 `FAILED`로 남김. Reader 페이지 조회 오류는 Job을 중단.
- **멱등·재시작 경계** — Job은 `targetDate`로 식별. 09:10 재시작은 같은 날짜를 처음부터 다시 평가하고, soft delete 이력까지 중복으로 보므로 성공분은 다시 만들지 않음.
- **보충하지 않음** — 평가일이 지난 뒤 등록·설정 ON한 대상은 다음 해당일까지 알림이 없음. 준비 후 OFF해도 이미 만든 알림·outbox는 취소하지 않음.

## 이벤트 알림

- **`PAYMENT_RECORDED`** — 납부 저장 후 `PaymentRecordedEvent` → `PaymentRecordedPushListener`(`AFTER_COMMIT`, `@Async`)가 인앱 알림과 outbox를 한 트랜잭션에 저장하고 즉시 보냄. 리스너 최외곽에서 예외를 잡아 로그로 남겨 결제 트랜잭션·다른 이벤트에 번지지 않게 함. 즉시 발송이 실패하면 다음 09:00 Job이 회수.
- **계약서 결과** — 묶음의 모든 문서가 `REGISTERED`·`DISCARDED`가 된 결정 트랜잭션에서 집계 알림·outbox·`result_notified_at` 마커를 함께 저장. 관리자 결정은 contract-ocr의 결과 포트를 landy-admin이 구현해(`AdminContractResultNotificationAppender`) 같은 행을 적재.
- **`CUSTOM`** — `POST /v1/admin/notifications/send`는 인앱 알림·outbox를 만들고 바로 보냄. 등록 토큰 테스트(`POST /v1/admin/fcm-tokens/{id}/test-messages`)는 인앱 알림을 커밋한 뒤 outbox 없이 그 토큰에 직접 보냄.

## 무음 웨이크업

- 05:00 `silentWakeupJob`이 `silent-wakeup` 토픽으로 data-only 메시지(`type`, `targetDate`, `wakeupId=SILENT_WAKEUP:yyyy-MM-dd`)를 보냄. high priority, TTL 23시간이며 인앱 알림·outbox는 없음.
- Android 토큰 등록 커밋 뒤 비동기로 토픽을 구독하고, 로그아웃·탈퇴·관리자 토큰 비활성화 때 해제. 둘 다 best-effort이며 실패는 로그만 남김.
- **재시작 trigger를 두지 않음** — 토픽 푸시는 서버 측 중복 방지가 없어 재시작이 곧 전원 재발송. 실패는 Job `FAILED`로 알리고, 다시 보낼지는 사람이 판단해 `POST /v1/admin/fcm/silent-wakeup`을 씀(Batch 이력에 남지 않음).
- 전달 의미는 at-least-once. FCM 접수 뒤 메타데이터 기록 전에 죽으면 다시 보낼 수 있으므로 앱이 `wakeupId`로 멱등 처리해야 함.

## 세입자 알림톡

- **수신 설정** — 계정 `alimtalkEnabled`(기본 ON)가 두 유형 모두의 전제. 임차인별 `dueAlimtalkEnabled`(기본 OFF)는 납부일 안내에만 적용 — 무인 반복 유료 발송이라 세입자 단위로 명시적으로 켜야 함. 임대인 푸시용 `notifyEnabled`와는 독립.
- **납부일 안내** — `dueAlimtalkJob`의 생성 Step이 세입자별 이력·outbox를 독립 커밋하고, 발송 Step이 `READY`를 제출 상태 커밋 → 공급자 호출 → 결과 커밋 순서로 보냄. outbox에 본문·전화번호를 저장하지 않고 발송 Step이 원천 데이터로 다시 만듦.
- **마감 08:55** (`alimtalk.schedule.deadline`) — 실행 중에도 지켜 남은 건을 건너뜀. 09:00 임대인 푸시 Job과 단일 worker를 다투지 않고, 그날 못 보낸 안내는 다음 날 보충하지 않음.
- **미납 안내** — 임대인이 미리보기로 내용을 확인하고 요청. 임차인당 하루 한 번이며 응답은 항상 `READY`이고 제출은 커밋 뒤 비동기.
- **상태** — `READY`(미제출) · `PENDING`(제출, 결과 모름) · `SENT`(공급자 접수) · `FAILED` · `UNKNOWN`. `PENDING`·`UNKNOWN`은 자동 재전송하지 않음 — 유료 메시지의 재전송은 이중 과금. 사람이 공급자 콘솔을 확인하고 `PATCH /v1/admin/alimtalks/{alimtalkId}/resolution`으로 닫음.
- 발송에는 무료 이용 횟수·구독 무제한 규칙을 적용 → [DOMAIN.md](DOMAIN.md). 횟수 부족은 실패가 아니라 정상 제외로 집계.

## 설정

| 키 | 기본값 | 의미 |
|---|---|---|
| `notification.schedule.enabled` | `true` | 일일 알림과 무음 웨이크업 trigger 등록 여부 |
| `notification.schedule.user-page-size` · `chunk-size` · `dispatch-size` | 100 · 10 · 100 | 사용자 조회 페이지 · chunk 사용자 수 · 한 번에 선점하는 outbox 수 |
| `notification.retry.max-attempts` · `delay-minutes` | 2 · 5 | outbox 시도 상한 · 재선점 최소 간격 |
| `fcm.silent-wakeup.enabled` · `topic` · `ttl-millis` | `true` · `silent-wakeup` · 23시간 | 무음 웨이크업 스위치와 메시지 옵션 |
| `alimtalk.schedule.enabled` · `deadline` | `true` · `08:55` | 납부일 알림톡 trigger와 당일 발송 마감 |
| `batch.dispatch-audit.stale-after` | 30분 | 점검 Job이 아직 판정하지 않는 최근 갱신 행의 기준 |

실행 시각은 설정 파일이 아니라 DB `batch_schedules`가 소유 → [BATCH.md](BATCH.md).

## 현재 한계

- 사용자·날짜 단위의 엄격한 1일 1회 푸시는 보장하지 않음. 같은 날짜 재실행 사이에 생긴 신규 대상은 별도 푸시가 될 수 있음.
- 후보 Reader가 offset paging이라 페이지 사이에 앞쪽 후보가 빠지면 뒤 후보가 당일 누락될 수 있음. 실행 시간·후보 변동이 커지면 keyset Reader를 먼저 검토.
- outbox 적재 전에 실패한 이벤트(커밋 후 리스너 장애)는 다시 실행하지 않음. 적재된 행만 다음 일일 Job이 회수하므로 그때까지 지연됨.
- 서버가 내려가 발화를 놓친 날은 자동 보충하지 않음. 무음 웨이크업도 같음.
- FCM 접수는 단말 수신·열람을 뜻하지 않음. 선점 뒤 탈퇴한 사용자에게 푸시가 도달할 수 있음.

## FCM 등록 토큰 → FID 전환을 지금 하지 않는 이유

저장한 값은 앱이 등록한 FCM 등록 토큰이고 `FcmSender`·`AdminFcmClient`는 이를 `setToken()`으로 보냄(deprecation 경고는 의도적으로 둠).
FID는 등록 토큰의 새 이름이 아니라 다른 수신자 식별자라 `setFid()`로 바꾸면 발송이 거절됨. 서버만 먼저 옮길 수 없음.
전환은 모바일 클라이언트가 FID를 먼저 올린 뒤, 스키마·API에서 두 식별자를 구분하고 구버전 앱 경로와 토큰 정리 규칙을 함께 검증하며 진행.
공급자의 변경 시한과 지원 API는 전환 시점의 공식 문서로 다시 확인.
