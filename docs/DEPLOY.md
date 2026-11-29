# 배포와 운영

로컬 실행·빌드·설정부터 운영 배포 구조와 모니터링까지 다룸.
실제 AWS 리소스 이름·도메인·비밀값은 저장소가 아니라 배포 환경 설정과 GitHub Secrets가 가짐.

## 한눈에

```mermaid
flowchart LR
    client["모바일 앱 · 관리자 웹"] --> dns["Cloudflare DNS"]
    dns --> alb["ALB · HTTPS 종료"]
    subgraph eb["Elastic Beanstalk · Docker on Amazon Linux 2023"]
        nginx["호스트 Nginx"] --> app["앱 컨테이너 · landy-apis 통합 JAR"]
        alloy["Grafana Alloy"]
    end
    alb --> nginx
    app --> db[("PostgreSQL + PostGIS")]
    app --> s3["S3 + KMS · 계약서와 집수리 사진"]
    client -.->|presigned PUT| s3
    app --> ext["외부 API · FCM 알림톡 OAuth 등"]
    alloy -->|지표와 GC 로그| grafana["Grafana Cloud"]
    nginx -.->|access 로그| cw["CloudWatch Logs"]
    app -.->|stdout 로그| cw
```

- 요청은 ALB → 호스트 Nginx → 앱 컨테이너(8080) 순서로 흐름. TLS는 ALB에서 끝나고 앱 포트는 호스트 밖으로 공개하지 않음.
- 한 JVM이 사용자 API·관리자 API·배치를 함께 실행.
- 배포는 GitHub Actions 수동 실행. CI가 검증·이미지 빌드·ECR push를 하고 EB는 그 이미지 digest를 롤링 배포.

## 실행 단위

| JAR | 진입점 | 용도 |
|---|---|---|
| `landy-apis` (통합) | `com.landy.apis.Application` | 사용자 API. 관리자·배치·contract-ocr를 `runtimeOnly`로 함께 조립. 로컬·dev·prod가 실행하는 유일한 JAR |
| `landy-admin` | `com.landy.admin.AdminApplication` | 관리자 API의 단독 실행. API 문서는 제공하지 않음 |
| `landy-batch` | `com.landy.batch.BatchApplication` | HTTP 서버 없이 배치 예약만 실행하는 단독 실행 |

admin·batch 단독 JAR는 독립 기동 테스트로 유지하지만 현재 배포하지 않음. 모듈 경계는 [ARCHITECTURE.md](ARCHITECTURE.md)를 따름.

## 로컬 실행

JDK 25와 Docker Compose v2가 필요. 명령은 저장소 루트에서 실행.

```bash
cp -n .env.local.example deploy/local/.env.local   # Apple 5개 값(APPLE_*)을 채움
chmod 600 deploy/local/.env.local
mkdir -p local/firebase                             # 여기에 service-account.json을 둠
./gradlew :landy-apis:bootJar
docker compose --env-file deploy/local/.env.local -f deploy/local/docker-compose.app.yml up -d
curl http://localhost:8080/actuator/health/liveness
```

- Compose가 PostgreSQL(PostGIS, `127.0.0.1:5432`, DB·사용자·비밀번호 모두 `landy`)과 앱(`localhost:8080`)을 띄움. API 문서는 `http://localhost:8080/scalar`.
- 앱 컨테이너는 빌드한 JAR을 마운트해 실행. 코드를 바꾸면 `bootJar` 후 같은 명령에 `up -d --force-recreate app`을 실행.
- Compose가 `SPRING_FLYWAY_ENABLED=true`, DB 접속값, 시간대(`Asia/Seoul`), S3·callback secret의 로컬 placeholder를 채움. placeholder로는 실제 파일 업로드가 되지 않음.
- 정기 외부 발송(일일 알림·silent push·납부일 알림톡) 예약은 기본 꺼져 있음. 켜는 변수는 `.env.local.example`에 있음.
- 종료는 같은 파일 조합에 `down`을 씀. `down -v`는 DB 볼륨까지 지움.
- 상세 설정은 [deploy/local/README.md](../deploy/local/README.md)를 따름.

IDE나 `bootRun`으로 실행할 때는 DB만 Compose로 올림.

```bash
docker compose --env-file deploy/local/.env.local -f deploy/local/docker-compose.app.yml up -d postgres
./gradlew :landy-apis:bootRun
```

