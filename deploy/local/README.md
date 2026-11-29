# 로컬 실행과 검증

이 구성은 현재 7개 모듈을 조립한 `landy-apis` 실행 JAR과 PostgreSQL을 실행한다. API·관리자·배치는 같은 JVM에
있다. 별도의 Redis나 로컬 S3 에뮬레이터는 없다.
아래 명령은 저장소 루트에서 실행한다. JDK 25와 Docker Compose v2가 필요하다.

## 설정 준비

처음 준비할 때만 루트의 [`.env.local.example`](../../.env.local.example)을 복사하고 실제 값을 채운다.
기존 파일이 있으면 필요한 항목만 추가한다.

```bash
cp -n .env.local.example deploy/local/.env.local
chmod 600 deploy/local/.env.local
mkdir -p local/firebase # 이 디렉터리를 기본 키 마운트 경로로 사용할 때
```

Compose는 아래 명령의 `--env-file`에 지정한 파일을 사용한다. 루트 `.env`는 사용하지 않는다.
`landy-apis`의 `application.yml`이 core의 `landy-runtime.yml`을 가져오고 `local` 프로파일을 적용한다.

### 기본 기동에 필수

기동에 필요한 설정과 직접 새 값을 채워야 하는 설정을 구분한다. 템플릿 기준으로 **Apple 다섯 값은 직접 입력**하고,
**유효한 Firebase 파일은 별도로 준비**한다.

| 변수 | 준비할 값 |
|---|---|
| `APPLE_CLIENT_ID`, `APPLE_TEAM_ID`, `APPLE_KEY_ID` | 개발용 Apple 앱·팀·키 식별자 |
| `APPLE_PRIVATE_KEY_BASE64` | Apple `.p8` 파일 전체의 한 줄 Base64 |
| `APPLE_TOKEN_ENCRYPTION_KEY` | 32바이트 AES 키의 Base64. 동일 DB의 저장 토큰을 읽으려면 기존 키 유지 |

Google 로그인만 사용해도 현재 Apple·Firebase 빈은 함께 초기화된다. 설정이 비어 있지 않은 것과 유효한 키인 것은
다르며, 키 형식은 앱 초기화에서 검증한다. Firebase의 기본 호스트 경로는 `local/firebase/service-account.json`이다.
Compose는 호스트 디렉터리를 `/app/firebase`에 읽기 전용으로 마운트하고 앱에는
`file:/app/firebase/service-account.json`을 지정한다. 다른 호스트 디렉터리는 아래 선택 설정으로 지정하며 파일명은
`service-account.json`으로 둔다. 이 경로는 `run-app.sh`로 JAR을 직접 실행하는 로컬 Compose 기준이며,
JSON 환경값으로 키 파일을 만드는 운영 이미지의 `/tmp/landy` 경로와 다르다. 키는 `src/main/resources`나 실행 JAR에 넣지 않는다.

### 기능을 사용할 때 필수

