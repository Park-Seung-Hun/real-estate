# Implementation Plan: 009 거래 알림

**Branch**: `009-trade-alerts` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/009-trade-alerts/spec.md`

## Summary

관심 단지에 새 거래나 해제가 수집되면 가구 구성원에게 메일로 알리는 기능입니다. 예약 작업 하나가 003의 거래 이력을 읽어 수신자를 정하고, 발송 기록 행을 먼저 만든 뒤 SMTP로 메일을 보냅니다. 보내지 못한 행은 다음 실행이 조건을 다시 확인하고 재발송합니다. 사용자마다 거래 알림을 켜고 끄는 알림 설정 화면과 경로 하나(조회와 저장)를 추가하고, 로그인과 탈퇴에 알림 설정을 붙입니다. 테이블 둘, 인덱스 하나, 의존성 하나(`spring-boot-starter-mail`)를 추가합니다. 메일 서버가 설정되지 않으면 알림을 정하지도 보내지도 않고 나머지는 그대로 동작합니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 004와 같습니다

**Primary Dependencies**: 004와 같습니다(Spring Boot 4.1.2, Spring Security, Spring Data JPA, React, React Router, Vite). `org.springframework.boot:spring-boot-starter-mail`을 추가합니다(버전은 Spring Boot BOM). 알림 설정은 JPA로 조회하고 저장하며, 행이 없을 때 만드는 삽입과 발송 기록, 권고 잠금, 다른 모듈의 테이블 조회는 `JdbcClient`로 합니다([research R2](research.md#r2-모듈과-패키지))

**Storage**: PostgreSQL 18. `V9__trade_alerts.sql`로 `notification_setting`, `notification_delivery`를 만들고 `trade_history`에 인덱스를 추가합니다([data-model.md](data-model.md))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식(JUnit 5, MockMvc, Testcontainers PostgreSQL 18, `MutableClock`, Vitest, Testing Library, Playwright)에 가짜 메일 서버(JDK 소켓)를 추가합니다. e2e와 화면 확인의 가짜 메일 서버는 Mailpit 컨테이너입니다

**Target Platform**: 004와 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 수집 실행이 끝난 뒤 발송 간격의 두 배(기본 20분) 안에 메일이 메일 서버에 접수되면 됩니다(SC-001. 서비스가 실행 중이고, 메일 서버가 정상이고, 밀린 알림이 없고, 발송 실행 한 번이 발송 간격 안에 끝날 때). 메일 한 통은 접속 5초, 읽기와 쓰기 10초로 제한해 응답 없는 서버가 예약 작업을 막지 않게 합니다

**Constraints**: 같은 (사람, 거래, 종류)는 한 번(FR-008), 보내기 직전 조건 재확인(FR-010), 실행이 겹치지 않음(FR-012), 메일 서버가 없어도 시작(FR-013), 메일에 매물의 주소, 동, 호 없음(FR-007), 이메일 주소와 비밀번호가 로그에 없음(FR-023), 자동 테스트는 외부 서버 없이 실행, 휴대폰 폭에서 가로 스크롤 없음(FR-026)

**Scale/Scope**: API 경로 1개(메서드 둘), 화면 1개 추가, 화면 셋(관심 단지 목록, 단지 상세, 탈퇴 확인)의 버튼과 문구 추가, 예약 작업 1개

## 설정

| 설정 | 환경 변수 | 기본값 |
|---|---|---|
| `estate.mail.host` | `ESTATE_MAIL_HOST` | 없음(비면 알림을 정하지도 보내지도 않음) |
| `estate.mail.from` | `ESTATE_MAIL_FROM` | 없음(호스트가 있으면 필수) |
| `estate.mail.link-origin` | `ESTATE_PUBLIC_ORIGIN` | 없음(호스트가 있으면 필수. `https://`이거나 호스트가 `localhost`인 `http://`만) |
| `spring.mail.port` | `ESTATE_MAIL_PORT` | 587 |
| `spring.mail.username` | `ESTATE_MAIL_USERNAME` | 없음 |
| `spring.mail.password` | `ESTATE_MAIL_PASSWORD` | 없음 |
| STARTTLS 사용과 필수(`mail.smtp.starttls.enable`, `mail.smtp.starttls.required`) | `ESTATE_MAIL_STARTTLS` | true |
| `spring.mail.default-encoding` | | UTF-8 |
| `mail.smtp.ssl.checkserveridentity` | | true |
| `mail.smtp.connectiontimeout`, `mail.smtp.timeout`, `mail.smtp.writetimeout` | | 5초, 10초, 10초 |
| `estate.notification.interval` | `ESTATE_NOTIFICATION_INTERVAL` | `10m`(앞 실행이 끝난 뒤부터) |

