# Tasks: 006 호가 이력과 실거래 비교

**Input**: `specs/006-asking-price-compare/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `006/FR-009: ...`, 시나리오는 `006/US1-1: ...`). 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다. 004의 표를 도는 검사에 사례를 추가하면 그 검사의 이름에 `006/FR-017`처럼 이 기능의 ID를 함께 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/`의 공유 파일에 두고 복사하지 않습니다.
- 경계값은 가장 낮은 계층에서 한 번 검증하고, 상위 계층은 대표 사례 하나만 둡니다. 호가 금액, 출처, 날짜의 경계값은 004가 이미 검증하므로 다시 쓰지 않습니다.
- "보안 경계" 묶음(research R8의 B1~B8)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0006, 0007, 0011, API 공통 규칙, 데이터 모델)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다.
- 가짜 단지와 가짜 금액만 사용합니다("예시마을 1단지", "101동 1203호").

구현 단계(Setup, Foundational, US1, US2, US3)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1, US2, US3)입니다. 006은 나누지 않습니다. 매물 행 잠금 뒤에 줄 선 두 요청의 순서 테스트와 잠금을 없앤 변이 확인은 T013과 T015에 있습니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US3)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 005가 `develop/v1`에 머지된 뒤, `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 열다섯 행을 모두 수정하고, 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. 대상: `docs/design/wireframes.md`(단지 상세, 매물 상세, 정하지 않은 것 절. 정하지 않은 것 절은 표만 삭제하고 절은 남김), `docs/design/wireframes/complex-detail.wireloom`, `complex-detail-not-interest.wireloom`, `listing-detail.wireloom`, `listing-detail-add-price.wireloom`과 각 `.svg`(`npm run render`로 다시 만듦), `docs/architecture/api-conventions.md`(생성 응답 행, 목록 형식 절, 넘겨받은 항목 표 두 행. 결정 기록 0007 행에서 004가 정한 앞부분은 남김), `docs/adr/0007-change-history.md`(결과 절, 상태 절), `docs/architecture/c4-component.md`(실거래 추이 조회 행), `docs/architecture/data-model.md`(앱에서 확인하는 규칙 표), `docs/README.md`(용어 표), `docs/improvement-candidates.md`(P3). 그림에서도 005가 추가한 지도 영역은 그대로 둔다
- [X] T002 `specs/006-asking-price-compare/checklists/requirements.md`의 미완료 항목이 없는지 확인한다(CLAUDE.md 구현 절)

---

## Phase 1: Setup

**Purpose**: 계약 대조 테스트의 임시 목록

- [X] T003 B8(FR-015): 계약 대조 테스트 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 연산의 임시 목록 `PENDING_006`(`post /api/v1/household/listings/{listingId}/asking-prices`, `get /api/v1/complexes/{complexId}/trade-trend`)을 두고, 핸들러 없는 계약 연산이 이 목록과 정확히 같음을 확인하게 한다. T017과 T029가 연산을 하나씩 빼고, T029에서 목록과 함께 원래 검사(`isEmpty`)로 되돌린다. 검사의 이름은 바꾸지 않는다. 구현과 다른 쪽이 작성 (HTTP, 기존 파일)

---

## Phase 2: Foundational

**Purpose**: 여러 스토리가 함께 사용하는 유효한 거래 조회, 호가 입력란, 웹 API 형식과 흉내 응답. 이 단계가 끝나야 사용자 스토리를 시작합니다.

- [X] T004 유효한 거래 조회 테스트 `src/test/java/estate/trade/query/ValidTradeTest.java`(research R3, FR-008, FR-009, FR-012, SC-003, SC-006, US2-2, US2-4, US2-5, US2-7, US2-8, US3-4). `Complexes`로 가짜 거래를 넣고 `recentValid`와 `trend`를 호출한다. [data-model의 유효한 거래 표](data-model.md#유효한-거래) 여덟 줄(해제되지 않은 건수와 해제된 건수에 따른 결과), 짝의 조건(다섯 항목 가운데 하나라도 다른 해제 거래는 짝이 아님), 면적과 기간의 경계는 `recentValid`에서만 모두 확인하고, `trend`는 대표 한 줄(3건과 해제 1건이면 2건)만 본다. 면적: 59.98과 59.9832가 함께 나오고 다른 면적과 다른 단지는 없음. 기간: 시각을 UTC로는 아직 전날인 한국 시간 0시 30분에 두고(`MutableClock`), 한국 날짜로 오늘에서 5년 전 날은 들어가고 그 전날은 빠지며, 계약일이 오늘인 거래는 들어가고 내일인 거래는 빠진다. 오늘을 UTC 날짜로 계산하는 구현은 두 경계가 하루씩 앞당겨져 실패한다. `recentValid`는 유효한 거래 여섯 건에서 다섯 건, 계약일과 번호의 내림차순(같은 날이면 번호가 큰 것부터), 둘뿐이면 둘, 없으면 빈 목록. `trend`는 오름차순으로 전부이고 `from`과 `to`가 5년 전 날과 오늘 (서비스, 새 파일, 사유: 해제된 거래를 뺀 조회를 검증하는 기존 파일이 없음. `LatestTradeTest`는 해제된 거래를 포함하는 최근 한 건을 검증)
- [X] T005 `src/main/java/estate/trade/query/TradeQueries.java`에 `recentValid(long complexId, BigDecimal area)`(5건, 항목은 `tradeId`, `dealDate`, `floor`, `amount`, `sameKeyCount`)와 `trend(long complexId, String area)`(`from`, `to`, `items`의 `dealDate`, `amount`, `sameKeyCount`)를 추가한다. 두 메서드는 research R3의 조건(해제 행과의 `left join`, 건수의 차이 1 이상, 면적, 5년 전 날부터 한국 시간 오늘까지의 계약일)을 SQL 조각 하나로 함께 사용한다. `trend`의 `area`는 기존 `parseArea`로 검증한다. 5년 전 날 계산은 `page`와 함께 사용하는 메서드로 뺀다. `page`의 조회 조건은 바꾸지 않는다. T004가 통과한다. 조인을 없앤 구현과, 짝이 있으면 행을 모두 빼는 구현에서 T004가 실패하는지 변이로 확인하고 되돌린다
- [X] T006 [P] 호가 입력란 셋을 `web/src/pages/AskingPriceFields.tsx`로 옮긴다(research R5): 라벨 "호가(만원)", "호가 출처", "호가 확인 날짜", 출처 여섯 가지(화면 이름 "중개사무소(방문이나 전화)", 보내는 값 `중개사무소`), 오류 문구 셋, 세 필드의 검증, `seoulToday()`. `web/src/pages/ListingFormPage.tsx`가 이것을 사용하게 바꾸고 동작은 바꾸지 않는다. 005가 추가한 지도 영역은 그대로 둔다. `web/tests/unit/listing-form.test.tsx`와 `listing-edit.test.tsx`가 수정 없이 통과한다
- [X] T007 [P] `web/src/api/client.ts`에 계약의 형식과 호출을 추가한다(contracts/openapi.yaml): `Listing`에 `askingPrices`(`askingPriceId`, `amount`, `source`, `checkedOn`)와 `recentTrades`(`tradeId`, `dealDate`, `floor`, `amount`, `sameKeyCount`), `addAskingPrice(listingId, { askingPrice, priceSource, checkedOn })`(POST), `getTradeTrend(complexId, area)`(GET, `from`, `to`, `items`). 매물 등록 응답에는 `recentTrades`가 없으므로 `createListing`의 반환 형식에서 뺀다
- [X] T008 [P] 웹 테스트의 흉내 응답을 계약에 맞춘다(research R6, FR-001, FR-008, FR-012의 응답 필드): `web/tests/unit/api-mock.ts`의 `mockApi`가 `GET /api/v1/complexes/{번호}/trade-trend`에 기본 응답(200, `from`과 `to`는 고정 날짜, `items` 빈 배열)을 주게 하고 handler가 응답을 주면 그것을 사용한다. 공유 도우미 `web/tests/unit/listing-page.tsx`에 `PRICE_LINE`과 같은 호가 한 건의 `askingPrices`와 빈 `recentTrades`를 상수로 두고, 매물 조회 응답을 흉내 내는 웹 테스트 전부(지금은 `web/tests/unit/listing-form.test.tsx`, `listing-edit.test.tsx`, `listing-security.test.tsx`와 005가 만드는 `location-map.test.tsx`)의 매물 응답에 넣는다. 시작할 때 `web/tests`에서 매물 응답을 만드는 자리를 검색해 빠진 파일이 없는지 확인한다. 기존 검사의 기대는 바꾸지 않는다. `listing-security.test.tsx`는 보안 경계 테스트(B6)이므로 이 파일은 구현과 다른 쪽이 수정 (웹 화면, 기존 파일) (005의 최종 리뷰가 넘긴 정리도 함께 한다: `listing-edit.test.tsx`의 `initial`은 `listing-page.tsx`의 `listingBody`에서 만들고, `listing-form.test.tsx`의 `fillRequired`는 `fillRequiredExceptAddress()`를 부른 뒤 호만 채운다. 단언과 사례는 바꾸지 않는다)

**Checkpoint**: 유효한 거래를 조회할 수 있고 004의 화면 테스트가 그대로 통과합니다. `PENDING_006`에는 두 연산이 있습니다.

---

## Phase 3: User Story 1 - 바뀐 호가를 추가하고 이력을 본다 (Priority: P1)

**Goal**: 매물 상세에서 호가를 추가하고, 모든 호가가 이력으로 보입니다.

**Independent Test**: 매물에 호가를 추가해 이력의 순서와 현재 호가, 다른 구성원의 화면, 다른 가구 매물의 404를 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T009 [US1] B1: `src/test/java/estate/support/ListingWrite.java`에 `ADD_PRICE`(POST, `/asking-prices`, `DELETE` 앞, 올바른 본문은 `askingPrice` 95000, `priceSource` 호갱노노, `checkedOn` "2026-11-30")와 `okStatus()`(호가 추가는 201, 나머지는 204)를 추가하고 설명 주석의 경로 수를 수정한다. `src/test/java/estate/listing/security/OtherHouseholdListingSecurityTest.java`에서 `ListingWrite.values()`를 도는 두 검사의 성공 기대 204를 `okStatus()`로 바꾸고 이름에 `006/FR-016`을 추가한다(다른 가구 매물의 호가 추가가 올바른 본문이든 깨진 JSON이든 없는 번호들과 글자까지 같은 404이고 호가 행이 그대로. US1-8, SC-004). 조회의 현재 호가를 보는 검사에 호가 이력도 확인하게 해 다른 가구의 호가가 `askingPrices`에 섞이지 않음을 본다. `src/test/java/estate/listing/ListingUpdateTest.java`의 삭제 뒤 404(US1-10)와 로그인 없는 401을 도는 두 검사는 새 값이 자동으로 들어가므로 이름의 요청 수와 ID만 수정한다. 같은 파일의 `readsListing`은 조회 응답 전체를 비교하므로 기대 값에 첫 호가 하나의 `askingPrices`를 추가한다(번호는 `asking_price` 행에서 읽음. FR-005). 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T010 [US1] B2: `src/test/java/estate/listing/security/RemovedComplexSecurityTest.java`에서 `ListingWrite.values()`를 도는 검사 둘의 성공 기대를 `okStatus()`로 바꾸고 이름에 `006/US1-9`를 추가한다(뺀 단지 매물의 호가 추가가 409 `COMPLEX_NOT_INTEREST`이고 호가 행이 그대로, 다시 추가하면 201). 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T011 [US1] B3(호가 추가 몫)를 `src/test/java/estate/listing/security/ResponseOrderSecurityTest.java`에 추가(FR-015, US1-11): 틀린 본문의 호가 추가가 로그인 없음 401, Origin이 다르면 403 `ORIGIN_REJECTED`, 가구 없음 403 `NO_HOUSEHOLD`, 다른 가구 매물 404, 자기 매물이면서 뺀 단지면 409가 아니라 400, 올바른 본문이면 409. 004의 `invalidWriteBodies`와 `listingWriteOrderOnMockMvc`에 `ADD_PRICE`의 본문을 추가하는 방식으로 한다. Origin이 다른 요청은 `ListingWrite.mock`이 맞는 Origin을 늘 붙여 이 방식으로 만들 수 없으므로, 본문 표와 따로 다른 Origin을 붙인 요청을 직접 만들어 확인한다. 거절된 요청 뒤 매물과 호가 행이 그대로. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T012 [US1] B4를 `src/test/java/estate/listing/security/ListingBodySecurityTest.java`에 추가(FR-003, FR-015): 계약 `AddAskingPrice`의 `additionalProperties: false`, `required: [askingPrice, priceSource, checkedOn]`대로 세 필드가 하나씩 없거나 대표로 틀린 값(0, 목록에 없는 출처, 내일)이면 400이고 pointer와 문구가 004와 같음. 셋 다 틀리면 `#/askingPrice` 하나만. 알 수 없는 필드(`version`, `complexId`, `amount`), 깨진 JSON, 배열, 빈 본문은 400 `#`. 응답에 보낸 값이 없고 호가 행이 그대로. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T013 [US1] B5를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가((1)~(4)는 FR-007, SC-005, US1-10, (5)는 FR-005, US1-5): `HouseholdLock.holdingListing`으로 매물 행 잠금을 획득한 동안 두 요청을 줄 세운다. (1) 매물 삭제 뒤에 호가 추가: 삭제 204, 호가 추가 404, 매물과 호가 행 없음. (2) 가구 삭제 뒤에 호가 추가: 가구 삭제 204, 호가 추가 404, 행 없음. (3) 호가 추가 뒤에 매물 삭제: 201과 204, 호가 행 없음. (4) 호가 추가 뒤에 가구 삭제: 201과 204, 호가 행 없음. (5) 같은 날짜의 호가 추가 둘: 둘 다 201이고 두 행이 남으며 나중에 줄 선 호가가 현재 호가. 잠금이 있는 동안 두 요청이 끝나지 않음을 확인한다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T014 [P] [US1] B6를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-017, US1-9~US1-11): 대상 표에 호가 추가(`POST /api/v1/household/listings/{번호}/asking-prices`, 매물 상세에서 시트를 열어 값을 채우고 시트의 "호가 추가"를 누름)를 넣어 404(문구 뒤 단지 상세), 409(바로 단지 상세), 401, 403 `NO_HOUSEHOLD`, 로그아웃 뒤와 화면을 떠난 뒤 온 응답을 같은 검사로 본다. 이 파일의 흉내 서버는 조회가 아닌 대상에 기본으로 204를 주므로, 호가 추가 대상은 201과 추가한 호가 본문을 따로 정한다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T015 [US1] 서버의 호가 추가와 이력(research R1, R2): `src/main/java/estate/listing/domain/AskingPriceRepository.java`의 조회를 `findByListingIdOrderByCheckedOnDescIdDesc`(목록)로 바꾸고, `src/main/java/estate/listing/domain/AskingPrice.java`에 번호 getter를, `src/main/java/estate/listing/application/ListingBodies.java`에 `askingPrice(String body)`(필드 셋, 기존 `integer`, `choice`, `checkedOn` 사용)를 추가한다. `src/main/java/estate/listing/application/ListingService.java`에 `ListingDetail.askingPrices`(첫 항목이 `askingPrice`, 목록이 비면 `find`는 404)와 `addAskingPrice(householdId, listingId, body)`(`lock` 404, 본문 400, `requireInterest` 409, 삽입 순서. `version`은 바꾸지 않음)를 추가한다. `find`의 이름과 인자는 바꾸지 않는다(005가 사용함). `addAskingPrice`의 매물 행 조회에서 `for update`를 없앤 구현에서 T013의 (1), (2)가 실패하는지 변이로 확인하고 되돌린다
- [X] T016 [US1] `src/main/java/estate/listing/web/ListingController.java`에 `POST /api/v1/household/listings/{listingId}/asking-prices`(`@Access(LISTING_WRITE)`, 201, 본문은 `@RequestBody(required = false) String`, 응답은 추가한 호가 하나)를 추가한다. T009~T013이 통과한다
- [X] T017 [US1] B8(FR-015): `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 `PENDING_006`에서 `post .../asking-prices`를 뺀다. 이 연산이 권한 키 대조에 들어간다. 구현과 다른 쪽이 수정 (HTTP, 기존 파일)
- [X] T018 [US1] 호가 추가 시트 `web/src/pages/AskingPriceSheet.tsx`를 만든다(research R5, FR-002, FR-018): 제목 "호가 추가", `AskingPriceFields`(처음 값: 금액과 출처는 비어 있고 날짜는 `seoulToday()`), 버튼 "호가 추가"와 "취소". 틀린 입력은 요청 없이 문구를 보인다. 요청을 보낸 뒤에는 다시 보내지 않고 두 버튼을 비활성으로 둔다. 서버가 입력란 하나를 가리킨 400이면 그 입력란 아래에 그 입력란의 문구, 404, 409, 401, 403 `NO_HOUSEHOLD`는 `onListingError`, 그 밖의 실패(pointer가 `#`인 400, 서버 오류, 네트워크 끊김 등)는 "저장하지 못했습니다. 다시 시도하세요."
- [X] T019 [US1] `web/src/pages/ListingDetailPage.tsx`에 "호가와 최근 실거래" 절(라벨 "현재 호가"와 004의 현재 호가 줄)과 "호가 이력" 절(버튼 "호가 추가", 서버가 준 순서대로 "2026-10-10 95,000"과 출처)을 만들고, 201 뒤 시트를 닫고 앞서 보이던 실패 안내를 비운 다음 004의 `load()`를 그대로 호출한다(FR-005). 다시 읽는 동안과 다시 읽지 못했을 때는 앞에 읽은 값을 그대로 두고, 가장 나중에 보낸 조회의 결과만 보인다. 다시 읽지 못하면 "잠시 후 다시 시도해 주세요."를 보인다. 005가 추가한 지도 영역은 그대로 둔다. T014가 통과한다

