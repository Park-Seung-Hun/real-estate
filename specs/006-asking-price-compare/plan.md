# Implementation Plan: 006 호가 이력과 실거래 비교

**Branch**: `006-asking-price-compare` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/006-asking-price-compare/spec.md`

## Summary

가구 구성원이 매물에 호가를 추가해 이력으로 쌓고, 매물 상세에서 현재 호가와 같은 단지, 같은 면적의 최근 실거래 다섯 건과 차이를 보며, 단지 상세에서 면적별 실거래 추이를 그래프로 보는 기능입니다. 새 경로는 호가 추가와 추이 조회 둘이고, 004의 매물 조회 응답에 호가 이력과 비교 거래를 추가합니다. 비교와 추이는 해제된 거래와 그 해제 전 행을 빼고 계약일이 한국 시간 오늘 이하인 유효한 거래만 사용하며, 그 조건을 `TradeQueries`의 SQL 하나로 둡니다. 추이는 인라인 SVG로 그립니다. 테이블, 마이그레이션, 의존성, 환경 변수를 추가하지 않습니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 004와 같습니다

**Primary Dependencies**: 004와 같습니다(Spring Boot 4.1.2, Spring Security, Spring Data JPA, `JdbcClient`, React, React Router, Vite). 새 의존성은 없습니다

**Storage**: PostgreSQL 18. `asking_price`에 행을 추가하고 `trade`, `interest_complex`를 읽습니다. 새 테이블과 마이그레이션은 없습니다([data-model.md](data-model.md))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식(JUnit 5, MockMvc, Testcontainers PostgreSQL 18, `MutableClock`, Vitest, Testing Library, Playwright)입니다. 달라지는 점은 [research R8](research.md#r8-테스트-방식과-보안-경계-테스트-대상)에 있습니다

**Target Platform**: 004와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 한 자치구 수집 자료에서 단지 하나의 유효한 거래 조회는 5밀리초 안이었습니다(research R3)

**Constraints**: 저장한 호가를 바꾸지 않음(FR-004), 호가 추가가 매물 수정과 충돌하지 않음(FR-006), 삭제와 겹쳐도 매물 없는 호가가 없음(FR-007), 비교와 추이는 유효한 거래만(FR-009), 다른 가구 매물은 없는 매물과 같은 404(FR-016), 앞 면적의 늦은 응답을 버리고 추이 자리의 높이가 늘 같음(FR-013), 휴대폰 폭에서 가로 스크롤 없음(FR-019)

**Scale/Scope**: API 2개 추가, 2개 응답에 필드 추가, 화면 추가 없음, 화면 둘(매물 상세, 단지 상세)에 영역 추가, 시트 하나

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 새로 수집하는 자료가 없습니다. 실거래는 003이 수집한 것을 읽고, 호가는 구성원이 직접 입력합니다 | 통과 |
| II. 자체 화면 입력 | 호가를 자체 화면의 시트에서 입력받습니다. 매물 상세, 시트, 단지 상세를 Playwright로 360px에서 가로 스크롤 없이 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 단지와 가짜 금액만 사용합니다. research에는 수집 자료의 건수만 적었습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 현재 호가 규칙, 덮어쓰지 않음, 화면이 차이를 계산함, 권한 키는 설계 문서 그대로입니다. 설계 문서가 이 기능에 맡긴 것(비교 건수, 해제된 거래와 해제 전 행, 사라진 거래)과 화면 문구는 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것)에 모았고, 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 여덟 묶음(research R8)은 구현과 다른 쪽이 작성합니다. 유효한 거래와 잠금 순서는 실제 PostgreSQL에서 검증합니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 차트 라이브러리, 집계 테이블, 인덱스, 비교 건수 설정, 호가 수정과 삭제를 만들지 않습니다. 새 파일은 화면 컴포넌트 셋뿐입니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, React(결정 기록 0016, 0017)를 그대로 사용하고 Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 네 연산과 표기 넷은 research R1의 표와 같고, 004 계약에도 있는 두 연산은 `x-` 필드가 서로 같습니다. data-model은 테이블을 추가하지 않습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/006-asking-price-compare/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 설계 문서와 달라진 것
├── data-model.md        # 테이블 추가 없음, 유효한 거래의 표
├── quickstart.md        # 화면 확인 순서
├── contracts/
│   └── openapi.yaml     # 새 경로 둘, 응답이 늘어난 004 경로 둘
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── listing/
│   ├── domain/
│   │   ├── AskingPrice.java              # 번호 getter 추가
│   │   └── AskingPriceRepository.java    # 매물의 모든 호가 조회로 바꿈
│   ├── application/
│   │   ├── ListingBodies.java            # 호가 추가 본문
│   │   └── ListingService.java           # addAskingPrice, ListingDetail.askingPrices
│   └── web/
│       └── ListingController.java        # POST .../asking-prices
├── trade/query/
│   └── TradeQueries.java                 # recentValid, trend(유효한 거래 조건을 함께 사용)
└── screen/
    ├── ListingScreenController.java      # recentTrades를 합침
    └── ComplexScreenController.java      # GET .../trade-trend

src/test/java/estate/
├── support/ListingWrite.java             # ADD_PRICE, okStatus
├── listing/AskingPriceTest.java          # 새로 만듦: 호가 추가와 비교 시나리오
├── listing/ListingUpdateTest.java        # 조회 응답의 새 필드
├── listing/security/                     # B1~B5를 기존 클래스에 추가
├── trade/query/ValidTradeTest.java       # 새로 만듦: 유효한 거래 규칙
├── screen/ComplexDetailTest.java         # 추이 시나리오 추가
└── household/security/AccessAnnotationSecurityTest.java # 핸들러가 아직 없는 006 연산의 임시 목록

web/
├── src/
│   ├── api/client.ts                     # 호가 추가, 추이, Listing의 새 필드
│   ├── pages/AskingPriceFields.tsx       # 새로 만듦: 호가 입력란 셋과 검증(등록 화면에서 옮김)
│   ├── pages/AskingPriceSheet.tsx        # 새로 만듦: 호가 추가 시트
│   ├── pages/TradeTrend.tsx              # 새로 만듦: 추이 그래프와 안내
│   ├── pages/ListingFormPage.tsx         # AskingPriceFields를 사용
│   ├── pages/ListingDetailPage.tsx       # 비교, 호가 이력, 시트. 005가 추가한 지도 영역은 그대로 둠
│   ├── pages/ComplexDetailPage.tsx       # 실거래 추이 절, 면적 선택을 그 절로 옮김
│   └── styles/app.css                    # 비교 표, .trend
├── scripts/e2e.sh                        # 114.50 면적의 가짜 거래
└── tests/
    ├── unit/                             # asking-price.test.tsx 새로 만듦, 기존 파일 추가와 흉내 응답(005의 location-map.test.tsx 포함)
    ├── e2e/support.ts                    # 114.50 면적과 금액 상수
    └── e2e/asking-price.spec.ts          # 새로 만듦: 대표 흐름과 360px
```

