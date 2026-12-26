# Tasks: 009 거래 알림

**Input**: `specs/009-trade-alerts/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `009/FR-003: ...`, 시나리오는 `009/US1-1: ...`). 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/`의 공유 파일에 두고 복사하지 않습니다.
- 경계값은 그 규칙을 실행하는 가장 낮은 계층에서 한 번 검증합니다. 같은 시각과 수집 뒤 3일은 `TradeAlertRuleTest`가 봅니다. 같은 규칙을 SQL로 다시 적은 어댑터는 `TradeAlertCandidatesTest`의 fixture에 경계값 한 벌을 넣어 두 구현이 같은지 봅니다. 재발송 기한은 `Deliveries`의 SQL에만 있어 `NotificationRunTest`가 봅니다. 그 밖의 상위 계층은 대표 사례 하나만 둡니다.
- "보안 경계" 묶음(research R11의 B1~B5)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, API 공통 규칙, 데이터 모델, 핵심 흐름)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다. 계약 예시는 그 경우 하나의 값이고 같은 필드의 모든 경우 기대값으로 일반화하지 않습니다.
- 가짜 단지 이름("예시마을 1단지", 거래 알림 e2e는 "예시마을 9단지")과 `example.com` 주소만 사용합니다.
- 테스트 파일(`src/test`, `web/tests`)은 테스트를 맡은 쪽만 수정합니다. 그래서 구현 작업 줄에는 테스트 파일 수정을 넣지 않고 따로 둡니다. "구현과 다른 쪽이 작성" 또는 "수정"이라고 적은 작업은 보안 경계 테스트라 그 단계를 구현한 쪽이 맡지 않습니다.
- 알림 실행은 저절로 시작되지 않습니다(테스트의 간격은 1,000일). 테스트가 `NotificationRun`의 실행 메서드를 직접 호출합니다. 단지 추가, 가입, 켠 시각, 거래의 처음 발견 시각은 SQL로 서로 다르게 넣어 "뒤"의 조건을 분명히 합니다.

구현 단계(Setup, Foundational, US1~US4)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1~US4)입니다. 009는 나누지 않습니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 스물아홉 행을 모두 수정하고, 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. 대상: `docs/prd.md`(비기능 요구사항, 성공 기준), `docs/backlog.md`(009 행의 문장, 009 불릿), `docs/adr/0003-notification-channel.md`(결정, 상태 절), `docs/adr/0013-session.md`(첫 로그인 문장, 상태 절), `docs/adr/0016-base-stack.md`(결정 절의 직접 SQL 목록, 상태 절), `docs/architecture/c4-context.md`(그림, 외부 시스템 표), `docs/architecture/c4-container.md`(그림 둘), `docs/architecture/c4-component.md`(알림 발송기 그림과 표, 모듈 사이 규칙, 삭제 연쇄, API 서버 표, 알림 채널 포트, 화면별 컴포넌트, 정하지 않은 것), `docs/architecture/flows.md`(실행과 판정, 보내기와 재발송, 알림이 실패하면, 알림 발송기 테스트, 이 문서에서 정한 것, 정하지 않은 것), `docs/architecture/data-model.md`(`household_member`, `interest_complex`, `notification_setting`, `notification_delivery`, 알림 대상, 삭제와 보존), `docs/architecture/api-conventions.md`(응답에 담는 개인정보), `docs/design/wireframes.md`(알림 설정), `docs/improvement-candidates.md`(성능 표). 005~008이 `develop/v1`에 머지된 뒤에 한다
- [X] T002 `specs/009-trade-alerts/checklists/requirements.md`의 미완료 항목이 없는지, `src/main/resources/db/migration/`의 가장 큰 번호가 V9보다 작은지 확인한다(CLAUDE.md 구현 절, research R3). V9 이상이 있으면 다음 번호를 사용하고 이 기능의 문서에서 번호를 함께 바꾼다

---

## Phase 1: Setup

**Purpose**: 의존성과 설정, 검사 도구의 표, 계약 대조 테스트의 임시 목록

- [X] T003 설정 검사 테스트 `src/test/java/estate/channel/mail/MailChannelPropertiesTest.java`(research R1, R7, FR-013, FR-023): 호스트가 비면 발신 주소와 서비스 주소가 비어도 만들어지고 준비되지 않은 상태, 호스트가 있는데 발신 주소가 비었거나 메일 주소 형식이 아니면 예외, 서비스 주소가 비었거나, `https://`도 `http://localhost`도 아니거나(`http://example.com`, 호스트가 `localhost.example.com`인 `http://` 포함), 경로나 끝의 `/`가 있으면 예외, `https://example.com`과 `http://localhost:8080`은 됨, 모두 있으면 준비된 상태. 예외 메시지에는 설정 이름만 있고 값이 없으며, `toString`에 발신 주소가 없음 (단위, 새 파일, 사유: 메일 설정을 검증하는 기존 파일이 없음)
- [X] T004 `build.gradle.kts`에 `org.springframework.boot:spring-boot-starter-mail`을 추가하고, 설정 record `src/main/java/estate/channel/mail/MailChannelProperties.java`(`@ConfigurationProperties("estate.mail")`, 필드 `host`, `from`, `linkOrigin`)와 `src/main/resources/application.yml`의 절을 plan의 설정 표대로 만든다: `estate.mail.host` `${ESTATE_MAIL_HOST:}`, `estate.mail.from` `${ESTATE_MAIL_FROM:}`, `estate.mail.link-origin` `${ESTATE_PUBLIC_ORIGIN:}`, `estate.notification.interval` `${ESTATE_NOTIFICATION_INTERVAL:10m}`, `spring.mail.host` `${estate.mail.host}`, `spring.mail.port` `${ESTATE_MAIL_PORT:587}`, `spring.mail.username` `${ESTATE_MAIL_USERNAME:}`, `spring.mail.password` `${ESTATE_MAIL_PASSWORD:}`, `spring.mail.default-encoding` UTF-8, `spring.mail.properties`의 `mail.smtp.starttls.enable`과 `mail.smtp.starttls.required`(둘 다 `${ESTATE_MAIL_STARTTLS:true}`), `mail.smtp.ssl.checkserveridentity` true, `mail.smtp.connectiontimeout` 5000, `mail.smtp.timeout` 10000, `mail.smtp.writetimeout` 10000. `.env.example`에 환경 변수 여덟(`ESTATE_MAIL_HOST`, `ESTATE_MAIL_FROM`, `ESTATE_PUBLIC_ORIGIN`(이미 있으면 설명만 보탬), `ESTATE_MAIL_PORT`, `ESTATE_MAIL_USERNAME`, `ESTATE_MAIL_PASSWORD`, `ESTATE_MAIL_STARTTLS`, `ESTATE_NOTIFICATION_INTERVAL`)을 설명 한 줄씩과 함께 추가한다. `ESTATE_MAIL_PORT=587`, `ESTATE_MAIL_STARTTLS=true`, `ESTATE_NOTIFICATION_INTERVAL=10m`은 기본값을 적고 나머지 다섯은 비운다(빈 값은 `application.yml`의 기본값을 덮으므로 앞의 셋은 비우지 않는다고 설명에 적고, `ESTATE_PUBLIC_ORIGIN`의 설명에는 터널 프로필에서는 셸 환경 변수로 넘긴다고 적음). T003이 통과한다
- [X] T005 [P] `scripts/test-value/spec-trace`의 `PACKAGE_FEATURE`에 `notification`과 `channel`을 `009`로 추가한다
- [X] T006 [P] 계약 대조 테스트 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 연산의 임시 목록 `PENDING_009`(`get /api/v1/me/notification-settings`, `put /api/v1/me/notification-settings`)를 두고, 핸들러 없는 계약 연산이 이 목록과 정확히 같음을 확인하게 한다(FR-019). T035가 목록을 삭제하고 원래 검사로 되돌린다. 권한 키를 계약과 대조하는 보안 경계 테스트이므로 구현과 다른 쪽이 작성한다 (HTTP, 기존 파일)