| 사용 조건 | 필요한 변수 |
|---|---|
| 계약서·집수리 파일 업로드·조회·삭제 | `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `CONTRACT_OCR_S3_BUCKET`, `CONTRACT_OCR_S3_KMS_KEY_ID` |
| 임시 AWS credential 사용 | 위 값과 함께 `AWS_SESSION_TOKEN` |
| 건물 저장 후 비동기 좌표 조회 | `NAVER_MAPS_API_KEY`, `NAVER_MAPS_API_SECRET` |
| Google 로그인 | 개발 앱의 token audience와 일치하는 `GOOGLE_CLIENT_IDS` |
| 세입자 메시지 번역 | `MESSAGE_TRANSLATION_OPENROUTER_API_KEY`. 기본 모델과 local 프로파일의 임시 분석 서명키를 사용 |
| SMS·알림톡 발송 | `SOLAPI_API_KEY`, `SOLAPI_API_SECRET`. SMS 인증에는 `SOLAPI_SENDER`도 필요 |
| `SLACK_CONTRACT_ENABLED=true` | `SLACK_CONTRACT_WEBHOOK_URL`. 누락하면 앱 기동 실패 |
| `POSTHOG_ENABLED=true` | 개발용 PostHog 프로젝트의 `POSTHOG_API_KEY`. 누락하면 앱 기동 실패 |

`CONTRACT_OCR_S3_BUCKET`·`CONTRACT_OCR_S3_KMS_KEY_ID`는 계약서·집수리의 공통 저장소 설정이다.

파일 연동을 사용하지 않으면 기본 Compose가 AWS·S3/KMS·callback secret의 로컬 초기화 값을 제공한다.
이 값으로 실제 파일 처리가 가능하다는 뜻은 아니며 로컬 S3도 생성하지 않는다. 실제 연동에는 개발용 리소스를 사용한다.

### 기본값을 바꿀 때만 설정

| 변수 | 생략·빈값일 때와 역할 |
|---|---|
| `FIREBASE_SERVICE_ACCOUNT_DIRECTORY` | 기본 `local/firebase`. 다른 호스트 디렉터리를 쓰면 절대 경로 지정. 해당 디렉터리에 `service-account.json` 준비 |
| `JWT_KEY` | 로컬 전용 서명 키 사용. 필요할 때 유효한 HMAC 키로 변경 |
| `SLACK_CONTRACT_ENABLED` | 기본 `false`. 검수 Slack 활성화 |
| `ADMIN_WEB_URL` | 기본 빈값. Slack에 관리자 링크를 넣을 때 지정 |
| `POSTHOG_ENABLED`, `POSTHOG_HOST` | 기본 `false`, `https://us.i.posthog.com`. 수집 활성화와 프로젝트 region 설정 |
| `NOTIFICATION_SCHEDULE_ENABLED`, `FCM_SILENT_WAKEUP_ENABLED`, `ALIMTALK_SCHEDULE_ENABLED` | 각각 기본 `false`. 정기 외부 발송 허용. silent wakeup 예약은 notification 스위치도 `true`여야 함 |
| `JWT_REFRESH_CLEANUP_ENABLED` | 기본 `true`. 만료 토큰 이력 정리 허용 |
| `PHONE_VERIFICATION_REVIEW_PHONE`, `PHONE_VERIFICATION_REVIEW_CODE` | 기본 `010-0000-0000`, 빈 코드. 허용된 예약 번호에 6자리 코드를 설정하면 해당 번호의 SMS만 생략 |

신규 사용자의 전화번호 인증·온보딩은 유지하며 검토 코드로 일반 번호의 인증을 우회하지 않는다.
DB 접속값·프로파일·Flyway·시간대·AWS region은 Compose가 제공한다.
템플릿에 없는 앱 설정을 환경 파일에 추가하는 것만으로는 컨테이너에 전달되지 않는다.

실제 `.env.*`와 Firebase 키는 Git에 올리지 않는다. `docker compose config`의 일반 출력에는 비밀값이
포함될 수 있으므로 구성 확인에는 값을 출력하지 않는 `config --quiet`를 사용한다.

## 검증과 빌드

```bash
./gradlew check          # 전체 테스트와 정적 검증
./gradlew build          # 검증과 모듈 산출물 생성
./gradlew :landy-apis:bootJar   # 실행 JAR만 생성: landy-apis/build/libs/
```

실행 스크립트는 `landy-apis/build/libs`에서 `*-plain.jar`를 제외한 JAR이 정확히 하나일 때만 실행한다.
이전 버전 JAR이 함께 남아 있으면 확인 후 오래된 산출물만 정리한다. 소스 변경은 JAR을 다시 빌드하고
컨테이너를 다시 생성해야 반영된다. 환경변수 변경 역시 컨테이너 재생성이 필요하다.

## 기본 backend

DB 이미지는 PostgreSQL 18.6 / PostGIS 3.6.4의 공식 amd64 이미지로 고정되어 있다.
Apple Silicon에서는 Docker의 amd64 에뮬레이션이 필요하다. 기존 `postgres:18.4-alpine` 볼륨을
사용 중이면 아래 실행 전에 백업하고 데이터 경로·아키텍처 호환성을 확인한다. 다른 아키텍처의 기존 볼륨은 새 볼륨에 논리 복원한다.

