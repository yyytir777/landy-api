# Landy

**임대관리 서비스 랜디의 백엔드.** 건물·계약·청구·수납·지출·알림·계약서 검수·집수리 업무를 처리한다.
서비스 소개와 모듈 트리는 [README.md](README.md)를 참고한다.

**스택**: Java 25 · Spring Boot 4.1.1 · Spring Web MVC · Spring Data JPA · PostgreSQL · Spring Batch

## 문서 맵

작업 전 관련 문서를 먼저 확인한다. 디테일은 각 문서가 들고 있으므로 이 파일은 라우팅만 한다.

- [docs/PRODUCT.md](docs/PRODUCT.md) — 제품 개요 (대상 · 문제 · 핵심 기능 · 무료와 Pro)
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — 모듈 · 의존 방향 · 실행 단위 · 업무 계층 · 모듈 소유 규칙 · 외부 연동
- [docs/DOMAIN.md](docs/DOMAIN.md) — 도메인 모델과 업무 규칙 (계약 · 청구 · 수납 · 지출 · 집수리 · 구독)
- [docs/API.md](docs/API.md) — 공통 응답 · 오류 규약과 엔드포인트 목록
- [docs/CONVENTIONS.md](docs/CONVENTIONS.md) — 계층 · 엔티티 · 트랜잭션 · 로깅 · 테스트 · 설정 · Git 규칙
- [docs/DEPLOY.md](docs/DEPLOY.md) — 로컬 실행 · 설정 · CI/CD · 마이그레이션 원칙 · 모니터링
- [docs/BATCH.md](docs/BATCH.md) — 배치 Job 목록과 배치 코드 규칙
- [docs/NOTIFICATIONS.md](docs/NOTIFICATIONS.md) — 알림 시나리오 · 발송 게이트 · 발송 파이프라인
- [docs/CONTRACTS.md](docs/CONTRACTS.md) — 계약서 업로드 · 검수 · PDF 생성
- [docs/ACCOUNT_DELETION.md](docs/ACCOUNT_DELETION.md) — 회원 탈퇴와 데이터 보존

## 개발

- `landy-apis`, `landy-admin`, `landy-batch`, `core`, `contract-ocr`, `web`, `usecases`의 7개 Gradle 모듈이다. 현재 배포는 landy-apis의 통합 실행 JAR이며 admin·batch도 독립 실행 JAR를 만든다.
- `landy-apis`의 운영 Java 코드는 사용자 presentation과 `com.landy.apis.Application` 실행 진입점만 둔다. 관리자 진입점은 `com.landy.admin.AdminApplication`, HTTP 없는 배치 진입점은 `com.landy.batch.BatchApplication`이다. 기능별 설정·테스트는 소유 모듈에, 공통 프로파일·로그·Flyway는 core에 둔다.
- `core`, `contract-ocr`, `web`, `usecases`의 실제 디렉터리는 `modules/` 아래다. core의 `com.landy.core.rental.contract`는 계약서 업무의, `com.landy.core.maintenance`는 집수리 업무의 사용자 경로를 소유한다. 관리자 실행의 계약서 데이터 모델·파일 작업은 `contract-ocr`가 소유한다.
- 전체 빌드: `./gradlew build`. 전체 테스트·정적 검증: `./gradlew check` (루트에서 실행하면 모든 모듈의 같은 작업을 실행한다).
- 실행 JAR: `./gradlew :landy-apis:bootJar` → `landy-apis/build/libs/`. 관리자·배치도 각각 `:landy-admin:bootJar`·`:landy-batch:bootJar`와 `bootRun`을 제공한다. API 통합 JAR에는 admin·batch의 일반 JAR를 포함한다. 로컬 실행은 [deploy/local/README.md](deploy/local/README.md)의 Compose와 외부 환경 설정을 따른다.
- 프로파일: `local` / `dev` / `prod`. 공통 `landy-runtime.yml`·프로파일·Logback은 `modules/core/src/main/resources/`, 관리자·contract-ocr 설정은 `landy-admin/src/main/resources/landy-admin.yml`, 배치 설정은 `landy-batch/src/main/resources/landy-batch.yml`에 둔다. 각 실행 모듈의 `application.yml`은 이름·설정 import와 배치의 HTTP 비활성화만 담당한다. landy-apis `application.yml`은 두 모듈 파일을 `optional`로 import하고 배치를 마지막에 두므로 같은 키는 배치 값이 이긴다. core 프로파일 파일은 모든 import보다 우선하므로 모듈 소유 키를 다시 정의하지 않는다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 설정과 의존성
- Flyway SQL은 core에 둔다(`modules/core/src/main/resources/db/migration/`). 마이그레이션 검증은 업무 소유 모듈에 둔다. API의 HTTP 계약·실행 조립·ArchUnit 검증은 `landy-apis/src/test/`에 둔다.
- API 문서: springdoc + Scalar 활성화 (`scalar.enabled=true`). 관리자 단독 실행은 API 문서를 제공하지 않는다.

