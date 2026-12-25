# Implementation Plan: 007 임장 기록

**Branch**: `007-visit-log` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/007-visit-log/spec.md`

## Summary

가구 구성원이 방문한 매물에 체크리스트 결과, 메모, 점수를 각자 남기고 매물 상세에서 함께 보는 기능입니다. 매물과 기록 모듈(`estate.listing`)에 테이블 셋(`checklist_item`, `visit_log`, `visit_log_check`)과 서비스 둘을 추가하고, 경로 여섯을 새로 만들며, 004의 매물 삭제에 거절 하나와 단지 상세에 필드 하나를 추가합니다. 기록의 쓰기는 가구 행, 매물 행 순서로 잠그고 구성원인지 다시 확인해, 구성원 제거와 매물 삭제와 가구 삭제가 겹쳐도 차례로 처리합니다. 매물 삭제도 가구 행을 먼저 잠그고 구성원인지 다시 확인하게 바꿉니다. 체크리스트는 가구 행을 잠그고 구성원인지 다시 확인한 뒤 목록 전체를 한 번에 저장하고, 내용으로 계산한 버전으로 동시 편집을 확인합니다. 웹 화면은 임장 기록 작성과 수정, 체크리스트 편집을 추가하고, 앞 기능의 삭제와 나가기 문구를 바꿉니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 004와 같습니다

**Primary Dependencies**: 004와 같습니다(Spring Boot 4.1.2, Spring Security, Spring Data JPA, Flyway, React, React Router, Vite). 새 의존성과 새 환경 변수는 없습니다

**Storage**: PostgreSQL 18. 007의 테이블은 `checklist_item`, `visit_log`, `visit_log_check`([data-model.md](data-model.md)), 마이그레이션 `V7__visit_logs.sql`. 앞 기능의 테이블은 바꾸지 않습니다

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식(JUnit 5, MockMvc, Testcontainers PostgreSQL 18, `MutableClock`, Vitest, Testing Library, Playwright). 동시 요청은 004처럼 다른 연결의 행 잠금으로 줄을 세웁니다

**Target Platform**: 004와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 매물 하나의 기록은 두 사람의 방문 수만큼이라 페이지를 나누지 않습니다

**Constraints**: 다른 가구의 매물과 기록은 없는 것과 같은 404(FR-023), 수정과 삭제는 작성자만(FR-011), 나간 사람이 작성자로 남지 않음(FR-020), 남의 기록이 매물 삭제로 사라지지 않음(FR-017), 메모가 로그와 오류에 없음(FR-024), 체크리스트 편집 뒤에도 작성하던 입력 유지(FR-016), 휴대폰 폭에서 가로 스크롤 없음(FR-025)

**Scale/Scope**: API 6개 추가와 2개 수정(매물 삭제, 단지 상세), 서비스 연쇄 4곳(가구 만들기, 나가기, 제거, 가구 삭제), 화면 3개 추가(작성, 수정, 체크리스트 편집)와 5개 수정(매물 상세, 단지 상세, 매물 삭제 확인 창, 가구 삭제 확인, 가구 나가기 확인)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 외부 자료를 가져오지 않습니다 | 통과 |
| II. 자체 화면 입력 | 기록과 체크리스트는 서비스 화면에서 입력합니다. 노션 연동과 옮겨 오기가 없습니다. 새 화면과 바뀐 화면을 Playwright로 360px에서 가로 스크롤 없이 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 단지("예시마을 1단지"), 가짜 동호수, 지어낸 메모만 사용합니다. 실제 임장 기록을 문서와 테스트에 넣지 않습니다. 새 키나 설정 값이 없습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 테이블, 기본 항목, 작성자 규칙, 삭제 연쇄, 매물 삭제 거절은 데이터 모델과 C4 컴포넌트와 핵심 흐름 그대로입니다. 계약은 API 공통 규칙을 따르고, data-model.md는 이 기능의 테이블만 적습니다. 백로그 경계대로 사진(008)과 알림(009, 010)을 만들지 않습니다. 설계 문서와 다르거나 설계 문서가 비워 둔 것(체크 결과의 순서 열, 잠금 순서, 오류 코드, 입력 범위, 문구)은 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것)에 모았고, 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 아홉 묶음([research R13](research.md#r13-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 데이터베이스가 걸린 테스트는 실제 PostgreSQL입니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 사진을 붙일 자리, 기록의 수정 이력, 기록 하나를 조회하는 경로, 체크리스트의 버전 열을 만들지 않습니다. 새 공개 메서드(`ChecklistService.createDefaults`, `HouseholdListings.clearAuthor`, `Memberships.isMember`)는 모두 이번에 호출하는 곳이 있습니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, JPA 기본에 잠금과 전체 바꾸기와 삭제 연쇄만 SQL(결정 기록 0016), React(결정 기록 0017). Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로 여덟과 표기 넷은 [research R2](research.md#r2-경로와-응답)의 표와 같고, 다시 적은 004 경로 둘의 `x-` 값은 004 계약과 같습니다. data-model의 추가 열은 `visit_log_check.sort_order` 하나이고 설계 문서 수정 목록에 있습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/007-visit-log/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 문구 표, 설계 문서와 달라진 것
├── data-model.md        # 007이 만드는 테이블 셋
├── quickstart.md        # 화면 확인 순서(두 계정, 가짜 로그인)
├── contracts/
│   └── openapi.yaml     # 새 경로 여섯과 004 경로 둘
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── common/web/ProblemCode.java                 # 코드 셋 추가
├── household/
│   ├── authz/Permission.java                   # visit_log:write, checklist_item:write 추가
│   └── application/
│       ├── HouseholdService.java               # 가구 만들기의 기본 항목, 나가기와 제거의 작성자 비우기
│       └── Memberships.java                    # isMember(가구, 사용자) 추가
├── listing/
│   ├── domain/
│   │   ├── VisitLog.java                       # 임장 기록과 체크 결과(새로 만듦)
│   │   └── VisitLogRepository.java             # 새로 만듦
│   ├── application/
│   │   ├── ChecklistService.java               # 조회, 저장, 기본 항목(새로 만듦)
│   │   ├── VisitLogService.java                # 목록, 작성, 수정, 삭제(새로 만듦)
│   │   ├── ListingBodies.java                  # 기록과 체크리스트 본문 해석 추가
│   │   ├── ListingService.java                 # 매물 삭제의 가구 행 잠금, 구성원 다시 확인, 거절, 기록 삭제
│   │   ├── HouseholdListings.java              # 가구 삭제 연쇄, 작성자 비우기
│   │   └── ListingQueries.java                 # 단지의 남은 기록 수
│   └── web/
│       ├── VisitLogController.java             # 새 경로 다섯(목록 제외, 새로 만듦)
│       └── ListingController.java              # 매물 삭제에 요청한 사람 전달
└── screen/
    ├── VisitLogScreenController.java           # 기록 목록에 표시 이름 합침(새로 만듦)
    └── ComplexScreenController.java            # remainingVisitLogCount

src/main/resources/db/migration/
└── V7__visit_logs.sql                          # 시퀀스 둘, 테이블 셋, 이미 있는 가구의 기본 항목

src/test/java/estate/
├── support/                                    # VisitLogs(새로 만듦), LoginIntegrationTest 정리 순서
├── skeleton/FlywayMigrationTest.java           # 이미 있는 가구의 기본 항목
├── schema/ListingSchemaTest.java               # 새 제약
├── listing/
│   ├── application/VisitLogBodyTest.java       # 본문의 경계값
│   ├── VisitLogTest.java                       # 기록 시나리오
│   ├── ChecklistTest.java                      # 체크리스트 시나리오
│   └── security/                               # VisitLogSecurityTest(새로 만듦), 잠금 순서, 삭제 연쇄
├── screen/ComplexDetailTest.java               # 남은 기록 수
└── household/                                  # 기본 항목, 나가기와 제거, 가구 삭제 연쇄, 탈퇴, 권한 표, 계약 대조

web/
├── src/
│   ├── App.tsx                                 # 경로 둘
│   ├── api/client.ts                           # 호출 여섯과 형식, 오류 코드
│   ├── format.ts                               # 날짜 표시, 오늘 날짜
│   ├── styles/app.css                          # 메모 줄바꿈, 체크박스 줄
│   └── pages/
│       ├── VisitLogs.tsx                       # 매물 상세의 임장 기록 절(새로 만듦)
│       ├── VisitLogFormPage.tsx                # 작성과 수정(새로 만듦)
│       ├── ChecklistEditor.tsx                 # 체크리스트 편집(새로 만듦)
│       ├── ListingDetailPage.tsx               # 작성 버튼과 임장 기록 절
│       ├── ListingFormPage.tsx                 # 매물 삭제 확인 창 문구와 거절
│       ├── ComplexDetailPage.tsx               # 남은 기록 수, 빼기 알림
│       ├── DeleteHouseholdPage.tsx             # 문구
│       └── LeaveHouseholdPage.tsx              # 문구
└── tests/
    ├── unit/                                   # visit-log, checklist-edit(새로 만듦), 문구가 바뀐 기존 테스트, api-mock 기본 응답
    └── e2e/                                    # visit-log.spec.ts(대표 흐름과 360px, 새로 만듦), support.ts(비활성 버튼 제외)
```