`.env.example`에는 기본값이 있는 변수(`ESTATE_MAIL_PORT`, `ESTATE_MAIL_STARTTLS`, `ESTATE_NOTIFICATION_INTERVAL`)에 기본값을 적고 나머지만 비웁니다. 빈 값도 정해진 값이라 `application.yml`의 기본값이 적용되지 않기 때문입니다. 3일 기한은 설정이 아니라 설계 문서가 정한 상수입니다. 검사 규칙과 근거는 [research R1](research.md#r1-메일-발송-수단)에 있습니다.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 새로 읽는 외부 데이터가 없습니다. 003이 공식 API로 수집한 거래만 알립니다 | 통과 |
| II. 자체 화면 입력 | 알림 설정은 서비스의 화면에서 받습니다. 새 화면과 버튼이 늘어난 화면을 Playwright로 360px에서 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트와 예시는 가짜 단지 이름과 `example.com` 주소만 사용합니다. `.env.example`에는 환경 변수 이름과 기본값만 추가하고 계정 값의 자리는 비워 둡니다. 실제 발송 확인 결과에 메일 주소와 계정 값을 적지 않습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 판정 조건, 발송 순서, 권고 잠금, 삭제와 보존은 핵심 흐름과 데이터 모델 그대로입니다. 모듈과 포트는 C4 컴포넌트를, 계약은 API 공통 규칙을 따릅니다. 설계 문서가 이 plan에 맡긴 메일 발송 수단과, 다르거나 비어 있던 것은 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 스물아홉 행에 모았고 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 다섯 묶음([research R11](research.md#r11-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 데이터베이스가 걸린 테스트는 실제 PostgreSQL입니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 방문 알림의 열, 종류, 화면 항목을 만들지 않습니다. 포트 셋은 결정 기록 0003과 C4 컴포넌트가 정한 경계이고 그 밖의 인터페이스는 없습니다. 발송 업체를 고르는 자리, 채널 선택, 발송 상태 열, 전용 스레드를 만들지 않습니다. 인덱스는 003이 이 기능에 넘긴 것입니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, React(결정 기록 0016, 0017)를 그대로 사용하고 Kafka, Redis, Kubernetes를 사용하지 않습니다. 메일 의존성은 Spring Boot가 관리하는 버전입니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로와 표기 넷은 API 공통 규칙이 알림 설정에 정한 값과 같고, data-model의 테이블 둘은 설계 문서의 데이터 모델에서 009의 몫만 가져왔습니다. quickstart와 계약 예시에는 실제 데이터가 없습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/009-trade-alerts/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 설계 문서와 달라진 것
├── data-model.md        # 테이블 둘, 읽는 테이블, 삭제 연쇄
├── quickstart.md        # 화면과 메일 확인 순서
├── contracts/
│   └── openapi.yaml     # 알림 설정 경로 하나
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
build.gradle.kts                               # spring-boot-starter-mail
compose.yaml                                   # e2e 프로필에 mailpit
.env.example                                   # 환경 변수 이름과 기본값
scripts/test-value/spec-trace                  # 새 패키지 둘

src/main/java/estate/
├── notification/                              # 새 모듈: 알림
│   ├── application/
│   │   ├── NotificationSettings.java          # 없으면 만들기, 조회, 저장, 탈퇴 때 삭제(공개)
│   │   ├── RecipientAddresses.java            # 받을 주소 조회(공개)
│   │   ├── NotificationRun.java               # 스케줄러, 권고 잠금
│   │   ├── TradeAlertRule.java                # 판정 규칙(순수 함수)
│   │   ├── TradeAlertJudge.java               # 거래 알림 판정
│   │   └── Deliveries.java                    # 켠 시각 읽기, 발송 기록 만들기, 다시 확인, 보내기
│   ├── domain/                                # 알림 설정 엔티티와 리포지토리(JPA)
│   ├── port/                                  # 포트 셋과 주고받는 record
│   └── db/                                    # 거래 변경 수신 어댑터, 데이터베이스 조회 어댑터
├── channel/mail/                              # 새 모듈: 알림 채널
│   ├── MailChannel.java                       # 메일 어댑터
│   ├── TradeAlertMail.java                    # 제목과 본문
│   └── MailChannelProperties.java             # estate.mail 설정
├── screen/NotificationSettingScreenController.java # 알림 설정 조회와 저장
├── household/authz/Permission.java            # 권한 키 둘
└── user/application/
    ├── LoginService.java                      # 로그인 때 설정이 없으면 만들기
    └── WithdrawService.java                   # 탈퇴 때 설정과 발송 기록 삭제

src/main/resources/
├── application.yml                            # estate.mail, spring.mail, estate.notification
├── application-e2e.yml                        # Mailpit 주소, 짧은 간격
└── db/migration/V9__trade_alerts.sql

src/test/java/estate/
├── support/                                   # FakeMailServer(새로 만듦), 설정과 Reset, Complexes, HouseholdLock 보강
├── notification/                              # 규칙, 비교 테스트, 실행, 모듈 경계
│   └── security/                              # 보안 경계 B1~B4
├── channel/mail/                              # 메일 어댑터와 설정
├── schema/NotificationSchemaTest.java         # 제약과 이미 있는 사용자 채우기
├── user/                                      # 로그인 때 설정 행, 직접 삭제하는 테스트 수정
├── household/authz/PermissionTest.java        # 권한 키 표에 둘 추가
└── household/security/AccessAnnotationSecurityTest.java # 아직 없는 연산의 임시 목록

web/
├── src/
│   ├── api/client.ts                          # 알림 설정 조회와 저장
│   ├── App.tsx                                # 경로 /notification-settings
│   └── pages/
│       ├── NotificationSettingsPage.tsx       # 새 화면
│       ├── InterestListPage.tsx               # "알림 설정" 버튼
│       ├── ComplexDetailPage.tsx              # 빼기 알림 문장
│       └── WithdrawPage.tsx                   # 삭제되는 자료
├── scripts/e2e.sh                             # Mailpit 띄우고 정리
└── tests/
    ├── unit/                                  # 알림 설정 화면, 메일 링크, 문구가 바뀐 기존 테스트
    └── e2e/
        ├── support.ts                         # 전용 단지와 새 거래 넣기, 받은 메일 읽기
        ├── interest-listings.spec.ts          # 빼기 알림 문구
        ├── login.spec.ts                      # 탈퇴 문구
        └── trade-alerts.spec.ts               # 대표 흐름과 360px
```

**Structure Decision**: [C4 컴포넌트](../../docs/architecture/c4-component.md)의 알림 모듈과 알림 채널 모듈을 최상위 패키지 `estate.notification`, `estate.channel`로 둡니다. 의존은 알림 채널에서 알림으로만 갑니다. 알림 설정의 경로는 검증 여부(사용자 모듈)를 합치므로 화면 API 패키지 `estate.screen`에 둡니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 판정 규칙의 경계(같은 시각, 정확히 3일 전 수집), 권한 키 표, 메일 제목과 본문, 보냈는지 판단, 설정 검사와 가림, 알림 모듈이 알림 채널 모듈을 참조하지 않음 | 새 파일 `src/test/java/estate/notification/TradeAlertRuleTest.java`(사유: 알림 모듈의 규칙을 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/channel/mail/MailChannelTest.java`와 `MailChannelPropertiesTest.java`(사유: 메일 어댑터와 그 설정을 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/notification/ModuleBoundaryTest.java`(사유: 모듈 경계를 검증하는 기존 파일이 없음). 기존 `src/test/java/estate/household/authz/PermissionTest.java` |
| 서비스 | 어댑터와 판정의 비교(경계값 한 벌 포함), 실행 한 번의 시나리오(새 거래, 해제, 재발송, 기한, 예외, 겹침), 켠 시각의 동시 저장, 제약과 이미 있는 사용자 채우기, 보안 경계 B2, B3, B4 | 새 파일 `src/test/java/estate/notification/TradeAlertCandidatesTest.java`, `NotificationRunTest.java`, `NotificationSettingsTest.java`, `src/test/java/estate/schema/NotificationSchemaTest.java`, `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`, `NotificationCascadeSecurityTest.java`, `NotificationLeakSecurityTest.java`(사유: 새 모듈이라 기존 파일이 없고, 보안 경계는 구현 쪽 테스트와 따로 둠). |
| HTTP | 알림 설정 조회와 저장, 확인 순서와 본인(B1), 계약과 권한 표시 대조, 로그인 때의 설정 행 | 새 파일 `src/test/java/estate/screen/NotificationSettingsApiTest.java`(사유: 새 경로의 시나리오를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/notification/security/NotificationSettingSecurityTest.java`(사유: 새 경로의 보안 경계). 기존 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`, `src/test/java/estate/user/security/MeAccessSecurityTest.java`, `src/test/java/estate/user/LoginFlowTest.java` |
| 웹 화면 | 알림 설정 화면, 늦은 응답(B5), 목록의 버튼, 빼기 알림과 탈퇴 문구, 메일 링크의 네 경우 | 새 파일 `web/tests/unit/notification-settings.test.tsx`, `notification-settings-security.test.tsx`(사유: 새 화면이고 보안 경계는 따로 둠). 기존 `interest-list.test.tsx`, `complex-detail.test.tsx`, `withdraw.test.tsx`, `reauth.test.tsx`, `reauth-security.test.tsx`, `login.test.tsx` |
| 전체 흐름 | 관심 단지를 둔 사람이 새 거래의 메일을 받고 링크로 들어와 로그인 뒤 단지 상세를 보고, 알림을 끄면 다음 거래의 메일이 오지 않는 흐름 하나와 360px | 새 파일 `web/tests/e2e/trade-alerts.spec.ts`(사유: 메일을 거치는 흐름을 검증하는 기존 e2e 파일이 없음). 기존 `interest-listings.spec.ts`(빼기 알림 문구), `login.spec.ts`(탈퇴 문구) |

## 구현 전에 할 것

- 005부터 008까지가 `develop/v1`에 머지된 뒤 이 브랜치를 그 위로 rebase합니다. 마이그레이션 번호 V9가 가장 큰 번호인지 확인합니다.
- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표를 먼저 수정해 머지합니다(constitution IV).
- 009 계약이 브랜치에 들어온 때부터 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 핸들러 없는 연산 둘 때문에 실패합니다. 첫 구현 단계에서 임시 목록을 두고 두 연산이 생긴 단계에서 삭제합니다.
- `spring-boot-starter-mail`과 Mailpit 이미지를 다운로드해야 합니다.

## Complexity Tracking

위반이 없습니다.
