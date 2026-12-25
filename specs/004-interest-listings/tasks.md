# Tasks: 004 관심 단지와 매물, 방문 일정

**Input**: `specs/004-interest-listings/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. "보안 경계" 묶음의 테스트(research R15의 B1~B11)는 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, API 공통 규칙, 데이터 모델, C4 컴포넌트)와 이 기능의 계약에서 직접 쓰고, 같은 단계의 구현 작업보다 먼저 씁니다. 한 B 번호가 여러 단계에 걸치면 그 단계의 경로에 해당하는 몫을 그 단계에서 씁니다. 계약 예시는 그 경우 하나의 값이고 같은 필드의 모든 경우 기대값으로 일반화하지 않습니다. 데이터베이스가 걸린 테스트는 Testcontainers PostgreSQL 18입니다. 오늘과 5년 경계는 `MutableClock`으로(research R10), 단지와 거래는 테스트 SQL의 가짜 자료로 넣습니다(research R15). 상태를 바꾸는 동작의 순서 테스트는 다른 연결이 행을 먼저 잠근 채 요청이 그 잠금을 기다리는 것을 `pg_stat_activity`로 확인한 뒤 잠금을 해제하는 방식으로 요청을 실제로 겹치고(research R6), 잠금 호출을 삭제한 구현에서 실패하는지 변이로 확인합니다. 오류 응답 본문이 걸린 요구는 MockMvc와 실제 서버(`RANDOM_PORT`) 둘 다로 확인합니다. 화면 테스트는 마운트 때 보낸 요청을 붙잡고 다음 동작을 할 때 요청이 나간 것을 먼저 기다립니다(002 6회차). 각 테스트 작업은 그 단계 안이나 앞 단계의 구현에만 기댑니다.

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1, US2, US3, US4)입니다. 004는 나누지 않습니다(research R14, 2026-12-01 저장소 소유자 결정). research R8, R11에서 "새로 정함"으로 표시한 화면 문구는 그대로 사용하고, 단지 상세의 면적은 목록 선택입니다(2026-12-01 저장소 소유자 결정). 화면 확인은 기능 전체를 마친 뒤 한 번에 합니다(2026-11-18 저장소 소유자 결정).

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다. 서버는 `src/main/java/estate/`, 서버 테스트는 `src/test/java/estate/`, 웹 화면은 `web/`입니다. 보안 경계 테스트는 `src/test/java/estate/listing/security/`에 B 번호마다 파일 하나를 두고(B9는 002 파일을 수정, B11은 `web/tests/unit/`), 단계마다 그 파일에 테스트 메서드를 추가합니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 research R13 표의 설계 문서 수정을 하고 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올리고 `git push --force-with-lease`로 올린다. 대상: `docs/architecture/data-model.md`(`listing` 표와 ERD에 `version` "integer, 동시 수정 충돌 확인, 매물 수정과 상태 변경 때 1 올림, 평문" 행 추가), `docs/design/wireframes.md`(화면 이동 그림과 그 아래 불릿, 가족 초대 절, 초대 확인 절, 가구 삭제 확인 절, 가구 나가기 확인 절의 "임시 첫 화면" 6곳을 관심 단지 목록 또는 가족 초대 화면으로. 단지 상세 절에 최근 5년 거래 20건과 "더 보기", 같은 키 여러 건은 한 줄과 건수, 건수 0 제외, 면적 목록 선택. 매물 등록 절에 삭제 확인 창 문구 "매물과 호가 기록이 삭제되고 되돌릴 수 없습니다."와 동시 수정 충돌 안내), `docs/design/wireframes/complex-detail.wireloom`과 `complex-detail-not-interest.wireloom`(면적 목록 선택, 더 보기 버튼. SVG는 `npm run render`로 다시 만듦), `docs/backlog.md`(임시 첫 화면 2곳을 004가 바꾼 결과로), `docs/improvement-candidates.md`(성능 후보 한 행: 단지와 면적별 실거래 목록과 단지별 최근 한 건에 인덱스 없음, 가설, 다시 볼 계기 4단계 서울 확장, 측정할 것 실행 계획과 응답 시간). 그 밖에 research R13 표의 나머지 행(데이터 모델의 면적 반올림과 앱에서 확인하는 규칙, API 공통 규칙, 핵심 흐름, 와이어프레임 화면 경로 표기)도 수정한다. C4 컴포넌트는 모듈 사이 표에 행 셋을 추가하고 삭제 연쇄 절은 바꾸지 않으며, 002 spec은 바꾸지 않는다(research R13). 구현하면서 R13에 없던 세 자리(C4 모듈 사이 규칙의 호출 목록, 와이어프레임 가구 삭제 확인 문구와 그림, 거래 없는 면적의 안내 자리)도 spec에 맞췄다. rebase 전에 이 브랜치의 아직 커밋하지 않은 spec, plan, research, data-model, contracts, quickstart, tasks, checklists를 커밋해야 한다. 커밋, 머지, push, rebase는 모두 사용자 허락을 받은 뒤 한다
- [X] T002 `specs/004-interest-listings/checklists/requirements.md`의 미완료 항목이 없는지 확인한다(CLAUDE.md 구현 절). 있으면 구현 전에 사용자에게 알린다

---

## Phase 1: Setup

**Purpose**: 스키마, 오류 코드, 권한 키

- [X] T003 `src/main/resources/db/migration/V4__interest_listings.sql`을 만든다(data-model.md 그대로): 시퀀스 `listing_id_seq`, `asking_price_id_seq`. `interest_complex`는 `household_id` "bigint, 비울 수 없음, `household(id)` 참조", `complex_id` "bigint, 비울 수 없음, `complex(id)` 참조", `added_at` "timestamptz, 비울 수 없음", "기본 키 `interest_complex_pk (household_id, complex_id)`". `listing`은 `id` "bigint, 기본 키", `household_id` "bigint, 비울 수 없음, `household(id)` 참조", `complex_id` "bigint, 비울 수 없음, `complex(id)` 참조", `dong` "bytea, 비울 수 없음", `ho` "bytea, 비울 수 있음", `exclusive_area` "numeric(5, 2), 비울 수 없음"과 "체크 제약 `listing_exclusive_area_range`"(1.00~999.99), `address` "bytea, 비울 수 없음", `visit_at` "timestamptz, 비울 수 있음", `status` "text, 비울 수 없음"과 "체크 제약 `listing_status_check (status in ('검토 중', '보류', '포기', '계약'))`", `version` "integer, 비울 수 없음, 기본값 0"과 "체크 제약 `version >= 0`", "인덱스 `listing_household_complex_idx (household_id, complex_id)`". `asking_price`는 `id` "bigint, 기본 키", `listing_id` "bigint, 비울 수 없음, `listing(id)` 참조", `amount` "bigint, 비울 수 없음"과 "체크 제약 `asking_price_amount_range`"(1~9,999,999), `source` "text, 비울 수 없음"과 "체크 제약 `asking_price_source_check (source in ('네이버 부동산', '호갱노노', 'KB부동산', '직방', '중개사무소', '기타'))`", `checked_on` "date, 비울 수 없음", "인덱스 `asking_price_listing_idx (listing_id)`". 외래 키는 모두 "연쇄 삭제가 없습니다". `trade`에 인덱스를 추가하지 않는다(research R4)
- [X] T004 [P] 오류 코드 둘을 `src/main/java/estate/common/web/ProblemCode.java`에 추가한다(contracts/openapi.yaml의 `ComplexNotInterest`, `ListingConflict` 예시 그대로): `COMPLEX_NOT_INTEREST`(409, `complex-not-interest`, "관심 단지가 아닌 단지의 매물입니다", "임장 후보로 다시 추가하면 볼 수 있습니다."), `LISTING_MODIFIED`(409, `listing-modified`, "다른 구성원이 먼저 수정했습니다", "매물을 다시 불러온 뒤 수정해 주세요."). 문구는 고정이고 요청 값을 담지 않는다
- [X] T005 [P] 권한 키 셋을 `src/main/java/estate/household/authz/Permission.java`에 추가한다(research R3, 결정 기록 0011 권한 키 표): `COMPLEX_READ("complex:read")`, `INTEREST_COMPLEX_WRITE("interest_complex:write")`, `LISTING_WRITE("listing:write")`, 셋 다 owner와 member 모두 허용. 0011의 다른 키는 두지 않는다(constitution VI)
- [X] T006 스키마 테스트 `src/test/java/estate/schema/ListingSchemaTest.java`: 같은 `(household_id, complex_id)` 두 번째 `interest_complex` 행이 기본 키 위반, `listing.status`와 `asking_price.source`의 목록 밖 값, `exclusive_area` 0.99, `version` -1, `amount` 0과 10,000,000이 체크 제약으로 실패하고, `exclusive_area` 1000.00은 `numeric(5, 2)`의 범위를 넘어 실패(SQLSTATE 22003, 체크 제약보다 먼저). 매물이 남은 `household`와 `complex` 행 삭제, 호가가 남은 `listing` 행 삭제, 관심 단지가 남은 `household` 행 삭제가 외래 키 위반으로 실패(연쇄 삭제 없음, research R7)

---

## Phase 2: Foundational

**Purpose**: 모든 사용자 스토리가 함께 사용하는 것. 이 단계가 끝나야 사용자 스토리를 시작합니다.

- [X] T007 테스트 지원 `src/test/java/estate/support/`(research R15): `LoginIntegrationTest.Reset`이 테스트마다 `asking_price`, `listing`, `interest_complex` 행을 이 순서로, 그리고 002의 가구 테이블보다 먼저 삭제하도록 추가. 가짜 단지 도우미 `Complexes.java`: 003의 `TradeFixtures`를 참고해 가짜 단지(이름 "예시마을 1단지" 등, 법정동 "예시동", 지번 "123-4")와 거래를 SQL로 삽입하고 넣은 단지와 거래 번호를 기록한다. 삭제는 도우미의 `@AfterEach`가 아니라 `Reset` 한 곳에서 `asking_price`, `listing`, `interest_complex` 다음에 기록한 `trade`, `complex` 순서로 한다(테스트 클래스의 `@AfterEach`가 확장보다 먼저 돌아 매물이 남은 채 단지를 지우면 외래 키 위반, `/speckit-analyze` 지적). 표준 묶음: 단지 셋, 단지 하나에 면적 둘(59.98, 84.97)과 반올림하면 59.98이 되는 면적(59.9832), 한 면적에 거래 25건(계약일이 같은 거래 여럿 포함), 해제 거래, `same_key_count` 2 거래, 0 거래, 오늘에서 5년보다 오래된 거래. 매물 행 잠금 도우미: 002의 `HouseholdLock.java` 방식으로 `select id from listing where id = :id for update`를 다른 연결에서 유지하고 대기 수를 확인한 뒤 해제(가구 행 잠금은 002 도우미를 그대로 쓴다). 가짜 값만 쓴다(constitution III)

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T008 B9 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`와 `AccessInterceptorSecurityTest.java`를 수정한다(research R3): 계약의 `x-permission`이 문자열이면 키 하나, 배열이면 키 집합으로 표시와 비교하고, 004 계약의 두 키 연산(`GET /api/v1/household/interest-complexes`, `GET /api/v1/complexes`, `GET /api/v1/complexes/{complexId}`, `GET /api/v1/household/listings/{listingId}`)이 표시의 키 집합과 같음. 테스트 전용 컨트롤러에 기존 키 둘(`HOUSEHOLD_READ`와 `HOUSEHOLD_DELETE`)을 표시한 핸들러를 추가해, member처럼 키 하나라도 허용하지 않는 역할은 403 `PERMISSION_DENIED`임을 확인. 이 테스트는 `access.value()`가 배열인 T009의 시그니처로 쓰므로 T009 전에는 컴파일되지 않는다. "계약 경로마다 핸들러가 있음" 항목은 004 연산 가운데 아직 만들지 않은 것을 담은 임시 목록 `PENDING_004`를 두고, 핸들러 없는 연산이 그 목록과 정확히 같아야 통과하게 한다. 핸들러를 만드는 작업이 목록에서 그 연산을 삭제하고(T021 둘, T032 넷, T042 둘, T052 셋, 합해 계약의 004 연산 열하나), T062에서 목록을 삭제한다(plan의 "구현 전에 할 것")