---

## Phase 2: Foundational

**Purpose**: 테이블, 사용자마다 설정 행 하나, 테스트 지원. 이 단계가 끝나야 사용자 스토리를 시작합니다. 설정 행이 사용자 행을 참조하므로 로그인과 탈퇴를 이 단계에서 함께 수정합니다.

- [X] T007 테이블 테스트 `src/test/java/estate/schema/NotificationSchemaTest.java`(data-model, FR-008, FR-015, US1-9): `notification_delivery`의 (`user_id`, `trade_id`, `kind`) 유니크 제약과 종류 두 값 밖의 거절, 비울 수 없는 열, 두 외래 키(사용자 쪽의 이름은 `notification_delivery_user_id_fkey`), `notification_setting`의 기본 키. 이미 있는 사용자: 테스트 데이터베이스의 다른 스키마에 V9보다 작은 가장 큰 번호까지 적용하고 사용자 둘을 넣은 뒤 V9를 적용하면 둘 다 켠 시각이 있는 설정 행이 하나씩 있음(번호는 마이그레이션 목록에서 구함). 넣은 발송 기록은 테스트의 앞뒤로 삭제한다(`trade` 행을 모두 삭제하는 기존 테스트가 외래 키에 걸리지 않게 함) (서비스, 새 파일, 사유: 새 테이블의 제약과 채우기를 검증하는 기존 파일이 없음)
- [X] T008 마이그레이션 `src/main/resources/db/migration/V9__trade_alerts.sql`을 data-model대로 만든다: `notification_setting`(`user_id` bigint 기본 키 `notification_setting_pkey`이고 `"user"(id)` 참조, `trade_alert_on_at` timestamptz 비울 수 있음), 시퀀스 `notification_delivery_id_seq`, `notification_delivery`(`id` bigint 기본 키, `user_id` bigint not null이고 제약 `notification_delivery_user_id_fkey`로 `"user"(id)` 참조, `kind` text not null과 `notification_delivery_kind_check (kind in ('거래 신규', '거래 해제'))`, `trade_id` bigint not null `trade(id)` 참조, `created_at` timestamptz not null, `sent_at` timestamptz 비울 수 있음, `notification_delivery_user_trade_kind_key unique (user_id, trade_id, kind)`), `insert into notification_setting select id, now() from "user"`, 인덱스 `trade_history_observed_at_idx (observed_at)`. 방문 알림의 열과 종류는 만들지 않는다. T007이 통과한다
- [X] T009 가짜 메일 서버 `src/test/java/estate/support/FakeMailServer.java`(research R11): JDK 소켓으로 된 정적 서버 하나. 수신자마다 정상, 거절(5xx 응답에 그 주소를 넣음), 접속 끊기, 응답 없음(본문까지 받아 기록하고 접수 응답을 보내지 않음)을 정하고, 받은 메일(수신자, 제목, 본문)을 받은 순서로 기록하며 `reset()`으로 비운다. 메일 해석은 `MimeMessage`를 사용한다. `src/test/java/estate/support/TestSupportConfiguration.java`에서 `estate.mail.host`(localhost), `spring.mail.port`(이 서버), `estate.mail.from`(`alerts@example.com`), `estate.mail.link-origin`(`https://example.com`), STARTTLS false, `mail.smtp.timeout` 1000을 채우고, `src/test/java/estate/support/IntegrationTest.java`에 `estate.notification.interval=1000d`를 추가한다. `src/test/java/estate/support/LoginIntegrationTest.java`의 `Reset`은 앞 기능이 추가한 삭제를 그대로 두고 맨 앞에서 `notification_delivery`를 모두 삭제하며 `FakeMailServer.reset()`을 호출한다 (HTTP, 새 파일, 사유: SMTP의 가짜 서버가 없음)
- [X] T010 테스트 지원 보강: `src/test/java/estate/support/Complexes.java`에 처음 발견한 시각을 정하는 거래와 거래 이력(`change_type`, `observed_at`)을 넣는 메서드, 추가 시각을 정하는 관심 단지 메서드를 추가하고 `deleteRecorded`가 거래보다 이력을 먼저 삭제하게 한다. `src/test/java/estate/support/HouseholdLock.java`에 `notification_setting` 행의 `for update` 잠금을 획득하는 메서드와 커밋하지 않은 `notification_delivery` 행을 넣어 두는 메서드를 추가한다 (HTTP와 서비스, 기존 파일)
- [X] T011 B3(탈퇴 몫) `src/test/java/estate/notification/security/NotificationCascadeSecurityTest.java`(FR-021, FR-022, US3-8, US3-9): 두 사람에게 설정과 발송 기록(보낸 것과 보내지 못한 것)이 있을 때 한 사람이 탈퇴하면 그 사람의 설정, 발송 기록, 사용자 행이 없고 다른 사람의 행은 값까지 그대로. 가구 구성원이라 409로 거절된 탈퇴와 재인증이 필요한 탈퇴는 아무 행도 바꾸지 않음. 가구 나가기, 구성원 제거, 가구 삭제 뒤 관련된 사람 모두의 설정과 발송 기록이 값까지 그대로이고, 나간 사람이 다른 가구의 초대를 수락해도 설정이 그대로. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 새 파일, 사유: 알림 테이블의 삭제와 보존을 구현 쪽 테스트와 따로 둠)
- [X] T012 JPA 엔티티 `src/main/java/estate/notification/domain/NotificationSetting.java`와 `src/main/java/estate/notification/domain/NotificationSettingRepository.java`, `src/main/java/estate/notification/application/NotificationSettings.java`의 `ensure(userId)`(호출한 쪽의 트랜잭션에서 행이 없으면 켠 시각이 `Clock`의 지금인 행을 `on conflict (user_id) do nothing`으로 만듦)와 `deleteAllOf(userId)`(`notification_delivery`, `notification_setting` 순서)를 만든다. `src/main/java/estate/user/application/LoginService.java`가 사용자 행을 저장하거나 찾은 뒤 로그인마다 `ensure`를, `src/main/java/estate/user/application/WithdrawService.java`가 멤버십 확인 뒤이고 세션 삭제 앞인 자리에서 `deleteAllOf`를 호출한다. 앞 기능이 추가한 연쇄 단계는 그대로 두고 알림 테이블의 단계만 추가한다(research R9). 가구 삭제, 나가기, 제거 코드는 수정하지 않는다. T011이 통과한다
- [X] T013 사용자 행을 SQL로 직접 삭제하는 기존 테스트를 수정한다: `src/test/java/estate/user/security/MeAccessSecurityTest.java`의 `sessionWithoutUserRowIs401`은 사용자 행을 삭제하기 전에 그 사람의 `notification_setting`을 삭제한다(확인하는 동작과 이름은 그대로). 전체 서버 테스트로 새 외래 키에 걸리는 다른 테스트가 있는지 찾아 같은 방식으로 수정한다. `MeAccessSecurityTest`는 보안 경계 테스트라 구현과 다른 쪽이 수정한다 (HTTP와 서비스, 기존 파일)
- [X] T014 [P] 로그인 테스트를 `src/test/java/estate/user/LoginFlowTest.java`에 추가(FR-015, US1-9): 처음 로그인하면 켠 시각이 로그인 시각인 설정 행이 하나 생기고, 다시 로그인해도 켠 시각이 바뀌지 않으며, 끈 사람이 다시 로그인해도 꺼진 그대로. 사용자 행만 있고 설정 행이 없는 사람이 다시 로그인하면 켠 시각이 그 로그인 시각인 행이 생김 (HTTP, 기존 파일)

