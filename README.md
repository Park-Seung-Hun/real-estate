# real-estate

아파트 임장 기록과 실거래 알림을 한곳에서 다루는 개인용 서비스입니다.

## 지금 상태

- 1단계 기능을 모두 구현해 개발 브랜치 `develop/v1`에 머지했습니다. 아직 출시하지 않았습니다. 출시(`main` 머지와 `v1.0.0` 태그) 전에 실제 구글 계정, 지도 인증키, 메일 서버, 휴대폰으로 하는 확인이 남아 있습니다.
- [백로그](docs/backlog.md)의 001부터 010까지가 1단계 기능이고, 011은 010까지 만든 서비스의 성능과 여러 대 실행을 측정해 개선한 작업입니다. 측정한 값과 수정하지 않은 항목은 [결정 기록 0019](docs/adr/0019-performance-baseline.md)와 [개선 후보](docs/improvement-candidates.md)에 있습니다.
- 기능은 SpecKit으로 구현하고, 기능마다 명세와 계획과 확인 방법(quickstart)을 `specs/`에 남깁니다.

## 로컬에서 실행하기

JDK 25, Node 24 이상, 실행 중인 Docker, 구글 OAuth 클라이언트가 필요합니다. 구글 클라이언트의 리디렉션 주소는 `http://localhost:8080/login/oauth2/code/google`이고, 로그인할 계정을 테스트 사용자에 추가합니다.

1. 코드가 있는 브랜치를 복제합니다. 출시 전이라 기본 브랜치 `main`에는 아직 코드가 없습니다.

   ```bash
   git clone -b develop/v1 https://github.com/Park-Seung-Hun/real-estate.git
   cd real-estate
   ```

2. 데이터베이스와 파일 저장소를 띄우고 버킷과 키를 만듭니다. 스크립트가 버킷의 키 네 줄을 출력합니다.

   ```bash
   docker compose up -d postgres garage
   scripts/garage-init.sh
   ```

3. `.env.example`을 `.env`로 복사하고 아래 값을 바꿉니다. `.env`는 저장소에 올라가지 않습니다.

   | 항목 | 넣을 값 |
   |---|---|
   | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | 구글 클라우드 콘솔의 값 |
   | `ESTATE_COLUMN_KEYS`, `ESTATE_COLUMN_KEY_ACTIVE` | `1:` 뒤에 `openssl rand -base64 32`의 출력을 붙인 값, `1` |
   | `ESTATE_LOGIN_COOKIE_KEY` | `openssl rand -base64 32`를 한 번 더 실행한 출력 |
   | `ESTATE_PHOTO_S3_ACCESS_KEY`, `ESTATE_PHOTO_S3_SECRET_KEY` | 2번에서 출력된 값 |

4. 앱을 실행하고 Chrome에서 `http://localhost:8080`을 엽니다. 화면은 휴대폰 너비에 맞춰 만들었습니다.

   ```bash
   ./gradlew bootRun --args='--spring.profiles.active=local'
   ```

여기까지 하면 로그인과 가족 공유가 됩니다. 매물, 임장 기록, 사진, 호가 비교는 수집한 단지가 있어야 하므로 실거래 수집을 먼저 설정합니다. 지도와 알림 메일은 설정하지 않아도 나머지를 사용할 수 있습니다.

| 기능 | 필요한 설정 | 없을 때 | 자세한 방법 |
|---|---|---|---|
| 실거래 수집 | `DATA_GO_KR_SERVICE_KEY`, `ESTATE_COLLECTOR_REGIONS`, `ESTATE_RAW_S3_ACCESS_KEY`, `ESTATE_RAW_S3_SECRET_KEY` | 고를 단지가 없어 매물 등록과 그 뒤의 기능을 사용할 수 없음 | [003 quickstart](specs/003-trade-collection/quickstart.md) |
| 지도 | `VWORLD_GEOCODER_KEY`, `VWORLD_MAP_KEY`, 키의 서비스 유형이 웹사이트이면 `VWORLD_DOMAIN` | 지도 자리에 안내가 보임 | [005 quickstart](specs/005-map-location/quickstart.md) |
| 알림 메일 | `ESTATE_MAIL_HOST`, `ESTATE_MAIL_FROM`, `ESTATE_PUBLIC_ORIGIN`과 메일 계정 | 알림을 보내지 않음 | [009 quickstart](specs/009-trade-alerts/quickstart.md) |

- 수집은 `ESTATE_COLLECTOR_REGIONS`에 지역 코드를, 알림은 `ESTATE_MAIL_HOST`에 메일 서버를 넣으면 활성화됩니다. 활성화했는데 함께 필요한 값이 비어 있으면 앱이 시작하지 않고 어느 설정이 잘못됐는지 알립니다. `.env.example`의 예시 값(`your-...`)은 빈 값이 아니어서 앱은 시작하고 수집만 실패하므로, 수집에 필요한 네 값을 모두 바꿉니다.
- 수집은 매일 09:00(한국 시간)에 시작하고, 처음에는 5년치를 수집합니다. 바로 확인하려면 `ESTATE_COLLECTOR_CRON`을 가까운 시각으로 바꾸고 앱을 다시 실행합니다. 확인한 뒤에는 원래 값으로 되돌립니다.

