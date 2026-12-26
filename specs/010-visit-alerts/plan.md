# Implementation Plan: 010 방문 알림

**Branch**: `010-visit-alerts` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/010-visit-alerts/spec.md`

## Summary

매물에 저장한 방문 일시가 다가오면 가구 구성원에게 메일로 알리는 기능입니다. 009의 발송 실행에 방문 알림 판정을 추가해, 48시간 안의 방문 일정과 사람마다 고른 시점(3시간, 하루, 이틀 전)으로 발송 기록 행을 만들고, 009의 보내기가 행마다 조건을 다시 확인한 뒤 메일을 보냅니다. 알림 설정의 조회와 저장에 필드 둘을, 알림 설정 화면에 입력 둘을 추가합니다. 매물 삭제는 그 매물의, 가구 삭제는 그 가구의 모든 매물의 방문 알림 발송 기록을 함께 삭제합니다. 새 테이블, 새 경로, 새 화면, 새 의존성, 새 설정은 없습니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 009와 같습니다

**Primary Dependencies**: 009와 같습니다(Spring Boot 4.1.2, Spring Data JPA, `JdbcClient`, `spring-boot-starter-mail`, React, React Router, Vite). 새 의존성은 없습니다

**Storage**: PostgreSQL 18. `V10__visit_alerts.sql`로 `notification_setting`과 `notification_delivery`에 열과 제약을 추가합니다([data-model.md](data-model.md))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식과 009의 가짜 메일 서버를 사용합니다. 시간 경계는 `MutableClock`으로 확인합니다

**Target Platform**: 009와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 고른 시점이 된 때부터 발송 간격의 세 배(기본 30분) 안에 메일이 메일 서버에 접수되면 됩니다(SC-001의 조건에서, [research R5](research.md#r5-실행-순서와-늦음)). 대개는 간격 하나(기본 10분) 남짓입니다

**Constraints**: 고른 시점보다 먼저 보내지 않고 방문 일시가 되면 보내지 않음(FR-002), 같은 (사람, 매물, 방문 일시)는 한 번(FR-008), 보내기 직전 메일마다 조건 재확인(FR-010), 메일에 주소, 동, 호 없음(FR-007), 로그에 이메일, 주소, 동, 호, 비밀번호 없음(FR-020), 009의 설정 저장 규칙과 확인 순서 유지(FR-013, FR-016), 휴대폰 폭에서 가로 스크롤 없음(FR-022)

**Scale/Scope**: API 경로 추가 없음(009 경로의 필드 둘), 화면 하나(알림 설정)에 입력 둘, 문구 하나(빼기 알림), 삭제 연쇄 둘(매물, 가구)

## 설정

추가하는 설정과 환경 변수가 없습니다. 메일 서버, 서비스 주소, 발송 간격은 [009의 설정 표](../009-trade-alerts/plan.md#설정)를 그대로 사용합니다. 고를 수 있는 시점(3, 24, 48시간)은 설정이 아니라 설계 문서가 정한 상수입니다.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 새로 읽는 외부 데이터가 없습니다. 사용자가 입력한 방문 일시만 읽습니다 | 통과 |
| II. 자체 화면 입력 | 시점은 서비스의 알림 설정 화면에서 받습니다. 입력이 늘어난 화면을 Playwright로 360px에서 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 단지 이름, 가짜 동호수, `example.com` 주소만 사용합니다. 실제 발송 확인 결과에 메일 주소와 계정 값을 적지 않습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 대상, 수신자, 시점, 유니크 제약, 삭제 연쇄는 핵심 흐름, 데이터 모델, C4 컴포넌트 그대로입니다. 비어 있거나 다르던 것은 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 스물한 행에 모았고 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 다섯 묶음([research R11](research.md#r11-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 데이터베이스가 걸린 테스트는 실제 PostgreSQL입니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 방문 일정마다 고르는 시점, 세 값 밖의 시점, 방문 알림의 켠 시각, 새 인덱스를 만들지 않습니다. 메시지를 두 종류로 나누는 것은 지금 있는 두 알림 때문이고 그 밖의 추상화는 없습니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, React(결정 기록 0016, 0017)를 그대로 사용하고 Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로와 권한 표기는 009 계약과 같고, data-model의 열과 제약은 설계 문서의 데이터 모델에서 010의 몫만 가져왔습니다. quickstart와 계약 예시에는 실제 데이터가 없습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/010-visit-alerts/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 설계 문서와 달라진 것
├── data-model.md        # 009의 두 테이블에 추가하는 열과 제약, 읽는 테이블, 삭제 연쇄
├── quickstart.md        # 화면과 메일 확인 순서
├── contracts/
│   └── openapi.yaml     # 알림 설정 경로에 추가하는 필드
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

009가 만드는 파일은 009 plan의 이름이고, 구현할 때 그때의 이름에 맞춥니다.

```text
src/main/java/estate/
├── notification/
│   ├── application/
│   │   ├── VisitAlertRule.java                # 새 파일. 판정 규칙(순수 함수), 시점 상수, 설정 값 record
│   │   ├── VisitAlertJudge.java               # 새 파일. 방문 알림 판정
│   │   ├── Deliveries.java                    # 방문 설정 읽기, 방문 알림 행 만들기, 다시 확인과 보내기
│   │   ├── NotificationRun.java               # 거래 알림 판정 뒤 방문 알림 판정
│   │   └── NotificationSettings.java          # 필드 둘 저장, 매물 번호로 방문 알림 발송 기록 삭제
│   ├── domain/NotificationSetting.java        # 열 둘
│   ├── port/                                  # NotificationMessage를 둘로 나눔, AlertLookup에 메서드 둘, AlertKind에 방문
│   └── db/DbAlertLookup.java                  # 방문 대상과 보낼 방문 읽기
├── channel/mail/
│   ├── MailChannel.java                       # 메시지 종류마다 문구 고르기
│   ├── TradeAlertMail.java                    # 인자의 형식만 바뀜
│   └── VisitAlertMail.java                    # 새 파일. 제목과 본문
├── screen/NotificationSettingScreenController.java # 필드 둘의 조회, 저장, 입력 검사
├── listing/application/
│   ├── ListingService.java                    # 매물 삭제 때 발송 기록 먼저 삭제
│   └── HouseholdListings.java                 # 매물 번호 받기(잠금)와 삭제로 나눔
└── household/application/HouseholdService.java # 가구 삭제 때 발송 기록 삭제

