# Tasks: 010 방문 알림

**Input**: `specs/010-visit-alerts/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `010/FR-003: ...`, 시나리오는 `010/US1-1: ...`). 009가 만든 테스트의 기대값을 바꿔 009 명세의 문장과 달라지면 이름의 009 ID를 그 기대값을 정한 010의 ID로 바꿉니다(이름의 ID가 가리키는 명세 문장과 기대값이 같아야 함). 기대값을 정한 곳이 명세가 아니라 data-model이나 계약이면 가장 가까운 요구사항의 ID를 쓰고 작업 줄에 근거 문서를 적습니다. 인자나 본문에 새 필드만 추가하고 확인하는 동작이 그대로면 이름을 바꾸지 않습니다. 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/`의 공유 파일에 두고 복사하지 않습니다.
- 경계값은 그 규칙을 실행하는 가장 낮은 계층에서 한 번 검증합니다. 고른 시점과 방문 일시의 경계는 `VisitAlertRuleTest`가 봅니다. 상위 계층은 대표 사례 하나만 둡니다.
- "보안 경계" 묶음(research R11의 B1~B5)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, API 공통 규칙, 데이터 모델, 핵심 흐름)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다. 계약 예시는 그 경우 하나의 값이고 같은 필드의 모든 경우 기대값으로 일반화하지 않습니다.
- 가짜 단지 이름("예시마을 1단지"), 가짜 동호수와 주소, `example.com` 주소만 사용합니다.
- 테스트 파일(`src/test`, `web/tests`)은 테스트를 맡은 쪽만 수정합니다. 그래서 구현 작업 줄에는 테스트 파일 수정을 넣지 않고 따로 둡니다. "구현과 다른 쪽이 작성" 또는 "수정"이라고 적은 작업은 보안 경계 테스트라 그 단계를 구현한 쪽이 맡지 않습니다.
- 알림 실행은 저절로 시작되지 않습니다(009. 테스트의 간격은 1,000일). 테스트가 `NotificationRun`의 실행 메서드를 직접 호출하고, 시각은 `MutableClock`을 방문 일시의 앞뒤로 옮겨 정합니다.
- 009가 만드는 클래스, 메서드, 테스트의 이름은 009 문서의 이름입니다. 구현할 때 그때 코드의 이름에 맞춥니다.

구현 단계(Setup, Foundational, US1~US4)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1~US4)입니다. 010은 나누지 않습니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 스물한 행을 모두 수정하고, 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. 대상: `docs/architecture/flows.md`(실행과 판정, 보내기와 재발송, 삭제 연쇄와 겹칠 때, 알림이 실패하면, 알림 발송기 테스트, 이 문서에서 정한 것), `docs/architecture/c4-component.md`(모듈 사이 규칙, 삭제 연쇄, 알림 발송기 그림과 표, 알림 채널 포트), `docs/architecture/c4-context.md`(외부 시스템 표), `docs/architecture/data-model.md`(`notification_setting`, `notification_delivery`, 알림 대상, 삭제와 보존), `docs/design/wireframes.md`(화면 이동, 매물 등록과 방문 일정, 알림 설정), `docs/prd.md`(성공 기준), `docs/improvement-candidates.md`(성능 표에서 009가 추가한 행). 005~009가 `develop/v1`에 머지된 뒤에 하고, 표의 "지금 내용"이 그때 문서와 다르면 바꿀 내용의 뜻을 지켜 수정한다
- [X] T002 `specs/010-visit-alerts/checklists/requirements.md`의 미완료 항목이 없는지, `src/main/resources/db/migration/`의 가장 큰 번호가 V10보다 작은지 확인한다(CLAUDE.md 구현 절, research R2). V10 이상이 있으면 다음 번호를 사용하고 이 기능의 문서에서 번호를 함께 바꾼다. 009가 실제로 만든 이름(`NotificationSettings`, `Deliveries`, `NotificationRun`, `AlertLookup`, `NotificationMessage`, `MailChannel`과 그 테스트)이 이 문서와 다르면 이 문서의 이름을 맞춘다

---

## Phase 1: Setup

**Purpose**: 여러 단계가 사용하는 테스트 지원. 새 의존성과 설정은 없습니다.

- [X] T003 테스트 지원 보강(FR-001, FR-018의 테스트가 사용함): `src/test/java/estate/support/Complexes.java`에 가구, 단지, 방문 일시(비울 수 있음), 상태를 정해 가짜 매물 하나를 넣고 번호를 반환하는 메서드를 추가한다(동, 호, 주소는 가짜 값을 004의 열 암호화로 저장). `src/test/java/estate/support/HouseholdLock.java`에 커밋하지 않은 방문 알림 발송 기록 행(수신자, 매물, 방문 일시)을 넣어 두는 메서드를 추가한다. 009가 추가한 거래 알림 행의 메서드와 같은 방식이다. T041의 정리 뒤 동, 호, 주소는 복호화하지 않는 가짜 바이트로 넣는다 (서비스와 HTTP, 기존 파일)

---

## Phase 2: Foundational

**Purpose**: 열과 제약, 발송 기록을 함께 삭제하는 연쇄. 이 단계가 끝나야 사용자 스토리를 시작합니다. 방문 알림 행이 매물을 참조하므로 매물 삭제와 가구 삭제를 이 단계에서 함께 수정합니다.