테스트는 아래 명령으로 실행합니다. 데이터베이스가 필요한 서버 테스트는 Docker로 띄운 실제 PostgreSQL에서 실행합니다.

```bash
./gradlew test
cd web && npm test
```

구글 계정 없이 가짜 로그인으로 화면을 확인하는 방법은 [009 quickstart](specs/009-trade-alerts/quickstart.md#가짜-로그인으로-확인하기)에 있습니다. 서버를 여러 대로 실행할 때의 조건은 [C4 컨테이너](docs/architecture/c4-container.md#여러-대로-실행할-때의-조건)에 있습니다.

## 왜 만드나

- 임장 기록과 그 단지의 실거래 정보가 서로 다른 곳에 있어서, 기록을 다시 볼 때마다 시세를 따로 찾아봐야 합니다.
- 임장한 단지에 새 거래가 신고되거나 기존 거래가 해제되어도 직접 찾아보기 전에는 알 수 없습니다.

## 하려는 것

단계는 만들어 가는 순서입니다. 상세 범위는 [PRD 기능 범위](docs/prd.md#기능-범위)에 있습니다.

| 단계 | 기능 |
|---|---|
| 1 | 로그인과 가족 공유, 매물 등록과 방문 일정, 호가 직접 입력과 이력, 임장 기록(체크리스트, 사진, 메모, 점수), 실거래 수집과 추이, 호가와 실거래 비교, 거래 알림(메일) |
| 2 | 단지 기본 정보, 매물 비교, 계약 추정 표시, 청약 알림, 자금 계산, 운영 관측 |
| 3 | 거래 변경 이벤트 분리, collector와 알림 발송기 분리, 무중단 배포, 작업 중복 실행 방지와 호출 제한 |
| 4 | 서울 전체 실거래, 조회 성능 |

## 문서

- [설계 문서 지도](docs/README.md): PRD, C4 다이어그램, 데이터 모델, 핵심 흐름, API 공통 규칙, 화면 와이어프레임, 결정 기록의 목록과 용어 표
- [PRD](docs/prd.md): 누구를 위해 무엇을 어디까지 하는지
- [백로그](docs/backlog.md): 1단계 기능 목록과 구현 순서
- [결정 기록 목록](docs/adr/README.md)
- [constitution](.specify/memory/constitution.md): 구현할 때 지키는 원칙

## 주요 결정

| 결정 | 내용 | 결정 기록 |
|---|---|---|
| 공식 API만 사용 | 실거래, 청약, 단지 정보는 기관이 공개하는 공식 API에서만 수집합니다. 호가와 KB 시세는 사용자가 직접 입력합니다 | [0001](docs/adr/0001-official-api-only.md) |
| 단계별 기술 도입 | Kafka, Redis, Kubernetes는 해당 단계를 시작할 때 도입 조건을 측정하고, 조건을 만족한 기술만 도입합니다 | [0004](docs/adr/0004-staged-adoption.md) |
| 모듈러 모놀리스 | 1단계와 2단계는 API 서버, collector, 알림 발송기를 한 애플리케이션(Java, Spring Boot) 안의 모듈로 실행합니다. 3단계부터 collector와 알림 발송기를 따로 실행합니다 | [0005](docs/adr/0005-modular-monolith.md) |
| 거래 구분과 변경 이력 | 거래 고유 번호가 없는 실거래를 여섯 항목 조합으로 구분합니다. 거래마다 최신 상태 한 행을 두고, 새 거래와 해제, 정정, 등기로 바뀐 것을 이력으로 남깁니다 | [0006](docs/adr/0006-transaction-identity.md), [0007](docs/adr/0007-change-history.md) |
| 재수집 기간 | 신고와 해제가 늦게 들어오므로 매일 이번 달을 포함한 최근 6개월을 다시 수집합니다 | [0009](docs/adr/0009-refetch-window.md) |
| 로그인과 세션 | 구글 OIDC로 로그인합니다. 브라우저에 JWT를 발급하지 않고 서버가 저장하는 세션을 사용하며, 민감한 동작 앞에서는 구글 인증을 한 번 더 거칩니다 | [0010](docs/adr/0010-login-method.md), [0013](docs/adr/0013-session.md) |
| 개인정보 저장 | 로그인 이메일, 매물 주소, 동과 호를 애플리케이션 계층에서 AES-GCM으로 암호화해 저장합니다 | [0012](docs/adr/0012-personal-data-storage.md) |
| 기반 스택 | Java 25, Spring Boot 4.1, Gradle, Flyway를 사용합니다. 데이터는 Spring Data JPA를 기본으로 접근하고, 잠금과 대량 반영과 집계는 SQL을 직접 씁니다 | [0016](docs/adr/0016-base-stack.md) |

## 데이터 원칙

- 기관이 공개하는 공식 API만 사용합니다. 부동산 앱 화면을 자동으로 수집하지 않습니다.
- 실제 임장 기록, 주소, 사진, 인증키는 저장소에 올리지 않습니다. 예시와 테스트는 가짜 데이터로 만듭니다.
