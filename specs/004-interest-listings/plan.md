# Implementation Plan: 004 관심 단지와 매물, 방문 일정

**Branch**: `004-interest-listings` | **Date**: 2026-12-01 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/004-interest-listings/spec.md`

## Summary

가구 구성원이 수집된 단지에서 관심 단지를 고르고, 단지 상세에서 실거래를 보며, 관심 단지에 매물과 방문 일시를 등록하고 수정하고 삭제하는 기능입니다. 매물과 기록 모듈(`estate.listing`)과 세 테이블(`interest_complex`, `listing`, `asking_price`)을 추가하고, 단지 모듈과 거래 모듈에 공개 조회를 하나씩 추가하며, 세 모듈의 자료를 합치는 화면 API를 `estate.screen`에 둡니다. 실거래 목록은 API 공통 규칙의 커서 방식으로 20건씩 이어 불러옵니다. 매물의 쓰기 동작은 매물 행을 잠그고, 동시 수정은 매물의 버전 열로 알아차리며, 가구 삭제는 그 가구의 매물 행을 잠근 뒤 이 기능의 자료를 함께 삭제합니다. 웹 화면은 첫 화면을 관심 단지 목록으로 바꾸고, 002의 임시 첫 화면 내용을 가족 초대 화면(`/household`)으로 옮기며, 단지 상세, 매물 등록과 수정, 매물 상세를 추가합니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 002와 같습니다

**Primary Dependencies**: 002와 같습니다(Spring Boot 4.1.2, Spring Security, Spring Session JDBC, Spring Data JPA, Flyway, React, React Router, Vite). 새 의존성은 없습니다. QueryDSL은 도입하지 않습니다([research R1](research.md#r1-모듈과-패키지))

**Storage**: PostgreSQL 18. 004의 테이블은 `interest_complex`, `listing`, `asking_price`([data-model.md](data-model.md)), 마이그레이션 `V4__interest_listings.sql`. `complex`, `trade`는 읽기만 합니다

**Testing**: 002와 같습니다(JUnit 5, MockMvc, Testcontainers PostgreSQL 18, mock-oauth2-server, `MutableClock`, Vitest, Testing Library, Playwright). 오류 본문이 걸린 요구는 실제 서버(`RANDOM_PORT`)로도 확인합니다. 단지와 거래는 테스트 SQL로 가짜 자료를 넣습니다

**Target Platform**: 002와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 실거래 조회는 한 자치구 규모(거래 약 1만 2천 건, 한 단지와 면적의 거래 많아야 255건)에서 인덱스 없이 읽습니다. 서울 확장 때 다시 볼 자리를 개선 후보에 남깁니다([research R4](research.md#r4-실거래-목록과-이어-불러오기))

**Constraints**: 다른 가구의 매물은 없는 매물과 같은 404(FR-024), 가구 자료는 세션 멤버십 기준(FR-025), 동과 호와 주소는 암호화하고 로그와 오류에 평문 없음(FR-026), 매물 등록은 매물과 첫 호가와 관심 단지 행을 한 번에(FR-015), 동시 수정은 버전으로 거절(FR-019), 전용면적은 저장 때 소수 둘째 자리로 반올림하고 실거래와도 반올림한 값으로 비교(FR-014, FR-005), 실거래 목록은 중복과 누락 없는 이어 불러오기(FR-006), 휴대폰 폭에서 가로 스크롤 없음(FR-028)

**Scale/Scope**: 사용자 2명, API 11개 추가와 1개 수정(가구 삭제의 연쇄), 화면 6개 추가(관심 단지 목록, 단지 추가 시트, 단지 상세, 매물 등록, 매물 상세, 매물 수정과 삭제 확인 창)와 3개 수정(임시 첫 화면을 가족 초대 화면으로 옮김, 가구 삭제 확인 문구, 가구 삭제와 나가기 확인의 취소 경로)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 이 기능은 외부 자료를 가져오지 않고 003이 공식 API에서 수집한 단지와 실거래를 읽기만 합니다. 호가는 사용자가 직접 입력하고 자동으로 모으지 않습니다. 매물 링크를 받지 않습니다. 후기를 저장하지 않습니다 | 통과 |
| II. 자체 화면 입력 | 매물, 호가, 방문 일시는 서비스 화면에서 입력합니다. 노션 연동이 없습니다. 새 화면과 바뀐 화면을 Playwright로 360px에서 가로 스크롤 없이 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 단지 이름("예시마을 1단지"), 가짜 주소("예시동 123-4"), 가짜 동호수만 사용합니다. quickstart는 로컬에서 수집한 실제 자료를 화면으로 보되, 그 이름과 주소를 문서에 적지 않게 안내합니다. 관심 지역 이름을 쓰지 않습니다. 새 키나 설정 값이 없어 `.env`와 `.env.example`은 바뀌지 않습니다. 커밋 전 실제 데이터와 인증키 확인은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 계약은 API 공통 규칙(경로 `/api/v1`, 가구 자원은 `/household` 아래, Problem Details, 권한 표기 넷, 두 키의 `x-permission`, 커서 목록 형식)을 따릅니다. `data-model.md`는 세 테이블만 적고 `complex`, `trade`는 읽는 열만 적습니다. 용어는 용어 표를 따릅니다(관심 단지, 방문 일시, 수집). 백로그 경계대로 지도(005), 호가 이력(006), 임장 기록과 매물 삭제 거절(007), 알림(009, 010)을 만들지 않습니다. 설계 문서와 다른 것(`listing.version` 열, 임시 첫 화면 자리, 단지 상세의 더 보기와 면적 목록 선택, 매물 삭제 확인 창, 개선 후보 한 행)은 [research R13](research.md#r13-설계-문서와-달라진-것)에 적었고, 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 열한 묶음([research R15](research.md#r15-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 spec과 설계 문서에서 직접 씁니다. 데이터베이스 테스트는 실제 PostgreSQL이고, 동시성 테스트는 다른 연결의 잠금으로 요청을 실제로 겹칩니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 새로 만드는 지점은 모두 설계 문서나 spec에서 나옵니다. 단지 조회와 실거래 추이 조회(C4 컴포넌트의 컴포넌트), 화면 API의 합치기(C4 컴포넌트의 "화면 API 어댑터가 합침" 행), 가구 삭제의 매물과 기록 공개 인터페이스(C4 컴포넌트의 삭제 연쇄)입니다. 권한 키 열거형에는 004가 사용하는 키 셋만 추가합니다. 007과 010이 연쇄에 추가할 자리는 인터페이스 없이 서비스 메서드 안의 순서와 주석으로 두고, C4의 "매물 번호 받기"는 받을 곳(010)이 생길 때 나눕니다. QueryDSL은 동적 조회가 없어 도입하지 않습니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, Gradle, Flyway, JPA 기본에 잠금과 집계와 커서 조회만 SQL(결정 기록 0016). 웹 화면은 결정 기록 0017. 모듈은 한 애플리케이션 안입니다. Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로 열한 개와 표기 넷은 API 공통 규칙과 [research R2](research.md#r2-api와-경로)의 표와 같고, 002 경로는 가구 삭제만 같은 `x-` 값으로 다시 적었습니다. data-model은 세 테이블만 다루며 설계 데이터 모델의 열과 기본 키를 그대로 사용하고, 추가한 것은 `listing.version` 열(R13에서 설계 문서 수정), 체크 제약, 인덱스 둘입니다. quickstart에는 실제 데이터가 없습니다. 원칙 IV의 조건(구현 전 `docs/*` 브랜치)은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/004-interest-listings/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거
├── data-model.md        # 004가 만드는 테이블과 읽는 열
├── quickstart.md        # 로컬 실행과 두 계정 화면 확인 순서
├── contracts/
│   └── openapi.yaml     # 004의 API 계약(002 가구 삭제의 연쇄 포함)
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── common/web/
│   ├── ProblemCode.java             # COMPLEX_NOT_INTEREST, LISTING_MODIFIED 추가
│   └── PathIds.java                 # 002의 household.application에서 옮겨 공개로
├── household/
│   ├── authz/
│   │   ├── Access.java              # value를 Permission[]로(두 키 표시)
│   │   ├── AccessInterceptor.java   # 모든 키 확인
│   │   └── Permission.java          # complex:read, interest_complex:write, listing:write 추가
│   ├── domain/HouseholdLocks.java   # 가구 행 FOR KEY SHARE 잠금 추가
│   └── application/HouseholdService.java  # 가구 삭제에 매물과 기록 연쇄 호출 추가
├── listing/                         # 매물과 기록 모듈(새로 만듦)
│   ├── domain/                      # InterestComplex, Listing, AskingPrice 엔티티와 저장소, 상태와 출처 값
│   ├── application/                 # 관심 단지 추가와 빼기, 매물 등록, 조회, 수정, 상태 변경, 삭제, 본문 해석과 검증,
│   │                                #   공개 조회(관심 단지, 매물 수, 남은 매물 수, 단지별 매물), 가구 삭제 연쇄(공개)
│   └── web/                         # 매물 등록, 수정, 상태 변경, 삭제 컨트롤러
├── complex/
│   └── ComplexQueries.java          # 공개 조회: 단지 하나, 단지 목록(새로 만듦)
├── trade/query/
│   └── TradeQueries.java            # 공개 조회: 면적 구분, 실거래 한 페이지와 커서, 단지별 최근 한 건(새로 만듦)
└── screen/                          # 화면 API(여러 모듈 합치기): 관심 단지 목록과 추가와 빼기, 단지 추가 시트, 단지 상세, 실거래 목록, 매물 조회

src/main/resources/db/migration/
└── V4__interest_listings.sql        # 시퀀스 둘, 세 테이블, 제약, 인덱스 둘

src/test/java/estate/
├── support/                         # 가짜 단지와 거래 도우미, 매물 행 잠금 도우미, 정리 추가
├── listing/                         # 기능 테스트(관심 단지, 매물 등록과 수정과 삭제, 버전, 날짜)
│   └── security/                    # 보안 경계 테스트 B1~B10(구현과 다른 쪽이 작성). B11은 web/tests/unit
├── screen/                          # 화면 API 테스트(관심 단지 목록, 단지 상세, 실거래 커서)
└── household/security/              # 002 테스트 중 바뀌는 것(계약 대조의 두 키, 가구 삭제 연쇄)

web/
├── src/
│   ├── App.tsx                      # 가구 있음의 첫 화면을 관심 단지 목록으로, /household와 단지, 매물 경로 추가
│   ├── api/client.ts                # 관심 단지, 단지, 실거래, 매물 호출 추가
│   └── pages/                       # 관심 단지 목록(단지 추가 시트 포함), 단지 상세, 매물 등록과 수정, 매물 상세 추가.
│                                    #   HomePage를 가족 초대 화면으로 옮김, 가구 삭제 확인 문구와 취소 경로 수정
└── tests/
    ├── unit/                        # 새 화면의 문구, 더 보기, 늦은 응답, 충돌, 이동(B11). 첫 화면이 바뀌어 깨지는 002 테스트 수정
    └── e2e/                         # 브라우저 둘로 관심 단지 추가부터 매물 삭제, 가구 삭제까지. 360px 가로 스크롤
```

**Structure Decision**: 서버는 002의 루트 Gradle 프로젝트에 모듈별 패키지를 추가합니다. 매물과 기록 모듈은 [C4 컴포넌트](../../docs/architecture/c4-component.md)의 "관심 단지와 매물"을 `estate.listing`으로 옮긴 것이고, 002의 `estate.household`와 같은 나눔(`domain`, `application`, `web`)입니다. 단지 모듈과 거래 모듈에는 C4의 "단지 조회", "실거래 추이 조회"를 공개 조회 하나씩으로 추가합니다. 세 모듈을 합치는 화면은 어느 모듈에도 속하지 않아 `estate.screen`에 둡니다. 웹 화면은 002의 `web/`에 화면을 추가합니다.

## 구현 전에 할 것

- `docs/*` 브랜치에서 [research R13](research.md#r13-설계-문서와-달라진-것)의 설계 문서 수정을 먼저 머지합니다(constitution IV).
- [research의 사용자 결정 표](research.md#사용자-결정-2026-12-01-정함)(나누지 않음, 새로 정한 문구 그대로, 면적은 목록 선택)는 2026-12-01 저장소 소유자가 정했습니다.
- 004 계약을 추가하면 002의 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 계약의 모든 연산에 핸들러가 있는지 확인하므로, 핸들러가 다 생길 때까지 그 테스트가 실패합니다. tasks는 계약 대조 테스트의 두 키 대응을 먼저 수정하고, 서버 핸들러가 모두 생기기 전의 단계에서는 이 테스트의 "핸들러 없는 연산" 목록이 아직 만들지 않은 004 연산뿐인지 확인한다고 적습니다.

## Complexity Tracking

위반이 없습니다.