- [X] T004 테이블 테스트를 `src/test/java/estate/schema/NotificationSchemaTest.java`에 추가하고 수정한다(data-model, FR-008, FR-012, US1-9, SC-003): (`user_id`, `listing_id`, `visit_at`) 유니크 제약이 같은 조합을 거절하고 방문 일시가 다르면 받음. 종류와 참조 열의 짝(`방문`인데 `trade_id`가 있거나 `listing_id`나 `visit_at`이 빔, `거래 신규`인데 `trade_id`가 비었거나 `listing_id`나 `visit_at`이 있음)은 거절. 매물 쪽 외래 키의 이름은 `notification_delivery_listing_id_fkey`. `visit_alert_lead_hours`는 3, 24, 48만 받음. 이미 있는 행: 테스트 데이터베이스의 다른 스키마에 V10보다 작은 가장 큰 번호까지 적용하고 거래 알림을 켠 사람과 끈 사람의 설정 행, 거래 알림 발송 기록 하나를 넣은 뒤 V10을 적용하면 두 사람 모두 방문 알림이 참이고 24이며 `trade_alert_on_at`과 발송 기록은 그대로임. 009의 `trade_id`를 비울 수 없는 열로 확인하던 기대값은 체크 제약의 거절로 바꾸고 그 사례의 이름은 009 ID를 `010/FR-008`로 바꾼다(종류와 참조 열의 짝은 명세가 아니라 data-model의 체크 제약이 정하고, 가장 가까운 요구사항이 FR-008임). 009에서 종류의 허용 값 밖을 거절하는 사례가 `방문`을 거절 대상으로 사용했으면 `방문`을 허용 값으로 옮기고, 여전히 허용하지 않는 값(예: `기타`)을 거절하는 사례를 남긴다 (서비스, 기존 파일)
- [X] T005 마이그레이션 `src/main/resources/db/migration/V10__visit_alerts.sql`을 data-model대로 만든다: `notification_setting`에 `visit_alert_on boolean not null default true`와 `visit_alert_lead_hours integer not null default 24`(제약 `notification_setting_visit_alert_lead_hours_check (visit_alert_lead_hours in (3, 24, 48))`), `notification_delivery`의 `trade_id`에서 not null 삭제, `listing_id` bigint(제약 `notification_delivery_listing_id_fkey`로 `listing(id)` 참조)와 `visit_at` timestamptz 추가(둘 다 비울 수 있음), `notification_delivery_kind_check`를 삭제하고 종류와 참조 열의 짝을 검사하는 것으로 다시 만들기, `notification_delivery_user_listing_visit_key unique (user_id, listing_id, visit_at)`. 인덱스는 추가하지 않는다. T004가 통과한다
- [X] T006 B3(삭제 몫)를 `src/test/java/estate/notification/security/NotificationCascadeSecurityTest.java`에 추가(FR-018, FR-019, US3-8, US3-9): 한 가구의 매물 둘과 다른 가구의 매물 하나에 방문 알림 행(보낸 것과 보내지 못한 것, 구성원 둘, 가구를 나간 사람의 행 포함)과 거래 알림 행을 SQL로 넣는다. 매물 하나를 삭제하면 204이고 그 매물의 방문 알림 행이 수신자와 관계없이 모두 없으며, 같은 가구의 다른 매물의 방문 알림 행과 거래 알림 행을 포함한 나머지 행은 값까지 그대로. 뺀 단지의 매물이라 409로 거절된 삭제와 다른 구성원의 임장 기록이 있어 거절된 삭제(007)는 아무 행도 바꾸지 않음. 가구를 삭제하면 204이고 그 가구의 모든 매물의 방문 알림 행만 없으며 거래 알림 행, 알림 설정, 다른 가구의 행은 그대로. 가구 나가기, 구성원 제거, 관심 단지 빼기 뒤 방문 알림 행과 알림 설정이 그대로. 탈퇴하면 그 사람의 방문 알림 행과 거래 알림 행이 모두 없고 다른 사람의 행은 그대로. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)
- [X] T007 `src/main/java/estate/notification/application/NotificationSettings.java`에 `deleteVisitDeliveries(listingIds)`(받은 매물 번호의 방문 알림 발송 기록을 수신자와 관계없이 삭제, 호출하는 쪽의 트랜잭션을 요구, 번호가 없으면 아무것도 하지 않음)를 추가한다. `src/main/java/estate/listing/application/HouseholdListings.java`의 매물 행 잠금을 `lockIds(householdId)`(가구의 매물 행을 번호 순서로 `for update`로 잠그고 번호 반환, 트랜잭션 필수)로 분리하고 `deleteAllOf`는 삭제만 한다. `src/main/java/estate/household/application/HouseholdService.java`의 `deleteHousehold`는 가구 행 잠금 뒤 `lockIds`, `deleteVisitDeliveries`, `deleteAllOf` 순서로 호출한다. `src/main/java/estate/listing/application/ListingService.java`의 `delete`는 매물 행 잠금과 앞 기능의 거절 확인을 모두 마친 뒤, 다른 행을 삭제하기 전에 `deleteVisitDeliveries`를 호출한다(research R9). 앞 기능이 추가한 연쇄 단계와 순서는 그대로 두고, 004가 남긴 010의 주석 셋을 삭제한다. 나가기, 제거, 빼기, 탈퇴 코드는 수정하지 않는다. T006과 앞 기능의 삭제 연쇄와 잠금 순서 테스트가 통과한다
- [X] T008 [P] 로그인 테스트를 `src/test/java/estate/user/LoginFlowTest.java`에 추가(FR-012): 처음 로그인하면 설정 행의 방문 알림이 참이고 시점이 24. SQL로 방문 알림을 끄고 시점을 3으로 바꾼 사람이 다시 로그인해도 두 값이 그대로 (HTTP, 기존 파일)

**Checkpoint**: 방문 알림의 열과 제약이 있고, 매물 삭제는 그 매물의, 가구 삭제는 그 가구의 모든 매물의 방문 알림 발송 기록을 함께 삭제합니다. 앞 기능의 서버 테스트가 모두 통과합니다. 화면과 메일에 보이는 변화는 없습니다.

---

## Phase 3: User Story 1 - 고른 시점에 방문 알림 메일을 받는다 (Priority: P1)

**Goal**: 발송 실행 한 번이 방문 일정과 사람마다 고른 시점으로 알림을 정하고, 메일마다 조건을 다시 확인해 보냅니다. 이 단계의 시점은 기본값(하루 전)이나 SQL로 넣은 값입니다.

**Independent Test**: 가짜 매물과 가짜 메일 서버로 시계를 옮겨 가며, 고른 시점 전에는 메일이 없고 그 시점이 되면 구성원마다 한 통씩 오는지, 받으면 안 되는 경우에 메일이 없는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T009 [US1] B2(판정 몫)를 `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`에 추가(FR-001, FR-005, SC-004, US1-6, US1-7, US2-2): 고른 시점이 지난 방문 일정으로 실행했을 때 메일 0통과 발송 기록 0행인 경우를 각각 확인하고, 같은 실행에서 조건을 만족하는 사람 한 명에게는 한 통이 감을 함께 본다. 경우: 같은 단지를 관심 단지로 둔 다른 가구 사람, 나간 사람, 제거된 사람, 삭제된 가구의 사람, 방문 알림을 끈 사람(거래 알림은 켜져 있음), 설정 행이 없는 사람(조회에서는 켜짐과 하루 전으로 보이지만 메일은 받지 않음. 근거는 data-model의 "읽기만 하는 테이블" 절), 검증되지 않은 사람, 뺀 단지의 매물, 방문 일시가 없는 매물. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)
- [X] T010 [US1] B2(보내기 전 몫)를 `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`에 추가(FR-010, SC-004, US3-3, US3-5): 조건을 만족해 발송 기록이 생겼지만 `sent_at`이 빈 상태에서 하나씩 바꾸고, 바꾸는 일이 끝난 뒤 실행을 시작하면 그 행의 메일이 0통임. 바꾸는 것: 방문 일시를 뒤로 미룸, 방문 일시를 비움, 매물 삭제, 나감, 제거됨, 가구 삭제, 나간 뒤 다른 가구에 들어감(그 가구의 관심 단지에 같은 단지가 있음), 방문 알림을 끔, 관심 단지에서 뺌, 검증되지 않음으로 바뀜. 삭제가 아닌 경우는 `sent_at`이 빈 행이 남는다. 바뀌지 않은 다른 매물의 알림은 같은 실행에서 감. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)
- [X] T011 [US1] B4를 `src/test/java/estate/notification/security/NotificationLeakSecurityTest.java`에 추가하고 수정한다(FR-007, FR-020, SC-005, US1-3, US3-11): 가짜 주소, 동, 호, 전용면적, 호가, 상태가 저장되고 구성원에게 표시 이름이 있는 매물의 방문 알림 메일 제목과 본문에 그 값과 이름이 없음. 성공, 거절(거절 응답에 수신 주소가 있음), 접속 끊김, 시간 초과의 실행 로그에 수신 주소, 발신 주소, 주소, 동, 호, 메일 서버 비밀번호가 없고, 실패는 발송 기록 번호와 예외 클래스 이름이 있는 WARN으로 남음. `estate`와 `org.springframework.mail` 로거를 DEBUG로 바꾼 경우도 본다. 009의 인증 실패 사례가 만드는 메시지는 `TradeAlertMessage`로 바꾼다. 구현과 다른 쪽이 spec과 설계 문서에서 작성하고 수정 (서비스, 기존 파일)