**Checkpoint**: 사용자마다 설정 행이 하나 있고 탈퇴가 그 행을 함께 삭제합니다. 앞 기능의 서버 테스트가 모두 통과합니다. `PENDING_009`에는 두 연산이 있습니다.

---

## Phase 3: User Story 1 - 관심 단지에 새 거래나 해제가 신고되면 메일을 받는다 (Priority: P1)

**Goal**: 실행 한 번이 거래 이력에서 수신자를 정하고 메일을 보냅니다.

**Independent Test**: 가짜 거래 이력과 가짜 메일 서버로 구성원마다 한 통씩 오는지, 받으면 안 되는 경우에 오지 않는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T015 [US1] B2(판정 몫) `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`(FR-001, FR-003, FR-005, SC-004, US1-4~US1-6, US1-8, US1-9): 관심 단지의 새 거래를 넣고 실행했을 때 메일 0통과 발송 기록 0행인 경우를 각각 확인하고, 같은 실행에서 조건을 만족하는 사람 한 명에게는 한 통이 감을 함께 본다. 경우: 어느 가구도 관심 단지로 두지 않은 단지, 다른 가구 사람, 나간 사람, 제거된 사람, 삭제된 가구의 사람, 거래 알림을 끈 사람, 검증되지 않은 사람, 뺀 단지, 켠 시각이 이력보다 뒤인 사람(이 기능이 적용되기 전에 수집된 거래와 같은 경우), 이력 뒤에 껐다 켠 사람, 이력 뒤에 관심 단지로 추가한 가구, 이력 뒤에 뺐다 다시 추가한 단지, 이력 뒤에 들어온 사람과 나갔다 다시 들어온 사람. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 새 파일, 사유: 수신자의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠)
- [X] T016 [US1] B4 `src/test/java/estate/notification/security/NotificationLeakSecurityTest.java`(FR-007, FR-023, SC-005, US1-3, US3-11): 가짜 주소, 동, 호가 든 매물이 있는 가구의 거래 알림 메일 제목과 본문에 그 값이 없음. `OutputCaptureExtension`으로 성공, 거절(거절 응답에 수신 주소가 있음), 접속 끊김, 시간 초과의 실행과, `JavaMailSender`가 인증 실패를 던지게 해 만든 메일 어댑터의 호출에서 로그에 수신 주소, 발신 주소, 메일 서버 비밀번호가 없고, 실패는 발송 기록 번호와 예외 클래스 이름이 있는 WARN으로 남음. `estate`와 `org.springframework.mail` 로거를 DEBUG로 바꾼 경우도 본다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 새 파일, 사유: 메일과 로그의 유출을 검증하는 기존 파일이 없음)

### 구현