**Structure Decision**: 004의 모듈 구조를 그대로 사용합니다. 호가 추가는 매물과 기록 모듈(`estate.listing`), 유효한 거래 조회는 거래 모듈의 공개 조회(`TradeQueries`), 둘을 합치는 것은 화면 API(`estate.screen`)입니다([C4 컴포넌트](../../docs/architecture/c4-component.md)). 최상위 패키지가 늘지 않아 명세 ID 대조 스크립트(`scripts/test-value/spec-trace`)의 패키지 표는 바꾸지 않습니다. 새 테스트 이름은 `006/`을 붙여 어느 기능의 ID인지 알립니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 없음. 호가 본문의 경계값은 004의 검증 함수를 그대로 사용하고 004가 이미 검증합니다 | 없음 |
| 서비스 | 유효한 거래의 건수 규칙, 면적과 기간 경계(5년 전 날과 오늘), 다섯 건과 순서, 추이의 `from`과 `to`(실제 PostgreSQL) | 새 파일 `src/test/java/estate/trade/query/ValidTradeTest.java`(사유: 해제된 거래를 뺀 조회를 검증하는 기존 파일이 없음. `LatestTradeTest`는 해제된 거래를 포함하는 최근 한 건을 검증) |
| HTTP | 호가 추가와 이력, 현재 호가, 비교의 대표 사례, 추이의 대표 사례. 보안 경계 B1~B5, B8 | 새 파일 `src/test/java/estate/listing/AskingPriceTest.java`(사유: 호가 추가를 검증하는 시나리오 파일이 없음), 기존 `src/test/java/estate/screen/ComplexDetailTest.java`, 기존 `src/test/java/estate/listing/security/`의 다섯 클래스(research R8), 기존 `src/test/java/estate/listing/ListingUpdateTest.java`(조회 응답 전체를 비교하는 검사와 매물 쓰기를 도는 검사), 기존 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java` |
| 웹 화면 | 시트의 입력과 저장, 이력, 차이 계산, 추이 그래프와 안내, 면적 전환, 보안 경계 B6과 B7 | 새 파일 `web/tests/unit/asking-price.test.tsx`(사유: 매물 상세의 호가 이력과 비교를 검증하는 기존 파일이 없음), 기존 `web/tests/unit/complex-detail.test.tsx`, `web/tests/unit/listing-security.test.tsx`, `web/tests/unit/complex-detail-security.test.tsx` |
| 전체 흐름 | 단지 상세에서 추이를 보고 매물 상세에서 비교를 본 뒤 호가를 추가하는 흐름 하나와 360px 가로 스크롤, 추이 자리의 높이 | 새 파일 `web/tests/e2e/asking-price.spec.ts`(사유: 호가 추가와 추이 흐름을 검증하는 기존 e2e 파일이 없음) |

## 구현 전에 할 것

- 005가 `develop/v1`에 머지된 뒤 시작합니다. 005와 006이 매물 상세와 와이어프레임을 함께 수정하기 때문입니다.
- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표를 먼저 수정해 머지하고 이 브랜치를 그 위로 rebase합니다(constitution IV).
- 006 계약이 브랜치에 들어온 때부터 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 핸들러 없는 연산 둘 때문에 실패합니다. 첫 구현 단계에서 임시 목록을 두고, 두 경로가 모두 생긴 단계에서 목록을 삭제합니다.

## Complexity Tracking

위반이 없습니다.