실행 환경에는 Compose `app.environment`와 같은 값을 넣음. 최소 `SPRING_PROFILES_ACTIVE=local`, `SPRING_FLYWAY_ENABLED=true`,
`DB_URL=jdbc:postgresql://localhost:5432/landy`, `DB_USERNAME`·`DB_PASSWORD`, `JWT_KEY`, `APPLE_*` 5개,
`FIREBASE_SERVICE_ACCOUNT_PATH=file:local/firebase/service-account.json`, `CONTRACT_OCR_CALLBACK_SECRET`(32자 이상)·`CONTRACT_OCR_S3_BUCKET`·`CONTRACT_OCR_S3_KMS_KEY_ID`가 필요.
쓰지 않는 선택 변수는 빈 문자열로 넣지 않음 — 빈 값이 기본값을 덮음.

### 빌드와 검증

```bash
./gradlew check                  # 전 모듈 테스트 + Spotless + ArchUnit
./gradlew build                  # check + 모듈 산출물
./gradlew :landy-apis:bootJar    # 실행 JAR만: landy-apis/build/libs/
git config core.hooksPath .hooks # 커밋 전 spotlessCheck 실행
```

PostgreSQL 테스트는 Testcontainers(PostGIS 이미지)를 쓰므로 Docker가 없으면 건너뜀. 배포 전에는 Docker가 켜진 상태로 `check`를 돌림.

## 설정과 프로파일

| 파일 | 소유하는 설정 |
|---|---|
| `modules/core/src/main/resources/landy-runtime.yml` | 공통 런타임: DB, Flyway 위치·잠금, JWT, OAuth, 외부 연동 키 바인딩, actuator probe. prod 문서에 actuator 노출 목록 |
| `modules/core/src/main/resources/application-{local,dev,prod}.yml` | 프로파일별 차이: Flyway 켜기, 로그 레벨, Sentry, 지표 히스토그램, forwarded header |
| `landy-admin/src/main/resources/landy-admin.yml` | 관리자·contract-ocr: Google Ads, 관리자 전용 경로 |
| `landy-batch/src/main/resources/landy-batch.yml` | 배치 스위치·페이지 크기·예약 동기화 주기, prod의 `batchactivity` 노출 |
| 각 실행 모듈 `application.yml` | 앱 이름과 위 파일 import만 |

`landy-apis`는 `landy-runtime.yml` → `landy-admin.yml` → `landy-batch.yml` 순서로 import하고 뒤 파일이 같은 키를 이김.
core 프로파일 파일은 모든 import보다 우선하므로 모듈 소유 키를 core 프로파일에 다시 쓰지 않음.

| 프로파일 | Flyway | 로그 | 특징 |
|---|---|---|---|
| `local` | 기본 off (Compose가 on) | `com.landy` DEBUG | Sentry off, 검증 실패 값 로깅, Slack 검수 알림 off |
| `dev` | on | DEBUG | Slack 검수 알림 off, 검증 실패 값 로깅 (테스트 데이터만 둔다는 전제) |
| `prod` | on | INFO | Prometheus 노출, Sentry는 error만, ALB 뒤 forwarded header 해석 |

세 프로파일 모두 `ddl-auto=validate`. 환경변수는 아래 분류만 기억하고 전체 목록은 `.env.local.example`·`.env.prod.example`을 봄.

| 분류 | 대표 변수 | 비고 |
|---|---|---|
| 실행·DB | `SPRING_PROFILES_ACTIVE`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | 필수 |
| 인증 | `JWT_KEY`, `APPLE_*`, `GOOGLE_CLIENT_IDS`, Firebase 키 | Firebase는 prod `FIREBASE_SERVICE_ACCOUNT_JSON`, 로컬은 파일 경로 |
| 파일 저장소 | `CONTRACT_OCR_S3_BUCKET`, `CONTRACT_OCR_S3_KMS_KEY_ID`, `MAINTENANCE_STORAGE_*` | 이름과 달리 계약서·집수리 공용. 기동 필수 |
| 계약서 접수 | `CONTRACT_OCR_ADMISSION_OPEN`, `CONTRACT_OCR_CALLBACK_SECRET` | callback secret은 통합 JAR 기동에 필수 |
| 메시지·운영 알림 | `SOLAPI_*`, `SLACK_*`, `ADMIN_WEB_URL` | prod는 Slack 검수 알림 기본 on이라 webhook 필수 |
| 선택 기능 | `NAVER_MAPS_*`, `MESSAGE_TRANSLATION_*`, `GOOGLE_ADS_*`, `REVENUECAT_*` | 비우면 해당 기능만 비활성 |
| 관측 | `SENTRY_DSN`, `POSTHOG_*`, `GRAFANA_CLOUD_*` | `GRAFANA_CLOUD_*`는 앱이 아니라 호스트 Alloy hook이 읽음 |
| 배치 스위치 | `NOTIFICATION_SCHEDULE_ENABLED`, `ALIMTALK_SCHEDULE_ENABLED` 등 | 예약 시각은 DB가 소유. [BATCH.md](BATCH.md) |