- [X] T017 [P] [US1] 판정 규칙 테스트 `src/test/java/estate/notification/TradeAlertRuleTest.java`(research R4, FR-002~FR-005): `candidate`는 `신규`와 `해제`만, `등기`와 `사라짐`은 아님, `observed_at`과 `first_seen_at`이 다르면 아님, 정확히 3일 전은 맞고 그보다 1마이크로초 전은 아님. `receives`는 세 시각 각각이 `observed_at`과 같으면 아니고 1마이크로초 앞서면 맞음, 켠 시각이 비면 아님, 검증되지 않으면 아님 (단위, 새 파일, 사유: 알림 모듈의 규칙을 검증하는 기존 파일이 없음)
- [X] T018 [US1] 포트와 규칙을 만든다: `src/main/java/estate/notification/port/`의 `AlertKind`(저장 값 `거래 신규`, `거래 해제`), `NotificationMessage`(발송 기록 번호, 수신자 번호, 종류, 단지 번호와 이름, 계약일, 전용면적, 층, 금액), `NotificationChannel`(`boolean ready()`, `boolean send(NotificationMessage)`), `TradeChange`와 `TradeChangeSource`(`changes(now)`), `Recipient`와 `TradeDetail`과 `AlertLookup`(`recipients(complexId)`, `trade(tradeId)`, `loginEmail(userId)`(암호문)), 그리고 `src/main/java/estate/notification/application/TradeAlertRule.java`(research R4의 함수 셋). T017이 통과한다
- [X] T019 [US1] 어댑터 `src/main/java/estate/notification/db/DbTradeChangeSource.java`와 `src/main/java/estate/notification/db/DbAlertLookup.java`를 data-model "읽기만 하는 테이블" 표의 조건으로 만든다. 거래 변경 수신 어댑터는 그 종류의 발송 기록이 없는 수신자가 한 명이라도 있는 이력만 반환한다
- [X] T020 [US1] 판정 `src/main/java/estate/notification/application/TradeAlertJudge.java`와 발송 기록 `src/main/java/estate/notification/application/Deliveries.java`의 켠 시각 읽기와 만들기를 만든다(research R2, R4, R6). 판정은 켠 시각을 `Deliveries`의 SQL로 읽고 `NotificationSettings`를 호출하지 않는다. 만들기는 `insert ... on conflict on constraint notification_delivery_user_trade_kind_key do nothing` 한 문장이고, 원인 `PSQLException`의 SQLSTATE가 23503이고 제약 이름이 `notification_delivery_user_id_fkey`인 오류만 그 행을 건너뛴다. 다른 무결성 오류와 예외는 그대로 던져 실행을 멈춘다. 트랜잭션을 열지 않아 행마다 커밋된다
- [X] T021 [US1] 비교 테스트 `src/test/java/estate/notification/TradeAlertCandidatesTest.java`(FR-002~FR-005, SC-002, US1-5, US1-7): 핵심 흐름의 fixture 열한 경우(거래 알림을 끈 사람, 켠 시각이 이력보다 뒤인 사람, 이력 뒤에 들어온 구성원, 이력 뒤에 관심 단지로 둔 가구, 다시 보인 키, `등기` 이력, `사라짐` 이력, 이미 발송 기록이 있는 조합, 검증되지 않은 사람, 건수가 늘어난 기존 키, 수집된 지 3일이 지난 이력)와 조건을 만족하는 `신규`, `해제`를 넣는다. 두 구현이 경계에서도 같은지 보도록 경계값 한 벌도 넣는다: 수집된 지 정확히 3일인 이력(포함), 그보다 1마이크로초 오래된 이력(빠짐), 추가 시각, 들어온 시각, 켠 시각이 각각 이력의 수집 시각과 같은 사람 셋(빠짐). 경계의 경우마다 단지와 사람을 따로 두어 이력의 집합에서 차이가 보이게 한다. 어댑터가 반환한 이력의 집합과, 모든 이력을 판정에 주었을 때 행이 새로 생긴 이력의 집합이 같고, 그 집합이 기대한 이력과 같음 (서비스, 새 파일, 사유: 어댑터와 판정의 두 조건을 비교하는 기존 파일이 없음)
- [X] T022 [P] [US1] 메일 어댑터 테스트 `src/test/java/estate/channel/mail/MailChannelTest.java`(research R7, FR-007, FR-013, US4-1): 새 거래와 해제의 제목과 본문이 R7 표와 같음(84.97, 소수 넷째 자리 면적의 반올림, 쉼표가 붙은 금액, 음수 층 `-1층`), 링크가 `{link-origin}/complexes/{단지 번호}`, 단지 이름의 줄바꿈이 공백으로 바뀌고 메일 머리글이 늘지 않음, 호스트가 비면 `ready()`가 거짓이고 만들 때 WARN 한 줄 (단위, 새 파일, 사유: 메일 어댑터를 검증하는 기존 파일이 없음)
- [X] T023 [US1] 받을 주소 조회 `src/main/java/estate/notification/application/RecipientAddresses.java`(`emailOf(userId)`, `AlertLookup.loginEmail`의 암호문을 AAD `user.login_email:{번호}`로 복호화)와 메일 어댑터 `src/main/java/estate/channel/mail/MailChannel.java`, `src/main/java/estate/channel/mail/TradeAlertMail.java`를 만든다. `send`는 예외를 던지지 않고 실패면 거짓이며, 로그는 research R7의 표를 따른다("알림 발송 실패", 발송 기록 번호, 예외 클래스 이름). 준비되지 않았으면 시작할 때 WARN 한 줄. T022가 통과한다
- [X] T024 [US1] `src/main/java/estate/notification/application/Deliveries.java`에 보내기(`sent_at`이 빈 행을 번호 순서로 읽어 메시지를 만들고 보낸 뒤 `sent_at` 기록)를, `src/main/java/estate/notification/application/NotificationRun.java`에 실행(`ready()` 확인, 후보 읽기, 판정, 보내기, 끝의 INFO 한 줄)과 `@Scheduled(fixedDelayString, initialDelayString)`(둘 다 `${estate.notification.interval}`)을 만든다(research R5). 두 클래스는 `NotificationChannel`을, `Deliveries`는 `AlertLookup`도 생성자로 받아 테스트가 다른 채널과 조회로 만들 수 있게 한다. 잠금, 보내기 전 다시 확인, 기한, 행마다 예외 처리는 US3이 추가한다. T015, T016이 통과한다

### 시나리오 테스트

- [X] T025 [P] [US1] 서버 `src/test/java/estate/notification/NotificationRunTest.java`: US1-1과 FR-006(구성원 둘에게 한 통씩, 로그인으로 저장한 주소가 메일의 수신자와 같음, 본문 값), US1-2(해제), US1-10과 FR-004(수집된 지 나흘인 거래는 오지 않고 이틀인 거래는 옴. 경계값은 T017과 T021이 봄. 이메일이 나중에 검증된 경우 포함), FR-001(같은 단지의 거래 둘이면 한 사람에게 두 통) (서비스, 새 파일, 사유: 알림 실행의 시나리오를 검증하는 기존 파일이 없음)
- [X] T026 [P] [US1] 모듈 경계 테스트 `src/test/java/estate/notification/ModuleBoundaryTest.java`(FR-027, 결정 기록 0003, research R2): `src/main/java/estate/notification` 아래 자바 파일이 하나 이상 있고 어디에도 `estate.channel`이 없음 (단위, 새 파일, 사유: 모듈 경계를 검증하는 기존 파일이 없음)

**Checkpoint**: 관심 단지의 새 거래와 해제가 메일로 갑니다. 전체 서버 테스트가 통과합니다. 보내기 전 다시 확인과 잠금이 없으므로 이 상태는 배포하지 않습니다.

---

## Phase 4: User Story 2 - 알림 설정에서 거래 알림을 켜고 끈다 (Priority: P1)

**Goal**: 관심 단지 목록에서 알림 설정 화면을 열어 자기 거래 알림을 켜고 끕니다.

**Independent Test**: 두 사람이 있는 가구에서 한 사람만 끄고 새 거래를 넣어 끈 사람에게만 오지 않는지, 다시 켜면 켠 뒤의 거래부터 오는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T027 [US2] B1 `src/test/java/estate/notification/security/NotificationSettingSecurityTest.java`(FR-019, US2-2, US2-6, US2-7): 조회와 저장 모두 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`. 저장은 틀린 본문이어도 401, 403 `ORIGIN_REJECTED`, 403 `NO_HOUSEHOLD`가 400보다 먼저. owner와 member 모두 200과 204. 한 사람의 저장이 같은 가구와 다른 가구 사람의 행을 바꾸지 않고, 조회는 이미 있는 행을 바꾸지 않음. 계약 `UpdateNotificationSettings`의 `type: boolean`, `required: [tradeAlertOn]`, `additionalProperties: false`대로 글자 `"true"`, 숫자 1, null, 필드 없음은 400 `#/tradeAlertOn`, 알 수 없는 필드(`userId` 포함)와 깨진 JSON과 빈 본문은 400 `#`이고 모두 행이 그대로. 조회 응답의 필드가 `tradeAlertOn`과 `emailVerified` 둘뿐임. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 새 파일, 사유: 새 경로의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠)
- [X] T028 [P] [US2] B1: 권한 키 표 `src/test/java/estate/household/authz/PermissionTest.java`에 `notification_setting:read`와 `notification_setting:write`(둘 다 owner와 member 허용, 결정 기록 0011)를 추가하고(FR-019) 이름의 상수 수를 그때의 값으로 맞춘다. 바꾼 이름에는 `009/FR-019`를 적는다. 고정한 표라 T033이 키를 추가하면 이 수정 없이는 실패한다. 구현과 다른 쪽이 작성 (단위, 기존 파일)
- [X] T029 [P] [US2] `web/tests/unit/api-mock.ts`가 `GET`과 `PUT /api/v1/me/notification-settings`의 응답을 흉내 낼 수 있게 한다(FR-017). T030과 T038이 사용한다 (웹 화면, 기존 파일)
- [X] T030 [US2] B5 `web/tests/unit/notification-settings-security.test.tsx`(FR-025, US2-6): 조회와 저장의 401은 로그인 화면, 403 `NO_HOUSEHOLD`는 가구 없음 화면. 화면을 떠난 뒤 온 조회 응답과 저장 응답(200, 204, 500)은 옮겨 간 화면을 바꾸지 않음. 떠난 뒤 온 401과 403 `NO_HOUSEHOLD`는 조회와 저장 각각에서 같은 로그인 세션이면 로그인 화면과 가구 없음 화면. 로그아웃하고 다른 사람이 로그인한 뒤 온 앞 사람의 응답은 401과 403 `NO_HOUSEHOLD`도 버림. 붙잡은 요청은 나간 것을 먼저 기다린다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 새 파일, 사유: 새 화면의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠)

