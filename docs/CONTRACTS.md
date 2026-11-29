# 계약서 업로드·검수·PDF

임대인이 계약서 사진을 올리면 관리자가 원본을 보고 임대계약(Tenant)을 대신 등록.

## 한눈에

```mermaid
sequenceDiagram
    autonumber
    actor App as 앱
    participant API as landy-apis·core
    participant S3
    participant Slack
    actor Op as 관리자
    participant Admin as landy-admin·contract-ocr
    participant FCM

    App->>API: 업로드 생성 POST /v1/contract-uploads
    API-->>App: 파일별 presigned PUT descriptor
    App->>S3: 원본 bytes PUT
    App->>API: 파일별 complete
    API->>S3: HEAD로 checksum·크기·암호화 확인 후 versionId 반환
    App->>API: submit 파일 version 목록
    Note over API: 검수 대기·무료 횟수 예약·원본 보존 작업을 한 트랜잭션에 저장
    API-)Slack: 커밋 후 검수 요청 알림
    Op->>Admin: 대기 목록 조회와 원본 열람 URL 발급
    Op->>Admin: 등록 또는 반려
    Note over Admin: 임대계약·청구 정책·초기 납부·문서 결정·영수증·결과 알림을 한 트랜잭션에 확정
    Admin-)FCM: 커밋 후 결과 푸시
    FCM-)App: 등록 결과 알림
```

## 상태

```mermaid
stateDiagram-v2
    [*] --> UPLOADING: 업로드 생성
    UPLOADING --> PENDING_REVIEW: submit
    PENDING_REVIEW --> REGISTERED: 관리자 등록
    PENDING_REVIEW --> REJECTED: 관리자 반려 또는 사용자 제외
    REGISTERED --> [*]
    REJECTED --> [*]
```

위는 문서의 API 상태. 응답 조립기(`ContractUploadResponseAssembler`, `AdminContractDocumentResponse`)가 내부 enum에서 계산.

| 대상 | API 값 | 내부 값 |
|---|---|---|
| 업로드 | `UPLOADING` → `SUBMITTED` → `COMPLETED` | `ContractJobStatus` `UPLOADING`·`PROCESSING`·`COMPLETED`. 제출 뒤에는 모든 문서의 결정 여부로 `SUBMITTED`·`COMPLETED`를 정함 |
| 문서 | `UPLOADING`·`PENDING_REVIEW` | `ContractDecisionStatus.PENDING` + `analysisStatus` `UPLOADING`·`REVIEW_REQUIRED` |
| 문서 | `REGISTERED`·`REJECTED` | `ContractDecisionStatus` `REGISTERED`·`DISCARDED` |
| 보관 문서 | `STORING` → `ACTIVE` → `DELETING` | `ContractStoredDocumentStatus`. purge 완료 뒤 soft delete |

## 모듈 소유

| 모듈 | 소유 |
|---|---|
| landy-apis | `/v1/contract-uploads`·`/v1/contract-documents`·계약서 PDF 다운로드의 HTTP 변환 |
| core `com.landy.core.rental.contract` | 업로드 생성·S3 원본 검증·제출·접수 한도, 사용자 보관 문서 조회·삭제, 사용자 경로가 쌓은 파일 작업 처리, 표준계약서 PDF 생성 |
| contract-ocr | 같은 테이블을 따로 매핑한 관리자용 엔티티·S3 어댑터·draft 형식, 업로드 결과 집계, 파일 작업 처리·회수 |
| landy-admin | `/v1/admin/contract-documents` 검수 HTTP, 등록(임대계약·청구 정책·초기 납부)·반려, 원본 열람 URL, 결과 알림 적재·발송 |

- landy-admin·contract-ocr는 core 코드를 호출하지 않음. 테이블·저장 형식·S3 key·잠금 규칙만 공유 — 관리자 실행이 단독 JAR로도 떠야 하기 때문. 근거는 [ARCHITECTURE.md](ARCHITECTURE.md).
- 관리자 실행이 쓴 행·draft·영수증 해시·outbox payload를 사용자 경로가 그대로 읽는지는 각 모듈의 `coreContractTest`가 대조.
- contract-ocr가 관리자 기능(결과 알림 등)이 필요하면 contract-ocr의 포트를 landy-admin이 구현.

## 업로드와 제출