값을 넣는 곳은 환경마다 다름. prod는 EB 환경 속성과 secret 설정이며, prod 워크플로는 GitHub Secrets를 앱에 복사하지 않음.
dev는 워크플로가 GitHub Secrets·Variables(`DEV_*`·`GLOBAL_*`)를 컨테이너 환경변수로 넘김. 실제 `.env.*`와 Firebase 키는 Git에 올리지 않음.

## CI/CD

| 워크플로 | 트리거 | 하는 일 |
|---|---|---|
| `deploy.yml` · `deploy-dev` | 수동, `environment=dev`, 브랜치 선택 | self-hosted runner에서 `Dockerfile`로 소스를 빌드하고 기존 컨테이너를 180초 graceful stop한 뒤 교체. `/actuator/health`가 200·UP이어야 성공. 테스트는 돌리지 않음 |
| `deploy.yml` · `deploy-prod` | 수동, `environment=prod` | 아래 흐름. GitHub-hosted runner, `prod` Environment의 AWS 자격 증명 사용 |
| `slack-pr-notify.yml` | PR opened·reopened·ready_for_review | draft가 아닌 PR을 Slack에 알림 |

push·PR마다 테스트를 돌리는 워크플로는 없음. 검증은 로컬 `./gradlew check`, pre-commit의 `spotlessCheck`, prod 배포 job이 맡음.

```mermaid
flowchart LR
    gate["배치 발화 20분 전이면 중단"] --> target["EB 대상 검증"]
    target --> verify["check + bootJar"]
    verify --> image["Dockerfile.prod 이미지 ECR push"]
    image --> bundle["Dockerrun과 EB 설정 번들"]
    bundle --> wait["실행 중이거나 임박한 Job 대기"]
    wait --> roll["EB 롤링 배포"]
    roll --> check["수렴 확인과 liveness 200"]
```

- **대상 검증**: Docker on AL2023 플랫폼, `Ready` 상태, 인스턴스 CPU 아키텍처와 `image_platform` 입력(기본 arm64)이 맞는지 확인. 워크플로는 EB 환경이나 ECR 저장소를 만들지 않음.
- **이미지**: CI가 만든 bootJar를 레이어로 추출해 JRE 이미지에 복사(UID 10001). JAR에 Firebase 키·`.env`·인증서 파일이 있으면 실패. 태그는 `<커밋>-<run id>-<attempt>`, 번들에는 digest를 적음.
- **번들**: `Dockerrun.aws.json`·`.ebextensions/`·`.platform/`만 담음. EB 인스턴스는 이미지를 pull해 실행할 뿐 빌드하지 않음.
- **배치 보호**: 롤링 직전 `/actuator/batchactivity`로 실행 중 Job과 10분 내 발화를 확인하고 최대 12분 기다림. 급하면 `ignore_batch_window`로 두 확인을 모두 건너뜀.
- **롤링**: `RollingWithAdditionalBatch`, 인스턴스 1~2대, 배치 크기 1. ALB health check는 `/actuator/health/liveness`, 등록 해제 대기 60초, 앱 종료 대기는 180초.
- **롤백**: 자동 롤백 단계는 없음. 이전 application version을 다시 배포하면 같은 digest가 뜨지만, 스키마가 호환될 때만 씀. 아니면 수정 버전으로 앞으로 고침.
- 같은 환경의 배포는 concurrency로 한 번에 하나만 돎. 비밀값은 모두 GitHub Secrets·Variables나 EB 설정에 있고 저장소에는 이름만 있음.

## DB 마이그레이션 원칙

- 스키마의 단일 원본은 `modules/core/src/main/resources/db/migration/`의 Flyway SQL. 적용된 `V*.sql`은 고치지 않고 다음 번호를 추가.
- 각 실행 프로세스가 기동할 때 PostgreSQL 잠금 아래에서 미적용분을 적용하고, Hibernate는 `validate`로 엔티티와 스키마만 대조.
- **하위 호환으로 씀.** 롤링 배포 중에는 새 스키마 위에서 구버전 인스턴스가 계속 요청을 받음. 그래서 확장 → 배포 → 정리 순서를 지킴.
  - 확장: 새 컬럼은 nullable 또는 기본값과 함께, 새 테이블·CHECK 허용 값은 추가만 함.
  - 배포: 모든 인스턴스가 새 코드로 바뀐 것을 확인한 뒤에 새 enum 값을 쓰기 시작 — 구버전은 모르는 값을 읽지 못함.
  - 정리: 컬럼 삭제·NOT NULL·CHECK 강화는 다음 릴리스의 별도 마이그레이션으로 함.