### 구현

- [X] T031 [US2] 켠 시각 테스트 `src/test/java/estate/notification/NotificationSettingsTest.java`(FR-016, US2-10): 꺼진 상태에서 켜면 지금, 켜진 채로 켜면 그대로, 끄면 비움. 꺼진 행을 다른 연결이 잠근 동안 켜기 둘을 차례로 기다리게 하고(둘 사이에 `MutableClock`을 옮김) 놓으면 켠 시각이 먼저 줄 선 요청의 시각. 켜진 행에서 끄기와 켜기를 차례로 세우면 켠 시각이 뒤 요청의 시각이고, 켜기와 끄기 순서면 비어 있음 (서비스, 새 파일, 사유: 알림 설정의 저장 규칙을 검증하는 기존 파일이 없음)
- [X] T032 [US2] `src/main/java/estate/notification/application/NotificationSettings.java`에 조회와 저장을 추가한다(research R8). 조회는 행이 없으면 만들지 않고 켜짐을 반환한다. 저장은 `ensure`를 먼저 호출하고 `NotificationSettingRepository`의 `for update` 조회로 행을 잠근 뒤 엔티티의 켠 시각을 바꾼다. T031이 통과한다. 켜진 채로 켜도 켠 시각을 바꾸는 구현과 행을 잠그지 않고 읽는 구현에서 T031이 실패하는지 변이로 확인하고 되돌린다
- [X] T033 [US2] `src/main/java/estate/household/authz/Permission.java`에 `notification_setting:read`와 `notification_setting:write`(owner와 member 모두)를 추가하고, `src/main/java/estate/screen/NotificationSettingScreenController.java`에 `GET`과 `PUT /api/v1/me/notification-settings`를 만든다(contracts/openapi.yaml, research R8): 검증 여부는 `UserProfiles.find`, 본문의 `tradeAlertOn`은 노드로 받아 참거짓이 아니면 400 `#/tradeAlertOn` "거래 알림을 켤지 끌지 골라 주세요.". 행이 없을 때의 기본값은 T032의 조회가 반환하므로 여기에 분기를 두지 않는다. T027과 T028이 통과한다
- [X] T034 [P] [US2] 서버 `src/test/java/estate/screen/NotificationSettingsApiTest.java`: US2-2(끄고 다시 조회하면 꺼져 있음), US2-5(검증되지 않은 사람은 `emailVerified` 거짓이고 저장 204), FR-015(구성원의 설정 행을 SQL로 삭제한 뒤 조회하면 200에 `tradeAlertOn`이 참이고 행은 여전히 없음. 삭제한 뒤 켜고 저장하면 204이고 켠 시각이 지금인 행이 하나, 끄고 저장하면 204이고 꺼진 행이 하나) (HTTP, 새 파일, 사유: 새 경로의 시나리오를 검증하는 기존 파일이 없음)
- [X] T035 [US2] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_009`를 삭제하고 핸들러 없는 계약 연산이 비었는지 보는 원래 검사로 되돌린다(FR-019). 보안 경계 테스트라 구현과 다른 쪽이 수정하고, 검사가 T006 전과 같은지 확인한다 (HTTP, 기존 파일)
- [X] T036 [US2] `web/src/api/client.ts`에 알림 설정 조회와 저장을, `web/src/App.tsx`에 경로 `/notification-settings`(가구가 있을 때만)를, `web/src/pages/NotificationSettingsPage.tsx`에 화면을 만든다(research R10의 동작과 문구 표): `<`, 제목, 받는 주소 안내, 검증되지 않은 이메일 안내, 체크박스와 설명, "저장", "저장했습니다."와 "잠시 후 다시 시도해 주세요.". T030이 통과한다
- [X] T037 [US2] `web/src/pages/InterestListPage.tsx`의 "단지 추가" 아래, "가족 초대" 앞에 "알림 설정" 버튼을 추가하고, `web/src/pages/ComplexDetailPage.tsx`의 빼기 알림 문장 뒤에 "이 단지의 거래 알림은 멈춥니다."를 추가한다(앞 문장은 그때 있는 것을 그대로 둠)

### 시나리오 테스트

- [X] T038 [P] [US2] 화면 `web/tests/unit/notification-settings.test.tsx`: US2-1(문구와 저장된 체크 상태, `<`로 목록), US2-2(저장 요청의 본문과 "저장했습니다."), US2-5와 FR-018(안내가 검증되지 않은 사람에게만 보이고 저장이 됨), US2-8(500과 연결 끊김에서 안내와 고른 상태가 남고 다시 저장됨, 조회 실패 안내), US2-11(체크를 바꾸면 "저장했습니다."가 사라짐, 저장이 진행되는 동안 바꾸면 성공해도 보이지 않음, 나갔다 다시 열면 저장된 상태), FR-017(저장 중 다시 눌러도 요청이 한 번) (웹 화면, 새 파일, 사유: 새 화면을 검증하는 기존 파일이 없음)
- [X] T039 [P] [US2] 기존 화면 테스트를 수정한다: `web/tests/unit/interest-list.test.tsx`에 US2-1("알림 설정" 버튼이 알림 설정 화면을 엶. 목록이 비었을 때도 있음)을 추가하고, `web/tests/unit/complex-detail.test.tsx`의 빼기 알림 문구 상수에 새 문장을 추가하고 이름에 `009/US2-9 009/FR-020`을 추가한다 (웹 화면, 기존 파일)
- [X] T040 [P] [US2] `web/tests/e2e/interest-listings.spec.ts`와 `web/tests/e2e/visit-log.spec.ts`의 빼기 알림 기대 문구 끝에 "이 단지의 거래 알림은 멈춥니다."를 추가한다(US2-9, FR-020). 알림 글자 전체를 비교해 T037 뒤에는 이 수정 없이 실패한다. 앞 문장은 그때 화면에 있는 것을 따른다 (전체 흐름, 기존 파일)
- [X] T041 [P] [US2] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가: US2-2(한 사람만 끄면 다른 구성원에게만 옴), US2-3(끈 동안 수집된 거래는 켠 뒤에도 오지 않고 켠 뒤의 거래는 옴), US2-4(켜진 채로 다시 저장해도 앞에 수집된 거래가 옴). 설정은 저장 메서드로 바꾼다 (서비스, 기존 파일)

**Checkpoint**: 거래 알림을 각자 켜고 끌 수 있습니다. `PENDING_009`가 없어지고 전체 서버 테스트가 통과합니다.

---

## Phase 5: User Story 3 - 같은 알림은 한 번만 오고, 보내지 못한 알림은 다시 온다 (Priority: P1)

**Goal**: 실행이 겹치거나 실패해도 알림이 빠지거나 거듭 가지 않고, 보내기 직전에 조건을 다시 확인합니다.

**Independent Test**: 가짜 메일 서버를 실패하게 했다 되살려 남은 알림이 한 번씩 오는지, 그사이 조건이 바뀐 사람에게 가지 않는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T042 [US3] B2(보내기 전 몫)를 `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`에 추가(FR-010, SC-004, US3-4, US3-5, US3-9): 조건을 만족해 발송 기록이 생겼지만 `sent_at`이 빈 상태에서 하나씩 바꾸고, 바꾸는 일이 끝난 뒤 실행을 시작하면 메일 0통이고 `sent_at`이 빈 채 남음. 바꾸는 것: 나감, 제거됨, 가구 삭제, 끔, 관심 단지에서 뺌, 검증되지 않음으로 바뀜, 껐다 켬, 뺐다 다시 추가, 나갔다 다시 들어옴, 나간 뒤 다른 가구에 들어감(그 가구의 관심 단지에 같은 단지가 있어도 들어온 시각이 뒤라 오지 않음). 바뀌지 않은 다른 구성원에게는 같은 실행에서 감. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)
- [X] T043 [US3] B3(겹침 몫)를 `src/test/java/estate/notification/security/NotificationCascadeSecurityTest.java`에 추가(FR-021, US3-8): 커밋하지 않은 발송 기록 행이 있는 동안 그 사람의 탈퇴가 잠금을 기다리고, 커밋되면 탈퇴가 204로 끝나며 그 사람의 설정, 발송 기록, 사용자 행이 없음. 탈퇴가 끝난 뒤 시작한 실행은 그 사람에게 메일을 보내지 않음. 반대로 다른 연결이 사용자 행을 잠그고 같은 트랜잭션에서 그 사람의 `household_member`, `notification_setting`, 사용자 행을 이 순서로 삭제한 채 커밋하지 않은 동안(그 사람은 초대를 만든 적이 없는 member) 실행을 시작하면 만들기가 기다리고, 커밋되면 그 사람의 발송 기록 없이 실행이 끝나며 같은 거래의 다른 수신자에게는 행이 생기고 메일이 감. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)

### 구현

- [X] T044 [US3] `src/main/java/estate/notification/application/Deliveries.java`의 보내기에 기한(`created_at`이 `TradeAlertRule.oldest(now)`보다 앞선 행은 읽지 않음), 보내기 전 다시 확인(`AlertLookup.recipients`와 `TradeAlertRule.receives`), 행마다 예외 처리(읽기, 메일 발송, 보낸 시각 기록의 예외를 그 행에서 받아 클래스 이름만 로그, 다음 행으로)를 추가한다(research R6). T042가 통과한다
- [X] T045 [US3] `src/main/java/estate/notification/application/NotificationRun.java`에 권고 잠금을 추가한다(research R5): 전용 연결 하나에서 `pg_try_advisory_lock`, 획득하지 못하면 끝, 모든 경로에서 같은 연결로 `pg_advisory_unlock`(try-with-resources의 자원). 실행 전체를 트랜잭션으로 감싸지 않는다. T043이 통과한다. `WithdrawService`의 사용자 행 잠금을 없앤 구현과 만들기의 사용자 외래 키 위반을 건너뛰지 않는 구현에서 T043이 실패하는지 변이로 확인하고 되돌린다
- [X] T046 [US3] 메일 접수 판단 테스트를 `src/test/java/estate/channel/mail/MailChannelTest.java`에 추가(FR-008, FR-009, SC-003, research R7): 가짜 `JavaMailSender`가 실패한 메일 목록이 빈 `MailSendException`을 던지면 `send`가 참, 실패한 메일 목록이 있는 `MailSendException`과 인증 실패를 던지면 거짓 (단위, 기존 파일)
- [X] T047 [US3] `src/main/java/estate/channel/mail/MailChannel.java`에서 실패한 메일 목록이 빈 `MailSendException`을 보냄으로 판단한다(research R7). T046이 통과한다
- [X] T048 [P] [US3] 탈퇴 문구를 확인하는 기존 테스트의 기대값에 "알림 설정, 알림 발송 기록"을 추가한다(FR-021, research R10의 문구. 앞 기능이 추가한 자료가 있으면 그대로 둠): `web/tests/unit/withdraw.test.tsx`(이름에 `009/FR-021`을 추가), `web/tests/unit/reauth.test.tsx`, `web/tests/unit/reauth-security.test.tsx`, `web/tests/e2e/login.spec.ts`. `reauth-security.test.tsx`는 보안 경계 테스트라 구현과 다른 쪽이 문구 상수만 수정한다 (웹 화면과 전체 흐름, 기존 파일)
- [X] T049 [P] [US3] `web/src/pages/WithdrawPage.tsx`의 삭제되는 자료에 "알림 설정, 알림 발송 기록"을 추가한다(research R10의 문구. 앞 기능이 추가한 자료가 있으면 그대로 둠). T048의 웹 화면 테스트가 통과한다

### 시나리오 테스트

- [X] T050 [US3] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가: US3-1(여러 번 실행해도 한 통, 한 행. SC-003), US3-2와 FR-011(한 사람만 거절되면 다른 사람에게는 가고, 다음 실행에서 거절된 사람에게만 감), US3-3과 FR-009(`created_at`에서 정확히 3일이면 오고 1마이크로초 넘으면 오지 않음. 이 기한은 SQL에만 있어 여기서 경계를 봄), FR-009(보내지 못한 알림 셋을 `created_at`은 모두 같게, 번호가 큰 행부터 삽입해 두면 번호가 작은 것부터 도착하고, 맨 앞의 메일이 거절돼도 뒤의 둘이 감. 보내는 순서의 기준은 번호 하나이고, 삽입한 차례로 읽는 구현에서는 실패함), FR-014와 SC-003(메일 서버가 본문을 받고 접수 응답을 주지 않으면 시간 제한 안에 실패해 `sent_at`이 비고 다음 메일이 가며, 다음 실행이 같은 메일을 다시 보냄), FR-006(보내지 못한 사이에 로그인 이메일이 바뀌면 바뀐 주소로 감), FR-010(보내지 못한 사이에 거래가 사라짐으로 바뀌어도 메일이 감. Edge Cases) (서비스, 기존 파일)
- [X] T051 [US3] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가: US3-6과 FR-011의 판정 중 오류(테스트 동안만 둔 체크 제약이 두 번째 사람의 발송 기록 삽입을 거절하면 실행이 멈추고 첫 행은 남으며, 제약을 없앤 다음 실행이 남은 행을 만들고 모두 보냄. 테스트 동안만 둔 다른 외래 키의 위반도 실행을 멈춤), US3-6과 FR-011의 보내는 중 오류(테스트 동안만 둔 트리거가 첫 행의 `sent_at` 기록에서 오류를 내면 그 행은 `sent_at`이 비고 같은 실행에서 다음 행의 메일이 가며, 트리거를 없앤 다음 실행이 첫 행만 재발송함. 보낼 거래 읽기(`AlertLookup.trade`)가 첫 행에서만 예외를 던지는 조회로 만든 실행도 첫 행은 `sent_at`이 비고 다음 행의 메일이 가며, 원래 조회로 한 다음 실행이 첫 행만 보냄), US3-7(테스트가 만든 `NotificationChannel`이 첫 실행을 보내기에서 붙잡은 동안 두 번째 실행이 아무것도 하지 않고 끝나고, 놓으면 그 채널의 발송 호출이 모두 한 번이고 `sent_at`이 있음. 메일의 시간 제한과 관계없게 가짜 메일 서버로 붙잡지 않음), FR-010(US3-7처럼 첫 실행을 보내기에서 붙잡은 동안 그 수신자의 가구 나가기가 기다리지 않고 끝남. 보내는 동안 데이터베이스 잠금을 유지하지 않음. 보낼 행을 둘 이상 두고 첫 메일을 보내기에서 붙잡은 동안 뒤 행의 수신자가 가구를 나가거나 거래 알림을 끄면, 놓은 뒤 그 사람의 뒤 행은 발송 호출이 없고 `sent_at`이 빈 채 남음), FR-012(정상으로 끝난 실행과 예외로 멈춘 실행 뒤 `pg_locks`에 이 데이터베이스의 권고 잠금이 없음), US3-10과 FR-013(준비되지 않은 채널로 만든 실행은 행을 만들지 않고, 준비된 채널로 실행하면 3일 안의 거래가 감). 메일 서버 없는 설정으로 서버가 시작하는 것은 `TestSupportConfiguration`을 사용하지 않는 기존 `@IntegrationTest`의 통과로 확인하고 애플리케이션을 새로 띄우지 않는다. 테스트가 둔 제약과 트리거는 실패해도 없어지게 정리한다. 권고 잠금을 없앤 구현, `pg_advisory_unlock`을 빼고 연결만 반납하는 구현, 무결성 오류를 모두 건너뛰는 구현, 행마다 예외 처리를 없앤 구현, 읽기만 예외 처리 밖에 둔 구현, 받는 조건을 실행을 시작할 때 한 번만 확인하는 구현에서 이 테스트가 실패하는지 변이로 확인하고 되돌린다 (서비스, 기존 파일)

**Checkpoint**: 실행이 겹치거나 실패해도 알림이 한 번씩 갑니다. 핵심 흐름의 알림 발송기 테스트 표에서 방문 알림을 뺀 행이 모두 통과합니다.

---

## Phase 6: User Story 4 - 메일의 링크로 단지 상세를 바로 연다 (Priority: P2)

**Goal**: 메일의 링크가 여는 화면을 테스트로 고정합니다. 화면 이동은 앞 기능이 이미 만들어 새로 만들 화면이 없고(research R10), 테스트가 실패한 경우만 T053이 수정합니다.

**Independent Test**: 메일 링크의 경로를 로그인한 상태, 로그인하지 않은 상태, 관심 단지가 아닌 상태, 가구가 없는 상태에서 엽니다.

- [X] T052 [US4] 메일 링크의 경로(`/complexes/{단지 번호}`)를 바로 여는 테스트(FR-024, SC-007): `web/tests/unit/login.test.tsx`에 US4-2(로그인하지 않으면 로그인 화면이고 구글 로그인 링크의 돌아갈 경로가 그 경로), US4-4(가구가 없으면 가구 없음 화면), `web/tests/unit/complex-detail.test.tsx`에 US4-1(단지 상세가 열림), US4-3(관심 단지가 아니면 "임장 후보로 추가"가 보임). 같은 동작을 이미 검증하는 테스트가 있으면 새로 만들지 않고 그 이름에 `009/US4-번호`를 추가한다. 실패하는 경우는 T053에 넘긴다 (웹 화면, 기존 파일)
- [X] T053 [US4] T052에서 실패한 경우가 있으면 원인이 된 `web/src/`의 화면을 구현을 맡은 쪽이 수정하고 T052를 통과시킨다. 실패한 경우가 없으면 바꾼 것이 없다고 이 줄 끝에 적고 완료로 표시한다. 결과: 네 경우가 모두 통과해 바꾼 것 없음

**Checkpoint**: 네 스토리가 모두 동작합니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면과 발송 확인

- [X] T054 e2e 준비: `compose.yaml`의 `e2e` 프로필에 `mailpit`(이미지 `axllent/mailpit:v1.35.1`, 포트 1025와 8025는 127.0.0.1에만 엶), `src/main/resources/application-e2e.yml`에 `estate.mail.host` localhost, `spring.mail.port` 1025, `estate.mail.from` `alerts@example.com`, `estate.mail.link-origin` `http://localhost:8081`, STARTTLS 둘 다 false, `estate.notification.interval` 5s, `web/scripts/e2e.sh`에 mailpit을 띄우고 응답을 기다린 뒤 끝나면 정리하는 단계(앞 기능이 추가한 가짜 서버는 그대로 둠)를 추가한다. T040과 T048이 문구를 수정한 기존 e2e가 통과한다
- [X] T055 e2e 도우미를 `web/tests/e2e/support.ts`에 추가한다(T056의 SC-001, FR-024가 사용함): 거래 알림 e2e만 사용하는 가짜 단지("예시마을 9단지", `apt_seq`는 `99999-fake-alerts`)를 만드는 것, 그 단지에만 새 거래와 이력을 SQL로 넣는 것, 받은 메일을 수신자의 주소로 걸러 읽는 것(API 경로는 그 이미지의 API 안내에서 확인). 이미 있는 "예시마을 1단지"에는 거래를 넣지 않는다(그 단지의 거래 건수를 세는 e2e가 나란히 실행됨) (전체 흐름, 기존 파일)
- [X] T056 Playwright `web/tests/e2e/trade-alerts.spec.ts`(US4-1, US4-2, FR-024, FR-026, SC-001, SC-006~SC-008): 가짜 구글로 로그인해 가구를 만들고 이 e2e만 사용하는 가짜 단지를 관심 단지로 추가한 뒤, 새 거래를 넣으면 저절로 시작한 예약 작업이 발송 간격(5초)의 두 배 안에 그 사람의 주소로 메일 한 통을 보내고(SC-001. 수집은 e2e에서 실행되지 않으므로 거래를 넣은 때가 수집 실행이 끝난 때이고, Mailpit이 바로 접수하고 밀린 알림이 없어 SC-001의 조건을 만족함), 로그아웃한 뒤 메일의 링크를 열어 로그인하면 단지 상세가 열린다. 관심 단지 목록에서 "알림 설정", 체크박스, "저장" 세 번으로 끄고, 새 거래를 더 넣은 뒤 발송 간격의 두 배를 넘게 기다려도 그 주소의 메일이 늘지 않는다. 관심 단지 목록과 알림 설정 화면이 360px에서 가로 스크롤이 없고 모든 버튼이 가려지지 않고 눌린다(`click({ trial: true })`) (전체 흐름, 새 파일, 사유: 메일을 거치는 흐름을 검증하는 기존 e2e 파일이 없음)
- [X] T057 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다
- [X] T058 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 009가 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 보안 경계 테스트(B1~B5)는 삭제와 병합 대상이 아니다. 대상은 `src/test/java/estate/notification/`(`security/` 제외), `src/test/java/estate/channel/mail/`, `src/test/java/estate/schema/NotificationSchemaTest.java`, `src/test/java/estate/screen/NotificationSettingsApiTest.java`, `src/test/java/estate/support/FakeMailServer.java`, `web/tests/unit/notification-settings.test.tsx`이고, 보안 경계 테스트 파일은 구현과 다른 쪽이 복사한 헬퍼를 공유 위치로 옮기는 것만 한다. 009가 복사한 도우미를 하나로 합치려고 앞 기능의 `ListingSchemaTest`, `LoginFlowTest`와 웹의 `interest-list.test.tsx`, `complex-detail.test.tsx`, `complex-detail-security.test.tsx`, 공유 파일(`estate.support`의 `Constraints`, `LogCapture`, `MutableClock`, `Households`와 `listing-page.tsx`)도 함께 고쳤다 (단위와 서비스와 HTTP와 웹 화면, 기존 파일)
- [X] T059 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 메일 계정 값, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III)
- [X] T060 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T061의 리뷰어에게 전달한다 (결과: 2026-12-27에 통과. 최종 리뷰 반영 뒤에는 머지할 마지막 커밋에서 다시 실행한다)
- [X] T061 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, data-model, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 방문 알림의 열, 종류, 화면 항목이 없는지 함께 본다(constitution VI). 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다 (결과: 2026-12-27에 리뷰 둘을 받아 넷을 반영했다. 운영 메일 설정의 시간 제한과 암호화 값을 확인하는 사례, 검증된 로그인 이메일로만 발송, quickstart의 사진 버킷 키, T002의 완료 표시)
- [X] T062 quickstart의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~12를 확인한다 (결과: 2026-12-27에 1~12가 모두 기대대로였다. 앱은 `web/scripts/e2e.sh`와 같은 명령으로 띄웠고 데이터베이스는 `estate_e2e`를 사용했다)
- [ ] T063 실제 메일 발송 확인(research R12): 메일 발송 계정이 `.env`에 있으면 quickstart "실제 메일 서버로 보내기" 1~4와 R12의 여섯 항목을 확인하고, 결과는 research R12에 항목마다 되는지 안 되는지만 적는다(메일 주소와 계정 값은 적지 않음). 발신 도메인 설정이 필요하면 결정 기록 0003을 `develop/v1`에서 만든 `docs/*` 브랜치에서 수정해 머지하고 이 브랜치를 그 위로 rebase한다. 계정이 없으면 넘김으로 적고 완료로 표시하지 않으며, 1단계 출시(`main` 머지) 전에 반드시 확인한다. 확인하기 전에는 `ESTATE_MAIL_HOST`를 비워 둔다 (넘김: 메일 발송 계정이 아직 없음. 실제 메일로 확인하기 전에는 `ESTATE_MAIL_HOST`를 비워 둔다)
- [ ] T064 사용자가 실제 구글 두 계정으로 quickstart "실제 구글 계정으로 확인하기" 1~7을 확인한다(사용자 작업. 메일은 Mailpit으로 받음). 결과는 이 작업 줄 끝에 단계마다 되는지 안 되는지만 적는다(이메일과 단지 이름은 적지 않음) (넘김: 저장소 소유자가 머지 뒤에 확인)
- [X] T065 T061~T064에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 009 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T065 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T065의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 이 검사는 결과 파일과 머지 커밋으로 남으므로 작업 줄로 두지 않습니다.

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T006"]
  setup --> found["Foundational T007~T014"]
  found --> us1["US1 T015~T026"]
  us1 --> us2["US2 T027~T041"]
  us2 --> us3["US3 T042~T051"]
  us3 --> us4["US4 T052~T053"]
  us4 --> polish["Polish T054~T065"]
