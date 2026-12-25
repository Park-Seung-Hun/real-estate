# Tasks: 007 임장 기록

**Input**: `specs/007-visit-log/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `007/FR-003: ...`, 시나리오는 `007/US1-1: ...`). 기존 테스트의 이름을 바꿀 때도 같습니다. 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/unit/`의 공유 파일, `web/tests/e2e/support.ts`에 두고 복사하지 않습니다.
- 경계값은 가장 낮은 계층에서 한 번 검증하고, 상위 계층은 대표 사례 하나만 둡니다. 오류 본문은 모두 예외 처리기와 보안 필터가 만들므로 MockMvc로 확인합니다. `sendError`로 끝나는 응답은 이 기능에 새로 생기지 않습니다.
- "보안 경계" 묶음(research R13의 B1~B9)은 구현과 다른 쪽이 spec과 설계 문서(데이터 모델, C4 컴포넌트, 핵심 흐름, 결정 기록 0011, 0012, API 공통 규칙)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다. 계약 예시는 그 경우 하나의 값이고 같은 필드의 모든 경우 기대값으로 일반화하지 않습니다.
- 순서 테스트는 `HouseholdLock.holding`(가구 행)이나 `holdingListing`(매물 행)으로 행을 잠그고 `awaitWaiting(n)`으로 요청을 하나씩 줄 세운 뒤 잠금을 해제합니다. 구현 작업은 잠금 호출을 삭제한 구현에서 그 테스트가 실패하는지 변이로 확인하고 되돌립니다.
- 가짜 자료만 사용합니다("예시마을 1단지", "101동 1203호", 지어낸 메모). 실제 임장 기록을 옮기지 않습니다.

구현 단계(Setup, Foundational, US1~US4)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절). 단계마다 커밋하기 전에 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 임장 기록, 실제 이메일이 없는지 확인합니다(constitution III).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1~US4)입니다. 007은 나누지 않습니다. US4가 끝나기 전에는 기록이 있는 매물의 삭제가 외래 키에 걸려 500이고 나간 사람이 작성자로 남으므로, 네 스토리를 모두 마친 뒤 머지합니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검. 005와 006이 `develop/v1`에 머지된 뒤 시작합니다.