### 구현

- [X] T009 `@Access`의 `value`를 `Permission[]`로 바꾸고 권한 확인기가 모든 키를 확인하게 한다 `src/main/java/estate/household/authz/Access.java`, `AccessInterceptor.java`(research R3). 001, 002의 표시는 수정하지 않는다. T008과 001, 002 테스트가 통과한다
- [X] T010 [P] 가구 행 `FOR KEY SHARE` 잠금을 `src/main/java/estate/household/domain/HouseholdLocks.java`에 추가한다(research R6): `select id from household where id = :id for key share`, 빈 결과면 거짓. 매물과 기록 모듈이 호출하는 공개 메서드이고, 호출하는 쪽이 거짓이면 403 `NO_HOUSEHOLD`를 던진다. 같은 작업에서 `src/main/java/estate/household/application/PathIds.java`(패키지 전용)를 `src/main/java/estate/common/web/PathIds.java`로 옮겨 공개로 바꾸고 `HouseholdService`, `InvitationService`의 사용처를 수정한다(research R2)
- [X] T011 [P] 매물과 기록 모듈의 도메인과 저장소 `src/main/java/estate/listing/domain/`(research R1, data-model.md): 엔티티 `InterestComplex`(기본 키 `(household_id, complex_id)`), `Listing`(`id`는 `nextval('listing_id_seq')`로 먼저 받아 넣음, `dong`, `ho`, `address`는 바이트, `version`), `AskingPrice`(`@GeneratedValue(strategy = SEQUENCE)`, `allocationSize = 1`로 `asking_price_id_seq`), 상태 값(`검토 중`, `보류`, `포기`, `계약`)과 호가 출처 값(`네이버 부동산`, `호갱노노`, `KB부동산`, `직방`, `중개사무소`, `기타`). 잠금과 집계 SQL은 `JdbcClient`(결정 기록 0016)
- [X] T012 [P] 단지 모듈의 공개 조회 `src/main/java/estate/complex/ComplexQueries.java`와 테스트 `src/test/java/estate/complex/ComplexQueriesTest.java`(research R1, data-model.md 읽기만 하는 테이블): 단지 하나(번호, 이름, 주소 처음 값 "`umd_nm`과 `jibun`을 공백으로 이음, `jibun`이 없으면 `umd_nm`만", 없으면 빈 결과), 단지 목록(번호, 이름, `order by name, id`). 003의 `ComplexRegistry`는 바꾸지 않는다 (정렬 규칙은 T069가 `COLLATE "ucs_basic"`으로 바꿈)
- [X] T013 [P] 화면 API 호출과 형식 `web/src/api/client.ts`(contracts/openapi.yaml): 관심 단지 목록, 관심 단지 추가와 빼기, 단지 추가 시트 목록, 단지 상세, 실거래 한 페이지(`area`, `limit`, `cursor`), 매물 등록, 조회, 수정, 상태 변경, 삭제 호출과 응답 형식. `isComplexNotInterest`(409 `COMPLEX_NOT_INTEREST`), `isListingModified`(409 `LISTING_MODIFIED`), `isNotFound`(404). 오류는 `code`만 읽는다
- [X] T014 가족 초대 화면 옮기기 `web/src/App.tsx`, `web/src/pages/HomePage.tsx`를 `web/src/pages/FamilyPage.tsx`로, `web/tests/unit/api-mock.ts`(research R11, spec FR-001, FR-002): 가구 있음의 `/`는 관심 단지 목록 자리(US1이 채움, 이 작업에서는 제목 "관심 단지"와 "가족 초대", "로그아웃" 버튼만), `/household`는 002 임시 첫 화면 내용 그대로의 가족 초대 화면(로그아웃 버튼만 빠짐, `<`로 `/`). 가구 삭제와 나가기 확인의 취소는 `/household`로, 초대 발급과 구성원 제거의 재인증 돌아갈 경로는 `/household`로. 가구 상태는 002대로 `GET /api/v1/household`로만 정한다. 흉내 서버에 `GET /api/v1/household/interest-complexes` 기본 응답(빈 목록) 추가
- [X] T015 첫 화면이 바뀌어 깨지는 002 화면 테스트를 수정한다 `web/tests/unit/`의 `app-state.test.tsx`, `app-state-races.test.tsx`, `household-create.test.tsx`, `invite.test.tsx`, `invite-token-security.test.tsx`, `members.test.tsx`, `display-name.test.tsx`, `household-delete.test.tsx`, `withdraw.test.tsx`(`/`에서 "함께 보는 사람"을 기다리는 검사, research R11): 가족 초대 화면의 내용은 `/household`에서 열고, 들어가기와 가구 만들기 뒤 첫 화면은 관심 단지 목록 제목 "관심 단지"로 기대값을 바꾼다. 동작 기대(002의 늦은 응답 규칙, 문구, 재인증)는 바꾸지 않고 화면 위치만 바꾼다. `web/tests/e2e/household.spec.ts`의 첫 화면 기대값도 같다. 웹 단위 테스트 전체가 통과한다