```

- 005부터 008까지가 `develop/v1`에 머지된 뒤 시작합니다. 탈퇴 코드, `Reset`, `Complexes`, e2e 스크립트, 빼기 문구를 앞 기능이 먼저 수정하기 때문입니다.
- T008(마이그레이션)부터 T013(직접 삭제하는 테스트 수정)까지는 한 묶음으로 커밋합니다. V9가 적용되면 설정 행이 있는 사용자의 탈퇴와 직접 삭제가 외래 키로 실패하기 때문입니다.
- 테스트를 먼저 작성하는 작업(T003, T007, T011, T015~T017, T022, T027, T028, T030, T031, T042, T043, T046, T048)은 구현이 생길 때까지 컴파일되지 않거나 실패합니다. 클래스 이름과 메서드는 구현 작업에 적힌 것을 사용합니다. T043의 첫 경우는 T012만으로 통과할 수 있고, 이때는 T045의 변이로 테스트의 힘을 확인합니다.
- US2의 T041은 US1의 실행에 기댑니다. US2의 화면과 경로(T027~T040)는 Foundational 뒤 US1과 함께 진행할 수 있습니다.
- US3은 US1의 `Deliveries`, `NotificationRun`, `MailChannel`에 규칙을 추가하므로 US1 뒤입니다. T050과 T051은 같은 파일이라 차례로 합니다. US3이 끝나기 전의 상태는 배포하지 않습니다.
- T054와 T055는 T056보다 먼저이고, T058(테스트 정리) 뒤나 T061~T064에서 코드나 테스트가 바뀌면 T065 전에 T057을 다시 실행합니다.

## Parallel Example

```text
# Setup에서 함께
T005 spec-trace 표   T006 임시 목록

# US1에서 함께
T015와 T016 보안 경계(구현과 다른 쪽)   T017 규칙 테스트   T022 메일 테스트

# US2 구현이 끝난 뒤 함께
T038 화면 시나리오   T039 기존 화면 테스트   T040 기존 e2e 문구   T041 서버 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 화면에 보이는 변화는 아직 없습니다.
3. US1을 마치면 가짜 메일 서버로 거래 알림을 받을 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3, US4를 차례로 마칩니다. US2 끝에서 `PENDING_009`가 없어졌는지 확인합니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면과 발송 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