```bash
docker compose --env-file deploy/local/.env.local \
  -f deploy/local/docker-compose.app.yml config --quiet
docker compose --env-file deploy/local/.env.local \
  -f deploy/local/docker-compose.app.yml up -d
```

앱은 `http://localhost:8080`, PostgreSQL은 `localhost:5432`에서 접근한다. 모바일 기기 접속을 위해
8080은 호스트 인터페이스에 노출한다. PostgreSQL은 `127.0.0.1`에만 노출한다. 로컬 DB는 `landy` 데이터베이스·사용자·비밀번호를 사용한다.
JVM과 PostgreSQL 시간대는 `Asia/Seoul`이다. 종료 시 앱에 최대 180초의 graceful shutdown 시간을 준다.

Compose는 `local` 프로파일의 기본값과 달리 `SPRING_FLYWAY_ENABLED=true`를 지정한다.
`modules/core/src/main/resources/db/migration`의 현재 마이그레이션을 새 DB와 기존 로컬 DB에 적용하고 JPA가 검증한다.
이미지의 확장 자동 초기화는 빈 tmpfs로 막으며, 지도 조회에 필요한 `postgis` 확장은 V84가 생성한다.
Flyway history가 없는 임의 스키마나 충돌하는 변경은 자동으로 보정하지 않는다. 실패하면 원인을 확인하고
[배포 문서](../../docs/DEPLOY.md)의 마이그레이션 원칙을 따른다.