### 구현

- [X] T012 [P] [US1] 판정 규칙 테스트 `src/test/java/estate/notification/VisitAlertRuleTest.java`(research R3, FR-001, FR-002, FR-005, FR-012, US1-2): `due`(FR-002, US1-2)는 시점 3, 24, 48마다 정확히 고른 시점이면 맞고, 그보다 1마이크로초 앞이면 아니고, 1마이크로초 뒤이면 맞음. 방문 일시보다 1마이크로초 앞이면 맞고 정확히 방문 일시이면 아니며 그 뒤도 아님. 하루 전은 한국 시간으로 전날 같은 시각. `receives`는 검증되지 않았으면 아님(FR-005), `setting`이 null이거나(설정 행이 없음) 꺼져 있으면 아님(FR-001), 검증되었고 켜져 있고 `due`이면 맞음(FR-001). `LEAD_HOURS`는 3, 24, 48 셋(FR-012) (단위, 새 파일, 사유: 방문 알림의 규칙을 검증하는 기존 파일이 없음)
- [X] T013 [US1] 메일 문구 테스트를 `src/test/java/estate/channel/mail/MailChannelTest.java`에 추가하고 수정한다(research R7, FR-007): 방문 알림의 제목과 본문이 R7 표와 같음(UTC로 저장된 방문 일시가 한국 시간의 분 단위로 보이고 날짜가 바뀌는 경우 하나 포함), 링크가 `{link-origin}/complexes/{단지 번호}/listings/{매물 번호}`, 단지 이름의 줄바꿈이 공백으로 바뀌고 메일 머리글이 늘지 않음. 009의 거래 알림 사례는 `TradeAlertMessage`를 만들게 바꾸고 기대하는 문구는 바꾸지 않는다 (단위, 기존 파일)
- [X] T014 [US1] `src/test/java/estate/notification/NotificationRunTest.java`에서 직접 만든 채널, 조회, 실행을 새 형식에 맞춘다(research R11의 표): 테스트가 만든 `NotificationChannel`은 두 메시지 종류를 받고, 테스트가 만든 `AlertLookup`은 `visitTargets`와 `visit`을 원래 조회에 맡기고(`src/test/java/estate/channel/mail/MailChannelTest.java`가 만든 조회에도 두 메서드를 추가), 직접 만드는 `NotificationRun`에는 방문 알림 판정을 넘긴다. 009 사례의 기대값과 이름은 바꾸지 않는다 (서비스, 기존 파일)
- [X] T015 [US1] 포트와 규칙을 만든다(research R3, R4): `src/main/java/estate/notification/port/`의 `NotificationMessage`를 봉인된 인터페이스(발송 기록 번호, 수신자 번호)로 바꾸고 `TradeAlertMessage`(009의 나머지 필드)와 `VisitAlertMessage`(단지 번호와 이름, 매물 번호, 방문 일시)를 추가, `AlertKind`에 `방문`, `VisitTarget`(매물 번호, 사용자 번호, 방문 일시, 검증 여부)과 `VisitDetail`(단지 번호와 이름, 방문 일시, 검증 여부), `AlertLookup`에 `visitTargets(after, until)`과 `visit(listingId, userId)`. `src/main/java/estate/notification/application/VisitAlertRule.java`에 `LEAD_HOURS`(화면 API가 사용하므로 공개), `latest(now)`, `due(visitAt, leadHours, now)`, 공개 record `VisitSetting(boolean on, int leadHours)`, `receives(emailVerified, setting, visitAt, now)`(`setting`은 `VisitSetting`이고 설정 행이 없으면 null, null이면 거짓). 메일은 `src/main/java/estate/channel/mail/VisitAlertMail.java`를 만들고 `src/main/java/estate/channel/mail/MailChannel.java`가 메시지 종류로 문구를 고르며 `src/main/java/estate/channel/mail/TradeAlertMail.java`는 `TradeAlertMessage`를 받는다. T012와 T013이 통과한다
- [X] T016 [US1] `src/main/java/estate/notification/db/DbAlertLookup.java`에 두 조회를 data-model "읽기만 하는 테이블" 표의 조건으로 만든다. 매물, 관심 단지, 현재 구성원을 잇는 SQL 조각은 하나를 함께 사용하고, 매물의 동, 호, 주소, 전용면적, 상태는 읽지 않는다. `visitTargets`는 방문 일시, 매물 번호, 사용자 번호 순서로 반환한다
- [X] T017 [US1] 판정 `src/main/java/estate/notification/application/VisitAlertJudge.java`와 `src/main/java/estate/notification/application/Deliveries.java`의 방문 설정 읽기, 방문 알림 행 만들기를 만든다(research R3, R6). 설정은 `Deliveries`의 SQL로 읽어 `VisitSetting`으로 반환하고(행이 없으면 null) `NotificationSettings`를 호출하지 않는다. 만들기는 `insert ... on conflict on constraint notification_delivery_user_listing_visit_key do nothing` 한 문장이고 행마다 커밋된다. 사용자 외래 키(`notification_delivery_user_id_fkey`) 위반은 009의 거래 알림 만들기와 같은 처리로 그 행만 건너뛰고, 두 만들기가 이 처리를 메서드 하나로 함께 사용한다. `src/main/java/estate/notification/application/NotificationRun.java`가 거래 알림 판정 뒤에 같은 `now`로 방문 알림 판정을 호출하고 끝의 INFO 한 줄에 함께 센다
- [X] T018 [US1] `src/main/java/estate/notification/application/Deliveries.java`의 보내기에 방문 알림을 추가한다(research R6): 보낼 행은 `sent_at`이 비었고 거래 알림이면 009의 기한, 방문 알림이면 `visit_at`이 현재 시각보다 뒤인 것을 번호 순서로 읽는다. 방문 알림은 행마다 `AlertLookup.visit`으로 읽어 빈 값이거나 방문 일시가 행과 다르면 보내지 않고, 설정을 읽어 `VisitAlertRule.receives`를 그 행의 차례에 `Clock`에서 새로 읽은 시각으로 확인한다. 통과하면 읽은 값으로 메시지를 만들어 보낸다. 행마다의 예외 처리와 `sent_at` 기록은 009의 것을 그대로 사용한다. T009, T010, T011, T014가 통과한다

### 시나리오 테스트