**Checkpoint**: 권한 표시 두 키, 매물 테이블, 단지 조회, 가족 초대 화면 이동이 준비되어 사용자 스토리를 시작할 수 있습니다.

---

## Phase 3: User Story 1 - 관심 단지 목록을 보고 단지를 추가한다 (Priority: P1)

**Goal**: 로그인 뒤 관심 단지 목록이 열리고, 단지 추가 시트에서 관심 단지가 아닌 단지를 이름으로 좁혀 단지 상세로 갑니다.

**Independent Test**: 가짜 단지 셋 가운데 하나를 SQL로 관심 단지로 둔 가구에서 목록에 그 단지가 매물 수, 최근 실거래 한 건과 함께 보이고, 시트에 나머지 둘이 가나다순으로 보이는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T016 [P] [US1] B2(목록 몫) `src/test/java/estate/listing/security/HouseholdScopeSecurityTest.java`: 같은 가짜 단지를 가구 A만 관심 단지로 두고 SQL로 가구 A의 매물을 넣었을 때, 가구 B의 `GET /api/v1/household/interest-complexes`에 그 단지가 없고, 가구 B의 `GET /api/v1/complexes`에 그 단지가 나오며 `remainingListingCount`가 0. 질의 값에 `householdId=`가구 A 번호를 넣어도 결과가 같음(FR-025, SC-004)
- [X] T017 [P] [US1] B3(목록 몫) `src/test/java/estate/listing/security/ResponseOrderSecurityTest.java`: 로그인 없음이면 두 경로 모두 401 `UNAUTHENTICATED`, 가구 없는 사람은 403 `NO_HOUSEHOLD`(MockMvc와 실서버, FR-023, US1-12)
- [X] T018 [P] [US1] B11(목록 몫) `web/tests/unit/interest-list-security.test.tsx`: 관심 단지 목록 요청의 401은 같은 로그인 세대면 로그인 화면, 403 `NO_HOUSEHOLD`는 목록 다시 읽기 신호(앱 상태를 직접 바꾸지 않음), 화면을 떠난 뒤 온 응답은 화면을 바꾸지 않음(research R11)

### 구현

- [X] T019 [US1] 매물과 기록 모듈의 공개 조회 `src/main/java/estate/listing/application/ListingQueries.java`(research R2): 가구의 관심 단지 번호 목록과 단지별 매물 수(상태와 관계없이), 관심 단지가 아니면서 매물이 남은 단지별 수. 조건에 늘 가구 번호를 넣는다
- [X] T020 [P] [US1] 거래 모듈의 공개 조회 `src/main/java/estate/trade/query/TradeQueries.java`의 단지별 최근 한 건과 테스트 `src/test/java/estate/trade/query/LatestTradeTest.java`(research R4): `distinct on (complex_id) ... where complex_id in (:ids) and same_key_count > 0 order by complex_id, deal_date desc, id desc`. 5년 조건 없음. 해제 거래가 가장 늦으면 그 거래, 건수 0 거래는 빠짐, 거래 없는 단지는 결과에 없음
- [X] T021 [US1] 화면 API `src/main/java/estate/screen/InterestComplexScreenController.java`(`GET /api/v1/household/interest-complexes`, `@Access({HOUSEHOLD_READ, COMPLEX_READ})`)와 `ComplexScreenController.java`의 `GET /api/v1/complexes`(`@Access({COMPLEX_READ, HOUSEHOLD_READ})`)(research R2, contracts): 단지 이름은 `ComplexQueries`, 매물 수와 관심 단지는 `ListingQueries`, 최근 실거래는 `TradeQueries`에서 받아 합친다. 관심 단지 목록은 이름 가나다순(`order by name, id`와 같은 순서), 시트는 관심 단지를 뺀 단지 전부. T008의 `PENDING_004`에서 두 연산을 삭제한다 (정렬 규칙은 T069가 `COLLATE "ucs_basic"`으로 바꿈)
- [X] T022 [US1] 관심 단지 목록 화면과 단지 추가 시트 `web/src/pages/InterestListPage.tsx`(research R11 표의 문구): 항목 "매물 N건", "최근 거래 YYYY-MM-DD", "84.97m2 92,000"(해제면 " (해제)"), "거래 없음", 빈 목록 안내, 버튼 "단지 추가", "가족 초대", "로그아웃". 시트는 제목 "단지 추가", 자리표시 "단지 이름", 이름 일부 포함으로 화면 안에서 좁힘, "예전 관심 단지, 매물 N건", 비었으면 "불러온 단지가 없습니다. 실거래 수집이 끝난 뒤 다시 열어 주세요.", 좁힌 결과가 없으면 "찾는 단지가 없습니다.", 버튼 "닫기". 단지를 누르면 `/complexes/:complexId`. 금액은 천 단위 쉼표, 면적은 소수 둘째 자리(FR-027). T018이 통과한다

### 시나리오 테스트

- [X] T023 [P] [US1] 서버 `src/test/java/estate/screen/InterestComplexListTest.java`: US1-1(로그인 뒤 첫 화면 판정에 쓰는 목록 조회가 200), US1-2(이름 가나다순, 매물 수가 상태와 관계없이 모두, 최근 실거래 한 건), US1-3(해제 거래가 가장 늦으면 그 거래와 `canceled`, 거래 없으면 `latestTrade` null), US1-4(빈 배열), US1-5(시트에 관심 단지가 아닌 단지만 가나다순), US1-7(예전 관심 단지의 남은 매물 수와 매물 없이 뺀 단지의 0, 매물과 관심 단지는 SQL로 삽입), US1-8(단지가 없으면 빈 배열). FR-003, FR-004
- [X] T024 [P] [US1] 화면 `web/tests/unit/interest-list.test.tsx`: US1-1(가구 있음이면 `/`가 관심 단지 목록, 가구 만들기와 들어가기 뒤에도), US1-2~US1-8의 문구, US1-6(입력으로 좁히고 서버 요청이 다시 나가지 않음), US1-9(시트의 단지를 누르면 단지 상세 경로), US1-10(가족 초대 버튼으로 `/household`에 002 내용), US1-11(가구 삭제와 나가기 확인의 취소가 `/household`), US1-12(가구 없는 사람은 가구 없음 화면). SC-001

**Checkpoint**: 관심 단지 목록과 단지 추가 시트가 동작합니다. quickstart "첫 화면과 가족 초대 화면" 1~4와 "단지 추가와 단지 상세" 5~6을 확인할 수 있습니다(화면 확인은 기능을 마친 뒤 한 번에).

