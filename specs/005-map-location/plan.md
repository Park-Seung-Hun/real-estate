# Implementation Plan: 005 지도와 위치

**Branch**: `005-map-location` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/005-map-location/spec.md`

## Summary

가구 구성원이 매물 상세와 매물 등록 화면(수정 모드 포함)에서 매물 주소의 위치를 지도로 보는 기능입니다. API 서버가 주소를 브이월드 지오코더로 좌표로 변환하고, 웹 화면이 그 좌표로 브이월드의 정적 지도 이미지 한 장을 직접 불러옵니다. 저장된 매물 주소와 입력한 주소의 위치를 반환하는 경로 둘, 지오코더 어댑터, 사용자별 하루 상한(메모리), 두 화면이 함께 사용하는 지도 컴포넌트 하나를 추가하고, CSP의 이미지 출처에 브이월드 주소를 추가합니다. 테이블과 의존성은 추가하지 않습니다. 못 찾음, 상한 초과, 지도 서비스 오류는 지도 자리의 안내로만 나타나고 매물 저장을 막지 않습니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 004와 같습니다

**Primary Dependencies**: 004와 같습니다(Spring Boot 4.1.2, Spring Security, Spring Data JPA, React, React Router, Vite). 새 의존성은 없습니다. 지오코더 호출은 003과 같이 JDK `HttpClient`와 `RestClient`를 사용합니다

**Storage**: PostgreSQL 18의 `listing`, `interest_complex`를 읽기만 합니다. 새 테이블과 마이그레이션은 없습니다. 하루 상한은 API 서버 메모리에 둡니다([data-model.md](data-model.md))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식(JUnit 5, MockMvc, Testcontainers PostgreSQL 18, `MutableClock`, Vitest, Testing Library, Playwright)에 가짜 지오코더(JDK `HttpServer`)를 추가합니다. e2e의 가짜 지오코더는 node 내장 `http`이고 지도 이미지 요청은 Playwright가 가로챕니다

**Target Platform**: 004와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 위치 요청은 연결 2초와 읽기 3초로 호출마다 제한하고, 최대 두 번 호출해 10초를 넘지 않습니다. 매물 조회와 저장은 위치 응답을 기다리지 않습니다

**Constraints**: 좌표와 찾은 주소를 저장하지 않음(FR-007), 사용자마다 하루 상한(FR-008), 다른 가구 매물은 없는 매물과 같은 404(FR-012), 주소와 키가 로그와 오류에 없음(FR-013), 위치 요청이 저장을 막지 않음(FR-006), 외부 서버 없이 모든 자동 테스트를 실행, 휴대폰 폭에서 가로 스크롤 없음(FR-015), 지도 자리의 높이가 늘 같음(FR-016)

**Scale/Scope**: API 2개 추가, 화면 추가 없음, 화면 둘(매물 상세, 매물 등록과 수정)에 지도 추가

## 설정

| 설정 | 환경 변수 | 기본값 |
|---|---|---|
| `estate.geocoder.base-url` | | `https://api.vworld.kr/req/address` |
| `estate.geocoder.key` | `VWORLD_GEOCODER_KEY` | 없음(비면 지도 대신 안내) |
| `estate.geocoder.map-key` | `VWORLD_MAP_KEY` | 없음(비면 지도 대신 안내) |
| `estate.geocoder.domain` | `VWORLD_DOMAIN` | 없음(인증키를 발급할 때 등록한 서비스 주소. 비면 `domain`을 보내지 않음) |
| `estate.geocoder.daily-limit-per-user` | `ESTATE_GEOCODER_DAILY_LIMIT` | 100(위치 요청 수) |
| `estate.geocoder.connect-timeout` | | 2초 |
| `estate.geocoder.read-timeout` | | 3초 |