- 한 업로드는 문서 1~10개, 문서당 파일 1~6개, 파일당 1 byte~20 MiB의 JPEG·PNG. 묶음 기한은 생성 후 45분.
- 기한은 PUT descriptor 발급과 complete만 검사. submit은 상태와 원본 version을 검증하며 기한만으로 거절하지 않음.
- complete는 접수가 아님. submit이 파일별 S3 version을 DB에 고정해야 검수 대기가 됨 — 이후 객체가 바뀌어도 제출한 원본이 유지됨.
- 조건부 PUT(`If-None-Match`)은 현재 객체 덮어쓰기만 막음. URL이 영구 일회용이라는 보장은 아님.
- 원본은 `retention=temporary` 태그로 들어오고, 제출 뒤 storage outbox가 `stored`로 승격. 채택되지 않은 임시 version은 S3 lifecycle이 7일 뒤 지움.
- 접수 한도는 사용자별 활성 업로드 5개, 전역 미결정 문서 100개. 초과하면 `429`와 `Retry-After`를 줌. `CONTRACT_OCR_ADMISSION_OPEN=false`면 신규 접수가 `503`.

## 관리자 검수

| 경로 | 용도 |
|---|---|
| `GET /v1/admin/contract-documents` | `status=PENDING\|COMPLETED` 목록, 0-based page |
| `GET .../{documentId}` | 문서와 현재 결정 |
| `GET .../{documentId}/files` | 원본별 presigned GET URL (기본 10분) |
| `GET .../{documentId}/draft` | 이전에 보관된 검수값. 없으면 204 |
| `POST .../{documentId}/registration` | 확정 입력으로 임대계약 등록, 200 |
| `POST .../{documentId}/rejection` | `reason` 코드로 반려, 200 |
| `POST /v1/admin/contract-uploads/storage-retries` | 실패·미완료 파일 작업 수동 회수 |

- **등록**은 건물 선택·추가·수정, 임대계약, 청구 정책, 초기 납부 이력, 문서 결정, 등록 영수증, 무료 횟수 소비를 한 트랜잭션으로 확정. 실패하면 건물 변경도 롤백됨.
- 등록 입력은 일반 임대계약 등록과 같은 규칙으로 검증. 기간이 겹치면 409이며, 안내 후 `allowContractOverlap: true`로 다시 보내야 허용.
- **반려** 사유는 `UNREADABLE`·`NOT_A_CONTRACT`·`EXPIRED`·`DUPLICATE`. 원본은 보존하고 등록용 보관 draft만 비활성화.
- `notifyUser=false`면 그 문서를 결과 알림에서 뺌. `notificationMessage`(최대 255자)는 문서별 실패 알림 본문이 됨. 첫 반려의 정책을 저장해 재요청·복구가 같은 정책을 읽음.
- 결과 알림은 업로드의 모든 문서 결정이 끝났을 때 한 번 적재. 응답의 `uploadStatus`는 결정 완료 여부일 뿐 원본 보존·푸시 전달 완료가 아님.
- 원본 열람 URL·draft 열람은 접근 로그를 남김. 원본 이미지·URL을 Slack이나 애플리케이션 로그에 옮기지 않음.

## 실패 복구와 멱등성

계약서 업무에는 주기 폴링이나 전용 `@Scheduled`가 없음. DB 업무는 요청 안에서 확정하고 외부 효과는 커밋 뒤 시도.

- Slack·S3 보존/삭제·푸시는 `@Async` + `@TransactionalEventListener(AFTER_COMMIT)`로 실행. 요청은 이 결과를 기다리지 않음.
- 파일 보존·삭제는 `contract_storage_outbox`에 남김. 커밋 후 이벤트, 애플리케이션 기동, 관리자 수동 회수가 처리를 시작.
- core `ContractRecoveryService`와 contract-ocr `ContractOcrRecoveryService`가 같은 선점·backoff·완료 규칙으로 같은 outbox를 함께 소비. 어느 쪽이 집어도 결과가 같음.
- 실패 backoff(30초에서 최대 15분)는 다음 시도가 **가능한** 시각일 뿐 예약이 아님. 새 이벤트·재기동·수동 회수가 없으면 작업은 대기.
- 결과 푸시는 공용 알림 outbox에서 커밋 직후 최대 100건을 발송. 실패·잔여분은 일일 알림 Job이 회수 — [NOTIFICATIONS.md](NOTIFICATIONS.md).
- Slack 실패는 접수를 되돌리지 않고 다시 보내지 않음. 관리자 대기 목록이 처리 대상의 원천.
- 생성·재시도는 `Idempotency-Key`가 필수, submit은 선택. 영수증은 사용자·scope(`JOB_CREATE`·`JOB_COMMIT`·`DOCUMENT_RETRY`)별로 24시간 유지. 같은 키·같은 payload는 재생, 다른 payload는 409.
- 등록은 문서별 등록 영수증으로 같은 입력의 재요청을 기존 `tenantId`로 재생 — 임대계약·건물을 중복 생성하지 않음.