Compose 프로젝트 기본값은 `landy-local`이다. PostgreSQL은 `landy-local_landy-local-postgres-data` 볼륨을
`/var/lib/postgresql`에 마운트하며, 이미지 전환 시 위의 호환성 확인을 마친 뒤 같은 프로젝트명으로 실행하면 이 볼륨을 다시 사용한다.
이전 기본값 `app-local`의 DB 볼륨은 자동으로 재사용하지 않으므로, 새 볼륨에서는 현재 Flyway SQL로 빈 DB를 준비한다.
`-p`나 `COMPOSE_PROJECT_NAME`을 지정하면 그 값이 프로젝트 기본값보다 우선한다.
[Compose 프로젝트명 규칙](https://docs.docker.com/compose/how-tos/project-name/)

### 배치와 외부 효과

`@Scheduled`는 사용하지 않지만 `landy-batch`의 `TaskScheduler` 예약은 동작한다.
템플릿의 `*_SCHEDULE_ENABLED`는 이 배치 예약을 등록할지 결정하는 설정이며, 제거된 `@Scheduled`의 잔재가 아니다.
예약 시각은 `batch_schedules`에서 읽고 기본 1분 간격으로 동기화한다. 관리자 변경은 DB에 저장하고 다음 동기화 주기에 반영한다.
관리자는 배치 실행 빈을 직접 호출하지 않으므로 같은 JVM에서도 기본 최대 약 1분의 반영 지연이 있다.
`spring.batch.job.enabled=false`는 기동 시 Job 자동 실행만 끄며 이 예약을 끄지 않는다.

기본 구성은 일일 알림·silent wakeup·예약 알림톡을 비활성화한다. 토큰 이력 정리·발송 감사와
하루 한 번의 집수리 만료·사진 정리는 DB 스케줄이 활성화돼 있으면 계속 예약된다. 작업별 시각·활성 여부는
관리자 배치 API로 관리한다. 전체 예약과 복구 규칙은 [배치 문서](../../docs/BATCH.md)를 따른다.
정기 발송 스위치는 계약서 결과·납부 확인 등의 즉시 이벤트 발송이나 관리자 수동 발송을 차단하지 않는다.
Slack·PostHog는 기본 비활성이다. 계약서 검수 Slack을 켜려면 webhook과 `SLACK_CONTRACT_ENABLED=true`,
필요하면 `ADMIN_WEB_URL`을 지정한다.

## 세입자 메시지 번역 확인

서버·모바일이 없어도 JDK 25와 Gradle로 합성 예문을 확인할 수 있다. 저장소 루트에서 다음 테스트를 실행하면 로컬 가짜 공급자로 원문 전체의 한국어 번역과 핵심 요약, 수정한 답안 변환, 토큰·계정 범위, OpenRouter 요청 형식과 오류 처리를 확인한다.

```bash
./gradlew :core:test --tests '*MessageTranslationServiceTest' --tests '*OpenRouterTranslationClientTest'
```

실제 모델로는 베트남어 문의에 오후 5시로 고친 답장이 반영되는지, 영어와 중국어로 함께 쓴 문의에 실제 간체 중국어 답장이 생성되는지 확인한다. OpenRouter 전용 키 환경변수 `MESSAGE_TRANSLATION_OPENROUTER_API_KEY`를 설정한 뒤 아래 명령을 실행한다. 합성 문의 두 건을 각각 분석하고 답장을 변환하므로 총 네 번의 유료 호출이 발생한다. 이 테스트는 DB·Apple·Firebase·별도 분석 서명 키가 필요하지 않다.

```bash
RUN_LIVE_MESSAGE_TRANSLATION=true ./gradlew :core:test \
  --tests '*MessageTranslationOpenRouterLiveTest' --rerun-tasks
```

다국어 판별만 평가하려면 같은 `MESSAGE_TRANSLATION_OPENROUTER_API_KEY`를 설정하고 아래 명령을 실행한다. 단일 언어와 중국어 간체·번체, 영·중/한·베/한·중/한·영 혼합 문의의 답장 언어, 영문 제품명이 들어간 문의, 상표와 숫자만 적힌 입력을 확인한다. 전체 표본을 평가하면 합성 메시지 14건에 대해 유료 분석을 호출한다.

```bash
RUN_LIVE_TRANSLATION_LANGUAGE_EVAL=true ./gradlew :core:test \
  --tests '*MessageTranslationLanguageDetectionLiveTest' --rerun
```

모바일까지 확인할 때는 이 문서의 **기본 backend** 구성을 사용한다. 기존 `deploy/local/.env.local`에 `MESSAGE_TRANSLATION_OPENROUTER_API_KEY`만 추가한다. `./gradlew :landy-apis:bootJar`로 JAR을 만들고 기본 Compose를 다시 올린다. 로컬 API에 로그인한 앱의 **더보기 → 전체 기능 → 세입자 메시지 번역**에서 **예문 넣기**를 누른 뒤 **해석하기**를 누른다. 직접 입력하려면 아래처럼 합성 문장을 붙여넣을 수 있다.

> Ngày mai lúc 3 giờ chiều, anh/chị có thể đến kiểm tra nồi hơi được không ạ?

단순 번역에는 세입자가 오후 3시에 보일러 점검을 부탁하는 문장이, 핵심 요약에는 세입자의 요청이 보이는지 확인한다. 이어서 한글 초안을 **“내일 오후 5시에 방문할 수 있습니다. 괜찮으실까요?”**로 고쳐 변환한다. 복사한 베트남어 문장이 오후 5시를 제안하는지 확인한다. 로컬 기본 모델은 `openai/gpt-4.1-mini`이고 필요하면 `MESSAGE_TRANSLATION_OPENROUTER_MODEL`로 바꾼다. local의 분석 토큰은 서버 재시작 시 만료된다. dev·prod에서는 서명 키를 환경 변수로 고정한다([DOMAIN.md](../../docs/DOMAIN.md)).

## 확인·종료

```bash
curl http://localhost:8080/actuator/health/liveness
```

종료는 실행할 때와 같은 env 파일·Compose 파일 조합에 `down`을 사용한다. `down`은 기본적으로
PostgreSQL 볼륨을 삭제하지 않는다. `down -v`는 데이터를 삭제한다. `--remove-orphans`는 Redis만 지우는
옵션이 아니므로 기본 실행 명령에 넣지 않는다.