### 시나리오 테스트

- [X] T020 [P] [US1] 서버 `src/test/java/estate/listing/AskingPriceTest.java`: US1-1(두 번째 호가 뒤 `askingPrice`와 `askingPrices`의 순서, 201 본문), US1-2(member의 조회도 같음), US1-4(이른 날짜는 순서에 맞게 들어가고 현재 호가는 그대로), US1-5(같은 날은 나중 것이 먼저, 모두 같은 값도 추가됨), US1-7과 FR-006(호가 추가 뒤 이전 `version`의 매물 수정이 204이고 `version`은 수정 한 번만큼만 오름), SC-001과 FR-004(호가를 세 번 추가해도 앞 행이 `ListingWrite.rows`에 글자까지 그대로). 매물 등록은 005가 `estate.support.ListingWrite`에 추가하는 `register(mvc, cookie, complexId, address)`를 사용한다. 그 밖의 도우미도 기존 테스트 클래스의 private 헬퍼를 복사하지 않고 `estate.support`의 공유 도우미를 사용하거나 그리로 옮긴다 (HTTP, 새 파일, 사유: 호가 추가를 검증하는 시나리오 파일이 없음)
- [X] T021 [P] [US1] 화면 `web/tests/unit/asking-price.test.tsx`: US1-1(저장 뒤 시트가 닫히고 다시 읽은 현재 호가와 이력이 보임, 보낸 본문), US1-3과 FR-002(시트의 처음 값. 시각을 UTC로는 전날인 한국 시간 새벽에 두고 오늘을 확인, 취소는 요청 없음, 값을 넣고 취소한 뒤 다시 열면 처음 값), US1-6(셋 다 틀리면 문구 셋이 보이고 요청 없음, 입력값이 남음), US1-12와 FR-018(500과 네트워크 오류의 문구, 값이 남고 다시 저장됨), FR-018의 400(서버가 입력란 하나를 가리키면 그 입력란 아래에 그 입력란의 문구, pointer가 `#`이면 "저장하지 못했습니다. 다시 시도하세요."가 보이고 값이 남음), US1-13(응답 전 두 버튼 비활성, 두 번 눌러도 요청 하나), US1-14(201 뒤 조회 실패면 시트가 닫히고 "잠시 후 다시 시도해 주세요."가 보이며, 매물 목록으로 갔다가 매물 상세를 다시 열면 추가한 호가가 현재 호가와 이력에 보임. 다음 호가 추가가 성공하면 안내가 사라짐), FR-005(호가를 연달아 두 번 추가하고 첫 조회를 붙잡아 두면 그동안 앞에 읽은 값이 그대로 보이고, 둘째 조회 뒤에 첫 조회의 응답이 늦게 와도 둘째 조회의 값이 남음), FR-001(이력 줄의 날짜, 금액, 출처와 순서) (웹 화면, 새 파일, 사유: 매물 상세의 호가 이력과 비교를 검증하는 기존 파일이 없음)

