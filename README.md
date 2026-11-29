# Landy Backend
- 임대인이 건물·임대차 계약·임대료 수납·지출을 한곳에서 관리하는 임대관리 서비스 랜디의 백엔드입니다.
- 사용자 앱 API, 관리자 API, 정기 배치를 제공합니다.

## 서비스 소개

| 영역 | 하는 일 |
|---|---|
| 임대 현황 | 건물·호실과 주거·상가·주차 계약을 등록하고, 회차별 청구와 납부 상태를 보여줍니다. |
| 수납과 수익 | 앱이 은행 알림에서 찾은 입금을 검증해 납부로 기록하고, 수동 입금·정기 지출·임대 수익을 집계합니다. |
| 운영 지원 | 납부일·연체·계약 만료 알림, 세입자 알림톡·문자, 계약서 업로드와 관리자 검수, 집수리 견적 비교를 처리합니다. |

## 모듈 구성

```text
backend/
├── landy-apis/          # 사용자 API 진입점 · 통합 실행 JAR
├── landy-admin/         # 관리자 API 진입점 · 관리자 업무
├── landy-batch/         # Spring Batch 진입점 (HTTP 없음)
└── modules/
    ├── usecases/        # 공개 UseCase 인터페이스 · 입출력 값 · 오류 계약
    ├── core/            # 사용자 경로의 업무 구현 · 도메인 · 외부 연동 · Flyway
    ├── web/             # 공통 HTTP 인증 · 예외 응답 · 요청 로그
    └── contract-ocr/    # 관리자 계약서 검수 데이터
```

- **세 실행 모듈은 서로 호출하지 않습니다.** API·관리자·배치는 DB로만 연결되어 따로 띄울 수 있습니다. 지금은 배포를 단순하게 하려고 `landy-apis`가 관리자·배치를 포함한 JAR 하나로 묶습니다.
- **사용자 경로는 `landy-apis → usecases → core`입니다.** API는 공개 계약(`usecases`)만 컴파일 의존하고, 업무와 트랜잭션은 `core`가 맡습니다.
- **관리자는 `core`와 데이터 모델만 공유합니다.** 관리자 업무는 `landy-admin`·`contract-ocr`가 자기 코드로 구현합니다.
- **업무 코드는 `presentation → application → implementation → infra` 계층을 따릅니다.**

자세한 구조는 [ARCHITECTURE.md](docs/ARCHITECTURE.md)에 정리했습니다.

## 기술 선택과 구조의 이유

| 기술 | 이유 |
|---|---|
| Java 25 · Spring Boot 4.1 | 웹·JPA·배치 설정과 의존성 버전을 모듈마다 맞추는 부담을 자동 구성과 BOM으로 줄였습니다. |
| Spring Web MVC | 요청 처리가 JPA 변경과 동기 외부 호출로 이어지므로, 순차 흐름으로 구현하고 추적하기 쉬운 MVC를 선택했습니다. |
| PostgreSQL · PostGIS | 트랜잭션·잠금 제약을 DB에 맡기고, 집수리 업체 지도 조회에 공간 검색을 사용합니다. |
| Spring Data JPA | 반복되는 조회·저장 코드를 줄였습니다. 집계와 대량 변경은 쿼리를 직접 작성합니다. |
| Flyway | 환경마다 스키마 변경 순서가 어긋나거나 빠지지 않도록 SQL 마이그레이션 이력을 관리합니다. |
| Spring Batch · TaskScheduler | 일일 알림·정리 작업의 단계별 성공·실패를 DB에 남깁니다. 예약 시각은 DB에 두어 재배포 없이 바꿀 수 있습니다. |
| S3 presigned PUT | 파일은 API 서버를 거치지 않고 S3에 바로 올립니다. |
| Docker · Elastic Beanstalk | CI에서 만든 이미지 하나를 그대로 배포해 빌드 환경과 실행 환경을 분리했습니다. |
| Actuator · Micrometer · Sentry | 응답에 드러나지 않는 배치·비동기 실패와 지연을 지표와 오류 추적으로 파악합니다. |
| JUnit · Testcontainers | 제약·잠금·마이그레이션은 실제 PostgreSQL 컨테이너에서 검증합니다. |
| ArchUnit · Spotless | 모듈·계층 경계 위반과 코드 형식 차이를 빌드 단계에서 막습니다. |

## 문서

| 문서 | 내용 |
|---|---|
| [PRODUCT](docs/PRODUCT.md) | 대상 사용자·문제·핵심 기능·사용자 흐름 |
| [ARCHITECTURE](docs/ARCHITECTURE.md) | 모듈·의존 방향·계층·실행 단위·외부 연동 |
| [DOMAIN](docs/DOMAIN.md) | 도메인 모델과 핵심 업무 규칙 |
| [API](docs/API.md) | 공통 응답·오류 규약과 엔드포인트 목록 |
| [CONVENTIONS](docs/CONVENTIONS.md) | 코드·엔티티·로깅·테스트·Git 규칙 |
| [DEPLOY](docs/DEPLOY.md) | 로컬 실행·설정·배포 구조·모니터링 |
| [BATCH](docs/BATCH.md) | 배치 잡과 배치 코드 규칙 |
| [NOTIFICATIONS](docs/NOTIFICATIONS.md) | 알림 시나리오와 발송 파이프라인 |
| [CONTRACTS](docs/CONTRACTS.md) | 계약서 업로드·검수·PDF 생성 |
| [ACCOUNT_DELETION](docs/ACCOUNT_DELETION.md) | 회원 탈퇴와 데이터 보존 |

## 빠른 시작

```bash
./gradlew build                 # 전체 빌드
./gradlew check                 # 전체 테스트 · 정적 검증
./gradlew :landy-apis:bootJar   # 통합 실행 JAR → landy-apis/build/libs/
```

로컬 DB와 환경 변수 준비는 [deploy/local/README.md](deploy/local/README.md)에 정리했습니다.