## 등록 횟수

제출 때 문서마다 무료 등록 횟수를 예약하고 등록 시 소비, 반려·탈퇴 시 반환. Pro는 제한이 없음. 지급·보충 규칙은 [DOMAIN.md](DOMAIN.md)를 따름.

## 표준계약서 PDF 생성

`GET /v1/rental-contracts/{tenantId}/contract.pdf`는 본인 소유의 주거(`ROOM`)·월 주기(`MONTHLY`) 임대계약만 받음.
요청마다 현재 Tenant 값으로 PDF를 새로 만듦. 캐시·잠금·트랜잭션은 두지 않음 — 조회와 생성만 하므로 중복 요청 비용을 감수.
공개 인터페이스 `ContractPdfUseCase`는 usecases, 검증·PDFBox 구현은 core가 소유. 계약 저장·전자서명은 하지 않음.

```mermaid
flowchart LR
    T["template.pdf"] --> L["ContractPdfTemplateLoader<br/>기동 시 검증"]
    P["profile.json"] --> L
    F["font.ttf"] --> L
    L --> R["PdfBoxContractPdfRenderer"]
    V["Tenant·건물·계정 값"] --> R
    R --> O["PDF bytes"]
```

자원은 모두 `modules/core/src/main/resources/contracts/lease/rental-v2/`에 있음.

| 파일 | 내용 |
|---|---|
| `template.pdf` | 흑백 부동산임대차계약서 1페이지(595.304×841.890pt, 회전 0). AcroForm이 없어 content stream을 덧씀 |
| `profile.json` | `version`, `template.pdf`의 `sha256`, 필드별 페이지·좌하단 기준 x·y·width·height·fontSize·minFontSize·줄바꿈·체크박스·가림 영역 |
| `font.ttf` | Nanum Gothic Regular. 동봉한 `OFL.txt`에 따라 임베딩·재배포 |

- `ContractPdfTemplateLoader`는 Spring `@Component`라 기동 때 세 파일을 읽고 sha256·페이지 수·크기·회전·AcroForm 부재를 검사. 파일이 없거나 맞지 않으면 PDF 다운로드가 아니라 **애플리케이션 기동**이 실패.
- 기입 항목은 주소·호실·보증금·월세·납부일·기간·임차인 이름·전화·임대인 전화와 월세 체크. 보증금·차임은 한글 금액과 숫자를 함께 씀.
- 차임의 선불·후불은 저장된 `billingTiming`으로 고름. 월 관리비는 특약 첫 빈 줄에 쓰고, 작성일은 다운로드 시점의 한국 날짜.
- 서명·날인·특약·계약일 영역은 원본 그대로 둠. 임대인 이름처럼 저장하지 않는 값의 칸은 비움.
- 글자는 칸에 맞게 최소 7pt까지 줄임. 그래도 넘치거나 폰트에 없는 문자가 있으면 `IllegalArgumentException` → `INVALID_REQUEST`. 입력 원문과 PDF는 로그에 남기지 않음.
- 생성 시간은 `pdf.export.duration`(`outcome=success|failure`) 타이머로 기록.

### 템플릿 교체

1. 원본을 바꾸면 기존 좌표를 재사용하지 않음. 새 버전 디렉터리에 `template.pdf`와 `profile.json`을 함께 만들고 `sha256`을 새 원본 값으로 갱신.
2. 로더의 지원 버전(현재 `rental-v2` 고정)과 페이지 크기 검사를 새 원본에 맞춤.
3. 실제 렌더링을 보며 필드 좌표를 조정. 폰트를 바꾸면 글자 폭이 달라지므로 전체 필드를 다시 검증.
4. core의 PDF 테스트를 돌림. 테스트는 가상 데이터 샘플을 Git 추적 밖인 `local/pdf/`에 만들고, 특약·계약일 영역이 원본과 같은지 픽셀로 비교.
