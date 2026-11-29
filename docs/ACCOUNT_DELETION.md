# 회원 탈퇴와 데이터 보존

탈퇴는 계정과 소유 데이터를 한 DB 트랜잭션에서 삭제 표시하고, S3 파일은 재시도할 수 있는 작업으로 나중에 지움.
본인 탈퇴는 core, 관리자 대행 삭제(`DELETE /v1/admin/users/{id}`)는 landy-admin이 따로 구현하며 남는 데이터는 같아야 함.

## 한눈에

| 데이터 | 탈퇴 시 처리 | 보존 기간·이유 |
|---|---|---|
| 계정 `users` | 모든 정리가 끝난 뒤 마지막에 soft delete | 탈퇴 사유는 기한 없이 보관. 전화번호는 2년(아래) |
| 임대: 건물·호실·메모·임대계약·청구 정책·납부·지출·지출 예외·관리 연락처 | soft delete | — |
| 알림톡 이력·outbox, 알림·알림 outbox, 문자 템플릿·이력·수신자 | soft delete | — |
| FCM 토큰 | 물리 삭제, silent-wakeup topic 해제 예약 | — |
| refresh token·전화 인증·Apple credential | soft delete. Apple 탈퇴는 토큰 철회 후 credential 물리 삭제 | — |
| 계약서 업로드·문서·원본·영수증 | soft delete, 진행 중 승격 작업 중단 | — |
| 계약서 보관 문서와 S3 파일 | `DELETING` 전환 → purge 작업 성공 뒤 soft delete | purge 작업 행은 재시도를 위해 남김 |
| 집수리 요청·견적·견적 정정 이력 | soft delete | — |
| 집수리 사진 | soft delete + `PURGE_PENDING`, 배치가 S3 삭제 | 업체 원장·요청 위치 스냅샷은 보존 |
| 구독 grant·스토어 구독·동기화 요청/영수증 | soft delete, 동기화 요청 `STOPPED` | 2년 뒤 수동 물리 삭제 |
| `revenuecat_webhook_events` | `raw_payload` 제거 | 멱등 hash·대상 식별 기록 유지 |
| `subscription_ownership_operations` | 보존 | 내부 ID만 담은 귀속 근거 |
| 무료 이용 원장 `usage_allowances`·`usage_reservations` | `RESERVED` 예약 정산 후 보존 | 2년. 재가입 이어받기와 중복 정산 방지 |
| 번역 호출 표식 `translation_provider_call` | 보존 | 전체 호출 한도 계산. 24시간 지난 표식은 다음 승인 때 삭제 |
| 과거 피드백·계약 등록 취소 의견 | 보존 | 기한 없음 |

외부 저장소(S3) 삭제는 DB 트랜잭션 안에서 직접 하지 않음 — 외부 응답을 기다리지 않고 실패해도 다시 시도하기 위함.

## 처리 순서

```mermaid
flowchart TD
    A["DELETE /v1/me 또는 POST /v1/me/withdrawal"] --> B{"Apple 계정인가"}
    B -->|예| C["Apple 토큰 철회<br/>트랜잭션 밖"]
    B -->|아니오| D["쓰기 트랜잭션 시작"]
    C --> D
    D --> E["계약서 문서 정리와 예약 반환<br/>Order 5"]
    E --> F["임대 20 · 알림 30 · 인증 40"]
    F --> G["집수리 45 · 문자 50 · 구독 70"]
    G --> I["users.deleted_at과 탈퇴 사유 기록"]
    I --> J["커밋 후 S3 purge 작업 회수"]
```

- `AccountDeletionCoordinator`가 `@Order` 순서로 모든 `UserDataLifecycle`을 실행. `propagation = MANDATORY`라 트랜잭션 없이 부르면 바로 실패 — 부분 삭제가 커밋되지 않게 함.
- 한 단계라도 실패하면 계정 삭제와 탈퇴 사유까지 전부 롤백됨. 벌크 UPDATE는 `JdbcTemplate`로, 삭제 시각은 `LocalDateTime.now(clock)`로 씀.
- 본인 탈퇴의 Apple 철회가 실패하면 탈퇴를 중단. 관리자 삭제(`AdminUserDeleter`)는 철회를 best-effort로 시도하고 실패해도 진행.
- 관리자 삭제(`AdminUserDeletionWriter`)는 사용자 행을 잠그고 `AdminUsageSettlement.settleForWithdrawal`로 예약부터 정산한 뒤 같은 순서로 eraser를 부름. FCM 토큰은 마지막에 물리 삭제.
- 두 경로의 결과는 landy-admin의 `coreContractTest`가 같은 시드에서 DB 전체를 대조해 확인.