- [X] T019 [US1] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가: US1-1, US1-9, FR-006, SC-002(구성원 둘, 설정 행의 기본값인 하루 전. 고른 시점 전 실행에는 메일과 발송 기록이 없고 그 시점 뒤 실행에 한 통씩. 메일의 수신자가 로그인으로 저장한 주소와 같음), US1-2(이틀 전과 3시간 전. 시점은 SQL로 넣음), US1-4와 FR-003(24시간보다 적게 남은 방문은 다음 실행에서 오고, 지난 방문은 메일도 발송 기록도 없음), US1-5(고른 시점 뒤 방문 일시 전에 첫 실행을 하면 오고, 방문 일시가 된 뒤에 첫 실행을 하면 오지 않으며 발송 기록이 없음), US1-8과 FR-004(고른 시점 뒤에 들어온 구성원과 뺐다 다시 추가한 단지), US1-10(보류, 포기, 계약 상태), US1-11(같은 단지의 매물 둘이면 두 통이고 링크가 다름), FR-002(이틀 전을 고른 사람의 방문이 정확히 48시간 뒤이면 옴. 판정이 읽는 범위의 끝), FR-011(발송 기록을 정하는 순서가 거래 알림, 방문 알림이라 거래 알림의 번호가 더 작고 그 순서로 도착함) (서비스, 기존 파일)

**Checkpoint**: 기본 시점으로 방문 알림이 메일로 갑니다. 전체 서버 테스트가 통과합니다. 매물 삭제와 겹친 만들기를 건너뛰지 않으므로 이 상태는 배포하지 않습니다.

---

## Phase 4: User Story 2 - 알림 설정에서 방문 알림을 켜고 끄고 시점을 고른다 (Priority: P1)

**Goal**: 알림 설정 화면에서 자기 방문 알림을 켜고 끄고 시점을 골라 거래 알림과 함께 저장합니다.

**Independent Test**: 두 사람이 있는 가구에서 한 사람만 시점을 바꾸거나 끄고, 각자 고른 대로 오는지와 거래 알림의 켠 시각이 바뀌지 않는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T020 [US2] B1을 `src/test/java/estate/notification/security/NotificationSettingSecurityTest.java`에 추가하고 수정한다(FR-013, FR-016, US2-2, US2-10, US2-11): 계약 `UpdateNotificationSettings`의 타입 제약대로 `visitAlertOn`이 글자 `"true"`, 숫자 1, null, 없음이면 400 `#/visitAlertOn`이고, `visitAlertLeadHours`가 글자 `"24"`, `24.0`, 12, 0, null, 없음이면 400 `#/visitAlertLeadHours`이며, 모두 거래 알림을 포함한 세 값이 그대로. 둘 다 틀리면 `#/visitAlertOn` 하나만. 새 필드가 틀린 본문이어도 401, 403 `ORIGIN_REJECTED`, 403 `NO_HOUSEHOLD`가 400보다 먼저. 한 사람의 저장이 같은 가구와 다른 가구 사람의 방문 알림과 시점을 바꾸지 않음. 009가 둘로 고정한 응답 필드는 넷(`tradeAlertOn`, `visitAlertOn`, `visitAlertLeadHours`, `emailVerified`)으로 바꾸고 그 사례 이름의 009 ID를 `010/FR-012`로 바꾼다(조회 응답에 방문 알림 켜짐과 시점이 들어간다는 문장이 FR-012에 있음). 009의 저장 본문에는 새 필드 둘을 넣는다. `src/test/java/estate/notification/security/AlertRecipientSecurityTest.java`의 009 사례가 설정을 저장 메서드나 PUT으로 바꾸면 방문 알림 켜짐과 24를 함께 넘기게 맞춘다(SQL로 바꾸면 그대로 둠. 기대값과 이름은 그대로). 두 파일 모두 구현과 다른 쪽이 spec과 설계 문서에서 작성하고 수정 (HTTP와 서비스, 기존 파일)
- [X] T021 [P] [US2] `web/tests/unit/api-mock.ts`가 흉내 내는 알림 설정의 응답에 `visitAlertOn`과 `visitAlertLeadHours`를 추가한다(FR-012). T022와 T030이 사용한다 (웹 화면, 기존 파일)
- [X] T022 [US2] B5를 `web/tests/unit/notification-settings-security.test.tsx`에 추가하고 수정한다(FR-015, US2-12): 009 사례가 흉내 내는 응답에 새 필드 둘을 넣는다(기대값과 이름은 그대로). 방문 알림과 시점을 바꾸고 저장한 뒤 화면을 떠났을 때 늦게 온 204와 500은 옮겨 간 화면을 바꾸지 않고, 401과 403 `NO_HOUSEHOLD`는 같은 로그인 세션이면 로그인 화면과 가구 없음 화면으로 이어지며, 다른 사람이 로그인한 뒤 온 앞 사람의 조회 응답은 그 사람의 시점을 바꾸지 않음. 붙잡은 요청은 나간 것을 먼저 기다린다. 009 사례가 체크박스를 이름 없이 찾으면 이름("거래 알림")으로 찾게 바꾼다. 구현과 다른 쪽이 spec과 설계 문서에서 작성하고 수정 (웹 화면, 기존 파일)

### 구현