src/main/resources/db/migration/V10__visit_alerts.sql

src/test/java/estate/
├── support/                                   # Complexes에 방문 일시가 있는 매물, HouseholdLock에 방문 알림 행, Households와 FakeMailServer에 방문 알림, ProblemExpectations에 입력 오류의 기대 본문
├── notification/                              # VisitAlertRuleTest(새 파일), 009의 실행과 설정 테스트에 추가
│   └── security/                              # 009의 보안 경계 B1~B4에 추가
├── channel/mail/MailChannelTest.java          # 방문 알림의 제목과 본문
├── schema/NotificationSchemaTest.java         # 제약과 이미 있는 행 채우기
├── listing/security/                          # VisitLogSecurityTest, ListingLocationSecurityTest가 공유 기대 본문을 사용
├── screen/NotificationSettingsApiTest.java    # 필드 둘
└── user/LoginFlowTest.java                    # 첫 로그인의 기본값

web/
├── src/
│   ├── api/client.ts                          # 필드 둘
│   └── pages/
│       ├── NotificationSettingsPage.tsx       # 체크박스와 시점
│       └── ComplexDetailPage.tsx              # 빼기 알림 문장
└── tests/
    ├── unit/                                  # 알림 설정 화면, 메일 링크, 빼기 문구
    └── e2e/
        ├── interest-listings.spec.ts          # 빼기 알림 문구
        ├── trade-alerts.spec.ts               # 공유 도우미로 교체
        ├── visit-log.spec.ts                  # 빼기 알림 문구, 공유 도우미로 교체
        ├── support.ts                         # 몇 시간 뒤의 방문 일시로 매물 등록
        └── visit-alerts.spec.ts               # 새 파일. 대표 흐름과 360px
```

**Structure Decision**: 009가 만든 알림 모듈(`estate.notification`)과 알림 채널 모듈(`estate.channel`) 안에 추가합니다. 새 모듈이나 최상위 패키지는 없습니다. 매물과 기록 모듈과 가구 모듈은 알림 모듈의 공개 메서드 하나를 호출해 발송 기록을 삭제하고, 알림 모듈은 두 모듈의 테이블을 조회 어댑터로 읽기만 합니다([C4 컴포넌트](../../docs/architecture/c4-component.md#모듈-사이-규칙)).

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 고른 시점과 방문 일시의 경계, 시점 셋, 방문 알림 메일의 제목과 본문 | 새 파일 `src/test/java/estate/notification/VisitAlertRuleTest.java`(사유: 방문 알림의 규칙을 검증하는 기존 파일이 없음). 기존 `src/test/java/estate/channel/mail/MailChannelTest.java` |
| 서비스 | 실행 한 번의 시나리오(시점, 늦은 일정, 재발송, 일정 변경, 겹침), 제약과 이미 있는 행 채우기, 설정 저장 규칙, 보안 경계 B2, B3, B4 | 기존 `src/test/java/estate/notification/NotificationRunTest.java`, `NotificationSettingsTest.java`, `src/test/java/estate/schema/NotificationSchemaTest.java`, `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`, `NotificationCascadeSecurityTest.java`, `NotificationLeakSecurityTest.java` |
| HTTP | 새 필드의 조회와 저장, 입력 거절(B1), 첫 로그인의 기본값 | 기존 `src/test/java/estate/screen/NotificationSettingsApiTest.java`, `src/test/java/estate/notification/security/NotificationSettingSecurityTest.java`, `src/test/java/estate/user/LoginFlowTest.java` |
| 웹 화면 | 체크박스와 시점, 저장 본문과 문구, 늦은 응답(B5), 빼기 알림 문구, 메일 링크의 다섯 경우 | 기존 `web/tests/unit/notification-settings.test.tsx`, `notification-settings-security.test.tsx`, `complex-detail.test.tsx`, `listing-edit.test.tsx`, `listing-security.test.tsx`, `login.test.tsx` |
| 전체 흐름 | 방문 일시를 저장하면 메일이 오고 링크로 들어와 로그인 뒤 매물 상세를 보며, 시점을 바꾸면 그 시점 전에는 오지 않는 흐름 하나와 360px | 새 파일 `web/tests/e2e/visit-alerts.spec.ts`(사유: 방문 알림의 흐름을 검증하는 기존 e2e 파일이 없고, `trade-alerts.spec.ts`는 거래를 SQL로 넣는 다른 흐름임). 기존 `interest-listings.spec.ts`(빼기 알림 문구), `trade-alerts.spec.ts`(체크박스를 이름 없이 찾을 때만 수정) |

## 구현 전에 할 것

- 005부터 009까지가 `develop/v1`에 머지된 뒤 이 브랜치를 그 위로 rebase합니다. 마이그레이션의 가장 큰 번호가 V9인지 확인합니다.
- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 스물한 행을 먼저 수정해 머지합니다(constitution IV).
- 009가 실제로 만든 클래스, 메서드, 테스트의 이름이 이 문서와 다르면 tasks의 이름을 그때 코드에 맞춥니다.

## Complexity Tracking

위반이 없습니다.