---

## Phase 4: User Story 2 - 단지 상세에서 실거래와 매물을 보고 임장 후보로 넣거나 뺀다 (Priority: P1)

**Goal**: 단지 상세에서 면적을 골라 최근 실거래를 20건씩 이어 보고, 임장 후보로 추가하고 뺍니다.

**Independent Test**: 가짜 단지에서 면적 목록, 20건과 더 보기, 해제와 건수 표시, 추가와 빼기가 정해진 대로 동작하는지 확인합니다. 매물이 있어야 하는 시나리오(US2-6의 남은 매물 안내, US2-8, US2-10)는 매물 등록이 생기는 US3 단계에서 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T025 [P] [US2] B10 `src/test/java/estate/listing/security/TradeCursorSecurityTest.java`(research R4, contracts `TradePage`): 계약일이 같은 거래 여럿이 페이지 경계에 걸려도 끝까지 이어 받은 거래 번호가 겹치지 않고 빠지지 않음, 두 페이지 사이에 더 늦은 계약일 거래를 SQL로 넣어도 다음 페이지에 이미 받은 거래가 다시 나오지 않음, 오늘(`MutableClock`, Asia/Seoul)에서 5년 전 날의 거래는 들어가고 그 전날 거래는 빠짐, 건수 0 거래는 빠짐, 건수 2 거래는 한 항목에 `sameKeyCount` 2, 마지막 페이지의 `nextCursor`는 null(FR-006, FR-007, SC-007). 59.9832와 59.98 거래가 면적 59.98 한 목록으로 묶임. 질의 값의 틀린 값: `area` 없음과 숫자 아닌 값과 소수 셋째 자리 값, `limit` 0과 51과 숫자 아님, 형식이 틀린 `cursor`는 400 `VALIDATION_FAILED`(pointer는 질의 값 이름)
- [X] T026 [P] [US2] B2(단지 상세 몫)를 `HouseholdScopeSecurityTest.java`에 추가: 가구 A만 관심 단지로 둔 단지의 가구 B 단지 상세가 `interest` false, `listings` null, `remainingListingCount` 0(US2-12, FR-025)
- [X] T027 [P] [US2] B3(단지 몫)를 `ResponseOrderSecurityTest.java`에 추가: 없는 단지 번호, 숫자가 아닌 값, `long` 범위를 넘는 값의 단지 상세, 실거래 목록, 관심 단지 추가와 빼기가 같은 404 본문(MockMvc와 실서버, US2-13). 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`가 404보다 먼저(FR-023)
- [X] T028 [P] [US2] B5(관심 단지 몫) `src/test/java/estate/listing/security/LockOrderSecurityTest.java`: 같은 단지의 관심 단지 추가 두 건이 다른 연결의 가구 행 `FOR UPDATE` 잠금 뒤에 줄 서면 둘 다 204이고 행 하나(시각은 가르지 않음, research R6). 차례로 보낸 두 추가(둘째 전에 시계를 옮김)에서 `added_at`은 첫째의 시각. 가구 삭제가 잠금을 획득한 동안 온 관심 단지 추가는 가구 삭제가 커밋되면 403 `NO_HOUSEHOLD`이고 행이 남지 않음(research R6, US2-11)
- [X] T029 [P] [US2] B11(단지 상세 몫) `web/tests/unit/complex-detail-security.test.tsx`: 면적을 바꾼 뒤 온 이전 면적의 실거래 응답과 더 보기 응답을 버림, 추가와 빼기 응답이 오기 전 버튼이 비활성, 401은 로그인 화면, 403 `NO_HOUSEHOLD`는 목록 다시 읽기, 화면을 떠난 뒤 온 응답은 무시(research R11)

### 구현

- [X] T030 [US2] `TradeQueries`에 면적 구분과 실거래 한 페이지를 추가한다 `src/main/java/estate/trade/query/TradeQueries.java`, 커서 `TradeCursor.java`(research R4): 면적 구분은 `distinct round(exclusive_area, 2)`, 조건 `same_key_count > 0`(5년 조건 없음), 작은 것부터. 한 페이지는 `round(exclusive_area, 2) = :area`, 5년, 건수 1 이상, `order by deal_date desc, id desc`, 다음 페이지는 `(deal_date, id) < (:d, :id)`, `limit + 1`개를 읽어 다음 유무를 판단. 커서는 `{계약일}_{번호}`를 base64url로 감싼 값이고 형식이 틀리면 400. 오늘은 `Clock`과 Asia/Seoul. 질의 값(`area` 소수 둘째 자리까지, `limit` 1~50, `cursor`)은 문자열로 받아 직접 검증하고 틀리면 400 `VALIDATION_FAILED`(pointer는 질의 값 이름, research R2)
- [X] T031 [US2] 관심 단지 추가와 빼기 `src/main/java/estate/listing/application/InterestComplexService.java`(research R6): 가구 행 `FOR KEY SHARE`(거짓이면 403 `NO_HOUSEHOLD`), 단지 존재 확인(`ComplexQueries`, 없으면 404), 추가는 `insert ... on conflict do nothing`(`added_at`은 `Clock`), 빼기는 그 쌍 삭제(0건이어도 성공)
- [X] T032 [US2] 화면 API `ComplexScreenController.java`에 `GET /api/v1/complexes/{complexId}`(`@Access({COMPLEX_READ, HOUSEHOLD_READ})`)와 `GET /api/v1/complexes/{complexId}/trades`(`@Access(COMPLEX_READ)`, 질의 값은 `@RequestParam(required = false) String`), `InterestComplexScreenController.java`에 `PUT`, `DELETE /api/v1/household/interest-complexes/{complexId}`(`@Access(INTEREST_COMPLEX_WRITE)`, 204)를 추가한다(research R2, contracts). 단지 상세는 이름, 주소, 면적 구분, `interest`, 관심 단지이면 `listings`(번호 내림차순, 동과 호, 면적, 상태), 아니면 `remainingListingCount`. 경로 번호는 002의 `PathIds`로 읽는다. 매물 요약 목록(동과 호 복호화)은 매물 등록과 암호화가 생기는 T042가 `ListingQueries`에 추가하고, 이 작업에서는 늘 빈 배열이다. T008의 `PENDING_004`에서 네 연산을 삭제한다
- [X] T033 [US2] 단지 상세 화면 `web/src/pages/ComplexDetailPage.tsx`(research R11 표의 문구): 제목 단지 이름, 위쪽 "임장 후보로 추가" 또는 "관심 단지에서 빼기", 면적 목록(라벨 "면적", 가장 작은 면적이 처음 값), "최근 실거래" 20건씩과 "더 보기", 거래 줄(해제 " (해제)", 건수 2 이상 " (N건)"), "이 면적의 거래가 없습니다.", "등록한 매물" 목록(동호수, 면적, 상태, 누르면 `/complexes/:complexId/listings/:listingId`)과 "등록한 매물이 없습니다.", 남은 매물 안내, 빼기 알림 "등록한 매물은 남고, 다시 추가하면 보입니다."(잠깐), "매물 등록"(관심 단지일 때만, `/complexes/:complexId/listings/new`), `<`. 면적을 바꾸면 처음 20건부터. 늦은 응답 규칙(research R11). T029가 통과한다

### 시나리오 테스트

- [X] T034 [P] [US2] 서버 `src/test/java/estate/screen/ComplexDetailTest.java`와 화면 `web/tests/unit/complex-detail.test.tsx`: US2-1(제목, 면적 구분, 가장 작은 면적), US2-2(20건과 더 보기, 나머지 5건, 5년보다 오래된 거래 없음), US2-3(해제 표시), US2-4(거래 없는 면적 문구), US2-5(면적을 바꾸면 처음 20건부터), US2-6(관심 단지가 아니면 추가 버튼이 보이고 매물 목록과 등록 버튼이 없음. 남은 매물 안내는 T040), US2-7(추가하면 관심 단지의 모습), US2-9(빼기는 확인 없이 바로, 알림 문구, 관심 단지가 아닌 모습), US2-11(같은 단지 추가 두 번과 빠진 단지 빼기가 오류 없음), US2-13(없는 단지 404). FR-005~FR-011

**Checkpoint**: 단지 상세에서 실거래를 이어 보고 관심 단지를 추가하고 뺄 수 있습니다. quickstart "단지 추가와 단지 상세" 7~12를 확인할 수 있습니다.

---

## Phase 5: User Story 3 - 매물과 방문 일시를 등록한다 (Priority: P1)

**Goal**: 관심 단지의 단지 상세에서 매물과 첫 호가, 방문 일시를 등록하고 매물 상세에서 봅니다. 가구 삭제가 이 기능의 자료를 함께 삭제합니다.

**Independent Test**: 매물을 등록하면 매물 상세에 입력한 값과 "검토 중", 첫 호가가 보이는지, 범위 밖 값이 거절되는지, 저장 중 실패하면 아무것도 남지 않는지, 동과 호와 주소 원문이 데이터베이스와 로그에 없는지, 가구 삭제 뒤 이 기능의 행이 없는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T035 [P] [US3] B6(등록 몫) `src/test/java/estate/listing/security/ListingBodySecurityTest.java`(research R8 표, contracts `CreateListing`의 `type`, `required`, `additionalProperties: false`, `minimum`, `maximum`, `maxLength`, `enum`, `pattern` 원문): 필드마다 경계 안(동 20자, 호 비움과 null과 20자, 주소 100자, 호가 1과 9,999,999, 면적 1.00과 999.99와 999.994(999.99로)와 59.9832(59.98로 저장), 호가 확인 날짜 오늘, 방문 일시 null과 지난 시각)은 201, 경계 밖(동 0자와 21자와 공백만, 호 21자, 주소 0자와 101자, 호가 0과 10,000,000, 면적 0.994(0.99로 반올림)와 999.995(1000.00으로 반올림)와 다섯째 자리 84.97501, 호가 확인 날짜 내일, 방문 일시 초 있음과 시간대 있음과 날짜만)과 다른 JSON 타입(문자열 숫자 "92000", 실수 정수 92000.0, true, null, 배열, 객체)은 400 `VALIDATION_FAILED`이고 처음 걸린 필드 하나의 pointer(`#/필드 이름`)와 research R8의 고정 문구. 알 수 없는 필드, 깨진 JSON, 빈 본문, 객체가 아닌 본문은 400 `#`. 400이면 매물, 호가, 관심 단지 행이 늘지 않음. 없는 `complexId`는 입력 검증 뒤 404. 글자 수는 앞뒤 공백을 뺀 코드 포인트(FR-014). 계약 예시는 그 경우 하나의 값임
- [X] T036 [P] [US3] B7 `src/test/java/estate/listing/security/ListingCryptoSecurityTest.java`(research R9, 결정 기록 0012): 등록 뒤 `listing.dong`, `ho`, `address` 바이트에 가짜 평문의 UTF-8 바이트가 없음. 한 매물의 `dong` 암호문을 SQL로 다른 매물 행에 복사하면 그 매물 조회가 500이고 응답에 평문이 없음(AAD에 행 번호). `OutputCaptureExtension`으로 등록, 검증 실패, 복호화 실패 요청의 로그와 응답에 가짜 동, 호, 주소가 없음(FR-026, SC-008, US3-7). 수정 요청 몫은 T048에서 추가
- [X] T037 [P] [US3] B4 `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`(research R7, 데이터 모델 삭제와 보존 표): 가구 A와 B가 같은 단지를 관심 단지로 두고 매물을 등록했을 때 가구 A 삭제 뒤 가구 A의 `interest_complex`, `listing`, `asking_price` 행이 없고 가구 B의 행과 `complex`, `trade`는 그대로(FR-022). 매물 삭제 몫은 T047에서 추가
- [X] T038 [P] [US3] B5(등록 몫)를 `LockOrderSecurityTest.java`에 추가: 가구 삭제가 가구 행 잠금을 획득한 동안 온 매물 등록은 가구 삭제가 커밋되면 403 `NO_HOUSEHOLD`이고 매물과 호가가 남지 않음. 매물 등록이 먼저 커밋되면 뒤의 가구 삭제가 그 매물까지 삭제함. 관심 단지 빼기와 매물 등록의 두 순서(빼기가 먼저면 등록이 관심 단지를 다시 만듦, 등록이 먼저면 빼기 뒤 매물은 뺀 단지의 매물로 남음, research R6). 가구 삭제의 매물 행 잠금을 드러내는 장면: 다른 연결이 그 매물의 `asking_price` 행을 커밋하지 않은 채 넣어 매물 행에 공유 잠금을 획득한 동안 가구 삭제를 보내면, 가구 삭제가 그 잠금을 기다렸다가 커밋된 호가까지 삭제하거나(커밋) 그대로 삭제함(롤백). 잠금 호출(`FOR KEY SHARE`, 가구 삭제의 매물 행 잠금)을 삭제한 구현에서 실패함을 변이로 확인(`/speckit-analyze` 지적: 앞 장면만으로는 매물 행 잠금 변이를 잡지 못함)
- [X] T039 [P] [US3] B3(등록 몫)를 `ResponseOrderSecurityTest.java`에 추가: 로그인 없음이면 본문이 틀려도 401, 가구 없음이면 본문이 틀려도 403 `NO_HOUSEHOLD`, 그다음 400(FR-023)