**Checkpoint**: 매물 상세에서 호가를 추가하고 이력을 봅니다. quickstart 1~8, 15의 동작이 완성됩니다.

---

## Phase 4: User Story 2 - 현재 호가와 최근 실거래를 나란히 본다 (Priority: P1)

**Goal**: 매물 상세의 현재 호가 아래에 유효한 거래 다섯 건까지와 차이가 보입니다.

**Independent Test**: 같은 면적의 거래와 해제된 거래를 넣은 단지에서 비교 줄과 차이, 빈 안내를 확인합니다.

- [X] T022 [P] [US2] 서버 `src/test/java/estate/listing/AskingPriceTest.java`에 추가: US2-1(매물 조회의 `recentTrades`가 계약의 필드와 내림차순이고 매물의 다른 필드가 그대로 펼쳐져 있음), US2-4의 대표 사례(해제된 거래와 해제 전 행이 없음), US2-5(다른 면적과 다른 단지의 거래뿐이면 빈 배열), 전용면적을 수정하면 새 면적의 거래가 옴(Edge Cases), 매물 등록 응답에는 `recentTrades`가 없음. 응답 전체를 비교하는 004의 검사 둘도 이 필드에 맞춘다: `src/test/java/estate/listing/ListingUpdateTest.java`의 `readsListing`은 기대 값에 빈 `recentTrades`를 추가하고, `src/test/java/estate/listing/security/ListingBodySecurityTest.java`의 "조회 응답이 등록 응답과 같다"는 조회 응답에서 `recentTrades`를 뺀 나머지가 같다로 바꾼다(보안 경계 테스트이므로 이 수정은 구현과 다른 쪽이 한다) (HTTP, 기존 파일)
- [X] T023 [US2] `src/main/java/estate/screen/ListingScreenController.java`가 `@JsonUnwrapped`로 펼친 `ListingDetail`과 `recentTrades`(`TradeQueries.recentValid(complexId, exclusiveArea)`)를 담은 record를 반환하게 한다(research R1). `@Access` 권한 키 둘은 그대로다. T022와 004의 매물 테스트가 통과한다
- [X] T024 [US2] `web/src/pages/ListingDetailPage.tsx`의 "호가와 최근 실거래" 절에 비교를 추가한다(research R9의 문구): 소제목 "같은 단지, 같은 면적의 최근 실거래", 표 머리 "계약일", "층", "금액", "호가와 차이", 줄마다 `formatAmount(현재 호가 - 금액)`, 건수 2 이상이면 금액 뒤 " (N건)", "차이는 호가에서 실거래가를 뺀 값", "해제된 거래는 제외했습니다.", 비었으면 표와 차이 설명 대신 "같은 면적의 최근 실거래가 없습니다." 표의 모양은 `web/src/styles/app.css`에 둔다. 005가 추가한 지도 영역은 그대로 둔다
- [X] T025 [P] [US2] 화면 `web/tests/unit/asking-price.test.tsx`에 추가: US2-1(두 줄의 계약일, 층, 금액, 차이. 여는 것만으로 보임, SC-002), US2-3(차이 "-1,500"과 "0"), US2-5와 FR-011(빈 안내와 현재 호가, 이력이 보임), US2-6과 FR-005(호가 추가 뒤 모든 차이가 새 호가로 바뀜), US2-8("(2건)"), FR-009의 제외 안내, FR-010의 차이 설명 (웹 화면, 기존 파일)