### 계약서 정리 순서

1. 영수증·원본·문서 등 workflow 행을 가장 먼저 soft delete.
2. 활성 보관 문서와 방금 지운 문서를 합쳐 purge할 S3 prefix를 빠짐없이 모음.
3. 파일 승격(`PROMOTE_ARTIFACTS`) 작업을 중단. `PURGE_PREFIX` 작업은 남김.
4. 보관 문서를 `DELETING`으로 바꾸고 prefix별 purge 작업을 적재. 성공하면 보관 문서를 soft delete.

purge 작업은 본인·관리자 탈퇴가 구별되지 않으며 core와 contract-ocr의 처리기가 함께 소비. 재시도 규칙은 [CONTRACTS.md](CONTRACTS.md).

### 집수리 정리

요청을 먼저 잠가 신규 초안·사진 완료 처리와 직렬화. 견적·정정 이력을 soft delete하고, `PURGED`가 아닌 사진을 `PURGE_PENDING`으로 바꿈.
일일 `maintenancePhotoCleanupJob`이 업로드 URL 만료 후 24시간을 기다려 S3 객체를 지우고, 실패하면 다음 실행에서 재시도 — [BATCH.md](BATCH.md).

## 구독과 무료 이용 횟수

- 탈퇴는 앱 스토어 자동 갱신을 해지하지 않음. 앱과 안내 페이지가 스토어의 구독 관리 경로를 안내.
- 서버 grant·스토어 구독은 삭제 표시하고 재확인을 멈춤. 늦은 응답이 탈퇴 계정의 혜택을 되살리지 않도록 활성 여부를 다시 확인.
- `RESERVED` 예약은 업무 행을 지우기 전에 정산. 검수 대기 계약서는 반환, 알림톡은 제출 전(`READY`)이면 반환하고 제출 후·결과 불명이면 소비.
- 탈퇴 뒤에는 공급자 결과·관리자 등록이 삭제된 행에 닿지 않으므로 이 정산이 마지막 기회.

### 탈퇴 계정 전화번호

- 개인정보처리방침에 따라 탈퇴일로부터 2년 보관. 같은 번호로 재가입하면 이전 계정의 남은 무료 횟수를 이어받음(초기 지급 반복 없음).
- 용도는 이어받기 판정과 관련 문의·부정 이용 확인을 위한 운영자 조회뿐. 2년이 지난 계정은 파기 전이라도 판정에 쓰지 않음.
- 번호 인증을 마치지 않은 `DRAFT` 계정이나 무료 횟수를 받은 적 없는 계정의 번호는 판정에 쓰이지 않으므로 기간과 무관하게 먼저 지움.
- 파기는 사용자 수가 적은 동안 운영자가 주기적으로 수동 실행: `users.phone`·`phone_verifications.phone`을 NULL로 바꾸고, 같은 계정의 사용량 원장과 삭제 표시된 구독 행을 물리 삭제. 계정 행과 탈퇴 사유는 남김.

## 동시성 한계

- 계정 부활은 `User`의 `@DynamicUpdate`로 막음. 동시 설정 PATCH가 바뀐 컬럼만 쓰므로 `deleted_at`을 null로 되돌리지 않음.
- 다른 context에서 이미 진행 중이던 요청이 탈퇴와 동시에 자식 행을 넣거나, purge 뒤 진행 중 업로드가 S3 객체를 다시 만드는 좁은 창은 감수 — 계정은 막히고 재생성 객체는 temporary 태그의 7일 lifecycle로 사라짐.
- Apple 철회 성공 뒤 로컬 삭제가 실패하면 철회만 남음. 사용자가 다시 탈퇴하거나 관리자 삭제로 정리.

## 새 사용자 테이블을 추가할 때

- 소유 context의 `UserDataLifecycle`과 `UserDataRetentionPolicy`, landy-admin의 eraser를 함께 고침. 물리 FK가 없으므로 간접 소유 테이블도 정책에 적음.
- core `UserDataRetentionSchemaContractTest`와 landy-admin `AdminUserDeletionSchemaCoveragePostgresTest`가 정책 없는 테이블을 실패로 잡음.