검사 규칙과 상한 100의 근거는 [research R2](research.md#r2-인증키-둘과-설정)에 있습니다.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 브이월드의 공식 지오코더와 정적 지도 API만 호출합니다. 지오코더 결과는 안내 페이지의 조건대로 저장하지 않습니다. 정적 지도 API의 이용 조건은 2026-12-25에 공공데이터포털 등록 정보에서 확인했습니다. 지도 아래에 출처를 표시합니다 | 통과 |
| II. 자체 화면 입력 | 주소는 004의 입력란에서 받습니다. 지도가 추가된 화면 셋을 Playwright로 360px에서 가로 스크롤 없이 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 주소("예시동 123-4", "예시로 12", "가상시 가상구")와 가짜 키만 사용합니다. `.env.example`에는 환경 변수 이름과 빈 값, 상한 기본값만 추가합니다. 실제 키 확인 결과를 문서에 적을 때 주소, 좌표, 찾은 주소, 지역 이름을 적지 않습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 변환하는 곳, 저장 금지, 상한을 메모리에 둠, 로그 규칙, 못 찾음 문구는 결정 기록 0015와 핵심 흐름 그대로입니다. 계약은 API 공통 규칙을 따릅니다. data-model.md는 설계 문서의 데이터 모델을 참조하고 읽는 테이블 둘만 적습니다. 설계 문서와 다르거나 설계 문서가 비워 둔 것(키 둘, 등록한 서비스 주소, 찾은 주소, 도로명 두 번째 호출, 문구 둘, 상한 값, 키 확인 시점)은 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것)에 모았고, 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 여섯 묶음([research R9](research.md#r9-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 데이터베이스가 걸린 테스트는 실제 PostgreSQL입니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 지도 라이브러리, 지도 서비스를 바꾸는 인터페이스, JSONP 대체 방식, 상한 저장소를 바꾸는 자리를 만들지 않습니다. 새 클래스는 지오코더 어댑터(C4 컴포넌트의 컴포넌트), 상한, 서비스, 컨트롤러, 설정뿐입니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, React(결정 기록 0016, 0017)를 그대로 사용하고 Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로 둘과 표기 넷은 research R3의 표와 같고, data-model은 테이블을 추가하지 않습니다. quickstart와 계약 예시에는 실제 데이터가 없습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/005-map-location/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 설계 문서와 달라진 것
├── data-model.md        # 테이블 없음, 메모리에 두는 값, 응답 값
├── quickstart.md        # 화면 확인 순서(키가 있을 때, 없을 때, 가짜 로그인)
├── contracts/
│   └── openapi.yaml     # 경로 둘
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── common/web/
│   └── SecurityHeadersConfig.java        # CSP img-src에 브이월드 주소 추가
└── listing/
    ├── geocoder/                         # 새 패키지: 지오코더 어댑터
    │   ├── GeocoderProperties.java       # 설정 record, 키 가림
    │   ├── GeocodeResult.java            # 어댑터의 결과(찾음과 좌표, 못 찾음, 한도 초과, 오류)
    │   └── GeocoderClient.java           # 지번, 도로명 순서로 호출하고 응답 해석
    ├── application/
    │   ├── LocationLimiter.java          # 사용자별 하루 상한(메모리)
    │   ├── ListingLocationService.java   # 주소 구하기, 상한, 지오코더 호출. 응답 record MapLocation 포함
    │   └── ListingBodies.java            # 입력한 주소 본문 해석 메서드 추가
    └── web/
        └── ListingLocationController.java # 경로 둘

src/main/resources/
├── application.yml                       # estate.geocoder 설정
└── application-e2e.yml                   # 가짜 지오코더 주소와 가짜 키
.env.example                              # 환경 변수 이름 넷

src/test/java/estate/
├── support/
│   ├── FakeGeocoderServer.java           # 가짜 지오코더(새로 만듦)
│   ├── TestSupportConfiguration.java     # 가짜 지오코더 설정 채우기
│   └── LoginIntegrationTest.java         # 테스트마다 가짜 지오코더 비우기
├── common/web/SecurityHeadersTest.java   # CSP 기대값
├── household/security/AccessAnnotationSecurityTest.java # 핸들러가 아직 없는 005 연산의 임시 목록
└── listing/
    ├── geocoder/                         # 설정과 응답 해석, 호출 순서
    ├── application/                      # 상한
    ├── ListingLocationTest.java          # 시나리오
    └── security/ListingLocationSecurityTest.java # 보안 경계 B1~B4

web/
├── src/
│   ├── api/client.ts                     # 위치 요청 둘과 응답 형식
│   ├── pages/LocationMap.tsx             # 지도, 출처, 찾은 주소, 안내(새로 만듦)
│   ├── pages/ListingDetailPage.tsx       # 주소 아래에 지도
│   ├── pages/ListingFormPage.tsx         # 주소 입력란 아래에 지도, 주소를 바꾸면 비우고 입력란을 벗어날 때 요청
│   └── styles/app.css                    # .map
├── playwright.config.ts                  # 브라우저가 브이월드에 요청하지 못하게 막음
├── scripts/
│   └── e2e.sh                            # 가짜 지오코더 띄우고 정리
└── tests/
    ├── unit/                             # 지도 테스트 추가, api-mock 기본 응답
    └── e2e/
        ├── map-location.spec.ts          # 대표 흐름과 360px
        └── fake-geocoder.mjs             # e2e와 손 확인용 가짜 지오코더(새로 만듦)
```

**Structure Decision**: 지오코더 어댑터는 [C4 컴포넌트](../../docs/architecture/c4-component.md)가 매물과 기록 모듈의 아웃바운드 어댑터로 정했으므로 `estate.listing` 아래 패키지 `geocoder`에 둡니다. 최상위 패키지가 늘지 않아 명세 ID 대조 스크립트(`scripts/test-value/spec-trace`)의 패키지 표는 바꾸지 않습니다. 새 테스트 이름은 `005/`를 붙여 어느 기능의 ID인지 알립니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 설정 형식 검사와 키 가림, 지오코더 요청 파라미터와 응답 해석과 오류 분류와 지번 다음 도로명 순서(가짜 서버), 사용자별 상한의 경계와 동시 요청과 날짜 경계 | 새 파일 `src/test/java/estate/listing/geocoder/GeocoderClientTest.java`(사유: 지오코더 어댑터를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/application/LocationLimiterTest.java`(사유: 상한을 검증하는 기존 파일이 없음) |
| 서비스 | 인증키가 비면 지오코더를 호출하지 않고 상한에도 세지 않고 `UNAVAILABLE`(US3-8). 그 밖의 데이터베이스 규칙은 004의 `ListingService.find`가 이미 검증됨 | HTTP 계층과 같은 파일 `src/test/java/estate/listing/ListingLocationTest.java` |
| HTTP | 두 경로의 결과 값 넷의 대표, 저장된 주소와 입력한 주소, 같은 매물을 두 번 열면 두 번 변환, 상한의 대표 사례. 보안 경계 B1~B5 | 새 파일 `src/test/java/estate/listing/ListingLocationTest.java`(사유: 위치 경로의 시나리오를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`(사유: 새 경로의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠), 기존 `src/test/java/estate/common/web/SecurityHeadersTest.java`, 기존 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java` |
| 웹 화면 | 지도와 문구, 요청 시점, 위치 결과마다 등록과 수정이 막히지 않음(SC-002), 늦은 응답과 이동(B6) | 새 파일 `web/tests/unit/location-map.test.tsx`(사유: 두 화면이 함께 사용하는 지도를 검증하는 기존 파일이 없음), 기존 `web/tests/unit/listing-security.test.tsx`(B6), 기존 `web/tests/unit/listing-edit.test.tsx`(요청 수를 세는 검사) |
| 전체 흐름 | 매물 등록에서 지도를 보고 저장해 매물 상세에서 다시 보는 흐름 하나와 360px 가로 스크롤, 버튼이 가려지지 않음, 지도 자리의 높이 | 새 파일 `web/tests/e2e/map-location.spec.ts`(사유: 지도 흐름을 검증하는 기존 e2e 파일이 없음), 새 파일 `web/tests/e2e/fake-geocoder.mjs`(사유: e2e와 손 확인이 함께 사용하는 가짜 지오코더가 없음) |

## 구현 전에 할 것

- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표를 먼저 수정해 머지합니다(constitution IV).
- 005 계약이 브랜치에 들어온 때부터 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 핸들러 없는 연산 둘 때문에 실패합니다. 첫 구현 단계에서 임시 목록을 두고, 두 경로가 모두 생긴 단계에서 목록을 삭제합니다.
- 004의 남은 작은 수정이 `develop/v1`에 머지된 뒤 이 브랜치를 그 위로 rebase하고 시작합니다.

## Complexity Tracking

위반이 없습니다.