**Checkpoint**: 매물 상세에서 현재 호가와 최근 실거래를 비교합니다. quickstart 9~11의 동작이 완성됩니다.

---

## Phase 5: User Story 3 - 단지 상세에서 실거래 추이를 본다 (Priority: P2)

**Goal**: 단지 상세에서 고른 면적의 추이가 그래프로 보입니다.

**Independent Test**: 유효한 거래 수만큼 점이 보이는지, 면적을 바꾸면 이전 면적의 늦은 응답이 보이지 않는지, 추이만 실패해도 나머지가 동작하는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T026 [US3] B3(추이 몫)를 `src/test/java/estate/listing/security/ResponseOrderSecurityTest.java`에 추가(FR-015, US3-9): 추이 요청이 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`, 없는 단지와 숫자가 아닌 번호와 범위를 넘는 번호 404가 틀린 `area`보다 먼저. 있는 단지에서 `area`가 없거나 틀린 형식(대표 하나)이면 400이고 pointer가 `area`이며 보낸 값이 응답에 없다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T027 [P] [US3] B7을 `web/tests/unit/complex-detail-security.test.tsx`에 추가(FR-013, FR-017, US3-3): 대상 표에 추이(`GET /api/v1/complexes/{번호}/trade-trend`)를 넣어 401, 403 `NO_HOUSEHOLD`, 화면을 떠난 뒤와 로그아웃 뒤 온 응답을 같은 검사로 본다. 면적 가의 추이를 붙잡고 나를 고른 뒤 가의 성공과 실패가 늦게 와도 나의 추이만 보인다. 요청 수를 세는 기존 검사가 추이 요청 때문에 달라지면 흉내 응답에서 추이를 정해 해결하고 검사 기준은 바꾸지 않는다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T028 [US3] `src/main/java/estate/screen/ComplexScreenController.java`에 `GET /api/v1/complexes/{complexId}/trade-trend`(`@Access(COMPLEX_READ)`, `@RequestParam(required = false) String area`, 단지 확인 404 뒤 `TradeQueries.trend`)를 추가한다. T026이 통과한다
- [X] T029 [US3] B8(FR-015): `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_006`을 삭제하고 핸들러 없는 계약 연산이 비었는지 보는 원래 검사로 되돌린다. 006 계약의 두 연산이 모두 권한 키 대조에 들어가고, 검사는 T003 전과 같다. 구현과 다른 쪽이 수정 (HTTP, 기존 파일)
- [X] T030 [US3] 추이 컴포넌트 `web/src/pages/TradeTrend.tsx`와 `web/src/styles/app.css`의 `.trend`(`aspect-ratio: 2 / 1`)를 만든다(research R4): 인라인 SVG, `items` 하나에 `<circle>` 하나, 가로는 `from`의 달부터 `to`의 달까지, 세로는 가장 낮은 금액부터 가장 높은 금액까지(같으면 가운데), 축 글자 넷(금액이 같으면 셋), `role="img"`와 대체 글 "84.97m2 실거래 추이. 거래 N건, 가장 낮은 금액 X, 가장 높은 금액 Y"(N은 `sameKeyCount`의 합). 비었으면 "추이에 표시할 거래가 없습니다.", 실패면 "잠시 후 다시 시도해 주세요.", 응답 전이면 빈 상자. 상자 아래에 "가로축 계약월, 세로축 거래 금액"과 "해제된 거래는 제외했습니다."를 상태와 관계없이 보인다. `style` 속성을 사용하지 않는다(CSP)
- [X] T031 [US3] `web/src/pages/ComplexDetailPage.tsx`에 "실거래 추이" 절을 "최근 실거래" 위에 두고 면적 선택을 그 절로 옮긴다(research R6): `selectArea`가 추이도 함께 요청하고 `tradeSeq`로 앞 면적의 늦은 응답을 버리며, 면적을 고르는 즉시 추이를 비운다. 추이의 실패는 추이 자리에만 보인다. 전용면적 구분이 없으면 추이 절을 두지 않는다. T027과 `web/tests/unit/complex-detail.test.tsx`의 기존 검사가 통과한다

### 시나리오 테스트

- [X] T032 [P] [US3] 서버 `src/test/java/estate/screen/ComplexDetailTest.java`에 추가: US3-1(표준 묶음의 84.97 추이가 계약의 필드와 오름차순이고 `from`, `to`가 있음), US3-4의 대표 사례 하나(해제된 거래와 그 해제 전 행이 없고, 같은 면적의 실거래 목록에는 해제된 거래가 있음. 5년 초과와 건수 0은 T004가 검증), US3-8(관심 단지가 아니어도 같은 응답) (HTTP, 기존 파일)
- [X] T033 [P] [US3] 화면 `web/tests/unit/complex-detail.test.tsx`에 추가: US3-1, FR-012, SC-006(점의 수가 `items`의 수, 축 글자, 그래프 아래 "가로축 계약월, 세로축 거래 금액", 대체 글의 건수 합), 점의 자리(처음 달과 마지막 달, 가장 낮은 금액과 가장 높은 금액의 점이 research R4의 그리는 영역 끝), US3-2(면적을 바꾸면 응답 전에 앞 그래프가 없고 두 요청의 `area`가 새 면적), US3-5와 FR-014(빈 안내), US3-6(하나뿐이거나 금액이 모두 같으면 점이 가운데 높이에 있고 금액 글자가 하나), US3-7과 FR-014(추이만 500이면 추이 자리에 안내가 보이고, 관심 단지에서는 최근 실거래 목록과 매물 목록이 보이고 빼기가 되며, 관심 단지가 아닌 단지에서는 최근 실거래 목록이 보이고 임장 후보로 추가가 됨. 안내가 보인 뒤 다른 면적을 고르면 안내가 사라짐), US3-8(관심 단지가 아닌 단지에도 추이가 보임), 전용면적 구분이 없으면 추이 절과 축 설명 문구와 요청이 없음(FR-012), FR-009의 제외 안내 (웹 화면, 기존 파일)

**Checkpoint**: 세 스토리가 모두 동작합니다. `PENDING_006`이 없어지고 전체 서버 테스트가 통과합니다. quickstart 12~14의 동작이 완성됩니다.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면 확인

- [X] T034 e2e 시드 `web/scripts/e2e.sh`에 가짜 단지의 전용면적 114.50 거래를 추가한다(research R8): 계약일이 늦은 순으로 유효한 거래 150,000, 145,000, 140,000과, 그보다 늦은 계약일의 160,000 해제된 거래와 그 해제 전 행. 84.97의 45건은 바꾸지 않는다. `web/tests/e2e/support.ts`에 이 면적과 금액을 상수로 둔다. 기존 e2e가 그대로 통과한다 (전체 흐름, 기존 파일)
- [X] T035 Playwright `web/tests/e2e/asking-price.spec.ts`(FR-012, FR-013, FR-019, SC-002, SC-003, SC-006, SC-007): 단지 상세에서 84.97의 점 45개를 보고 114.50으로 바꿔 점 3개와 가장 높은 금액 150,000을 보며, 추이 자리의 높이가 그래프, 거래 없음 안내, 실패 안내, 응답 전 비어 있음에서 같다(시드를 늘리지 않고 추이 응답을 가로채 빈 `items`, 500, 붙잡아 둔 응답으로 만든다). 114.50의 매물을 호가 148,000으로 등록해 비교 세 줄의 차이 -2,000, 3,000, 8,000을 보고, 호가 155,000을 추가해 이력 두 줄과 차이 5,000, 10,000, 15,000을 본다. 단지 상세, 매물 상세, 호가 추가 시트가 360px에서 `expectMobileLayout`을 통과한다. CSP 위반이 콘솔에 없다 (전체 흐름, 새 파일, 사유: 호가 추가와 추이 흐름을 검증하는 기존 e2e 파일이 없음)
- [X] T036 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다
- [X] T037 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 006이 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 보안 경계 테스트(B1~B8)는 삭제와 병합 대상이 아니다. 대상은 `src/test/java/estate/trade/query/`, `src/test/java/estate/listing/`, `src/test/java/estate/screen/`, `web/tests/unit/` (서비스와 HTTP와 웹 화면, 기존 파일)
- [X] T038 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III) (결과: 커밋마다 공개 저장소 점검을 실행했고, 브랜치가 바꾼 파일 48개에서 리뷰 전 검사의 비공개 참조와 공개 점검이 0건)
- [X] T039 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T040의 리뷰어에게 전달한다 (결과: 2026-12-25에 통과)
- [X] T040 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 저장한 호가를 수정하거나 하나만 삭제하는 경로가 없고 새 마이그레이션이 없는지 함께 본다(FR-004). 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다 (결과: 리뷰어 둘 모두 승인, 반영이 필요한 지적 없음. 작은 지적 둘을 반영: 다시 저장하면 저장 실패 문구가 사라지는지 보는 단언, 호가 문구 주석의 기능 번호. 기록으로 남긴 것: 매물 상세에서 호가 저장 뒤의 조회가 진행 중일 때 상태를 바꾸고 그 조회가 실패하면, 뒤의 조회가 성공해도 "잠시 후 다시 시도해 주세요."가 최신 값과 함께 남는다. 값은 맞고 다음 동작이나 다시 열기로 사라진다. 004의 상태 변경에서도 생기는 순서라 이 기능에서 고치지 않았다)
- [X] T041 `specs/006-asking-price-compare/quickstart.md`의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~4를 확인한다 (결과: 2026-12-25에 네 단계 모두 기대대로. 360x740 화면에서 추이 자리, 비교 표, 호가 추가 시트가 가로로 넘치지 않음)
- [ ] T042 사용자가 실제 구글 두 계정으로 `specs/006-asking-price-compare/quickstart.md` "화면에서 확인하기" 1~15를 확인한다(사용자 작업). 결과를 기록한다. 사용자가 자리에 없으면 넘김으로 적고 1단계 출시(`main` 머지) 전에 확인한다 (넘김: 저장소 소유자가 머지 뒤에 확인)
- [ ] T043 T040~T042에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 006 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T043 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T043의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 이 검사는 결과 파일과 머지 커밋으로 남으므로 작업 줄로 두지 않습니다(완료 표시를 하려면 검사 뒤에 커밋해야 해 통과 기록이 마지막 커밋과 어긋납니다).

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003"]
  setup --> found["Foundational T004~T008"]
  found --> us1["US1 T009~T021"]
  us1 --> us2["US2 T022~T025"]
  us2 --> us3["US3 T026~T033"]
  us3 --> polish["Polish T034~T043"]
```