- [X] T023 [US2] 저장 규칙 테스트를 `src/test/java/estate/notification/NotificationSettingsTest.java`에 추가하고 수정한다(FR-012, FR-013, US2-4, US2-6, US2-13): 방문 알림과 시점만 바꿔 저장하면 두 값이 바뀌고 `trade_alert_on_at`이 그대로. 방문 알림을 끄고 시점을 48로 저장하면 꺼진 채 48이 저장되고, 켜기만 하면 48 그대로. 시점이 24로 저장된 행을 다른 연결이 잠근 동안 3을 저장하는 앞 요청과 24를 저장하는 뒤 요청을 차례로 기다리게 하고 놓으면 뒤 요청의 24가 남음(뒤 요청의 값을 처음 저장된 값과 같게 정함. 행을 잠그지 않고 읽는 구현이면 뒤 요청이 바뀐 것이 없다고 보아 3이 남음). 009 사례가 호출하는 저장 메서드에는 방문 알림 켜짐과 24를 넘기고, 이 파일과 `src/test/java/estate/notification/NotificationRunTest.java`의 009 호출도 같은 방식으로 맞춘다(기대값과 이름은 그대로). 저장 메서드와 `PUT /api/v1/me/notification-settings`를 호출하는 009 테스트를 `src/test/java`에서 검색해 이 문서의 작업이 다루지 않는 것이 있으면 같은 방식으로 맞춘다. 보안 경계 테스트 파일이면 T020에서 구현과 다른 쪽이 맞춘다 (서비스, 기존 파일)
- [X] T024 [US2] `src/main/java/estate/notification/domain/NotificationSetting.java`에 두 열을, `src/main/java/estate/notification/application/NotificationSettings.java`의 조회와 저장에 두 값을 추가한다(research R8). 조회는 행이 없으면 만들지 않고 참과 24를 반환한다. 저장은 009의 트랜잭션과 잠금 안에서 세 값을 함께 바꾸고 켠 시각의 규칙은 바꾸지 않는다. T023이 통과한다. 변이마다 아래 테스트가 실패하는지 확인하고 되돌린다: 행을 잠그지 않고 읽는 구현이면 T023의 겹친 저장 사례(3이 남음)와 009 T031의 꺼진 행에 켜기 둘을 세우는 사례, 저장할 때마다 켠 시각을 바꾸는 구현이면 T023의 방문 알림과 시점만 바꿔 저장하는 사례와 009 T031의 켜진 채로 켜는 사례
- [X] T025 [US2] `src/main/java/estate/screen/NotificationSettingScreenController.java`의 `GET`과 `PUT /api/v1/me/notification-settings`에 필드 둘을 추가한다(contracts/openapi.yaml, research R8): 값은 노드로 받아 `tradeAlertOn`, `visitAlertOn`, `visitAlertLeadHours` 순서로 확인하고 처음 걸린 필드 하나만 알린다. 문구는 "방문 알림을 켤지 끌지 골라 주세요."와 "방문 알림을 보낼 시점을 골라 주세요."이고, 시점은 정수로 적은 값이 `VisitAlertRule.LEAD_HOURS`에 있을 때만 받는다. T020이 통과한다
- [X] T026 [P] [US2] 서버 `src/test/java/estate/screen/NotificationSettingsApiTest.java`에 추가하고 수정한다: US2-3과 US2-4(시점을 3으로 저장하고 조회하면 3, 끄고 48로 저장하면 꺼짐과 48), US2-9(검증되지 않은 사람도 저장 204), FR-012(설정 행을 SQL로 삭제한 뒤 조회하면 200에 참과 24이고 행은 여전히 없음. 저장하면 보낸 값의 행이 하나). FR-016의 두 detail 문구는 본문 전체를 비교하는 T020이 확인하므로 여기에 추가하지 않는다. 009의 저장 본문에 새 필드 둘을 넣는다 (HTTP, 기존 파일)
- [X] T027 [US2] `web/src/api/client.ts`의 알림 설정 형식에 필드 둘을, `web/src/pages/NotificationSettingsPage.tsx`의 거래 알림 아래에 "방문 알림" 체크박스와 설명, "방문 알림 시점" 묶음(라디오 버튼 셋: "3시간 전", "하루 전", "이틀 전")을 추가한다(research R10의 동작과 문구 표). 방문 알림을 꺼도 시점을 비활성으로 만들지 않는다. 저장 중 요청 하나, "저장했습니다."를 없애는 조건, 실패 문구, 늦은 응답은 009의 처리를 세 입력에 함께 적용한다. T022가 통과한다
- [X] T028 [US2] `web/src/pages/ComplexDetailPage.tsx`의 빼기 알림에서 "이 단지의 거래 알림은 멈춥니다."를 "이 단지의 거래 알림과 방문 알림은 멈춥니다."로 바꾼다(앞 문장은 그때 있는 것을 그대로 둠)

### 시나리오 테스트

- [X] T029 [P] [US2] 빼기 알림 문구를 확인하는 기존 테스트의 기대값을 "이 단지의 거래 알림과 방문 알림은 멈춥니다."로 바꾼다(US2-14, FR-017): `web/tests/unit/complex-detail.test.tsx`의 문구 상수와 `web/tests/e2e/interest-listings.spec.ts`, `web/tests/e2e/visit-log.spec.ts`의 전체 문구. 009 FR-020의 문구를 이 기능이 바꾼 것이므로, 세 파일의 테스트 이름에 있는 `009/US2-9 009/FR-020`을 `010/US2-14 010/FR-017`로 바꾼다(다른 기능의 ID는 그대로 두고, 이름에 009 ID가 없으면 010 ID를 추가함). T028 뒤에는 이 수정 없이 실패한다 (웹 화면과 전체 흐름, 기존 파일)
- [X] T030 [P] [US2] 화면 `web/tests/unit/notification-settings.test.tsx`에 추가하고 수정한다: US2-1과 FR-014(문구, 저장된 켜짐과 시점), US2-2와 US2-3(저장 본문에 세 값이 모두 있고 "저장했습니다."), US2-4(체크를 풀어도 시점을 고를 수 있고 고른 값이 본문에 있음), US2-9(검증되지 않은 이메일의 안내가 있어도 두 입력을 바꿔 저장됨), US2-12와 FR-015(저장 중 다시 눌러도 요청이 한 번, 500과 연결 끊김에서 "잠시 후 다시 시도해 주세요."와 고른 값이 남음, 방문 알림이나 시점을 바꾸면 "저장했습니다."가 사라짐, 저장이 진행되는 동안 시점을 바꾸면 성공해도 보이지 않음), SC-006(관심 단지 목록에서 "알림 설정", 시점, "저장" 세 번으로 저장 요청이 나감). 009가 비교하는 저장 본문에 새 필드 둘을 넣는다. 009의 `web/tests/unit/notification-settings.test.tsx`와 `web/tests/e2e/trade-alerts.spec.ts`가 체크박스를 이름("거래 알림")으로 찾는지 확인하고, 아니면 이름으로 찾게 바꾼다(기대값과 이름은 그대로) (웹 화면과 전체 흐름, 기존 파일)
- [X] T031 [US2] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가(설정은 저장 메서드로 바꿈): US2-2(한 사람만 방문 알림을 끄면 다른 구성원에게만 오고, 끈 사람에게 거래 알림은 옴), US2-3(하루 전에서 3시간 전으로 바꾸면 24시간 전 실행에는 없고 3시간 전 실행에 옴), US2-5(끈 동안 고른 시점이 지난 방문은 방문 일시 전에 켜면 옴), US2-6(방문 알림 시점만 바꿔 저장해도 그 앞에 수집된 거래의 메일이 옴), US2-7과 FR-008(보낸 뒤 시점을 바꿔도 다시 오지 않음), US2-8과 FR-010(이틀 전으로 만든 행을 보내지 못한 사이 3시간 전으로 바꾸면 그 전 실행에는 오지 않고 3시간 전에 같은 행으로 한 통, 3시간 전에서 이틀 전으로 앞당기면 다음 실행에서 옴) (서비스, 기존 파일)

**Checkpoint**: 방문 알림과 시점을 각자 정할 수 있습니다. 전체 서버 테스트와 웹 화면 테스트가 통과합니다.

---

## Phase 5: User Story 3 - 일정이 바뀌어도 맞는 알림만 한 번 온다 (Priority: P1)

**Goal**: 매물 삭제와 발송이 겹쳐도 다른 알림이 멈추지 않고, 일정이 바뀌거나 발송이 실패해도 지금 일정에 맞는 메일만 한 번 갑니다.