### 구현

- [X] T040 [US3] 매물 본문 해석과 검증 `src/main/java/estate/listing/application/ListingBodies.java`(research R8, R10): `JsonNode`로 읽어 표의 필드 순서대로 확인하고 처음 걸린 필드 하나를 `VALIDATION_FAILED`로. 정수는 `isIntegralNumber()`와 `long` 범위, 면적은 `isNumber()`와 `decimalValue()`의 뒤쪽 0을 없앤 소수 자릿수 4 이하를 받아 `RoundingMode.HALF_UP`으로 둘째 자리 반올림한 값이 1.00~999.99, 글자 수는 앞뒤 공백을 뺀 코드 포인트, 호의 빈 값과 공백만은 비움, 방문 일시는 `YYYY-MM-DDTHH:mm`을 Asia/Seoul로, 수정 본문에서 호와 방문 일시가 없거나 null이면 비움, 호가 확인 날짜는 `Clock`과 Asia/Seoul의 오늘 이전. 등록, 수정, 상태 변경 본문을 모두 다룬다. `detail`은 research R8의 고정 문구이고 입력 값을 담지 않는다
- [X] T041 [US3] 매물 열 암호화 `src/main/java/estate/listing/domain/ListingColumns.java`(research R9): AAD `listing.dong:{id}`, `listing.ho:{id}`, `listing.address:{id}`로 `ColumnCipher` 암호화와 복호화. 호가 비었으면 null. 예외 메시지에 평문과 암호문을 넣지 않는다
- [X] T042 [US3] 매물 등록과 조회 `src/main/java/estate/listing/application/ListingService.java`, 컨트롤러 `src/main/java/estate/listing/web/ListingController.java`(`POST /api/v1/household/listings` 201)와 화면 API `src/main/java/estate/screen/ListingScreenController.java`(`GET /api/v1/household/listings/{listingId}`, `@Access({HOUSEHOLD_READ, COMPLEX_READ})`)(research R2, R3, R6): 등록은 한 트랜잭션에서 가구 행 `FOR KEY SHARE`, 본문 검증, 단지 존재(없으면 404), `nextval`, 암호화, 관심 단지 `on conflict do nothing`, 매물(`검토 중`, 버전 0), 첫 호가. 조회는 `where id = :listingId and household_id = :mine`(없으면 404), 관심 단지가 아니면 409 `COMPLEX_NOT_INTEREST`, 현재 호가는 `order by checked_on desc, id desc limit 1`, 단지 이름은 `ComplexQueries`로 합친다. 등록 본문의 단지가 관심 단지가 아니었으면 관심 단지가 다시 만들어진다. `ListingQueries`에 단지의 매물 요약 목록(번호 내림차순, 동과 호는 T041로 복호화)을 추가해 T032의 단지 상세 매물 목록을 채운다. T008의 `PENDING_004`에서 두 연산을 삭제한다
- [X] T043 [US3] 가구 삭제 연쇄 `src/main/java/estate/listing/application/HouseholdListings.java`와 `src/main/java/estate/household/application/HouseholdService.java`(research R7): `deleteAllOf(householdId)`가 `select id from listing where household_id = :id order by id for update`로 매물 행을 잠근 뒤 `asking_price`, `listing`, `interest_complex`를 삭제한다. `deleteHousehold`가 가구 행 잠금 뒤, 초대 삭제 전에 호출한다(002 코드의 주석 자리). 010이 "번호 받기"와 "삭제"로 나눌 자리라는 주석을 남긴다
- [X] T044 [US3] 매물 등록 화면과 매물 상세(보기) `web/src/pages/ListingFormPage.tsx`, `web/src/pages/ListingDetailPage.tsx`, 가구 삭제 확인 문구 `web/src/pages/DeleteHouseholdPage.tsx`(research R11 표의 문구): 등록 화면은 단지 상세 응답의 이름, 주소, 면적 구분으로 채우고 라벨 "동", "호", "전용면적", "직접 입력", "호가(만원)", "호가 출처", "호가 확인 날짜"(처음 값 오늘), "주소", "방문 일시", 자리표시 "예: 101동", "예: 1203호", 버튼 "매물 등록". 저장 전에 research R8과 같은 규칙으로 모든 입력란을 확인해 입력란 아래에 이유를 보이고, 서버 400이면 그 필드 아래에 문구, 그 밖의 실패면 입력 값을 두고 "저장하지 못했습니다. 다시 시도하세요.". 저장하면 `navigate(매물 상세, { replace: true })`. 매물 상세는 제목 단지 이름, 동호수(호가 없으면 동만), 면적, 방문 일시 또는 "방문 일시 없음", 상태, 주소, 현재 호가 "92,000 (네이버 부동산, YYYY-MM-DD)". 가구 삭제 확인 문구는 "가구를 삭제하면 가구, 구성원 {N}명의 연결, 보낸 초대, 관심 단지, 매물과 호가 기록이 삭제되며 되돌릴 수 없습니다."(FR-022)이고, 옛 문구를 비교하는 `web/tests/unit/household-delete.test.tsx`의 `guideFor`와 `web/tests/e2e/household.spec.ts`의 기대 문구를 함께 바꾼다. 호가 출처 목록의 화면 이름 "중개사무소(방문이나 전화)"는 값 `중개사무소`로 보낸다. 호가 확인 날짜의 처음 값과 저장 전 확인의 오늘은 Asia/Seoul 날짜다. 관심 단지가 아닌 단지의 매물 등록 주소를 직접 열면 단지 상세로 `replace`(research R11)