- 테스트를 먼저 작성하는 작업(T004, T009~T014, T022, T026, T027)은 구현이 생길 때까지 컴파일되지 않거나 실패합니다. T004는 T005의 메서드 이름과 시그니처를 먼저 정해 두고 작성합니다.
- T009가 `ListingWrite`에 값을 추가하면 T010의 파일도 성공 기대가 바뀔 때까지 실패하므로 T009와 T010을 이어서 합니다.
- US2는 US1이 만든 "호가와 최근 실거래" 절과 테스트 파일 둘에 추가하므로 US1 뒤입니다. US3은 코드로는 US1, US2에 기대지 않지만 `ResponseOrderSecurityTest`와 `AccessAnnotationSecurityTest`를 US1과 함께 수정하므로 차례로 합니다.
- T034는 T035보다 먼저이고, T037(테스트 정리) 뒤나 T040~T042에서 코드나 테스트가 바뀌면 T043 전에 T036(전체 테스트와 e2e)를 다시 실행합니다.
- Polish의 끝은 T039(리뷰 전 검사), T040(최종 리뷰와 반영), T041~T042(화면 확인), T043(백로그 완료 커밋), 그 커밋에서 `scripts/verify/pre-review --branch` 통과(머지 조건), 머지 순서입니다.

## Parallel Example

```text
# Foundational에서 함께
T004와 T005 유효한 거래(차례로)   T006 호가 입력란 옮기기   T007 웹 API 형식   T008 흉내 응답

# US1 보안 경계 테스트를 구현과 다른 쪽이 작성
T009~T013 서버(ListingWrite를 함께 사용하므로 차례로)   T014 화면

# US3 구현이 끝난 뒤 함께
T032 서버 시나리오   T033 화면 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다.
3. US1을 마치면 호가를 이력으로 쌓을 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3을 차례로 마칩니다. US3 끝에서 `PENDING_006`이 없어졌는지 확인합니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