**Independent Test**: 가짜 메일 서버를 실패하게 한 뒤 방문 일시, 매물, 설정을 바꾸고 되살려, 지금 일정에 맞는 메일만 한 번 오는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T032 [US3] B3(겹침 몫)를 `src/test/java/estate/notification/security/NotificationCascadeSecurityTest.java`에 추가(FR-011, FR-018, FR-019, US3-8, US3-9): 커밋하지 않은 방문 알림 행이 있는 동안 그 매물의 삭제와 그 가구의 삭제가 각각 잠금을 기다리고, 커밋되면 204로 끝나며 그 매물의 발송 기록과 매물이 없음. 반대로 다른 연결이 매물 행을 잠그고 같은 트랜잭션에서 그 매물의 호가와 매물을 삭제한 채 커밋하지 않은 동안 실행을 시작하면 만들기가 기다리고, 커밋되면 그 매물의 발송 기록 없이 실행이 끝나며 같은 실행에서 같은 가구의 다른 매물의 행이 생기고 메일이 감. 가구 삭제처럼 한 가구의 매물을 모두 잠그고 삭제한 경우에는 그 가구 매물의 발송 기록이 없고 다른 가구의 매물의 행이 생기고 메일이 감. 탈퇴와 겹친 경우: 다른 연결이 사용자 행을 잠그고 같은 트랜잭션에서 그 사람의 `household_member`, `notification_setting`, 사용자 행을 이 순서로 삭제한 채 커밋하지 않은 동안(그 사람은 초대를 만든 적이 없는 member이고 보낼 거래 알림은 없음) 실행을 시작하면 방문 알림 행 만들기가 기다리고, 커밋되면 그 사람의 발송 기록 없이 실행이 끝나며 같은 매물의 다른 수신자에게는 행이 생기고 메일이 감. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 기존 파일)

### 구현

- [X] T033 [US3] `src/main/java/estate/notification/application/Deliveries.java`에서 거래 알림과 방문 알림의 만들기가 함께 사용하는 처리(T017)가 건너뛰는 외래 키 위반에 `notification_delivery_listing_id_fkey`를 추가한다(research R6). 구분하는 방법은 009의 사용자 외래 키와 같고, 그 밖의 무결성 오류는 그대로 던져 실행을 멈춘다. 처리가 메서드 하나라 그 밖의 무결성 오류가 실행을 멈추는 사례는 009의 T051이 보고 새로 만들지 않는다. T032가 통과한다. `ListingService.delete`의 매물 행 잠금을 없앤 구현, `HouseholdListings.lockIds`의 `for update`를 없앤 구현, 매물 외래 키 위반을 건너뛰지 않는 구현, 방문 알림의 만들기에서 사용자 외래 키 위반을 건너뛰지 않는 구현에서 T032가 실패하는지 변이로 확인하고 되돌린다

### 시나리오 테스트

- [X] T034 [US3] 서버 `src/test/java/estate/notification/NotificationRunTest.java`에 추가: US3-1(여러 번 실행해도 한 통, 한 행. SC-003), US3-2와 FR-008(보낸 뒤 방문 일시를 바꾸면 새 방문 일시의 고른 시점에 새 일시의 메일이 한 통 오고, 처음 방문 일시로 되돌리면 오지 않음), US3-3(보내지 못한 사이에 방문 일시를 바꾸면 앞의 일시가 적힌 메일은 없고 새 일시의 메일만 옴), FR-008과 FR-002(Edge Cases. 보내지 못한 방문 일시를 바꿨다가 되돌리면 다음 실행에서 한 통 오고, 고른 시점 전에 바꿨다가 되돌리면 그 실행에서는 오지 않고 시점 뒤의 실행에서 한 통 옴), US3-4와 FR-009와 FR-002(메일 서버가 거절하다 방문 일시 전에 되살아나면 다음 실행에서 오고, 거절하는 사이 시점을 이틀 전에서 3시간 전으로 늦췄으면 되살아난 실행에서는 오지 않고 새 시점 뒤의 실행에서 한 통 오며, 방문 일시가 된 뒤에 되살아나면 오지 않고 `sent_at`이 빈 채 남음), FR-009(거래 알림과 방문 알림이 함께 밀렸으면 번호가 작은 것부터 도착함), US3-6과 FR-002(고른 시점이 된 뒤 보내지 못한 사이에 껐다 켬, 뺐다 다시 추가, 나갔다 다시 들어옴은 각각 다음 실행에서 옴. 고른 시점 전에 껐다 켠 사람과 고른 시점 전에 뺐다 다시 추가한 단지는 각각 그 실행에서는 메일도 발송 기록도 없고 시점 뒤의 실행에서 한 통 옴), US3-10(준비되지 않은 채널로 만든 실행은 방문 알림 행을 만들지 않고, 그사이 방문 일시가 지난 일정과 남은 일정이 있을 때 준비된 채널로 실행하면 남은 일정의 메일만 감), FR-011(거래 알림 판정이 예외로 멈춘 실행은 방문 알림 행을 만들지 않고 다음 실행이 만들어 보냄. 예외가 방문 일시까지 이어진 뒤 정상 실행을 하면 그 방문 일정의 행도 메일도 없음(Edge Cases의 한계). 보낼 방문 읽기(`AlertLookup.visit`)가 첫 행에서만 예외를 던지는 조회로 만든 실행은 첫 행을 `sent_at`이 빈 채 두고 다음 행의 메일을 보냄). T041의 정리 뒤 US3-3은 `AlertRecipientSecurityTest.visitPostponedBeforeSending`이 확인하고, 고른 시점 전의 세 동작(방문 일시를 바꿨다 되돌림, 껐다 켬, 뺐다 다시 추가)은 `changedAndRestoredBeforeTheLeadTime` 하나가 확인한다 (서비스, 기존 파일)
- [X] T035 [US3] 메일 한 통마다의 확인을 `src/test/java/estate/notification/NotificationRunTest.java`에 추가(US3-7, FR-010, SC-004): 보낼 방문 알림을 둘 이상 두고 테스트가 만든 `NotificationChannel`이 첫 메일을 보내기에서 붙잡은 동안 뒤 행의 조건을 하나씩 바꾼 뒤 놓으면, 뒤 행은 발송 호출이 없음. 바꾸는 것: 방문 일시를 다른 시각으로 바꿈, 방문 일시를 비움, 매물 삭제, 방문 알림을 끔, 시점을 늦춤(이틀 전에서 3시간 전), 가구를 나감, 관심 단지에서 뺌, 시계를 뒤 행의 방문 일시로 옮김. 바꾸는 요청은 보내기를 기다리지 않고 끝나고, 첫 메일은 `sent_at`이 있음. 매물 삭제가 아닌 경우 뒤 행은 `sent_at`이 빈 채 남음. 방문 일시 비교를 없앤 구현, 다시 확인에서 고른 시점을 보지 않는 구현, 현재 시각을 실행 시작에 한 번만 읽는 구현, 조건을 보낼 행 목록과 함께 한 번에 읽는 구현에서 이 테스트가 실패하는지 변이로 확인하고 되돌린다 (서비스, 기존 파일)

**Checkpoint**: 일정, 설정, 매물이 바뀌어도 맞는 알림만 한 번씩 갑니다. 핵심 흐름의 알림 발송기 테스트 표의 방문 알림 행이 모두 통과합니다.

---

## Phase 6: User Story 4 - 메일의 링크로 매물 상세를 바로 연다 (Priority: P2)

**Goal**: 메일의 링크가 여는 화면을 테스트로 고정합니다. 화면 이동은 앞 기능이 이미 만들어 새로 만들 화면이 없고(research R10), 테스트가 실패한 경우만 T037이 수정합니다.