### 시나리오 테스트

- [X] T045 [P] [US3] 서버 `src/test/java/estate/listing/ListingRegisterTest.java`: US3-2(검토 중, 첫 호가, 조회 응답), US3-3(경계 값 저장과 경계 밖 거절의 대표 몇 가지, 전체는 T035), US3-4(방문 일시 비움과 지난 시각 저장, 분 단위, 응답의 한국 시간), US3-5(첫 호가 저장 실패를 일으킨 테스트에서 매물, 호가, 관심 단지 행이 하나도 남지 않음), US3-6(관심 단지에서 뺀 뒤 등록하면 관심 단지가 다시 생김). 앞에서 미룬 US2 시나리오: US2-6(관심 단지가 아니면서 매물 두 건이 남은 단지의 `remainingListingCount` 2), US2-8(단지 상세 매물 목록이 나중에 등록한 것부터, 동호수와 면적과 상태), US2-10(빼고 다시 추가하면 매물이 그대로, `added_at`은 새 시각). US1-7의 예전 관심 단지 표시를 API로 만든 매물로 다시 확인. 가구 삭제 뒤 이 기능의 행이 없음(spec 엣지 케이스). Clock으로 오늘이 2026-12-01 23:59:59와 2026-12-02 00:00:00(한국 시간)일 때 호가 확인 날짜 "2026-12-02"의 거절과 허용(research R10). FR-013~FR-016, SC-003 (HTTP, 새 파일, 사유: 매물 등록 API의 시나리오를 모으는 기존 파일이 없음. 보안 경계 테스트와는 합치지 않음)
- [X] T046 [P] [US3] 화면 `web/tests/unit/listing-form.test.tsx`: US3-1(입력란, 처음 값 오늘과 단지 주소, 중개사 전화번호 입력란 없음), US3-2(저장 뒤 매물 상세, 뒤로 가면 단지 상세), US3-3(경계 밖 값의 입력란 아래 문구와 값 유지), US3-4(방문 일시 비움), US3-5(저장 실패 문구와 값 유지), 매물 상세의 동만 표시와 "방문 일시 없음", 가구 삭제 확인 문구(FR-022) (웹 화면, 새 파일, 사유: 매물 등록 화면과 매물 상세 화면을 검증하는 기존 파일이 없음)

**Checkpoint**: 매물을 등록하고 매물 상세에서 볼 수 있습니다. quickstart "매물 등록" 13~18을 확인할 수 있습니다.

---

## Phase 6: User Story 4 - 매물 상세를 보고 상태를 바꾸고, 매물을 수정하거나 삭제한다 (Priority: P2)

**Goal**: 매물 상세에서 상태를 바로 바꾸고, 매물을 수정하고(동시 수정은 거절), 확인 창을 거쳐 삭제합니다.