- 저장 값 의미를 바꾸는 등 구버전과 공존할 수 없는 전환은 구버전 writer와 배치를 멈추고 드레인한 뒤 적용. 적용 뒤에는 구버전으로 롤백하지 않음.
- 운영 테이블 인덱스는 `CREATE INDEX CONCURRENTLY`로 만들고 같은 이름의 `.sql.conf`에 `executeInTransaction=false`를 둠. 중단되면 invalid 인덱스를 지우고 `flyway repair` 후 재기동.
- H2 기반 기본 테스트는 Flyway를 돌리지 않음. 마이그레이션은 Testcontainers PostgreSQL 테스트와 로컬 Compose로 확인.

## 모니터링과 보안

| 신호 | 수집 경로 | 저장·조회 |
|---|---|---|
| JVM·HTTP 지표 | Alloy가 60초마다 호스트 Nginx의 loopback `/actuator/prometheus`를 scrape | Grafana Cloud Prometheus |
| 호스트 메모리·프로세스 RSS | Alloy의 unix·process exporter, 허용 목록의 series만 전송 | Grafana Cloud Prometheus |
| GC 로그 | JVM이 `/app/gc/gc.log`에 기록, 호스트 마운트를 Alloy가 tail. Loki URL·사용자가 있을 때만 | Grafana Cloud Loki |
| 앱 stdout·Nginx·EB 로그 | EB CloudWatch 로그 스트리밍, 30일 보존 | CloudWatch Logs |
| 환경 health | EB enhanced health. 요청량이 적을 때 오탐을 내는 4xx 규칙은 끔 | CloudWatch 지표 |
| 오류·제품 이벤트 | Sentry SDK(error 이상), PostHog(기본 off) | 각 서비스 |

HTTP 지연은 명시 SLO 버킷(1ms~60s)으로 내보내 `histogram_quantile`로 p95·p99를 계산. Alloy 설치·설정은 `.platform/hooks/`가 맡고, `GRAFANA_CLOUD_PROMETHEUS_*`·`GRAFANA_CLOUD_API_TOKEN`이 없으면 배포가 실패.

서버 보호는 모두 `.platform/`에 있어 배포마다 다시 적용됨.

- **네트워크 경계**: 앱 8080은 호스트 밖으로 publish하지 않고, 호스트 Nginx는 ALB 보안 그룹에서 온 요청만 받는 것을 전제로 함. `/actuator/prometheus`는 loopback 외에는 404.
- **Nginx**: 클라이언트 IP(ALB가 붙인 `X-Forwarded-For`의 마지막 값)별로 초당 10건·burst 30건을 넘으면 429 `problem+json`과 `Retry-After`를 돌려줌.
  요청마다 Nginx가 `X-Request-Id`를 새로 만들어 클라이언트 값을 덮고, access 로그에는 query string을 남기지 않음.
- **스캐너 차단**: fail2ban이 `/.env`·`/.git`·WordPress·phpMyAdmin·CGI 같은 탐색 경로를 10분에 10회 요청한 IP를 1시간 차단.
  ALB 뒤라 iptables 대신 Nginx map으로 403을 돌려줌. 401 같은 정상 오류는 차단 근거로 쓰지 않음 — 모바일 사용자는 통신사 NAT로 IP를 공유.
- **API 문서 제한**: `/v3/api-docs`·`/scalar`는 Nginx `geo` 허용 목록의 IP에만 열고 나머지는 Spring에 닿기 전에 404를 줌. 목록은 `.platform/nginx/conf.d/02_landy_docs_access.conf`가 소유.
- **비밀값**: Firebase 키는 컨테이너 entrypoint가 환경변수에서 0600 임시 파일로 만듦. 이미지·번들·JAR에는 키를 넣지 않음.

## 자주 막히는 곳

| 증상 | 확인할 것 |
|---|---|
| `docker compose`가 `APPLE_CLIENT_ID is required`로 멈춤 | `--env-file deploy/local/.env.local`을 줬는지, Apple 5개 값을 채웠는지 |
| 로컬 앱이 Firebase 초기화나 볼륨 마운트에서 실패 | `local/firebase/service-account.json`이 있는지. Compose는 없는 호스트 경로를 만들지 않음 |
| `실행 JAR이 여러 개입니다` | `landy-apis/build/libs`에 남은 이전 버전 JAR을 지움 (`*-plain.jar`는 무시됨) |
| IDE 실행 시 빈 DB에서 스키마 검증 실패 | `local` 프로파일은 Flyway가 꺼져 있음. `SPRING_FLYWAY_ENABLED=true`를 줌 |
| EB 배포 후 앱이 뜨지 않음 | EB 이벤트, `/var/log/eb-engine.log`·`eb-hooks.log`, `eb-docker.service` journal. prod는 Firebase JSON이 없으면 entrypoint가, Grafana 설정이 없으면 Alloy hook이 실패 |