- [X] T001 `docs/*` 브랜치(005와 006이 머지된 `develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 열여덟 행을 모두 수정하고(수정하기 전에 표의 "지금 내용"을 그때의 문서와 다시 대조함), 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤(머지 훅은 `docs/*` 브랜치도 통과 기록을 확인함), 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. rebase 전에 `specs/007-visit-log/`의 문서가 모두 커밋되어 있어야 한다. 대상: `docs/architecture/data-model.md`(1, 2번), `docs/architecture/c4-component.md`(3, 4번), `docs/architecture/flows.md`(5~8번), `docs/architecture/api-conventions.md`(9, 10번), `docs/design/wireframes.md`(11~16번), `docs/design/wireframes/household-delete.wireloom`(15번), `docs/design/wireframes/household-leave.wireloom`(16번)과 두 `.svg`(`docs/design/wireframes/`에서 `npm run render`로 다시 만듦), `docs/adr/0012-personal-data-storage.md`(17번), `docs/adr/0014-file-storage.md`(18번). rebase한 뒤 `src/main/resources/db/migration/`에 V7이거나 그보다 큰 번호가 없는지 확인한다
- [X] T002 `specs/007-visit-log/checklists/requirements.md`의 미완료 항목이 없는지 확인한다(CLAUDE.md 구현 절)

---

## Phase 1: Setup

**Purpose**: 권한 키와 오류 코드, 계약 대조 테스트의 임시 목록

- [X] T003 [P] B9(FR-022): 계약 대조 테스트 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 연산의 임시 목록 `PENDING_007`(`get`과 `put /api/v1/household/checklist-items`, `get`과 `post /api/v1/household/listings/{listingId}/visit-logs`, `put`과 `delete /api/v1/household/visit-logs/{visitLogId}`)을 두고, 핸들러 없는 계약 연산이 이 목록과 정확히 같음을 확인하게 한다. T025, T035가 연산을 빼고 T043이 목록과 함께 원래 검사(`isEmpty`)로 되돌린다. 검사의 이름은 바꾸지 않는다. 구현과 다른 쪽이 작성 (HTTP, 기존 파일)
- [X] T004 [P] B9(FR-022): 권한 키 표 `src/test/java/estate/household/authz/PermissionTest.java`에 `visit_log:write`와 `checklist_item:write`(둘 다 owner와 member 허용, 결정 기록 0011)를 추가하고 이름의 상수 수를 맞춘다. 바꾼 이름에는 `007/FR-022`를 적는다. 구현과 다른 쪽이 작성 (단위, 기존 파일)
- [X] T005 `src/main/java/estate/household/authz/Permission.java`에 `VISIT_LOG_WRITE`, `CHECKLIST_ITEM_WRITE`를, `src/main/java/estate/common/web/ProblemCode.java`에 `VISIT_LOG_EXISTS`, `CHECKLIST_MODIFIED`, `LISTING_HAS_OTHERS_VISIT_LOG`를 추가한다(상태와 문구는 research R3의 표 그대로). T004가 통과한다

---

## Phase 2: Foundational

**Purpose**: 테이블, 기본 항목과 가구 삭제 연쇄, 본문 해석, 화면이 함께 사용하는 호출. 기본 항목을 만들기 시작하면 가구 삭제가 외래 키에 걸리므로 둘을 이 단계에서 함께 만듭니다. 이 단계가 끝나야 사용자 스토리를 시작합니다.

- [X] T006 `src/test/java/estate/schema/ListingSchemaTest.java`에 새 제약을 추가한다(FR-003, FR-004, FR-010, FR-014, FR-017, FR-021, data-model.md): 같은 가구의 같은 항목 이름 거절과 다른 가구의 같은 이름 허용, 같은 매물과 작성자와 방문일 거절, 작성자가 null인 같은 방문일 둘 허용, 점수 0과 6 거절과 null 허용, 기록이 있는 매물과 항목이 있는 가구의 삭제가 외래 키로 거절됨. `cleanUp`에 새 테이블 삭제를 추가한다 (서비스, 기존 파일)
- [X] T007 `src/test/java/estate/skeleton/FlywayMigrationTest.java`에 V7이 이미 있는 가구를 채우는 테스트를 추가한다(FR-001, US1-1): 별도 스키마에 `target("4")`로 적용하고 가구 둘을 넣은 뒤 끝까지 적용하면 두 가구 모두 데이터 모델의 기본 항목 10개를 순서대로 가짐. 끝나면 스키마를 삭제한다(research R8) (서비스, 기존 파일)
- [X] T008 마이그레이션 `src/main/resources/db/migration/V7__visit_logs.sql`을 만든다(data-model.md, research R8): 시퀀스 `checklist_item_id_seq`, `visit_log_id_seq`, 테이블 셋과 제약 이름 `checklist_item_household_label_key (household_id, label)`, `visit_log_listing_author_date_key (listing_id, author_id, visited_on)`, `visit_log_score_range (score between 1 and 5)`, `visit_log_check_pk (visit_log_id, item_label)`. `author_id`, `score`, `memo`만 비울 수 있고, 외래 키에 연쇄 삭제를 두지 않는다. 이어서 모든 가구에 기본 항목 10개를 `sort_order` 1~10으로 삽입한다. T006과 T007이 통과한다
- [X] T009 테스트 지원을 만든다: `src/test/java/estate/support/VisitLogs.java`에 기록과 체크 결과를 SQL로 넣기(작성자 null 가능), 체크리스트 항목을 SQL로 추가와 삭제, 기록과 체크 결과 행 전체와 항목 행 전체를 글자 목록으로 읽기, API로 기록 작성(T024 뒤에 동작)을 둔다. `src/test/java/estate/support/LoginIntegrationTest.java`의 `Reset`이 `visit_log_check`, `visit_log`를 `listing` 앞에서, `checklist_item`을 `household` 앞에서 삭제하게 한다(클래스 주석의 순서도 수정) (HTTP, 새 파일, 사유: 임장 기록을 만들고 행을 읽는 공유 도우미가 없음. `LoginIntegrationTest.java`는 기존 파일)
- [X] T010 B6(가구 삭제 몫)를 `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`에 추가(FR-021, US4-9): 두 구성원의 기록과 작성자가 비워진 기록이 있는 가구 A를 삭제하면 204이고 A의 기록, 체크 결과, 체크리스트 항목이 모두 없으며 가구 B의 기록, 체크 결과, 항목이 그대로임. 관심 단지에서 뺀 단지의 기록도 삭제됨. 기존 `snapshot`에 새 테이블 셋을 추가한다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T011 `src/test/java/estate/household/HouseholdCreateTest.java`에 추가(FR-001, US1-1): 가구를 만들면 데이터 모델의 기본 항목 10개가 순서대로 생기고(기대값은 테스트에 직접 적음), 테스트 동안만 둔 트리거로 항목 삽입을 실패시키면 가구와 멤버십 행이 남지 않음 (HTTP, 기존 파일)
- [X] T012 [P] 가구 행을 SQL로 직접 삭제하는 테스트 도우미 둘이 항목을 먼저 삭제하게 수정한다: `src/test/java/estate/listing/security/LockOrderSecurityTest.java`의 `deleteHousehold`, `src/test/java/estate/household/security/HouseholdConcurrencySecurityTest.java`의 `serviceAfterDeletionIsNoHousehold`. rebase한 뒤 가구 행을 SQL로 삭제하는 테스트를 한 번 더 검색해 005와 006이 추가한 것이 있으면 함께 수정한다. 검사하는 동작과 이름은 바꾸지 않는다. 동작이 바뀌지 않았는지 구현과 다른 쪽이 확인한다 (HTTP, 기존 파일)
- [X] T013 기본 항목과 가구 삭제 연쇄를 만든다(research R8, R9): `src/main/java/estate/listing/application/ChecklistService.java`에 기본 항목 이름 상수와 `createDefaults(householdId)`(트랜잭션 필수), `src/main/java/estate/household/application/HouseholdService.java`의 `create`에서 멤버십 `saveAndFlush` 뒤에 호출, `src/main/java/estate/listing/application/HouseholdListings.java`의 `deleteAllOf`가 매물 행을 잠근 뒤 체크 결과, 기록, 호가, 매물, 관심 단지, 체크리스트 항목 순서로 삭제. `deleteHousehold`의 주석은 010의 몫만 남기고, 008이 사진 행을 삭제할 자리라는 주석은 `deleteAllOf`의 체크 결과 삭제 앞에 둔다. T010, T011과 002, 004의 서버 테스트가 통과한다
- [X] T014 [P] B4: 본문 해석 테스트 `src/test/java/estate/listing/application/VisitLogBodyTest.java`(FR-003, FR-014, US1-5, US3-5, US3-6): `ListingBodies`를 스프링 없이 만들어 research R4 표의 모든 줄을 확인한다. 방문일은 오늘과 0001-01-01은 됨, 내일과 0000-01-01과 없는 날짜와 다섯 자리 연도와 null과 숫자는 400, 한국 시간 0시 앞뒤(UTC로는 같은 날)에서 오늘이 바뀜. 점수는 1, 5, null, 없음은 됨, 0, 6, 실수, 글자는 400. 메모는 2,000자(이모지 포함 코드 포인트)는 됨, 2,001자는 400, 앞뒤 공백을 빼고 공백만이면 null, 안의 줄바꿈 유지. `checkedItemIds`는 빈 배열과 겹친 번호는 됨, 없음과 null과 0과 글자 섞임은 400. `checkedLabels`는 글자 배열만 되고 겹친 이름은 됨, 저장된 이름이 아닌 것은 400이며 `memo`도 틀리면 pointer는 `#/checkedLabels`. 항목은 이름 1자와 20자, 0개와 30개는 됨, `items`가 배열이 아님과 빈 이름과 21자와 31개와 앞뒤 공백을 빼면 같은 이름(뒤의 항목)과 같은 번호 둘은 400이고 pointer가 표와 같음. 메모와 이름의 U+0000과 짝이 없는 서로게이트는 400이고 문구는 그 필드의 길이 문구와 같음. 앞 항목과 같으면서 21자인 이름은 길이 문구. 알 수 없는 필드와 깨진 JSON은 `#`. 여러 필드가 틀리면 표의 순서에서 처음 하나이고, 모든 오류의 문구가 표와 같으며 보낸 값이 예외에 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (단위, 새 파일, 사유: `ListingBodies`를 스프링 없이 검증하는 기존 파일이 없고 `ListingBodySecurityTest`는 HTTP 계층임)
- [X] T015 `src/main/java/estate/listing/application/ListingBodies.java`에 기록 작성, 기록 수정, 체크리스트 저장 본문의 해석과 record를 추가한다(research R4). 기록 수정의 해석은 저장된 항목 이름을 인자로 받아 표의 순서대로 확인한다. 날짜 해석은 `checkedOn`과 함께 사용하는 메서드 하나로 묶고, 004와 006의 본문 규칙과 문구는 바꾸지 않는다. T014와 `ListingBodySecurityTest`가 통과한다
- [X] T016 [P] 화면의 호출과 날짜 표시를 만든다(contracts/openapi.yaml, research R10): `web/src/api/client.ts`에 형식 `Checklist`, `VisitLog`와 호출 여섯(체크리스트 조회와 저장, 기록 목록, 작성, 수정, 삭제), 오류 코드 확인 함수 셋, `ComplexDetail.remainingVisitLogCount`를 추가하고, `web/src/format.ts`에 날짜 표시 함수(올해가 아니면 연도를 붙임)를 추가하고 `seoulToday()`를 현재 있는 파일에서 `format.ts`로 옮긴다. 옮긴 함수의 동작은 바꾸지 않는다
- [X] T017 [P] `web/tests/unit/api-mock.ts`의 `mockApi`가 `GET /api/v1/household/listings/{번호}/visit-logs`에 기본 응답(200, `visitLogs` 빈 배열)을 주게 한다. handler가 응답을 주면 그것을 사용한다. 앞 기능의 매물 상세 테스트가 기록 목록을 흉내 내지 않아도 통과하게 하려는 것이다 (웹 화면, 기존 파일)

**Checkpoint**: 새 가구와 이미 있는 가구에 기본 항목이 있고, 가구 삭제가 새 테이블까지 삭제합니다. 앞 기능의 서버 테스트와 화면 테스트가 통과합니다. `PENDING_007`에는 여섯 연산이 있습니다.

---

## Phase 3: User Story 1 - 방문한 매물에 임장 기록을 작성하고 함께 본다 (Priority: P1)

**Goal**: 매물 상세에서 기록을 작성하고 두 사람의 기록을 함께 봅니다.

**Independent Test**: 구성원 둘이 같은 매물에 기록을 작성해 두 사람 모두 매물 상세에서 두 기록을 보는지, 다른 가구의 매물에는 404인지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T018 [US1] B1, B3, B7(조회와 작성 몫) `src/test/java/estate/listing/security/VisitLogSecurityTest.java`(FR-018, FR-022, FR-023, FR-024, SC-006, SC-009, US1-12, US1-13, US4-5): 다른 가구의 매물, 없는 번호, 0, 숫자가 아닌 값, `long` 범위를 넘는 값의 기록 목록과 작성이 계약 예시와 같은 404 본문이고 깨진 JSON이어도 404이며 행이 늘지 않음. 체크리스트 조회, 기록 목록, 작성이 로그인 없으면 401, 가구 없으면 403 `NO_HOUSEHOLD`, 작성의 Origin이 다르면 403 `ORIGIN_REJECTED`, 내 매물의 틀린 본문은 그다음 400. 체크리스트 조회는 자기 가구의 항목만 반환. 다른 가구의 항목 번호를 `checkedItemIds`에 넣어도 없는 번호를 넣은 것과 응답과 저장 결과가 같음. 뺀 단지의 매물의 기록 목록은 409 `COMPLEX_NOT_INTEREST`이고 메모가 없으며 다른 가구 사람에게는 404. 목록 응답에 로그인 이메일이 없음. 작성 성공, 400(가짜 메모가 든 본문), 409의 응답과 로그(`OutputCaptureExtension`, `estate` 로거 DEBUG 포함)에 가짜 메모 원문이 없음(성공은 로그만). 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 새 파일, 사유: 새 자원의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠)
- [X] T019 [US1] B5(작성 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-004, FR-020, SC-002, US4-10): 가구 행을 잠그고 구성원 제거, 그 구성원의 기록 작성 순서로 줄 세우면 제거 204, 작성 403 `NO_HOUSEHOLD`이고 기록이 없음. 이 순서에서 틀린 본문을 보낸 작성도 400이 아니라 같은 403임. 나가기가 앞서도 같음. 가구 삭제가 앞서면 작성 403이고 기록이 없음. 기록 작성, 가구 삭제 순서면 201과 204이고 그 기록과 체크 결과가 없음. 매물 행을 잠그고 같은 사람의 같은 방문일 작성 둘을 줄 세우면 201과 409 `VISIT_LOG_EXISTS`이고 기록이 하나. 매물 삭제와 겹치는 순서는 삭제 연쇄를 만드는 T049가 본다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T020 [P] [US1] B8(목록과 작성 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-007, FR-022, US1-13, research R11): 기록 목록과 작성 화면의 요청(매물, 체크리스트, 저장)의 401은 화면을 떠난 뒤 와도 같은 로그인 세션이면 로그인 화면, 403 `NO_HOUSEHOLD`는 목록 다시 읽기 신호, 저장의 404는 "이미 삭제된 매물입니다." 뒤 단지 상세, 매물 조회의 409는 단지 상세, 떠난 뒤 온 201과 목록 응답은 화면을 바꾸지 않음. 메모가 `localStorage`와 `sessionStorage`와 주소에 남지 않음. 응답을 미룬 요청은 나간 것을 먼저 기다린다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T021 [US1] 엔티티 `src/main/java/estate/listing/domain/VisitLog.java`(체크 결과는 `@ElementCollection`과 `sort_order` 순서, 작성 때 `created_at`과 `updated_at`은 같은 값)와 `src/main/java/estate/listing/domain/VisitLogRepository.java`(매물의 기록을 체크 결과와 함께 한 번에 읽기, 같은 매물과 작성자와 방문일이 있는지)를 만든다. 번호는 `visit_log_id_seq`, `allocationSize = 1`이다
- [X] T022 [US1] `src/main/java/estate/household/application/Memberships.java`에 `isMember(householdId, userId)`를 추가하고, `src/main/java/estate/listing/application/ListingService.java`의 `lock`과 `requireInterest`를 패키지 공개로 바꾼다(동작은 바꾸지 않음)
- [X] T023 [US1] `src/main/java/estate/listing/application/VisitLogService.java`에 작성과 목록을 만든다(research R3, R5, R6). 작성은 가구 행 공유 잠금, 구성원 다시 확인, 매물 행 `for update`, 본문 해석, 같은 방문일 확인, 관심 단지 만들기(`InterestComplexService.insertIfAbsent`), 현재 항목마다 이름과 순서와 체크 여부 복사 순서다. 시각은 주입한 `Clock`을 마이크로초로 자른다. 목록은 매물이 내 가구의 것인지(404), 관심 단지인지(409) 확인한 뒤 방문일 내림차순, 내 기록 먼저, 번호 내림차순으로 반환한다. 메모를 로그에 남기지 않는다
- [X] T024 [US1] `src/main/java/estate/listing/application/ChecklistService.java`에 조회(버전 계산 포함, research R7), `src/main/java/estate/listing/web/VisitLogController.java`에 `GET /api/v1/household/checklist-items`와 `POST /api/v1/household/listings/{listingId}/visit-logs`, `src/main/java/estate/screen/VisitLogScreenController.java`에 `GET /api/v1/household/listings/{listingId}/visit-logs`(`UserProfiles.find`로 표시 이름만 합침)를 만든다. T018, T019가 통과한다. 가구 행 공유 잠금, 구성원 다시 확인, 매물 행 잠금을 하나씩 삭제한 구현에서 T019가 실패하는지 변이로 확인하고 되돌린다
- [X] T025 [US1] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 `PENDING_007`에서 T024가 만든 셋을 뺀다(FR-022). 구현과 다른 쪽이 확인한다 (HTTP, 기존 파일)
- [X] T026 [US1] 매물 상세의 기록을 만든다: `web/src/pages/VisitLogs.tsx`(목록 요청, 기록 카드, 내 기록의 "수정" 버튼과 `state: { fromDetail: true }`를 넘기는 수정 경로로의 이동, 비었을 때와 실패 때의 문구. `useListingErrors`를 따로 호출하지 않고 매물 상세의 `onListingError`를 넘겨받음. 수정 경로는 T036이 만듦)와 `web/src/pages/ListingDetailPage.tsx`의 "임장 기록 작성" 버튼(방문 일시 아래, `state: { fromDetail: true }`)과 맨 아래 "임장 기록" 절, `web/src/styles/app.css`(메모 `white-space: pre-wrap`, 체크박스 줄). 문구와 모양은 research R10, R12, 응답 처리는 R11이다. 005가 추가한 지도 영역과 006이 추가한 호가 이력, 실거래 비교 영역은 그대로 둔다
- [X] T027 [US1] 작성 화면 `web/src/pages/VisitLogFormPage.tsx`와 `web/src/App.tsx`의 경로 `/complexes/:complexId/listings/:listingId/visit-logs/new`를 만든다(research R10, R11): 매물과 체크리스트를 요청하고, 내 표시 이름은 앱의 구성원 목록에서 받는다. 방문일 처음 값은 `seoulToday()`, 체크는 항목 번호의 집합, 점수는 1에서 5와 빈 값의 목록 선택이다. 보내기 전 확인과 문구는 R4, 저장 뒤 이동은 004의 매물 수정과 같다. "항목 편집" 버튼은 T044에서 추가한다. T020과 앞 기능의 화면 테스트가 통과한다

### 시나리오 테스트

- [X] T028 [P] [US1] 서버 `src/test/java/estate/listing/VisitLogTest.java`(FR-002, FR-003, FR-005, FR-006, FR-008): US1-1(새 가구의 체크리스트 조회), US1-3(저장한 값과 체크 결과가 목록에 순서대로), US1-4(방문일만 저장하면 점수와 메모 null, 모든 항목 false), US1-5의 대표 하나(내일이면 400이고 행 없음), US1-6(같은 방문일은 409, 다른 구성원은 201), US1-7(두 구성원의 목록에서 `mine`과 표시 이름, 처음에는 `createdAt`과 `updatedAt`이 같고 `+09:00`), US1-8(방문일이 늦은 것부터, 같은 날은 보는 사람의 기록부터, 작성자가 비워진 같은 날 기록 둘은 번호가 큰 것부터. 비었으면 빈 배열), US1-9(메모의 줄바꿈), US1-10(구성원 A가 매물과 체크리스트를 조회해 작성 화면을 연 상태를 만들고, 구성원 B가 그 단지를 관심 단지에서 뺀 뒤, A가 앞서 받은 항목 번호로 저장하면 201이고 체크가 남으며 관심 단지 행이 다시 생김), FR-006의 함께 저장(뺀 단지의 매물에서 테스트 동안만 둔 트리거로 `visit_log_check` 삽입을 실패시키면 저장이 실패하고 기록과 관심 단지 행이 모두 없음. 트리거를 없앤 뒤 같은 저장은 201), 표시 이름이 없는 구성원은 `authorDisplayName` null이고 `authorLeft` false, 방문 일시가 앞으로이고 상태가 계약인 매물에도 201(Edge Cases) (HTTP, 새 파일, 사유: 임장 기록 경로를 검증하는 기존 파일이 없음)
- [X] T029 [P] [US1] 화면 `web/tests/unit/visit-log.test.tsx`(FR-002, FR-003, FR-007, FR-008, SC-001): US1-2(작성 화면의 처음 값과 요청), US1-3(보낸 본문, 저장 뒤 매물 상세, 뒤로 가면 단지 상세, 주소로 바로 연 화면도 저장 뒤 매물 상세), US1-4(처음 값 그대로 저장 버튼 한 번으로 저장, 점수와 메모 줄 없음), US1-5(내일과 빈 방문일과 2,001자의 문구와 입력 유지, 요청 없음, 저장할 수 없는 글자가 든 메모는 2,001자와 같은 문구와 입력 유지, 요청 없음, 2,000자는 요청이 나감, 서버 400의 pointer 처리), US1-6(409 안내와 입력 유지), US1-7(카드의 이름, "(나)", 날짜 문장의 작성과 수정, 점수, 체크 결과, "수정" 버튼은 내 기록에만), US1-8(비었을 때의 문구), US1-9(메모가 한 요소에 줄바꿈 그대로), US1-11(500과 네트워크 오류의 문구와 입력 유지, 응답 전 두 번 눌러도 요청 하나), 한국 시간 0시를 넘겨 저장해도 화면에 보이던 방문일을 보냄(Edge Cases), 올해가 아닌 날짜, "나간 구성원"과 "이름 없는 구성원"과 이름 없는 내 기록, 기록 목록만 실패하면 그 자리에 안내가 보이고 상태를 바꿀 수 있음 (웹 화면, 새 파일, 사유: 임장 기록 화면을 검증하는 기존 파일이 없음)

**Checkpoint**: 두 구성원이 기록을 작성하고 매물 상세에서 함께 봅니다. quickstart 1~8의 동작이 완성됩니다. 기록이 있는 매물의 삭제(거절, 기록과 함께 삭제, 기록 저장과 겹칠 때의 순서)는 아직 되지 않고 US4에서 완성합니다.

---

## Phase 4: User Story 2 - 내 임장 기록을 수정하거나 삭제한다 (Priority: P2)

**Goal**: 작성자만 자기 기록을 수정하고 삭제합니다.

**Independent Test**: 내 기록의 수정과 삭제가 되고, 다른 구성원의 기록은 owner라도 403인지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T030 [US2] B1, B2, B3, B7(수정과 삭제 몫)를 `src/test/java/estate/listing/security/VisitLogSecurityTest.java`에 추가(FR-011, FR-012, FR-018, FR-022, FR-023, FR-024, SC-006, SC-009, US2-6, US2-7, US2-9): 다른 가구의 기록과 없는 번호들의 수정과 삭제가 글자까지 같은 404이고 행이 그대로. owner가 member의 기록을, member가 owner의 기록을, 누구든 작성자가 비워진 기록을 수정하거나 삭제하면 403 `PERMISSION_DENIED`이고 행이 그대로이며 깨진 JSON이어도 403. 로그인 없음 401, 가구 없음 403, Origin이 다르면 403이 먼저. 내 기록의 틀린 본문은 400, 뺀 단지면 올바른 본문이 409 `COMPLEX_NOT_INTEREST`이고 틀린 본문은 400이 먼저, 뺀 단지의 남의 기록은 403. 저장되지 않은 이름의 `checkedLabels`는 400. 수정 요청의 응답과 로그에 가짜 메모 원문이 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T031 [US2] B5(수정과 삭제 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-004, FR-020, SC-002): 가구 행을 잠그고 구성원 제거, 그 구성원의 기록 수정 순서면 204와 403 `NO_HOUSEHOLD`이고 기록의 방문일, 메모, 점수, 체크 결과, `updated_at`이 그대로(작성자는 T048이 봄). 가구 삭제가 앞서면 수정과 삭제가 403. 매물 행을 잠그고 같은 기록의 삭제, 수정 순서면 204와 404. 매물 행을 잠그고 방문일이 다른 내 기록 둘을 같은 날로 바꾸는 수정 둘을 줄 세우면 204와 409이고 겹친 기록이 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T032 [P] [US2] B8(수정과 삭제 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-012, US2-8, US2-9): 수정 화면의 조회, 저장, 삭제의 401과 403 `NO_HOUSEHOLD`(T020과 같은 규칙), 저장과 삭제의 404와 목록에 없는 번호는 "이미 삭제된 임장 기록입니다." 뒤 매물 상세로 바꿔 이동, 409 `COMPLEX_NOT_INTEREST`는 단지 상세, 남의 기록 번호로 연 수정 주소는 입력란 없이 매물 상세, 떠난 뒤 온 응답은 화면을 바꾸지 않음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T033 [US2] `src/main/java/estate/listing/application/VisitLogService.java`에 수정과 삭제를 추가한다(research R6): 가구 행 공유 잠금, 구성원 다시 확인, 기록의 매물 행 `for update of l`(가구 조건 포함), 기록 다시 읽기(없으면 404), 작성자(403), 본문(400), 관심 단지(409), 같은 방문일의 다른 내 기록(409) 순서다. 본문 해석에는 그 기록에 저장된 항목 이름을 넘긴다. 008이 사진 행을 삭제할 자리라는 주석을 기록 삭제의 체크 결과 삭제 앞에 둔다. 수정은 방문일, 저장된 항목의 체크 여부, 메모, 점수, `updated_at`만 바꾼다
- [X] T034 [US2] `src/main/java/estate/listing/web/VisitLogController.java`에 `PUT`과 `DELETE /api/v1/household/visit-logs/{visitLogId}`(`@Access(VISIT_LOG_WRITE)`, 번호는 `PathIds.parse`)를 추가한다. T030, T031이 통과한다. 가구 행 공유 잠금, 구성원 다시 확인, 매물 행 잠금을 하나씩 삭제한 구현에서 T031이 실패하는지 변이로 확인하고 되돌린다
- [X] T035 [US2] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 `PENDING_007`에서 T034가 만든 둘을 뺀다(FR-022). 구현과 다른 쪽이 확인한다 (HTTP, 기존 파일)
- [X] T036 [US2] `web/src/pages/VisitLogFormPage.tsx`에 수정 모드를, `web/src/App.tsx`에 경로 `/complexes/:complexId/listings/:listingId/visit-logs/:visitLogId/edit`를 만든다(research R10, R11): 기록 목록에서 그 번호의 내 기록을 찾아 채우고, 체크는 저장된 이름의 집합으로 다루며, "기록 삭제"와 확인 창(004의 매물 삭제 확인 창과 같은 모양)을 둔다. T032가 통과한다

### 시나리오 테스트

- [X] T037 [P] [US2] 서버 `src/test/java/estate/listing/VisitLogTest.java`에 추가(FR-009, FR-010): US2-2(가구의 항목을 SQL로 바꾼 뒤 수정해도 저장된 이름과 순서 그대로이고 체크만 바뀜), US2-3(시계를 옮겨 수정하면 `updatedAt`만 바뀌고, 메모와 점수를 비울 수 있으며, 작성자와 `createdAt`이 그대로), US2-4(방문일을 다른 내 기록과 같은 날로 바꾸면 409이고 두 기록이 그대로, 방문일을 바꾸지 않은 수정은 204), US2-5(삭제하면 그 기록과 체크 결과만 없고 매물과 다른 기록은 그대로), US2-8(삭제한 기록의 수정과 삭제는 404), 이어서 두 번 수정하면 나중 값이 남음(Edge Cases) (HTTP, 기존 파일)
- [X] T038 [P] [US2] 화면 `web/tests/unit/visit-log.test.tsx`에 추가(FR-009, FR-010): US2-1(제목, 채운 값, "기록 저장"과 "기록 삭제", "항목 편집" 없음), US2-2(저장된 이름으로 보이고 `checkedLabels`를 보냄), US2-3(저장 뒤 매물 상세에 "수정" 날짜, 뒤로 가면 단지 상세, 메모와 점수를 비우면 null), US2-4(409 안내), US2-5(확인 창의 문구, 취소하면 요청 없음, 삭제 요청 하나와 응답 전 두 버튼 비활성, 204 뒤 매물 상세, 500이면 창을 닫고 안내) (웹 화면, 기존 파일)

**Checkpoint**: 작성자만 기록을 수정하고 삭제합니다. quickstart 9~11의 동작이 완성됩니다.

---

## Phase 5: User Story 3 - 가구의 체크리스트를 편집한다 (Priority: P2)

**Goal**: 작성 화면에서 체크리스트를 편집하고 작성하던 입력으로 돌아옵니다.

**Independent Test**: 편집한 항목이 두 구성원의 새 기록에 나오고, 저장한 기록과 작성하던 입력이 그대로이며, 동시 편집의 나중 저장이 거절되는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T039 [US3] B1, B3(체크리스트 저장 몫)를 `src/test/java/estate/listing/security/VisitLogSecurityTest.java`에 추가(FR-022, FR-023, US3-11): 틀린 본문이어도 로그인 없음 401, 가구 없음 403, Origin이 다르면 403, 그다음 400. 저장은 자기 가구의 항목만 바꾸고 다른 가구의 항목 행이 그대로. 다른 가구의 항목 번호를 넣은 저장은 없는 번호를 넣은 것과 글자까지 같은 400(pointer `#/items/n/checklistItemId`)이고 두 가구의 항목이 그대로. 다른 가구의 `version`을 보내면 409. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T040 [US3] B5(체크리스트 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-005, FR-015, FR-020, SC-008, US3-8, US3-10, US4-10): 가구 행을 잠그고 두 구성원의 같은 `version` 저장 둘을 줄 세우면 200과 409 `CHECKLIST_MODIFIED`이고 먼저 저장한 항목이 남음. 체크리스트 저장, 기록 작성 순서면 기록이 바뀐 항목으로 저장됨(이름을 바꾼 항목의 체크는 남고, 추가된 항목은 체크되지 않고, 삭제된 항목은 없음). 구성원 제거, 그 구성원의 체크리스트 저장 순서면 204와 403 `NO_HOUSEHOLD`이고 가구의 항목이 그대로이며 응답 본문이 기록 작성의 같은 경우와 같음. 틀린 본문을 보낸 저장도 400이 아니라 같은 403임. 나가기가 앞서도 같음. 가구 삭제가 앞서면 저장이 403 `NO_HOUSEHOLD`이고 항목이 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T041 [P] [US3] B8(체크리스트 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-022, research R11): 체크리스트 저장과 다시 불러오기의 401과 403 `NO_HOUSEHOLD`(T020과 같은 규칙), 첫 화면으로 떠난 뒤 온 저장과 다시 불러오기의 응답은 화면과 방문 기록을 바꾸지 않음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T042 [US3] `src/main/java/estate/listing/application/ChecklistService.java`에 저장을, `src/main/java/estate/listing/web/VisitLogController.java`에 `PUT /api/v1/household/checklist-items`(`@Access(CHECKLIST_ITEM_WRITE)`)를 추가한다(research R7): 가구 행 `for update`(없으면 403), 구성원 다시 확인(`Memberships.isMember`, 아니면 403), 본문(400), 버전 비교(409), 번호 확인(400), 그 가구의 항목 전체 삭제 뒤 본문 순서대로 삽입(있던 번호 유지, 새 항목만 시퀀스). 응답은 저장한 목록과 새 버전이다. T039, T040이 통과한다. 가구 행 잠금과 구성원 다시 확인을 하나씩 삭제한 구현에서 T040이 실패하는지 변이로 확인하고 되돌린다
- [X] T043 [US3] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_007`을 삭제하고 핸들러 없는 계약 연산이 비었는지 보는 원래 검사로 되돌린다(FR-022). 검사가 T003 전과 같은지 구현과 다른 쪽이 확인한다 (HTTP, 기존 파일)
- [X] T044 [US3] 편집 화면 `web/src/pages/ChecklistEditor.tsx`와 `web/src/pages/VisitLogFormPage.tsx`의 "항목 편집"을 만든다(research R7, R10, R11, R12): 같은 주소에 `state: { ...state, checklist: true }`로 이동하고, 작성 화면의 컴포넌트를 내리지 않은 채 편집 화면을 그린다. 편집은 작성 화면이 읽어 둔 목록과 버전으로 시작하고 완료 때 그 버전을 보낸다. 완료 때 새 항목 입력란에 남은 글자(공백만 있으면 제외)는 먼저 목록 끝의 항목으로 옮긴 뒤 확인하고(이미 30개이면 옮기지 않고 목록 아래에 안내), 틀린 항목마다 그 아래에 문구 하나를 보인다. 200이면 작성 화면의 항목과 버전을 응답으로 바꾸고 그 완료를 보낸 편집 화면이 아직 열려 있을 때만 `navigate(-1)`. 409면 충돌 안내와 "다시 불러오기"이고, 다시 불러온 목록과 버전은 편집 화면과 작성 화면 모두에 반영하며, 다시 불러오지 못하면 "잠시 후 다시 시도해 주세요."와 함께 충돌 안내와 편집 내용을 그대로 둔다. "완료"와 "다시 불러오기"는 앞 응답이 올 때까지 비활성이고(편집을 다시 열어도 같음), 응답 전에 돌아간 편집 화면의 실패와 다시 불러오기 응답은 버린다. 첫 항목의 "올리기"와 마지막 항목의 "내리기"는 비활성이다. 항목마다 순서를 붙인 `aria-label`을 둔다. 작성할 때만 "항목 편집"을 보인다. T041이 통과한다

### 시나리오 테스트

- [X] T045 [P] [US3] 서버 `src/test/java/estate/listing/ChecklistTest.java`(FR-013, FR-014, FR-015, SC-004): US3-2(이름, 순서, 삭제, 추가를 한 번에 저장하고 다른 구성원의 조회가 같음, 있던 항목의 번호 유지), 두 항목의 이름을 맞바꿔도 저장됨, US3-5와 US3-6의 대표 하나(겹친 이름은 400이고 항목이 그대로), US3-8(앞 버전의 저장은 409이고 다시 조회한 버전으로는 200), 내용이 같은 저장 뒤에는 앞 버전으로도 저장됨, FR-015의 내용 비교(다른 구성원이 이름을 바꿨다가 같은 목록으로 되돌린 뒤 처음 버전의 저장은 200이고, 항목을 삭제했다가 같은 이름으로 다시 추가한 뒤 처음 버전의 저장은 409. 버전 계산이 저장 서비스 안에 있어 이 파일이 가장 낮은 계층임), US3-9(모두 삭제하면 빈 배열이고 그 뒤 기록의 체크 결과도 빈 배열), SC-004(기록을 저장한 뒤 항목을 바꾸고 삭제해도 그 기록의 이름, 순서, 체크 결과가 그대로) (HTTP, 새 파일, 사유: 체크리스트 경로를 검증하는 기존 파일이 없음)
- [X] T046 [P] [US3] 화면 `web/tests/unit/checklist-edit.test.tsx`(FR-013, FR-014, FR-015, FR-016, SC-005): US3-1(편집 화면의 요소와 처음 값, 편집을 열 때 다시 조회하지 않고 작성 화면이 읽어 둔 목록이 보임, 첫 항목의 올리기와 마지막 항목의 내리기는 비활성), US3-2(보낸 본문이 작성 화면이 받은 `version`과 순서대로의 항목이고 새 항목에는 번호가 없음), US3-3(편집 뒤 방문일, 메모, 점수, 이름을 바꾼 항목의 체크가 남고 삭제한 항목의 체크가 없으며 저장 본문의 `checkedItemIds`가 맞음), US3-4(`<`와 `window.history.back()` 모두 요청 없이 편집 전 그대로), US3-5(빈 이름, 21자, 겹친 이름은 그 항목 아래에 문구, 요청 없음, 저장할 수 없는 글자가 든 이름은 그 항목 아래에 길이와 같은 문구, 요청 없음, 서버 400의 `#/items/n/label`은 그 항목 아래에, `#/items`는 목록 아래에 R4가 정한 문구), US3-6(30번째는 추가되고, 31번째는 추가되지 않아 목록이 30개 그대로이며 목록 아래에 문구, 요청 없음), US3-7(새 항목 입력란에 남은 글자가 본문 끝에 포함, 공백만 남았으면 그 항목 없이 저장, 남은 글자가 21자이거나 겹치면 목록 끝의 항목으로 옮겨진 뒤 그 항목 아래에 문구, 30개일 때 남은 글자가 있으면 목록 아래에 문구와 요청 없음), US3-8(409 안내와 다시 불러오기 뒤 새 목록, 작성란의 입력 유지, 이어서 `<`로 돌아가면 작성 화면에도 새 목록이 보이고 다시 연 편집의 완료가 새 `version`을 보냄, 다시 불러오기의 응답 전 두 번 눌러도 요청 하나이고 500이면 "잠시 후 다시 시도해 주세요."와 충돌 안내와 편집 내용 유지), 다시 불러오기의 응답 전에 뒤로 가면 늦게 온 200과 500이 작성 화면의 목록과 문구를 바꾸지 않음(Edge Cases), US3-9(항목이 없을 때의 문구), 완료 응답 전에 뒤로 가면 작성 화면에 남고 항목이 저장된 값으로 바뀜, 그사이 편집을 다시 열었으면 응답 전에는 "완료"가 비활성이고 200이 와도 새 편집 화면과 편집하던 내용이 남음, 돌아온 뒤 온 409와 500은 안내 없이 항목이 편집 전 그대로, 500이면 문구와 편집 내용 유지, 완료를 두 번 눌러도 요청 하나 (웹 화면, 새 파일, 사유: 체크리스트 편집 화면을 검증하는 기존 파일이 없음)

**Checkpoint**: 두 구성원이 체크리스트를 편집하고 새 기록에 사용합니다. `PENDING_007`이 없어지고 전체 서버 테스트가 통과합니다. quickstart 12~17의 동작이 완성됩니다.

---

## Phase 6: User Story 4 - 매물, 관심 단지, 가구가 바뀌어도 기록이 규칙대로 남거나 삭제된다 (Priority: P2)

**Goal**: 매물 삭제 거절, 남은 기록 수, 나간 구성원의 기록 보존, 바뀐 안내 문구.

**Independent Test**: 남의 기록이 있는 매물의 삭제가 거절되고, 나간 구성원의 기록이 "나간 구성원"으로 남으며, 기록을 남긴 사람도 나간 뒤 탈퇴되는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T047 [US4] B6(매물 삭제 몫)를 `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`에 추가(FR-017, SC-003, US4-1, US4-2): 다른 구성원의 기록이나 작성자가 비워진 기록이 하나라도 있으면 owner든 member든 409 `LISTING_HAS_OTHERS_VISIT_LOG`이고 매물, 호가, 모든 기록과 체크 결과가 그대로. 내 기록만 있으면 204이고 그 매물의 기록과 체크 결과까지 없으며 다른 매물의 기록과 관심 단지는 그대로. 뺀 단지면 남의 기록이 있어도 409 `COMPLEX_NOT_INTEREST`, 다른 가구의 매물이면 404. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T048 [US4] B6(구성원 몫)(FR-019, SC-007, US4-6, US4-8): `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`에 제거와 나가기 뒤 그 사람의 기록에서 `author_id`만 비고 나머지 열(특히 `updated_at`)과 체크 결과, 다른 구성원의 기록이 그대로임. `src/test/java/estate/household/security/WithdrawWithHouseholdSecurityTest.java`에 기록을 남긴 member가 나간 뒤 탈퇴하면 204이고 기록이 남음, owner가 자기 기록이 있는 가구를 삭제한 뒤 탈퇴하면 204. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T049 [US4] B5(매물 삭제, 제거, 나가기 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-020, SC-003, US4-3, US4-10): 매물 행을 잠그고 다른 구성원의 기록 작성, 매물 삭제 순서면 201과 409 `LISTING_HAS_OTHERS_VISIT_LOG`이고 기록이 남음. 매물 삭제, 기록 작성 순서면 삭제 204, 작성 404이고 기록이 없음. 가구 행을 잠그고 구성원의 기록 작성, 그 구성원의 제거 순서면 201과 204이고 그 기록의 작성자가 비어 있음. 나가기도 같음. 가구 행을 잠그고 구성원이 자기 기록만 있는 매물을 삭제하는 요청과 그 구성원의 나가기를 줄 세우면(Edge Cases), 매물 삭제가 앞서면 204와 204이고 매물과 기록이 없음, 나가기가 앞서면 204와 403 `NO_HOUSEHOLD`이고 매물과 호가가 남고 기록의 작성자가 비어 있음. 기록이 없는 매물도 나가기가 앞서면 204와 403 `NO_HOUSEHOLD`이고 매물과 호가가 남음. 두 매물 모두 owner의 제거가 앞서도 같고, 403의 응답 본문이 기록 작성의 같은 경우와 같음. 가구 삭제가 앞서면 매물 삭제가 403 `NO_HOUSEHOLD`. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)

### 구현

- [X] T050 [US4] 매물 삭제의 거절과 연쇄를 만든다(research R9): `src/main/java/estate/listing/application/ListingService.java`의 `delete`가 요청한 사람의 번호를 받아, 매물 행보다 먼저 가구 행을 `HouseholdLocks.share`로 잠그고(없으면 403 `NO_HOUSEHOLD`), 구성원 다시 확인(`Memberships.isMember`, 아니면 403 `NO_HOUSEHOLD`), 매물 행 잠금과 관심 단지 확인 뒤 `author_id is distinct from` 조건으로 남의 기록을 확인하고(409), 체크 결과, 기록, 호가, 매물 순서로 삭제한다. `src/main/java/estate/listing/web/ListingController.java`가 `membership.userId()`를 넘긴다. 004가 남긴 주석에서 007의 몫은 지우고 010의 몫은 남기며, 008이 사진 행을, 커밋 뒤에는 그 파일을 삭제할 자리라는 주석을 체크 결과 삭제 앞에 추가한다. T047과 T049의 매물 삭제와 기록 작성 사례가 통과한다(나가기와 제거 사례는 T051 뒤에 통과함). 매물 행 잠금을 삭제한 구현에서 T049가 실패하는지 변이로 확인하고 되돌린다
- [X] T051 [US4] `src/main/java/estate/listing/application/HouseholdListings.java`에 `clearAuthor(householdId, userId)`(트랜잭션 필수, `updated_at`은 바꾸지 않음)를 추가하고, `src/main/java/estate/household/application/HouseholdService.java`의 `removeMember`와 `leave`에서 가구 행 잠금 뒤 멤버십 삭제 앞에 호출하고 007 주석 둘을 삭제한다. T048, T049가 통과한다. `clearAuthor` 호출을 가구 행 잠금 앞으로 옮긴 구현과 매물 삭제의 가구 행 공유 잠금과 구성원 다시 확인을 하나씩 삭제한 구현에서 T049가 실패하는지 변이로 확인하고 되돌린다
- [X] T052 [US4] `src/main/java/estate/listing/application/ListingQueries.java`에 가구와 단지의 기록 수 조회를 추가하고 `src/main/java/estate/screen/ComplexScreenController.java`의 단지 상세에 `remainingVisitLogCount`(관심 단지이면 0)를 추가한다
- [X] T053 [US4] 화면의 문구와 거절을 바꾼다(research R11, R12의 문구 그대로): `web/src/pages/ListingFormPage.tsx`(확인 창 문구, 409 `LISTING_HAS_OTHERS_VISIT_LOG`면 창을 닫고 안내), `web/src/pages/ComplexDetailPage.tsx`(빼기 알림, 기록이 1개 이상이면 기록 수를 함께 적은 안내), `web/src/pages/DeleteHouseholdPage.tsx`, `web/src/pages/LeaveHouseholdPage.tsx`. 005가 추가한 지도 영역과 006이 추가한 호가 이력, 실거래 비교와 추이 영역은 그대로 둔다

### 시나리오 테스트

- [X] T054 [US4] 문구가 바뀐 기존 화면 테스트의 기대값을 수정한다(US4-2, US4-4, US4-7, US4-9): `web/tests/unit/household-delete.test.tsx`(가구 삭제와 나가기), `web/tests/unit/members.test.tsx`(나가기), `web/tests/unit/app-state-races.test.tsx`, `web/tests/unit/invite-token-security.test.tsx`, `web/tests/unit/listing-form.test.tsx`(가구 삭제), `web/tests/unit/listing-page.tsx`(매물 삭제 확인 창), `web/tests/unit/complex-detail.test.tsx`(빼기 알림). 문구와 단지 상세 응답의 새 필드만 바꾸고 검사하는 동작은 바꾸지 않는다. rebase한 뒤 바뀌는 문구를 한 번 더 검색해 005와 006이 추가한 테스트에 있으면 함께 수정한다. `invite-token-security.test.tsx`는 보안 경계 테스트라 검사하는 동작이 바뀌지 않았는지 구현과 다른 쪽이 확인한다 (웹 화면, 기존 파일)
- [X] T055 [P] [US4] 서버(FR-018, FR-019): `src/test/java/estate/screen/ComplexDetailTest.java`에 US4-4(빼면 남은 매물 수와 두 구성원의 기록을 모두 센 기록 수, 다른 단지와 다른 가구의 기록은 세지 않음, 기록이 없으면 0, 관심 단지이면 0, 다시 추가하면 목록이 그대로), `src/test/java/estate/household/MemberManagementTest.java`에 US4-6(제거된 구성원의 기록이 owner의 목록에서 `authorLeft` true와 이름 null이고, 새 초대로 다시 들어온 그 사람에게도 `mine` false이며 수정이 403) (HTTP, 기존 파일)
- [X] T056 [P] [US4] 화면(FR-017, FR-018): `web/tests/unit/listing-edit.test.tsx`에 US4-1(409면 창이 닫히고 "다른 구성원의 기록이 있어 지울 수 없습니다"가 보이며 화면에 남고 다시 누를 수 있음), `web/tests/unit/complex-detail.test.tsx`에 US4-4(기록이 있을 때와 0개일 때의 안내 문구) (웹 화면, 기존 파일)

**Checkpoint**: 네 스토리가 모두 동작합니다. quickstart 18~24의 동작이 완성됩니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면 확인

- [X] T057 Playwright `web/tests/e2e/visit-log.spec.ts`(SC-001, SC-003, SC-005, SC-007, SC-010, FR-016, FR-025): 두 브라우저의 owner와 member가 한 가구에서, owner가 매물 상세의 버튼 한 번으로 작성 화면을 열어 메모와 체크를 넣고, "항목 편집"에서 항목 이름을 바꾸고 추가해 완료한 뒤(입력이 남음) 저장하고, member가 자기 기록을 작성해 두 기록을 보고, owner가 자기 기록을 수정하고, owner의 매물 삭제가 거절되고, member가 가구를 나간 뒤 owner에게 "나간 구성원"의 기록이 보인다. 매물 상세, 작성, 수정, 기록 삭제 확인 창, 체크리스트 편집, 단지 상세의 남은 기록 안내, 매물 삭제 확인 창, 가구 나가기 확인, 가구 삭제 확인이 360px에서 `expectMobileLayout`을 통과한다(띄어쓰기 없는 긴 메모와 20자 항목 이름 포함. 첫 항목의 올리기와 마지막 항목의 내리기는 비활성이라, 공유 도우미 `web/tests/e2e/support.ts`의 `expectMobileLayout`에 활성 확인에서 제외할 버튼을 받는 선택 인자를 추가하고 호출하는 쪽이 지정한다. 제외한 버튼도 보이는지와 화면 폭 안에 있는지는 확인하고, 기존 호출의 검사는 바꾸지 않는다). 문구가 바뀐 `web/tests/e2e/interest-listings.spec.ts`와 `web/tests/e2e/household.spec.ts`의 기대값도 수정한다 (전체 흐름, 새 파일, 사유: 임장 기록 흐름을 검증하는 기존 e2e 파일이 없음. `support.ts`, `interest-listings.spec.ts`, `household.spec.ts`는 기존 파일)
- [X] T058 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다 (결과: 2026-12-26에 테스트 정리와 최종 리뷰 반영 뒤의 커밋에서 서버 전체 1166건 실패 0 건너뜀 1, 화면 23개 파일 829건 통과, `./gradlew bootJar` 뒤 e2e 11건 통과)
- [X] T059 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 007이 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 보안 경계 테스트(B1~B9)는 삭제와 병합 대상이 아니다. 정리 전후를 재는 패키지는 `estate.listing`, `estate.screen`, `estate.household`이고 테스트 폴더는 `src/test/java/estate/listing/`, `src/test/java/estate/screen/`, `src/test/java/estate/household/`다(`web/tests/unit/`은 변이로 재지 않음). 정리 대상은 `src/test/java/estate/listing/VisitLogTest.java`, `src/test/java/estate/listing/ChecklistTest.java`, `src/test/java/estate/support/VisitLogs.java`, `src/test/java/estate/household/HouseholdCreateTest.java`, `src/test/java/estate/household/MemberManagementTest.java`, `src/test/java/estate/screen/ComplexDetailTest.java`, `src/test/java/estate/schema/ListingSchemaTest.java`, `src/test/java/estate/skeleton/FlywayMigrationTest.java`, `web/tests/unit/visit-log.test.tsx`, `web/tests/unit/checklist-edit.test.tsx`, `web/tests/unit/listing-edit.test.tsx`, `web/tests/unit/complex-detail.test.tsx`이고, 보안 경계 테스트 파일(`src/test/java/estate/listing/security/VisitLogSecurityTest.java`, `src/test/java/estate/listing/security/LockOrderSecurityTest.java`, `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`, `src/test/java/estate/listing/application/VisitLogBodyTest.java`, `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`, `src/test/java/estate/household/security/WithdrawWithHouseholdSecurityTest.java`, `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`, `src/test/java/estate/household/security/HouseholdConcurrencySecurityTest.java`, `src/test/java/estate/household/authz/PermissionTest.java`, `web/tests/unit/listing-security.test.tsx`, `web/tests/unit/invite-token-security.test.tsx`)은 복사한 헬퍼를 공유 위치로 옮기는 것만 하며, 이 파일을 고치게 되면 구현과 다른 쪽이 고친다 (단위와 서비스와 HTTP와 웹 화면, 기존 파일) (결과: 서버 여덟 항목과 화면 열한 항목을 정리했다. 서버 1169건에서 1166건, 화면 836건에서 829건. 측정은 007이 추가하거나 고친 서버 테스트 열다섯 클래스와 007이 고친 운영 클래스로 했고, `unique-kills compare`는 변이 254개에서 검출 228개로 전후가 같으며 손실 0이다. 정리 뒤 손 변이는 서버 열 개와 화면 열여섯 개가 모두 남은 테스트에서 실패했다. 삭제하거나 합친 사례와 그것을 확인하는 남은 사례: 같은 목록을 그대로 저장한 뒤의 버전은 `ChecklistTest.versionIsValidAgainAfterRevert`, 메모 줄바꿈은 `VisitLogTest.savedValuesAreListed`, 삭제한 기록의 404는 `VisitLogTest.deleteRemovesOnlyThatLog`, 같은 방문일 거절의 본문 전체는 `VisitLogSecurityTest`와 `LockOrderSecurityTest`의 `VISIT_LOG_EXISTS` 사례가 확인한다. 화면은 `complex-detail.test.tsx`의 남은 기록 0개 사례를 같은 입력의 남은 매물 안내 사례(`004/US2-6 004/FR-008 007/FR-018`)가, `visit-log.test.tsx`의 작성 화면 "기록 삭제" 없음은 `007/FR-002 007/FR-010` 사례가, 작성자 문단은 작성 화면과 수정 화면의 대표 사례(`007/US1-2 007/FR-002 007/SC-001`, `007/US2-1 007/FR-009`)가, 주소로 연 화면의 저장 뒤 이동과 저장 중 "항목 편집" 비활성은 `007/US1-3 007/US1-11 007/FR-007` 사례가, 메모 줄바꿈은 기록 카드 사례(`007/US1-7 007/US1-8 007/US1-9 007/FR-008`)가 확인한다. 보안 경계 테스트 파일에서는 복사한 도우미를 공유 위치의 것으로 바꿨고, `LockOrderSecurityTest`의 구성원 제거 사례 하나는 공유 도우미로 바꾸면서 작성자가 비었는지도 확인하게 됐다. 정리 리뷰의 지적 하나를 반영했다: 기록 0개일 때 화면에 임장 기록이라는 글자가 없는지 보는 단언을 되살림)
- [X] T060 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 임장 기록, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III) (결과: 커밋마다 공개 저장소 점검을 실행했고, 브랜치가 바꾼 파일 76개에서 리뷰 전 검사의 비공개 참조와 공개 점검이 0건)
- [X] T061 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T062의 리뷰어에게 전달한다 (결과: 2026-12-26에 통과)
- [X] T062 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 잠금 순서와 삭제 연쇄의 빠진 곳, 메모가 로그로 나가는 경로를 함께 본다. 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다 (결과: 리뷰어 둘 가운데 하나는 승인, 하나는 수정 필요였고 반영이 필요한 지적은 하나였다. 반영: 가구 삭제 코드에서 방문 알림 발송 기록 삭제를 더할 자리라는 주석이 매물 삭제 뒤를 가리켜, 매물 삭제 앞으로 옮기고 문구를 고쳤다(동작은 그대로, 재리뷰 승인). 기록으로 남긴 것: 기록 저장의 응답을 기다리는 동안 브라우저의 앞으로 가기로 체크리스트 편집 칸에 가면 저장이 성공해도 작성 화면에 남는다(기록은 저장되고 `<`로 매물 상세에 갈 수 있다). e2e `visit-log.spec.ts`는 CSP 위반 감시를 부르지 않고, 새 화면에 인라인 스타일과 스크립트가 없는 것은 코드로 확인했다. `docs/architecture/flows.md`의 매물 삭제 그림이 적은 삭제 순서가 구현과 다르다(둘 다 참조하는 행을 먼저 삭제하고 결과는 같다). 입력 오류 문구는 값을 고쳐도 다음 저장을 누를 때까지 남는다(004의 매물 등록 화면과 같은 방식))
- [X] T063 quickstart의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~24를 확인한다 (결과: 2026-12-26에 24단계 모두 기대대로. 360x740 화면에서 찍은 화면 모두 가로로 넘치지 않음. 지도 영역은 e2e 설정이 지도 서비스를 막아 불러오지 못했다는 안내만 확인)
- [ ] T064 사용자가 실제 구글 두 계정으로 quickstart "화면에서 확인하기" 1~24를 확인한다(사용자 작업). 이미 있던 가구의 작성 화면에 기본 항목 열 개가 보이는지도 확인한다. 결과를 기록한다 (넘김: 저장소 소유자가 머지 뒤에 확인)
- [ ] T065 T062~T064에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 007 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T065 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T065의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 완료 표시를 하려면 검사 뒤에 커밋해야 해 통과 기록이 마지막 커밋과 어긋나므로 작업 줄로 두지 않습니다.

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T005"]
  setup --> found["Foundational T006~T017"]
  found --> us1["US1 T018~T029"]
  us1 --> us2["US2 T030~T038"]
  us2 --> us3["US3 T039~T046"]
  us3 --> us4["US4 T047~T056"]
  us4 --> polish["Polish T057~T065"]
```

- T001은 005와 006이 `develop/v1`에 머지된 뒤입니다. V7을 로컬 데이터베이스에 적용한 뒤에는 더 작은 번호의 마이그레이션을 추가할 수 없습니다(research R8).
- T006, T007은 T008의 마이그레이션이, T010, T011은 T013이, T014는 T015가 생길 때까지 실패합니다. T008이 끝나고 T013이 끝나기 전에는 새 테이블이 비어 있어 앞 기능의 테스트가 그대로 통과합니다.
- T009는 T008의 테이블에 기대고, T010 뒤의 모든 서버 테스트가 T009에 기댑니다. T012는 T013보다 먼저 합니다.
- 테스트를 먼저 작성하는 작업(T010, T014, T018~T020, T030~T032, T039~T041, T047~T049)은 그 단계의 구현이 생길 때까지 컴파일되지 않거나 실패합니다. T014는 T015의 메서드 이름과 record를 먼저 정해 두고 작성합니다.
- US2는 US1의 엔티티와 서비스와 작성 화면에, US3은 US1의 작성 화면과 체크리스트 조회에, US4는 US1의 기록 작성에 기댑니다. US2, US3, US4는 서로 기대지 않지만 `LockOrderSecurityTest`, `VisitLogSecurityTest`, `VisitLogFormPage.tsx`를 함께 수정하므로 차례로 진행합니다.
- `LockOrderSecurityTest`를 수정하는 T012, T019, T031, T040, T049는 같은 파일이라 차례로 합니다.
- T059(테스트 정리) 뒤나 T062~T064에서 코드나 테스트가 바뀌면 T065 전에 T058(전체 테스트와 e2e)을 다시 실행합니다.

## Parallel Example

```text
# Foundational에서 함께
T014 본문 해석 테스트   T016 웹 호출과 날짜 표시   T017 웹 테스트 기본 응답

# US1 보안 경계 테스트를 구현과 다른 쪽이 작성
T018 서버 경계   T020 화면(T019는 T018 뒤에)

# US1 구현이 끝난 뒤 함께
T028 서버 시나리오   T029 화면 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 여기서 앞 기능의 전체 테스트가 그대로 통과하는지 확인합니다.
3. US1을 마치면 두 사람이 기록을 남기고 볼 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3, US4를 차례로 마칩니다. US3 끝에서 `PENDING_007`이 없어졌는지, US4 끝에서 앞 기능의 삭제와 나가기가 기록이 있는 상태로도 되는지 확인합니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