**Independent Test**: 상태 변경, 수정 모드의 입력란, 두 구성원의 거의 동시 수정 거절, 삭제와 이미 삭제된 매물의 이동, 다른 가구 매물의 404, 뺀 단지 매물의 409와 이동을 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T047 [P] [US4] B1 `src/test/java/estate/listing/security/OtherHouseholdListingSecurityTest.java`(FR-024, SC-004): 가구 둘에서 매물 경로 넷(`GET`, `PUT`, `PUT /status`, `DELETE`)마다 다른 가구의 매물 번호를 가리키면 404이고 본문이 없는 번호, 숫자가 아닌 값, `long` 범위를 넘는 값과 같음(MockMvc와 실서버). 다른 가구 매물에 보낸 깨진 JSON도 404이고 다른 가구의 매물과 호가가 바뀌지 않음. B4(매물 삭제 몫)를 `DeleteCascadeSecurityTest.java`에 추가: 매물 삭제는 그 매물과 그 호가만 삭제하고 관심 단지와 다른 매물은 남음(FR-020). 조회(`GET`)의 404 몫은 그 경로가 생긴 US3 단계에서 `OtherHouseholdListingSecurityTest.java`에 먼저 작성했고(현재 호가 선택 규칙 포함), 이 작업은 나머지 세 경로를 추가한다 (`src/test/java/estate/support/ListingWrite.java`: HTTP, 새 파일, 사유: 매물 수정, 상태 변경, 삭제 요청과 본문, 행 비교를 여러 테스트 파일이 함께 씀)
- [X] T048 [P] [US4] B5(수정 몫)를 `LockOrderSecurityTest.java`에, B6(수정과 상태 변경 몫)을 `ListingBodySecurityTest.java`에, B7(수정 몫)을 `ListingCryptoSecurityTest.java`에 추가: 매물 행 잠금 뒤 줄 선 같은 버전의 수정 두 건은 하나 204, 하나 409 `LISTING_MODIFIED`이고 먼저 처리된 값이 남음. 상태 변경이 먼저면 같은 버전의 수정이 409. 삭제가 먼저면 수정이 404이고 행이 없음. 가구 삭제가 먼저면 수정이 404. 잠금 호출을 삭제한 구현에서 실패함을 변이로 확인(research R6). 수정 본문(`UpdateListing`)과 상태 본문(`UpdateStatus`)의 `type`, `required`, `additionalProperties: false`, `minimum`, `maximum`, `maxLength`, `enum` 원문대로 경계 안과 밖, 다른 JSON 타입, `version` 없음과 -1과 문자열. 수정 뒤 열 바이트에 평문이 없고 로그에 가짜 값이 없음
- [X] T049 [P] [US4] B8 `src/test/java/estate/listing/security/RemovedComplexSecurityTest.java`(FR-011, FR-012, SC-006): 관심 단지를 빼면 관심 단지 목록, 단지 상세의 매물 목록, 매물 조회에서 빠지고 남은 매물 수만 보임. 그 매물의 조회, 수정, 상태 변경, 삭제가 409 `COMPLEX_NOT_INTEREST`이고 매물과 호가가 바뀌지 않음(실서버 본문 포함). 다른 가구 사람은 같은 매물에 404. 다시 추가하면 매물과 호가가 그대로이고 `added_at`은 새 시각. 조회의 409 몫과 목록에서 빠지는 확인은 US3 단계에서 `RemovedComplexSecurityTest.java`에 먼저 작성했고, 이 작업은 수정, 상태 변경, 삭제의 409와 `added_at`을 추가한다
- [X] T050 [P] [US4] B3(수정 몫)를 `ResponseOrderSecurityTest.java`에 추가: 다른 가구 매물의 수정은 본문이 틀려도 404, 자기 매물은 400, 그다음 409(FR-023)
- [X] T051 [P] [US4] B11(매물 몫) `web/tests/unit/listing-security.test.tsx`: 매물 조회, 수정, 상태 변경, 삭제의 404는 "이미 삭제된 매물입니다." 뒤 경로의 단지 번호로 단지 상세, 409 `COMPLEX_NOT_INTEREST`는 단지 상세로 바로, 경로의 단지 번호와 매물의 단지가 다르면 매물의 단지 번호로 주소를 바꿈, 401은 로그인 화면, 403 `NO_HOUSEHOLD`는 목록 다시 읽기, 화면을 떠난 뒤 온 응답은 무시(research R11, FR-012, FR-021) (웹 화면, 새 파일, 사유: 매물 상세와 수정 화면의 보안 경계 테스트를 시나리오 테스트와 따로 둠) (`web/tests/unit/listing-page.tsx`: 웹 화면, 새 파일, 사유: 매물 화면 테스트들이 가짜 값과 도우미를 함께 씀)

### 구현

- [X] T052 [US4] 매물 수정, 상태 변경, 삭제 `ListingService.java`, `ListingController.java`(`PUT /api/v1/household/listings/{listingId}` 204, `PUT .../status` 204, `DELETE` 204)(research R3, R5, R7): 수정과 상태 변경은 본문을 문자열(`@RequestBody(required = false) String`)로 받아 매물 행을 `where id = :id and household_id = :mine for update`로 잠근 뒤(없으면 404) 본문을 해석하고(400), 관심 단지가 아니면 409 `COMPLEX_NOT_INTEREST`, 수정은 본문 `version`이 다르면 409 `LISTING_MODIFIED`. 통과하면 값을 바꾸고 `version`을 1 올림(응답 본문 없음). 상태 변경은 버전을 비교하지 않고 1 올림. 호가는 바꾸지 않음. 삭제는 같은 잠금 뒤 관심 단지 확인, `asking_price`, `listing` 순서로 삭제하고 관심 단지는 남김. 007과 010이 추가할 자리를 주석으로 남긴다(research R7). T008의 `PENDING_004`에서 세 연산을 삭제한다
- [X] T053 [US4] 매물 상세의 상태와 매물 수정, 삭제 화면 `ListingDetailPage.tsx`, `ListingFormPage.tsx`(수정 모드), `web/src/App.tsx`의 `/complexes/:complexId/listings/:listingId/edit` 경로(research R11 표의 문구): 상태 목록(라벨 "상태")을 고르면 바로 저장, 버튼 "매물 수정". 수정 모드는 저장된 값을 채우고 호가 셋을 감추며 버튼 "매물 저장"과 "매물 삭제", 방문 일시를 비울 수 있음, 저장하면 매물 상세에서 열었을 때는 `navigate(-1)`로 돌아가 매물을 다시 읽고 주소로 바로 열었을 때는 `replace`로 매물 상세(research R11). 상태를 바꾼 뒤에도 매물을 다시 읽는다. 409 `LISTING_MODIFIED`면 입력 값을 두고 "다른 구성원이 먼저 고쳤습니다. 다시 불러온 뒤 고치세요."와 버튼 "다시 불러오기"(누르면 매물을 다시 읽어 입력란을 채움). 삭제 확인 창 "매물과 호가 기록이 삭제되고 되돌릴 수 없습니다."와 "삭제", "취소", 삭제하면 단지 상세. 404와 409 `COMPLEX_NOT_INTEREST`의 이동(T051). T051이 통과한다

### 시나리오 테스트

- [X] T054 [P] [US4] 서버 `src/test/java/estate/listing/ListingUpdateTest.java`: US4-1(조회 응답의 값), US4-2(상태 변경 저장, 목록 밖 값 400), US4-3(수정 뒤 조회에서 호가는 그대로), US4-4(수정 저장, 방문 일시 비우기, 호가 기록 그대로), US4-5(먼저 저장한 값이 남고 409, 다시 읽으면 새 값과 새 버전), US4-6(상태 변경 뒤 수정 409, 상태는 마지막 값), US4-7(삭제 뒤 매물과 호가 없음, 관심 단지 남음, 재인증 없음), US4-8(삭제된 매물의 네 요청 404), US4-11(로그인 없음 401). FR-016~FR-021, SC-005 (HTTP, 새 파일, 사유: 매물 수정, 상태 변경, 삭제의 시나리오를 검증하는 기존 파일이 없음. 등록 시나리오와 보안 경계 테스트와 나눔)
- [X] T055 [P] [US4] 화면 `web/tests/unit/listing-edit.test.tsx`: US4-1(매물 상세 표시), US4-2(상태 바로 저장), US4-3(수정 모드 입력란과 버튼), US4-4(저장 뒤 뒤로 가면 수정 화면이 아님), US4-5(충돌 문구와 다시 불러오기), US4-6(상태 변경 뒤 수정의 충돌 문구), US4-7(확인 창과 취소, 삭제 뒤 단지 상세), US4-8(이미 삭제된 매물 문구와 이동), US4-9(404 이동), US4-10(뺀 단지 매물의 단지 상세 이동), US4-11(401 로그인 화면) (웹 화면, 새 파일, 사유: 상태 변경, 수정, 삭제 시나리오는 저장된 매물과 version을 갖는 별도 서버 흉내가 필요함)

**Checkpoint**: 매물 관리가 끝까지 동작합니다. quickstart "매물 상세, 상태, 수정과 충돌, 삭제" 19~27과 "관심 단지 빼기와 다시 추가" 28~32를 확인할 수 있습니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 화면 한 바퀴, 전체 테스트, 커밋 전 점검, 최종 리뷰, 사용자 확인