**Independent Test**: 메일 링크의 경로를 로그인한 상태, 로그인하지 않은 상태, 뺀 단지, 삭제된 매물, 가구가 없는 상태에서 엽니다.

- [X] T036 [US4] 메일 링크의 경로(`/complexes/{단지 번호}/listings/{매물 번호}`)를 바로 여는 테스트(FR-021, SC-007): `web/tests/unit/listing-edit.test.tsx`에 US4-1(매물 상세가 열리고 방문 일시와 주소가 보임), `web/tests/unit/login.test.tsx`에 US4-2(로그인하지 않으면 로그인 화면이고 구글 로그인 링크의 돌아갈 경로가 그 경로)와 US4-5(가구가 없으면 가구 없음 화면). 매물 조회의 409 `COMPLEX_NOT_INTEREST`가 단지 상세로 가는 것(US4-3)과 404가 "이미 삭제된 매물입니다." 뒤 단지 상세로 가는 것(US4-4)은 `web/tests/unit/listing-security.test.tsx`에 이미 있으므로 새로 만들지 않고 이름에 `010/US4-3`과 `010/US4-4`를 추가한다(보안 경계 테스트라 구현과 다른 쪽이 이름만 수정). 앞의 셋도 같은 동작을 이미 검증하는 테스트가 있으면 이름에 ID만 추가한다. 실패하는 경우는 T037에 넘긴다 (웹 화면, 기존 파일)
- [X] T037 [US4] T036에서 실패한 경우가 있으면 원인이 된 `web/src/`의 화면을 구현을 맡은 쪽이 수정하고 T036을 통과시킨다. 실패한 경우가 없으면 바꾼 것이 없다고 이 줄 끝에 적고 완료로 표시한다. 바꾼 것 없음

**Checkpoint**: 네 스토리가 모두 동작합니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면과 발송 확인

- [X] T038 e2e 헬퍼를 `web/tests/e2e/support.ts`에 추가한다(T039가 사용함): 지금부터 몇 시간 뒤의 한국 시간 방문 일시를 입력란의 형식(`YYYY-MM-DDTHH:mm`)으로 만드는 것, 가짜 값으로 매물을 등록하고 매물 상세까지 가는 것(이 파일에 이미 있는 `registerListing`이 방문 일시를 받게 함. 받지 않으면 지금의 값을 사용해 앞 기능의 테스트가 확인하는 동작은 바뀌지 않음). 받은 메일을 수신자의 주소로 걸러 읽는 것은 009가 만든 것을 사용한다 (전체 흐름, 기존 파일)
- [X] T039 Playwright `web/tests/e2e/visit-alerts.spec.ts`(US4-1, US4-2, FR-021, FR-022, SC-001, SC-006~SC-008): 가짜 구글로 로그인해 가구를 만들고 "예시마을 1단지"를 관심 단지로 추가한 뒤, 알림 설정에서 "3시간 전", "저장"을 누르고 방문 일시가 5시간 뒤인 매물을 등록하면 발송 간격(5초)의 세 배를 넘게 기다려도 그 주소의 메일이 없다. 알림 설정에서 "하루 전", "저장"을 누르면 저절로 시작한 예약 작업이 발송 간격의 세 배 안에 방문 일시가 적힌 메일 한 통을 보낸다(SC-001. Mailpit이 바로 접수하고 밀린 알림과 수집 실행이 없어 조건을 만족함). 로그아웃한 뒤 메일의 링크를 열어 로그인하면 그 매물의 매물 상세가 열린다. 알림 설정 화면이 360px에서 가로 스크롤이 없고 체크박스, 시점 셋, "저장"이 가려지지 않고 눌린다(`click({ trial: true })`) (전체 흐름, 새 파일, 사유: 방문 알림의 흐름을 검증하는 기존 e2e 파일이 없음)
- [ ] T040 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다
- [X] T041 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 010이 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 측정하는 패키지는 `estate.notification`, `estate.channel.mail`, `estate.screen`, `estate.listing.application`, `estate.household.application`이고(뒤의 둘은 T007이 삭제 연쇄를 함께 바꾸므로 같은 기준으로 둘 다 넣음. `web/tests/`는 변이로 측정하지 않음) 테스트 폴더는 `src/test/java/estate/notification/`, `src/test/java/estate/channel/mail/`, `src/test/java/estate/screen/`, `src/test/java/estate/listing/`, `src/test/java/estate/household/`이다. 정리 대상은 010이 추가하거나 수정한 테스트와 지원 파일 모두로, `src/test/java/estate/notification/VisitAlertRuleTest.java`, `NotificationRunTest.java`, `NotificationSettingsTest.java`, `src/test/java/estate/channel/mail/MailChannelTest.java`, `src/test/java/estate/schema/NotificationSchemaTest.java`, `src/test/java/estate/screen/NotificationSettingsApiTest.java`, `src/test/java/estate/user/LoginFlowTest.java`, `src/test/java/estate/support/Complexes.java`, `src/test/java/estate/support/Households.java`, `src/test/java/estate/support/HouseholdLock.java`, `web/tests/unit/notification-settings.test.tsx`, `web/tests/unit/complex-detail.test.tsx`, `web/tests/unit/listing-edit.test.tsx`, `web/tests/unit/login.test.tsx`, `web/tests/unit/api-mock.ts`, `web/tests/e2e/visit-alerts.spec.ts`, `web/tests/e2e/interest-listings.spec.ts`, `web/tests/e2e/trade-alerts.spec.ts`, `web/tests/e2e/visit-log.spec.ts`(세 번째 복사본이 된 체크박스 도우미의 정의만 옮김), `web/tests/e2e/support.ts`에서 010이 바꾼 것이다. 보안 경계 테스트(B1~B5의 `src/test/java/estate/notification/security/` 네 파일과 `web/tests/unit/notification-settings-security.test.tsx`, T036이 이름을 바꾸는 `web/tests/unit/listing-security.test.tsx`)는 삭제와 병합 대상이 아니고, 구현과 다른 쪽이 복사한 헬퍼를 공유 위치로 옮기는 것만 한다. 입력 오류의 기대 본문은 앞 기능의 `VisitLogSecurityTest`, `ListingLocationSecurityTest`에도 같은 글자로 있어 `src/test/java/estate/support/ProblemExpectations.java`로 옮기고 함께 고쳤다. 실제로 잰 것: 알림, 메일, 설정 화면 컨트롤러는 알림, 메일, 설정 화면, 로그인 테스트로, `HouseholdListings`와 `ListingService`와 `HouseholdService`는 알림 테스트만으로 정리 전후를 재어 `unique-kills compare`의 손실이 0이다. `unique-kills run`이 `estate.notification.application`에서 60분 상한을 넘겨 멈췄으므로 정리 전과 뒤를 모두 `mutate-changed`로 쟀다. 매물과 가구 테스트는 이 정리가 바꾸지 않아, 그 테스트까지 넣은 측정은 정리 뒤에만 했다. 커밋 메시지에 이름이 빠진 이어받은 사례: 방문 일시의 한국 시간은 `MailChannelTest.visitMail`, 시점마다 되풀이하던 꺼짐과 검증 안 됨은 `VisitAlertRuleTest`의 시점 하나인 같은 사례, 화면에서 저장 중 다시 누르기는 방문 알림과 시점을 바꾼 `010/US2-12 010/FR-015 009/FR-017` 사례 (단위와 서비스와 HTTP와 웹 화면과 전체 흐름, 기존 파일)
- [ ] T042 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 메일 계정 값, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III)
- [ ] T043 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T044의 리뷰어에게 전달한다
- [ ] T044 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, data-model, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 009의 동작(거래 알림의 판정과 재발송, 켠 시각)이 바뀌지 않았는지 함께 본다. 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다
- [X] T045 quickstart의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~13을 확인한다 (결과: 2026-12-27에 1~13이 모두 기대대로였다. PostgreSQL은 이미 떠 있던 것을 사용했고 `estate_manual`은 관리용 데이터베이스 `postgres`에 접속해 만들고 삭제했다)
- [ ] T046 실제 메일 발송 확인(research R12): 메일 발송 계정이 `.env`에 있으면 quickstart "실제 메일 서버로 보내기" 1~2를 확인하고, 결과는 research R12에 되는지 안 되는지만 적는다(메일 주소와 계정 값은 적지 않음). 계정이 없으면 넘김으로 적고 완료로 표시하지 않으며, 1단계 출시(`main` 머지) 전에 009의 확인과 함께 반드시 확인한다 (넘김: 메일 발송 계정이 없음. 1단계 출시 전에 009의 확인과 함께 확인)
- [ ] T047 사용자가 실제 구글 두 계정으로 quickstart "실제 구글 계정으로 확인하기" 1~5를 확인한다(사용자 작업. 메일은 Mailpit으로 받음). 결과는 이 작업 줄 끝에 단계마다 되는지 안 되는지만 적는다(이메일과 단지 이름은 적지 않음) (넘김: 저장소 소유자가 머지 뒤에 확인)
- [ ] T048 T044~T047에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 010 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T048 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T048의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 이 검사는 결과 파일과 머지 커밋으로 남으므로 작업 줄로 두지 않습니다.

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003"]
  setup --> found["Foundational T004~T008"]
  found --> us1["US1 T009~T019"]
  us1 --> us2["US2 T020~T031"]
  us2 --> us3["US3 T032~T035"]
  us3 --> us4["US4 T036~T037"]
  us4 --> polish["Polish T038~T048"]
