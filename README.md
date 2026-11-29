# Landy Backend
- 임대인이 건물·임대차 계약·임대료 수납·지출을 한곳에서 관리하는 임대관리 서비스 랜디의 백엔드입니다.
- 사용자 앱 API, 관리자 API, 정기 배치를 제공합니다.

## 서비스 소개

| 영역 | 하는 일 |
|---|---|
| 임대 현황 | 건물·호실과 주거·상가·주차 계약을 등록하고, 회차별 청구와 납부 상태를 보여줍니다. |
| 수납과 수익 | 앱이 은행 알림에서 찾은 입금을 검증해 납부로 기록하고, 수동 입금·정기 지출·임대 수익을 집계합니다. |
| 운영 지원 | 납부일·연체·계약 만료 알림, 세입자 알림톡·문자, 계약서 업로드와 관리자 검수, 집수리 견적 비교를 처리합니다. |

## 내 역할

백엔드 2명, 모바일 1명 팀에서 백엔드 개발을 맡았습니다(2026년 6월~).

**인증·회원**
- 카카오·구글·Apple 소셜 로그인과 JWT 발급·재발급·로그아웃 구현. Apple은 identity token 검증, credential 암호화 저장, 탈퇴 시 토큰 철회까지 처리
- 프로젝트 초기 설정, ERD 기반 엔티티, User 도메인, 앱 업데이트 정책 API 구현

**알림·비동기**
- 알림 outbox 설계. 업무 결과·알림함·발송 요청을 한 트랜잭션에 저장하고, 발송 선점·FCM 호출·결과 반영을 분리해 업무를 다시 실행하지 않고 미처리 발송을 복구. 완료 이력 99%인 2만 건에서 부분 인덱스로 Seq Scan·Sort 없이 조회
- 알림함 조회·읽음 API, 은행 자동 납부 확인 푸시, 은행 알림 원문 수집 API, 단체 문자 템플릿·발송 이력 API 구현

**임대·업무 기능**
- 집수리 업체 지도 조회 구현. 클러스터 조회 SQL을 EXPLAIN ANALYZE로 분석하고 좌표 생성 컬럼과 집계 쿼리 재작성으로 운영 응답을 232ms에서 38ms로 개선. 개별 핀 조회는 PostGIS GiST 인덱스 사용
- 주차 계약·납부·알림 추가. 기존 임대 API 계약을 테스트로 먼저 고정한 뒤 청구 계산을 공통 엔진으로 추출
- 건물 도메인 초기 구현, 계약서 PDF 다운로드, 수익·청구 달력 조회, 관리자 가입자 통계 API
- 관리자 API의 ADMIN 역할 인가, 전화번호·토큰 마스킹, soft delete, 납부 기록 읽기 전용 처리

**배포·운영**
- GitHub Actions 배포 파이프라인과 운영 Elastic Beanstalk 롤링 배포(`RollingWithAdditionalBatch`) 구성
- 관측 환경 구축. Flyway·Sentry 도입, p95·p99·Tomcat 스레드 지표 추가, Grafana Alloy로 Grafana Cloud 연동. CloudWatch 로그를 Firehose로 S3에 보관하고 Athena로 세션·D1/D7/D30 재방문 분석
- 운영 메모리 경고를 JFR 할당 기록으로 조사해 지표 응답 생성이 Old 영역을 채우는 원인을 찾고, HTTP 히스토그램을 명시 SLO 버킷으로 변경

## 아키텍처

![Landy 백엔드 아키텍처](docs/images/architecture.svg)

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