**Structure Decision**: 임장 기록은 [C4 컴포넌트](../../docs/architecture/c4-component.md)가 매물과 기록 모듈의 컴포넌트로 정했으므로 `estate.listing`에 둡니다. 최상위 패키지가 늘지 않아 명세 ID 대조 스크립트(`scripts/test-value/spec-trace`)의 패키지 표는 바꾸지 않습니다. 새 테스트 이름은 `007/`을 붙여 어느 기능의 ID인지 알립니다. 005와 006이 같은 화면 파일에 추가하는 지도, 호가, 비교 영역은 바꾸지 않습니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 기록과 체크리스트 본문의 형식, 경계값, 확인 순서, 저장할 수 없는 글자. 권한 키 표 | 새 파일 `src/test/java/estate/listing/application/VisitLogBodyTest.java`(사유: `ListingBodies`를 스프링 없이 검증하는 기존 파일이 없고 `ListingBodySecurityTest`는 HTTP 계층임), 기존 `src/test/java/estate/household/authz/PermissionTest.java` |
| 서비스(실제 PostgreSQL) | V7이 이미 있는 가구에 채우는 기본 항목, 새 테이블의 제약 | 기존 `src/test/java/estate/skeleton/FlywayMigrationTest.java`, 기존 `src/test/java/estate/schema/ListingSchemaTest.java` |
| HTTP | 기록과 체크리스트의 시나리오, 남은 기록 수, 기본 항목, 나가기와 제거 뒤의 표시. 보안 경계 B1~B3, B5~B7, B9 | 새 파일 `src/test/java/estate/listing/VisitLogTest.java`(사유: 임장 기록 경로를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/ChecklistTest.java`(사유: 체크리스트 경로를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/security/VisitLogSecurityTest.java`(사유: 새 자원의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠), 새 파일 `src/test/java/estate/support/VisitLogs.java`(사유: 기록을 만들고 행을 읽는 공유 도우미가 없음), 기존 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`, `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`, `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`, `src/test/java/estate/household/security/WithdrawWithHouseholdSecurityTest.java`, `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`, `src/test/java/estate/household/security/HouseholdConcurrencySecurityTest.java`(준비 코드만), `src/test/java/estate/household/HouseholdCreateTest.java`, `src/test/java/estate/household/MemberManagementTest.java`, `src/test/java/estate/screen/ComplexDetailTest.java` |
| 웹 화면 | 작성과 수정 화면, 목록의 모양, 체크리스트 편집과 입력 유지, 문구가 바뀐 화면, 응답 처리(B8) | 새 파일 `web/tests/unit/visit-log.test.tsx`(사유: 임장 기록 화면을 검증하는 기존 파일이 없음), 새 파일 `web/tests/unit/checklist-edit.test.tsx`(사유: 체크리스트 편집 화면을 검증하는 기존 파일이 없음), 기존 `web/tests/unit/listing-security.test.tsx`, `listing-edit.test.tsx`, `complex-detail.test.tsx`, `household-delete.test.tsx` 등 문구가 바뀐 파일 |
| 전체 흐름 | 두 사람이 기록을 작성하고, 체크리스트를 편집하고 돌아오고, 매물 삭제가 거절되고, 나간 구성원의 기록이 남는 흐름 하나와 360px 가로 스크롤 | 새 파일 `web/tests/e2e/visit-log.spec.ts`(사유: 임장 기록 흐름을 검증하는 기존 e2e 파일이 없음), 문구가 바뀐 기존 `web/tests/e2e/interest-listings.spec.ts`, `web/tests/e2e/household.spec.ts`, 비활성 버튼을 제외하는 인자를 추가할 기존 공유 파일 `web/tests/e2e/support.ts` |

## 구현 전에 할 것

- 005와 006이 `develop/v1`에 머지된 뒤 이 브랜치를 그 위로 rebase하고 시작합니다. V7을 적용한 데이터베이스에는 그보다 작은 번호의 마이그레이션을 나중에 추가할 수 없습니다([research R8](research.md#r8-기본-항목과-v7)).
- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표를 먼저 수정해 머지합니다(constitution IV).
- 007 계약이 브랜치에 들어온 때부터 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 핸들러 없는 연산 여섯 때문에 실패합니다. 첫 구현 단계에서 임시 목록을 두고, 마지막 경로가 생긴 단계에서 목록을 삭제합니다.
- 기본 항목을 만들기 시작하면 가구 삭제가 외래 키에 걸리므로, 기본 항목과 가구 삭제 연쇄를 같은 단계에서 만듭니다.

## Complexity Tracking

위반이 없습니다.