- [X] T056 [P] Playwright `web/tests/e2e/interest-listings.spec.ts`(research R15): 브라우저 둘(계정 가, 계정 나)로 관심 단지 추가, 단지 상세의 더 보기, 매물 등록, 두 브라우저의 동시 수정 충돌, 상태 변경, 매물 삭제, 관심 단지 빼기와 다시 추가, 가구 삭제 뒤 관심 단지 목록이 빔까지 한 바퀴. 새 화면(관심 단지 목록, 단지 추가 시트, 단지 상세, 매물 등록, 매물 상세, 매물 수정, 가족 초대)이 360px에서 가로 스크롤이 없음(FR-028, SC-009). 가짜 단지와 거래는 e2e 스크립트가 앱을 띄워 Flyway가 스키마를 만든 뒤, 테스트 시작 전에 e2e 데이터베이스에 SQL로 넣는다(`web/tests/e2e/support.ts`, `web/scripts/e2e.sh`) (전체 흐름, 새 파일, 사유: 관심 단지와 매물 흐름을 검증하는 기존 e2e 파일이 없음)
- [X] T057 [P] SC 확인 `src/test/java/estate/screen/SuccessCriteriaTest.java`와 `web/tests/unit/success-criteria.test.tsx`: SC-001(로그인 뒤 다른 입력 없이 관심 단지 목록, 가족 초대까지 버튼 한 번), SC-002(시트에서 단지 누르기와 추가 누르기 두 번으로 관심 단지), SC-003(등록 요청 가운데 일부만 저장된 매물 0건을 T045의 실패 주입으로), SC-007(T025의 끝까지 받기). 나머지 SC는 B 테스트가 맡는다(SC-004 B1과 B2, SC-005 B5, SC-006 B8, SC-008 B7, SC-009 T056). 5회차에서 위의 새 파일 두 개는 만들지 않았다: `docs/test-policy.md` 규칙 1, 2에 따라 기존 테스트 이름에 `004/SC-00N`을 붙이고 빠진 SC-002 흐름만 `web/tests/unit/complex-detail.test.tsx`에 더했다
- [X] T058 전체 테스트 `./gradlew test --rerun`(웹 빌드 포함), 웹 단위 테스트 `cd web && npx vitest run`, `cd web && npm run e2e`(`./gradlew bootJar` 뒤)가 모두 통과한다
- [X] T065 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 Step. T058 뒤, T060 앞): 004가 더한 테스트의 복사 헬퍼와 상수, 반복한 경계값을 정리하고 정리 전후를 `unique-kills compare`로 비교한다. 보안 경계 테스트(B1~B11)의 삭제와 병합은 대상이 아니다(`src/test/java/estate/`, `web/tests/unit/`, 기존 파일. 예외 `src/test/java/estate/support/Constraints.java`: 서비스, 새 파일, 사유: DB 제약 위반 확인 도우미를 두 스키마 테스트가 함께 쓰는데 둘 기존 지원 파일이 없음)
- [X] T059 커밋 전 점검: 스테이징한 뒤 `python3 -I <원래 체크아웃>/.private/tools/precommit_check.py <저장소>`, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 이메일이 저장소 파일에 없는지 검색(값이 아니라 위치만 출력). 43자 이상 테스트 메서드 이름의 오탐은 확인 뒤 넘긴다(constitution III)
- [X] T060 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 리뷰가 짚은 것을 반영하거나 판정을 원장에 적는다
- [X] T061 quickstart를 따라 실제로 앱을 띄워 구글 없이 되는 확인(관심 단지 목록, 단지 상세, 더 보기)을 하고, 사용자에게 quickstart "화면에서 확인하기" 1~35의 순서를 넘긴다
- [X] T062 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 임시 목록 `PENDING_004`가 비었는지 확인하고 삭제한다(T008). 계약의 모든 연산에 핸들러가 있음 항목이 목록 없이 통과한다. 4회차(US4)에서 당겨 삭제했다: 목록이 비면 AssertJ의 `doesNotContainAnyElementsOf`가 예외를 던져 전체 테스트가 실패한다
- [ ] T063 사용자가 실제 구글 두 계정으로 quickstart "화면에서 확인하기" 1~35를 확인한다(사용자 작업). 결과를 원장에 적는다 (넘김: 2026-12-04에 가짜 구글 서버로 1~35를 대신 확인했고, 머지 전 수정 세 건은 자동 테스트와 e2e, 수집 자료의 정렬 확인으로 확인했다. 실제 구글 두 계정 확인은 저장소 소유자가 머지 뒤에 한다)
- [X] T064 `docs/backlog.md`의 004 상태를 완료로 바꾼다(머지 직전, 사용자 허락 뒤)

### 머지 전 수정 (2026-12-04 화면 확인과 최종 리뷰가 남긴 것)

- [X] T066 [P] 가나다순 사례를 `src/test/java/estate/screen/InterestComplexListTest.java`에 추가: 글자 수가 다른 한글 이름(두 글자와 세 글자 이상)을 섞어도 관심 단지 목록(004/FR-003)과 단지 추가 시트(004/FR-004)가 코드 포인트 순서로 나온다 (HTTP, 기존 파일)
- [X] T067 [P] 연도 0000 거절을 `src/test/java/estate/listing/security/ListingBodySecurityTest.java`에 추가: 등록의 `checkedOn`과 `visitAt`, 수정의 `visitAt`이 연도 0000이면 400과 그 필드의 pointer, 연도 0001은 저장되고 다시 읽은 값이 같다(004/FR-014, research R8) (HTTP, 기존 파일)
- [X] T068 [P] 구성원 목록 다시 읽기를 `web/tests/unit/members.test.tsx`와 `web/tests/unit/household-delete.test.tsx`에 추가: 관심 단지 목록에서 가족 초대로 들어가면 그 사이 들어온 구성원이 보이고, 가구 삭제 확인의 구성원 수가 다시 읽은 값이며, 주소를 직접 연 첫 조회는 한 번만 읽는다(004/FR-029) (웹 화면, 기존 파일)
- [X] T069 가나다순 정렬 규칙 `src/main/java/estate/complex/ComplexQueries.java`와 관심 단지 목록의 정렬(research R2): `COLLATE "ucs_basic"`
- [X] T070 연도 0000 거절 `src/main/java/estate/listing/application/ListingBodies.java`(research R8)
- [X] T071 구성원 목록 다시 읽기 `web/src/App.tsx`(research R11, FR-029)

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T006"]
  setup --> found["Foundational T007~T015"]
  found --> us1["US1 T016~T024"]
  us1 --> us2["US2 T025~T034"]
  us2 --> us3["US3 T035~T046"]
  us3 --> us4["US4 T047~T055"]
  us4 --> polish["Polish T056~T064"]
```

- US2는 US1의 화면 API 클래스와 `ListingQueries`에 메서드를 추가하므로 US1 뒤입니다.
- US3은 US2의 단지 상세(매물 등록 화면의 이름, 주소, 면적 구분)와 관심 단지 추가에 기대고, 매물이 있어야 하는 US2 시나리오(US2-6, US2-8, US2-10)를 이 단계에서 확인합니다.
- US4는 US3의 매물 조회와 매물 상세 화면을 수정 모드와 상태로 넓힙니다.
- 각 단계 안에서는 보안 경계 테스트(구현과 다른 쪽), 구현, 시나리오 테스트 순서입니다. 보안 경계 테스트 작업끼리는 서로 다른 파일이라 함께 진행할 수 있습니다.

## Parallel Example

```text
# US3 단계 시작 때 구현과 다른 쪽이 함께 작성
T035 B6 등록 본문   T036 B7 암호화와 로그   T037 B4 가구 삭제 연쇄   T038 B5 등록 순서   T039 B3 등록 순서

# 구현이 끝난 뒤 함께 작성
T045 서버 등록 시나리오   T046 화면 등록 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 이 단계 끝에 002 화면 테스트가 모두 통과해야 합니다(T015).
3. US1을 마치면 첫 화면이 관심 단지 목록으로 바뀐 상태입니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3, US4를 차례로 마칩니다. 단계가 끝날 때마다 `PENDING_004`가 남은 연산만 담는지 확인합니다.
5. Polish에서 Playwright, 전체 테스트, 커밋 전 점검, 브랜치 최종 리뷰, 사용자 화면 확인(실제 구글 두 계정)을 마친 뒤 `develop/v1`에 머지합니다.