## 작업 규칙

- **`develop`에서 이슈 브랜치(`ld-253`)를 만든다.** `develop`·`main`에 직접 커밋하지 않고 기능 PR은 `develop`으로 스쿼시 머지한다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) Git
- **코드 작성 전 [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 확인** — 특히 JPA 연관관계 미사용(논리적 FK만), soft delete, ID/네이밍 규칙.
- **버전 카탈로그 사용** — 외부 의존성 좌표·명시 버전·플러그인 버전은 루트 [libs.versions.toml](libs.versions.toml)에서 용도 주석과 함께 관리한다. 모듈은 `libs` alias를 사용하고 의존 범위는 소유 모듈에 유지한다. BOM이 관리하는 버전에는 개별 고정 버전을 중복 선언하지 않는다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 설정과 의존성
- **필요한 의존성만 선언** — 내부 모듈·외부 라이브러리는 소유 모듈의 컴파일·런타임·테스트에서 필요한 용도가 있을 때만 추가한다. 미사용 프로젝트 참조나 관례적인 의존 선언을 남기지 않는다. 직접 참조뿐 아니라 자동 설정·컴파일 메타데이터·테스트 용도도 확인하고, 코드 이동·삭제 시 불필요해진 의존성을 함께 제거한다. 편의를 위한 `api`·`compileOnlyApi`·`testFixturesApi` 외부 라이브러리 재공개와 금지 모듈의 우회 노출은 만들지 않는다. 운영·테스트·fixture 의존 범위와 모듈 방향은 변경 리뷰에서 확인하고 관련 모듈 테스트와 ArchUnit으로 실제 코드 경계를 검증한다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 설정과 의존성
- API 추가·변경 시 [docs/API.md](docs/API.md)의 공통 규약과 [docs/DOMAIN.md](docs/DOMAIN.md)의 업무 규칙을 따르고 두 문서를 함께 갱신한다.
- **모듈 소유 규칙** — landy-apis·landy-admin·landy-batch는 각자 단독 실행되며 서로 의존하지 않는다. core에는 사용자 경로(landy-apis → usecases → core)가 쓰는 코드만 두고, landy-batch는 같은 규칙이 필요하면 그 core 로직을 재사용한다. landy-admin과 contract-ocr는 core와 데이터 모델(스키마·저장 값 어휘·행 잠금 프로토콜·저장 형식·JWT 형식)만 공유하고 domain·application·API·HTTP 인프라·오류·enum·base entity·외부 클라이언트를 스스로 소유한다. 사용자 대신 하는 업무(회원 삭제와 Apple 철회, 계약서로 임차인 등록과 초기 납부 이력, 대리 로그인, 알림 적재·발송)도 core를 호출하지 않고 관리자에 다시 구현하며, 같은 데이터가 되는지는 `coreContractTest`로 대조한다. 관리자(또는 contract-ocr)만 쓰는 코드·설정·빈을 core에 두지 않고, 관리자 컬럼·행·동작은 같은 테이블을 매핑한 관리자 엔티티·Repository로 둔다. 배치 전용 코드(엔티티·Repository·조회·컴포넌트·프로퍼티)는 landy-batch에, 관리자와 배치만 함께 쓰는 코드는 각 모듈에 복제하고 parity 테스트로 맞춘다. 관리자 실행의 계약서 데이터 모델·파일 작업, 선택 OCR과 전환 전 worker 파이프라인은 contract-ocr가 소유하고, contract-ocr가 관리자 기능을 쓰면 contract-ocr의 포트를 landy-admin이 구현한다. 관리자 오류는 `AdminErrorCode`, `CONTRACT_OCR_*` 오류는 `ContractOcrErrorCode`가 공용 오류와 같은 이름·메시지·상태로 소유한다. → [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 모듈 소유 규칙 · [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 모듈 간 규칙
- **공개 경계 유지** — landy-apis의 운영 컴파일 의존은 usecases/web이며 core 실행 클래스를 참조하지 않는다. API 단독 실행에 필요한 core는 직접 `runtimeOnly`로 두고, admin/batch의 `runtimeOnly`는 현재 통합 배포를 위한 조립일 뿐이다. landy-admin의 운영 컴파일 의존은 contract-ocr뿐이고 core는 Flyway SQL·공통 설정·Logback을 읽는 `runtimeOnly`이며, `AdminApplication`은 `com.landy.admin`·`com.landy.contractocr`만 스캔한다. contract-ocr는 내부 모듈에 의존하지 않고, admin의 전이 런타임 의존으로 포함하며 API에 직접 추가하지 않는다. Application 외 운영 코드는 presentation만 소유한다. usecases는 UseCase 인터페이스·공개 값·HTTP 중립 오류 계약만 소유하며, 실제 Service와 트랜잭션은 core에 둔다. 관리자 검색·목록·집계는 landy-admin에 둔다. 공개 값에 도메인 타입을 노출하지 않으며 변환은 implementation이 담당한다. → [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)
- **관리자 계층만 예외** — 관리자 로직이 core 업무·엔티티·usecases 공개 계약을 오염시키지 않는 것이 최우선이다. 관리자 명령·enum·조회·포맷·검증·래퍼·상태 전이와, 사용자 경로에도 있는 잠금·상태 전이·불변식·멱등성·저장 작업까지 landy-admin에 두고 core implementation을 호출하지 않는다. landy-admin만 Command·UseCase를 생략하고 presentation에서 관리자 implementation과 Repository를 직접 호출하며 요청 DTO에서 값 객체를 만들 수 있다. core 등 그 밖의 모듈은 엄격한 계층을 유지해 Service는 단계가 하나여도 implementation만 조립하고, landy-batch는 Tasklet·Reader·Writer와 application·implementation의 기존 구조를 유지한다. → [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 관리자 계층의 예외
- **테스트도 소유 모듈에 배치** — landy-apis는 공개 UseCase mock으로 HTTP 입력·응답을 검증하며 core/admin/batch/contract-ocr의 `testImplementation`·`testFixtures` 의존을 추가하지 않는다. DB·트랜잭션·상태 전이·멱등성은 구현 소유 모듈, 마이그레이션 검증은 업무 소유 모듈, 관리자 조회·HTTP는 admin, 배치와 관리자 계약서 처리는 각각 소유 모듈에서 검증한다. landy-admin·contract-ocr의 일반 test는 core·usecases·web 없이 돌고, 관리자·contract-ocr가 쓴 데이터를 사용자 경로가 그대로 읽는지(어휘·매핑·저장 형식·JWT·잠금·대행 업무 결과)는 각 모듈의 `coreContractTest` suite(`check`에 연결)만 core에 기대어 검증한다. 로직이 같은지가 아니라 결과 데이터가 같은지를 본다. 실행 조립은 각 실행 모듈의 진입점 컨텍스트 기동 테스트(`*ApplicationBootTest`·`ApplicationTests`)의 빈 구성과 ArchUnit으로 확인한다. 독립 실행은 각 실행 모듈의 `*StandaloneRuntimeTest`가 자기 운영 runtimeClasspath·prod 프로파일·H2·생성한 Firebase 키로 실제 main을 별도 JVM에서 기동해 확인하며, API는 admin·batch·contract-ocr JAR를 빼고 관리자는 web 없이 core 빈·엔티티를 등록하지 않은 채 기동한다. 통합 실행의 설정 우선순위와 관리자·배치 값의 일치는 landy-apis의 `IntegratedConfigurationTest`가 지킨다. 코드를 옮기면 테스트도 새 소유 모듈로 옮기고, 혼합 흐름은 공유 입력·결과·DB 상태 계약을 기준으로 나누며 검증을 삭제하지 않는다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 테스트
- **HTTP 공통 경계 유지** — web의 내부 모듈 의존은 usecases만 허용한다. 사용자 공개 경로는 `WebMvcConfig.WHITE_LIST`에 직접 선언하고, 이 목록 외에는 실행 모듈 전용 경로·타입을 두지 않는다. 다른 실행 모듈이 처리할 경로는 그 모듈 설정이 `landy.web.excluded-path-patterns`로 선언하고, web의 인증 인터셉터·접근 로그는 MVC와 같은 경로 파싱으로 그 경로를 건너뛴다. landy-admin은 web 대신 자기 인증 인터셉터·오류 처리기·접근 로그 필터를 소유하며 응답 바이트·로그 줄·MDC를 web과 같게 두고, 단독 실행(`landy.admin.standalone=true`)에서만 핸들러 없는 404·405와 전체 경로 접근 로그를 맡는다. 요청 필터·인증 인터셉터는 SLF4J MDC에 `traceId`·`userId`를 기록하고 필터의 `finally`에서 정리한다. core는 공유 키의 `LogContext`와 `MdcTaskDecorator`를, contract-ocr는 같은 동작의 자체 데코레이터를, landy-batch는 배치 실행 문맥 `BatchLogContext`와 `ScheduledFailureRecorder`를 소유하며 usecases에 로깅 구현을 넣지 않는다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 로깅
- **통합 실행 공존** — 통합 JVM에서 관리자·contract-ocr 빈은 `admin*`·`contractOcr*` 이름을 쓰고, core·web·Boot와 같은 타입(`Clock`·`S3Client`·`FirebaseMessaging`·`RestClient`·`Executor` 등)의 빈은 `defaultCandidate = false`와 `@Qualifier`로만 주입한다. ObjectMapper는 Boot 매퍼를 쓰고, 엔티티 이름은 `Admin`·`ContractOcr`로 시작하며, 감사 시각은 Spring Data auditing 대신 자기 JPA 콜백 리스너로 채운다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 모듈 간 규칙
- **실행 모듈 간 연결 금지** — API·관리자·배치가 별도 프로세스로 실행될 수 있도록 서로의 실행 빈을 호출하지 않는다. 관리자 배치 기능은 DB 이력 조회·예약 설정 저장만 담당하고 배치가 DB 동기화로 반영한다. core에 포트를 추가해 같은 JVM 호출을 우회해서 연결하지 않는다. → [docs/BATCH.md](docs/BATCH.md)
- **극단적 동시성은 MVP 범위가 아니다** — 방어를 넣기 전에 "한 사용자가 한 기기로 쓰는 흐름에서 재현되는가"를 먼저 묻는다.
  재현되지 않으면 넣지 않고 감수한 결과를 주석에 남긴다. 다만 **데이터가 영구히 깨지거나, 돈이 나가거나,
  남의 데이터에 닿는 경합은 범위와 무관하게 막는다.** → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 동시성 방어의 범위

- **테스트 가치와 CI 비용 검토** — 기존 검증이 놓치는 사용자 계약·업무 불변식·실패가 있을 때만 테스트를 추가한다. 커버리지나 테스트 수를 목표로 삼지 않는다. 별도 Boot 컨텍스트·DB 컨테이너·마이그레이션·JVM과 반복되는 SessionFactory 기동 비용을 먼저 검토하고, 기존 준비를 격리를 유지하며 재사용한다. 공통 경계값은 소유 테스트에 두고 진입점은 고유한 옵션·권한·연결을 검증한다. 정리 전 실제 운영 호출 경로와 남길 고유 검증을 확인하며, 필수 검증을 끄거나 다른 실행으로 밀어 비용을 숨기지 않는다. → [docs/CONVENTIONS.md](docs/CONVENTIONS.md) 테스트

## 문서 관리

- `docs/`에는 현재 제품·API 계약·코드 규칙·설계 이유·반복 가능한 운영 절차만 유지한다. 변경한 기능의 공식 문서를 같은 작업에서 갱신한다.
- 작업 계획, 전수 조사표, 테스트 결과 보고서, 리뷰 처리 기록, 세션 노트는 `local/` 또는 저장소 밖에 둔다. 별도 `FRONTEND_*` 전달 문서를 만들지 않고 실제 API 계약을 `docs/API.md`와 springdoc 문서에 반영한다.
- `docs/architecture/`, `docs/notes/`, `docs/plans/`, `docs/superpowers/`와 임시 보고서 디렉터리는 Git 추적 대상이 아니다. `.gitignore` 예외나 `git add -f`로 다시 추가하지 않는다.
- 구현이 끝난 설계·전달 문서의 유효한 규칙은 공식 문서에 병합하고 중복 원본은 삭제한다. 코드가 자동으로 확인할 수 있는 클래스 목록·검증 결과를 문서에 복제하지 않는다.
- 공통 응답·오류 규약과 엔드포인트 목록은 `docs/API.md`, 업무 규칙은 `docs/DOMAIN.md`가 소유한다. 요청·응답 본문 상세는 springdoc(Scalar)이 제공하므로 문서에 JSON 전문을 옮기지 않는다. 배포·마이그레이션 원칙은 `docs/DEPLOY.md`에 둔다. 같은 내용을 여러 문서에 복제하지 않고 소유 문서로 연결한다.
- **문서는 append-only로 쌓지 않는다.** 기능을 바꾸면 해당 절을 현재 동작으로 고쳐 쓴다. 이력·이슈 번호·마이그레이션 버전별 전환 절차·구버전 호환 메모·장문의 검토 과정은 남기지 않고, 설계 이유는 한 줄로 쓴다. 각 문서는 첫머리의 "한눈에"(표·다이어그램)를 유지한다.
- 문서를 옮기거나 삭제할 때 README·문서 간 링크·코드 주석·테스트·빌드 스크립트의 참조까지 함께 확인한다.
- README는 사람을 위한 진입 문서다. **서비스 소개 → 모듈 트리 → 기술 선택 이유** 순서를 유지하고 작업 기록이나 에이전트 실행 지침 등을 넣지 않는다.