```

- 005부터 009까지가 `develop/v1`에 머지된 뒤 시작합니다. 알림 기반은 009가 만들고, 매물 삭제와 가구 삭제 코드는 007과 008이 먼저 수정하기 때문입니다.
- 커밋 묶음: 아래 묶음은 테스트까지 한 커밋에 넣습니다. 묶음을 커밋할 때마다 서버 테스트와 웹 화면 테스트가 모두 통과해야 합니다. 보안 경계 테스트 파일은 구현과 다른 쪽이 작성하고 커밋만 함께 합니다.

  | 단계 | 한 커밋에 넣는 작업 | 나누면 안 되는 이유 |
  |---|---|---|
  | Foundational | T004~T007 | T004와 T006은 V10의 열과 삭제 연쇄가 있어야 통과하고, V10 뒤에는 009의 테이블 테스트가 T004의 수정 없이 실패함. 방문 알림 행이 있는 매물은 T007 없이 삭제할 수 없음 |
  | US1 | T009~T018 | T015가 `NotificationMessage`와 `AlertLookup`의 모양을 바꾸면 T016, T018과 T011, T013, T014의 테스트 수정이 없을 때 컴파일되지 않음. T012는 T015가 만드는 `VisitAlertRule`을, T009와 T010은 T018까지의 실행을 사용함 |
  | US2 서버 | T020, T023~T026 | T024가 저장 메서드의 인자를 늘리면 T025와 T020, T023의 수정 없이는 컴파일되지 않고, 새 필드가 필수라 009의 저장 테스트가 T020, T026의 수정 없이 실패함 |
  | US2 화면 | T021, T022, T027, T030 | T022는 T027의 입력이 있어야 통과하고, T027이 저장 본문을 바꾸면 009의 화면 테스트가 T030의 수정 없이 실패함 |
  | US2 빼기 문구 | T028, T029 | T028 뒤에는 T029의 수정 없이 문구 테스트가 실패함 |
  | US3 | T032, T033 | T032의 매물 삭제가 먼저 잠근 경우는 T033이 있어야 통과함 |
  | US4 | T036, T037 | T036에 실패한 사례가 있으면 T037의 수정이 있어야 통과함. 실패한 사례가 없으면 T036만 커밋함 |

  표에 없는 작업은 묶음과 따로 커밋해도 됩니다. T008은 Foundational 묶음 뒤, T019는 US1 묶음 뒤, T031은 US2 서버 묶음 뒤입니다.
- US2는 서버 묶음을 먼저 커밋하고 바로 이어 화면 묶음을 커밋합니다. 서버가 새 필드를 모르는 동안 새 화면이 저장하면 400이고, 서버 묶음만 있는 동안에도 이전 화면의 저장이 400이므로(새 필드가 필수) 두 묶음 사이의 커밋은 배포하지 않고 e2e도 화면 묶음 뒤에 실행합니다.
- 단계 리뷰: 단계의 묶음과 나머지 작업을 모두 커밋한 뒤 `scripts/verify/pre-review`를 실행하고, 통과하면 그 단계의 리뷰를 맡깁니다. 묶음마다 리뷰하지 않습니다.
- 테스트를 먼저 작성하는 작업(T004, T006, T009~T014, T020, T022, T023, T032)은 구현이 생길 때까지 컴파일되지 않거나 실패합니다. 클래스 이름과 메서드는 구현 작업에 적힌 것을 사용합니다. T006의 나가기, 제거, 빼기, 탈퇴와 T032의 첫 경우와 탈퇴와 겹친 경우는 앞 단계의 구현만으로 통과할 수 있고, 이때는 T033의 변이로 테스트의 힘을 확인합니다.
- US2의 화면 작업(T021, T022, T027~T030)은 Foundational 뒤 US1과 함께 작성할 수 있고, 커밋은 위 묶음과 순서를 따릅니다. T031은 US1의 실행과 T024의 저장에 기댑니다.
- US3은 US1의 `Deliveries`에 규칙을 추가하고 T035의 시점 변경에 US2의 저장을 사용하므로 US2 뒤입니다. T019, T031, T034, T035는 같은 파일이라 차례로 합니다. US3이 끝나기 전의 상태는 배포하지 않습니다.
- T041(테스트 정리) 뒤나 T044~T047에서 코드나 테스트가 바뀌면 T048 전에 T040을 다시 실행합니다.

## Parallel Example

```text
# US1에서 함께
T009~T011 보안 경계(구현과 다른 쪽)   T012 규칙 테스트

# US2에서 함께 작성(커밋은 위 묶음과 순서대로)
T026 서버 경로 시나리오   T029 빼기 알림 문구   T030 화면 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 화면에 보이는 변화는 아직 없습니다.
3. US1을 마치면 가짜 메일 서버로 하루 전 방문 알림을 받을 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3, US4를 차례로 마칩니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면과 발송 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
