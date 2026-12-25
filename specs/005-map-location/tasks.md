# Tasks: 005 지도와 위치

**Input**: `specs/005-map-location/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `005/FR-003: ...`, 시나리오는 `005/US1-1: ...`). 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/`의 공유 파일에 두고 복사하지 않습니다.
- 경계값은 가장 낮은 계층에서 한 번 검증하고, 상위 계층은 대표 사례 하나만 둡니다.
- "보안 경계" 묶음(research R9의 B1~B6)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, 0015, API 공통 규칙, 핵심 흐름)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다. 계약 예시는 그 경우 하나의 값이고 같은 필드의 모든 경우 기대값으로 일반화하지 않습니다.
- 가짜 주소와 가짜 키만 사용합니다("예시동 123-4", "예시로 12", "가상시 가상구").
- 테스트 설정의 하루 상한은 3이고 횟수를 테스트 사이에 비우지 않습니다. 서버 테스트는 테스트마다 새 사용자를 만들고, 한 사용자의 위치 요청(상한에 세는 것)을 세 번 이하로 둡니다. 네 번째 요청은 상한 자체를 확인하는 테스트(T032, T034)만 보냅니다. 한 사용자의 위치 요청이 세 번을 넘게 되는 테스트는 사례마다 새 사용자로 나누고, 사례마다 가짜 지오코더가 받은 요청 수를 확인합니다. 상한을 채우는 테스트는 `MutableClock.freezeToday()`로 시각을 멈춰 한국 시간 0시에 걸치지 않게 합니다(research R9).

구현 단계(Setup, Foundational, US1, US2, US3)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1, US2, US3)입니다. 005는 나누지 않습니다. 이 기능은 데이터베이스 상태를 바꾸지 않아 행 잠금 순서 테스트가 없고, 대신 상한의 동시 요청 테스트와 변이 확인(T031, T033)을 둡니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US3)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 열여섯 행을 모두 수정하고, 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤(머지 훅은 `docs/*` 브랜치도 통과 기록을 확인함), 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. 대상: `docs/adr/0015-geocoder.md`(도입, 선택지 표, 결정, 결과, 상태 절), `docs/architecture/flows.md`("지도를 그릴 때" 절, "단지와 매물 등록이 실패하면" 표, "정하지 않은 것" 표), `docs/architecture/c4-component.md`(지오코더 어댑터 행), `docs/architecture/c4-container.md`, `docs/architecture/api-conventions.md`("응답에 담는 개인정보" 표), `docs/architecture/c4-context.md`(지도 API 행), `docs/prd.md`(지도 API), `docs/design/wireframes.md`와 `docs/design/wireframes/listing-form.wireloom`, `listing-detail.wireloom`, `listing-detail-add-price.wireloom`과 각 `.svg`(`npm run render`로 다시 만듦), `docs/improvement-candidates.md`(S6). 004가 `develop/v1`에 머지된 뒤에 한다
- [X] T002 `specs/005-map-location/checklists/requirements.md`의 미완료 항목이 없는지 확인한다(CLAUDE.md 구현 절)

---

## Phase 1: Setup

**Purpose**: 설정과 계약 대조 테스트의 임시 목록

- [X] T003 [P] 설정 record `src/main/java/estate/listing/geocoder/GeocoderProperties.java`(`@ConfigurationProperties("estate.geocoder")`, 필드 `baseUrl`, `key`, `mapKey`, `domain`, `dailyLimitPerUser`, `connectTimeout`, `readTimeout`)와 `src/main/resources/application.yml`의 `estate.geocoder` 절을 만든다(research R2의 표 그대로): `base-url` `https://api.vworld.kr/req/address`(비어 있지 않음), `key` `${VWORLD_GEOCODER_KEY:}`, `map-key` `${VWORLD_MAP_KEY:}`(둘 다 비어도 시작), `domain` `${VWORLD_DOMAIN:}`(인증키를 발급할 때 등록한 서비스 주소. 비어도 시작하고 비면 null로 둠), `daily-limit-per-user` `${ESTATE_GEOCODER_DAILY_LIMIT:100}`(1 이상), `connect-timeout` 2초, `read-timeout` 3초(양수). 생성자에서 검사하고 예외 메시지에 키 값을 넣지 않으며, `toString`은 키 둘을 `***`로 가린다. 키 둘이 모두 있는지 알려 주는 메서드를 둔다. `.env.example`에 `VWORLD_GEOCODER_KEY`, `VWORLD_MAP_KEY`, `VWORLD_DOMAIN`(셋 다 빈 값)과 `ESTATE_GEOCODER_DAILY_LIMIT=100`을 설명 한 줄씩과 함께 추가한다
- [X] T004 [P] 계약 대조 테스트 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 연산의 임시 목록 `PENDING_005`(`get /api/v1/household/listings/{listingId}/location`, `post /api/v1/household/listings/location`)를 두고, 핸들러 없는 계약 연산이 이 목록과 정확히 같음을 확인하게 한다. T017과 T027이 연산을 하나씩 빼고, 두 연산이 모두 생긴 T027에서 목록과 함께 원래 검사(`isEmpty`)로 되돌린다. 두 경로의 권한 키를 계약과 대조하는 보안 경계 테스트이므로 구현과 다른 쪽이 작성한다 (HTTP, 기존 파일)

---

## Phase 2: Foundational

**Purpose**: 두 화면이 함께 사용하는 지오코더 호출과 테스트 지원. 이 단계가 끝나야 사용자 스토리를 시작합니다.

- [X] T005 가짜 지오코더 `src/test/java/estate/support/FakeGeocoderServer.java`(research R9): JDK `HttpServer` 정적 서버 하나. 주소와 `type`(`PARCEL`, `ROAD`)마다 응답(본문, HTTP 상태, 연결 끊기, 지연)을 정하고, 정하지 않은 조합은 `NOT_FOUND`. 받은 요청의 디코딩한 질의 값과 받은 그대로의 질의 문자열을 받은 순서로 기록하며 `reset()`으로 비운다. `OK`, `NOT_FOUND`, `ERROR`(코드와 문장) 본문을 만드는 메서드를 둔다. `src/test/java/estate/support/TestSupportConfiguration.java`에서 `estate.geocoder.base-url`을 이 서버로, 키 둘을 서로 다른 가짜 값으로, `domain`을 가짜 서비스 주소(`https://example.com`)로, `daily-limit-per-user`를 3으로, `read-timeout`을 1초로 채우고, `src/test/java/estate/support/LoginIntegrationTest.java`의 `Reset`에서 `reset()`을 호출한다. 상한 횟수는 비우지 않는다 (HTTP, 새 파일, 사유: 지오코더의 가짜 서버가 없고, `FakeTradeApiServer`는 질의 값과 응답 형식이 실거래 API 전용임) (T039 뒤: 받은 그대로의 질의 문자열은 쓰는 테스트가 없어 기록하지 않고, 디코딩한 질의 값만 기록한다)
- [X] T006 지오코더 어댑터 테스트 `src/test/java/estate/listing/geocoder/GeocoderClientTest.java`(research R2, R4, FR-004, FR-010): 요청의 `service=address`, `version=2.0`, `request=GetCoord`, `type`, `format=json`, `crs=EPSG:4326`, `refine=true`, `simple=false`와 한글, 공백, `&`, `+`, `%`가 든 주소와 키가 디코딩하면 원문과 같음. 등록한 서비스 주소가 있으면 `domain`이 그 값이고 비면 `domain`을 보내지 않음(지번과 도로명 호출 둘 다). 지번 `OK`면 1회 호출하고 경도와 위도가 뒤바뀌지 않음(`point.x`가 경도), 좌표가 숫자와 숫자 문자열 둘 다 됨, 지번 `NOT_FOUND`면 도로명으로 한 번 더, 둘 다 `NOT_FOUND`면 못 찾음, `OVER_REQUEST_LIMIT`는 한도 초과이고 도로명을 시도하지 않음, 다른 `ERROR`와 HTTP 500과 연결 끊김과 시간 초과와 JSON 아님과 `response` 없음과 좌표 없음과 범위 밖 좌표는 오류이고 도로명을 시도하지 않음, `refined.text`가 없거나 비면 찾은 주소 null. 설정의 경계(상한 0과 1, 시간 0, 빈 `base-url`, 빈 키 둘, 빈 `domain`은 null)와 `toString`에 키가 없음 (단위, 새 파일, 사유: 지오코더 어댑터를 검증하는 기존 파일이 없음)
- [X] T007 지오코더 어댑터 `src/main/java/estate/listing/geocoder/GeocoderClient.java`와 결과 형식 `src/main/java/estate/listing/geocoder/GeocodeResult.java`를 만든다(research R4의 두 표). `TradeApiClient`처럼 JDK `HttpClient`(연결 시간), `JdkClientHttpRequestFactory`(읽기 시간), `RestClient`, 템플릿 변수로 엄격 인코딩한 `URI` 객체를 사용한다. `domain`은 값이 있을 때만 붙인다. 재시도하지 않는다. 예외는 모두 오류 결과로 바꾸고 원인 예외를 넘기지 않는다. 로그는 WARN 한 줄에 이유의 종류만 남긴다: HTTP 상태 코드, 원인 예외의 클래스 이름, 안내 페이지의 아홉 오류 코드(그 밖의 값이면 "알 수 없는 코드"). `error.text`는 읽지 않는다(research R7). T006이 통과한다
- [X] T008 [P] B5: CSP 기대값을 바꾼다 `src/test/java/estate/common/web/SecurityHeadersTest.java`(research R6): `img-src 'self' data: https://api.vworld.kr`이고 다른 지시문은 그대로임. 이름에 `005/FR-001`을 추가한다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T009 `src/main/java/estate/common/web/SecurityHeadersConfig.java`의 CSP에서 `img-src 'self' data:`를 `img-src 'self' data: https://api.vworld.kr`로 바꾼다. T008이 통과한다
- [X] T010 [P] 위치 요청 호출과 형식을 `web/src/api/client.ts`에 추가한다(contracts/openapi.yaml): 응답 형식 `MapLocation`(`result`는 `'FOUND' | 'NOT_FOUND' | 'LIMIT_EXCEEDED' | 'UNAVAILABLE'`, `lat`, `lng`, `matchedAddress`, `mapKey`, `mapDomain`은 null 가능), `getListingLocation(listingId)`(GET), `locateAddress(address)`(POST, 본문 `{ address }`)
- [X] T011 [P] `web/tests/unit/api-mock.ts`의 `mockApi`가 `GET /api/v1/household/listings/{번호}/location`과 `POST /api/v1/household/listings/location`에 기본 응답(200 `UNAVAILABLE`, 나머지 필드 null)을 주게 한다. handler가 응답을 주면 그것을 사용한다. 004의 매물 화면 테스트가 위치 요청을 흉내 내지 않아도 통과하게 하려는 것이다. `web/tests/unit/listing-edit.test.tsx`의 "GET이 아닌 요청이 한 번"을 세는 검사(515행 부근)는 수정 화면이 이제 위치 요청(POST)도 보내므로 `/api/v1/household/listings/location`을 빼고 세게 바꾼다. 검사하는 동작(저장이나 삭제 요청이 한 번)은 바꾸지 않는다 (웹 화면, 기존 파일)

**Checkpoint**: 지오코더를 가짜 서버로 호출하고 결과를 나눌 수 있습니다. `PENDING_005`에는 두 연산이 있습니다.

---

## Phase 3: User Story 1 - 매물 상세에서 매물 위치를 지도로 본다 (Priority: P1)

**Goal**: 매물 상세의 주소 아래에 지도, 출처, 찾은 주소가 보입니다.

**Independent Test**: 가짜 주소의 매물에서 지도와 못 찾음 안내가 보이는지, 다른 가구의 매물 위치 요청이 404이고 지오코더를 호출하지 않는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T012 [US1] B1과 B2(저장된 매물 몫) `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`(FR-011, FR-012, SC-004, US1-7~US1-9): 다른 가구의 매물, 없는 번호, 숫자가 아닌 값, `long` 범위를 넘는 값의 위치 요청이 계약 예시와 같은 404 본문. 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`가 404보다 먼저. 관심 단지에서 뺀 단지의 매물은 409 `COMPLEX_NOT_INTEREST`이고 다른 가구 사람에게는 404. 모든 경우에 가짜 지오코더가 받은 요청 0회. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 새 파일, 사유: 위치 경로의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠)
- [X] T013 [US1] B4(저장된 매물 몫)를 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`에 추가(FR-013, SC-005, US3-9): `OutputCaptureExtension`으로 성공, 못 찾음, `ERROR`(가짜 주소를 그대로 반환하는 `error.text`), HTTP 500(본문에 가짜 주소와 키), 연결 끊김, 시간 초과, JSON 아닌 본문, 안내 페이지의 아홉 값이 아닌 오류 코드(코드 자리에 가짜 주소가 든 `ERROR`)의 요청에서 로그와 응답을 본다. 여덟 사례와 DEBUG로 바꾼 사례마다 새 사용자와 매물로 나눠 상한 3에 걸리지 않게 하고, 사례마다 가짜 지오코더가 요청을 받았는지 확인한다. 로그에 가짜 주소 원문과 퍼센트 인코딩한 모양, 찾은 주소, 키 둘, 지오코더 요청 주소가 없다. 아홉 값이 아닌 오류 코드는 로그에 그 값 대신 "알 수 없는 코드"로 남는다(research R7). 응답에 지오코더 키가 없고, 지도 표시 키와 찾은 주소, 등록한 서비스 주소는 `FOUND`에만 있다. 응답 record `MapLocation`의 `toString`에는 `result`만 보이고 좌표, 찾은 주소, 지도 표시 키, 등록한 서비스 주소가 없다. `estate`와 `org.springframework.web.client` 로거를 DEBUG로 바꾼 경우도 본다(`TradeApiClientTest`처럼 `LoggingSystem`으로 바꾸고 되돌림). 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T014 [P] [US1] B6(매물 상세 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-014, US1-9): 위치 요청의 401은 같은 로그인 세션이면 로그인 화면, 403 `NO_HOUSEHOLD`는 가구 없음 화면(목록 다시 읽기 신호), 화면을 떠난 뒤 온 위치 응답은 화면을 바꾸지 않음, 위치 요청의 404와 409는 화면을 옮기지 않고 지도 자리에 호출 오류 안내. 붙잡은 요청은 나간 것을 먼저 기다린다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T015 [US1] 위치 서비스 `src/main/java/estate/listing/application/ListingLocationService.java`를 만든다(research R3, R5): 응답 record `MapLocation(result, lat, lng, matchedAddress, mapKey, mapDomain)`(`FOUND`가 아니면 나머지 필드 모두 null, `toString`은 `result`만 보임), 저장된 매물의 위치(`ListingService.find(householdId, listingId)`의 주소). `mapDomain`은 설정의 `domain`이다(없으면 null). 키 둘 가운데 하나라도 비면 호출하지 않고 `UNAVAILABLE`. 어댑터 결과를 `result` 값으로 바꾼다. 트랜잭션을 열지 않는다(지오코더 호출 동안 데이터베이스 연결을 사용하지 않음)
- [X] T016 [US1] 컨트롤러 `src/main/java/estate/listing/web/ListingLocationController.java`에 `GET /api/v1/household/listings/{listingId}/location`(`@Access(HOUSEHOLD_READ)`, 번호는 `PathIds.parse`, 사용자와 가구는 `HouseholdMembership`)을 만든다. T012, T013이 통과한다
- [X] T017 [US1] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 `PENDING_005`에서 `get .../location`을 뺀다 (HTTP, 기존 파일)
- [X] T018 [US1] 지도 컴포넌트 `web/src/pages/LocationMap.tsx`와 `web/src/styles/app.css`의 `.map`을 만든다(research R1, R8): 받은 주소가 null이면 비우고, 주소가 바뀔 때마다 앞 결과를 비우고 null이 아니면 한 번 요청하며 앞 주소의 늦은 응답은 버린다(null로 바뀐 뒤 온 응답도 버림). 그림 칸(폭 100%, 2:1)과 글 칸(글 세 줄 높이, 넘치면 칸 안에서 스크롤)을 늘 그려, 지도, 안내, 비어 있음의 높이가 같게 한다(FR-016). 안내는 그림 칸에, 출처와 찾은 주소는 글 칸에 넣는다. `FOUND`면 이미지(`https://api.vworld.kr/req/image`, research R1 표의 값, 경도 먼저, `mapDomain`이 있으면 `domain`으로 붙임, 대체 글 "매물 위치 지도")와 "출처: 브이월드", `matchedAddress`가 있으면 "찾은 주소: {matchedAddress}". `NOT_FOUND`면 "주소의 위치를 찾지 못했습니다. 주소를 확인하세요.", `LIMIT_EXCEEDED`면 "오늘은 지도를 더 볼 수 없습니다. 내일 다시 확인하세요.", `UNAVAILABLE`과 이미지의 `error` 이벤트와 401과 403 `NO_HOUSEHOLD`가 아닌 요청 실패는 "지도를 불러오지 못했습니다. 잠시 후 다시 시도하세요."이고 이때 출처와 찾은 주소를 보이지 않는다. 401과 403 `NO_HOUSEHOLD`는 `useListingErrors`의 `onError`에 맡긴다
- [X] T019 [US1] `web/src/pages/ListingDetailPage.tsx`의 주소 아래에 `LocationMap`을 둔다(주소는 `listing.address`, 요청은 `getListingLocation`). 상태를 바꾼 뒤 매물을 다시 읽어도 지금 지도에 사용된 주소와 같으면 다시 요청하지 않는다(spec US1-5). T014가 통과한다

### 시나리오 테스트

- [X] T020 [P] [US1] 서버 `src/test/java/estate/listing/ListingLocationTest.java`: US1-1(저장된 주소의 좌표, 찾은 주소, 지도 표시 키, 등록한 서비스 주소), US1-2(도로명 주소는 지번 다음 도로명으로 찾음), US1-3(못 찾음은 200 `NOT_FOUND`이고 나머지 필드 null), US1-6(같은 매물을 두 번 요청하면 가짜 지오코더도 두 번 호출되고, 앞뒤로 `ListingWrite.rows`가 같음. FR-007, SC-005) (HTTP, 새 파일, 사유: 위치 경로의 시나리오를 검증하는 기존 파일이 없음)
- [X] T021 [P] [US1] 화면 `web/tests/unit/location-map.test.tsx`: US1-1(이미지 주소의 `center`, `marker`, `zoom`, `size`, `key`, `domain`(`mapDomain`이 null이면 없음), 대체 글, 출처, 찾은 주소. SC-001), FR-003(찾은 주소가 null이면 그 줄 없음), US1-3, FR-005(못 찾음 안내가 보이고 상태 바꾸기와 수정 모드로 들어가기가 됨), US1-4(위치 응답 전에 매물 값이 보이고 상태를 바꿀 수 있음), US1-5(상태를 바꿔도 위치 요청이 한 번, 다시 읽은 매물의 주소가 다르면 한 번 더), US1-6(지도가 보인 뒤 `localStorage`와 `sessionStorage`에 좌표와 찾은 주소가 없음. FR-007, SC-005) (웹 화면, 새 파일, 사유: 두 화면이 함께 사용하는 지도를 검증하는 기존 파일이 없음)

**Checkpoint**: 매물 상세에서 지도가 보입니다. T020과 T021의 통과로 확인합니다(quickstart의 가짜 로그인 확인은 T036의 가짜 지오코더가 생긴 뒤에 합니다).

---

## Phase 4: User Story 2 - 매물을 등록하거나 수정하면서 입력한 주소의 위치를 확인한다 (Priority: P1)

**Goal**: 매물 등록 화면과 수정 모드의 주소 입력란 아래에 입력한 주소의 지도가 보이고, 저장은 지도와 관계없이 됩니다.

**Independent Test**: 화면을 열 때와 입력란을 벗어날 때만 위치를 요청하는지, 못 찾는 주소와 응답이 오지 않은 상태에서도 저장되는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T022 [US2] B2(입력한 주소 몫)를 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`에 추가(FR-011, US2-8, US2-9): 틀린 본문이어도 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`, Origin이 다르면 403 `ORIGIN_REJECTED`, 그다음 400. 계약 `LocateAddress`의 `type: string`, `required: [address]`, `additionalProperties: false`, `minLength: 1`, `maxLength: 100`대로 빈 글자, 공백만, 101자, 숫자, null, 배열, `address` 없음은 400 `#/address`이고 "주소는 1자 이상 100자 이하로 입력해 주세요.", 알 수 없는 필드와 깨진 JSON과 빈 본문은 400 `#`. 1자, 100자, 앞뒤 공백이 붙은 100자는 200(한 사용자로 세 번이라 상한 3 안). 400까지의 모든 경우에 가짜 지오코더가 받은 요청 0회. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T023 [US2] B4(입력한 주소 몫)를 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`에 추가(FR-013, SC-005): 성공, 400(가짜 주소가 든 본문), `ERROR` 요청을 T013과 같은 기준으로 본다(상한에 세는 것은 둘이라 한 사용자로 됨). 로그에 가짜 주소 원문과 퍼센트 인코딩한 모양, 찾은 주소, 키 둘이 없다. 400 응답에 가짜 주소 원문과 키 둘이 없다. 모든 응답에 지오코더 키가 없고, 지도 표시 키와 찾은 주소, 등록한 서비스 주소는 `FOUND`에만 있다. T013의 검사 메서드를 함께 사용한다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T024 [P] [US2] B6(등록 화면 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-014, US2-6, US2-9): 주소 가의 응답을 붙잡고 나를 입력하는 동안(벗어나기 전) 가의 응답이 와도 지도와 안내가 보이지 않음, 나로 바꿔 벗어난 뒤 가의 응답이 늦게 와도 나의 지도가 남음, 위치 요청의 401은 로그인 화면, 저장 뒤 화면을 떠난 다음 온 위치 응답은 매물 상세를 바꾸지 않음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T025 [US2] `src/main/java/estate/listing/application/ListingBodies.java`에 입력한 주소 본문 해석 메서드 `location(String body)`를 추가한다(필드는 `address` 하나, 기존 `object`와 `text(node, "address", 1, 100)`를 그대로 사용, research R3)
- [X] T026 [US2] `src/main/java/estate/listing/application/ListingLocationService.java`에 입력한 주소의 위치 메서드를, `src/main/java/estate/listing/web/ListingLocationController.java`에 `POST /api/v1/household/listings/location`(`@Access(LISTING_WRITE)`, 본문은 `@RequestBody(required = false) String`, 응답 200)을 추가한다. T022, T023이 통과한다
- [X] T027 [US2] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_005`를 삭제하고 핸들러 없는 계약 연산이 비었는지 보는 원래 검사로 되돌린다. 005 계약의 두 연산이 `x-permission` 대조에 들어간다. 검사가 T004 전과 같은지 구현과 다른 쪽이 확인한다 (HTTP, 기존 파일)
- [X] T028 [US2] `web/src/pages/ListingFormPage.tsx`의 주소 입력란 아래에 `LocationMap`을 둔다(research R8, 요청은 `locateAddress`): 지금 지도에 사용된 주소를 상태로 두고, 화면이 입력란을 채울 때(등록, 수정 모드, 다시 불러오기)와 주소 입력란의 `onBlur`에서 앞뒤 공백을 뺀 값이 1~100자(코드 포인트)이면 그 값, 아니면 null로 바꾼다. 주소 입력란의 `onChange`에서는 곧바로 null로 바꿔 지도와 안내를 비운다(요청은 보내지 않음). 저장 버튼의 비활성 조건과 저장 흐름은 바꾸지 않는다. T024와 004의 `listing-form.test.tsx`, `listing-edit.test.tsx`가 통과한다

### 시나리오 테스트

- [X] T029 [P] [US2] 서버 `src/test/java/estate/listing/ListingLocationTest.java`에 추가: US2-1(입력한 주소의 좌표와 찾은 주소. 앞뒤 공백을 뺀 값이 지오코더에 전달됨), US2-4(못 찾는 주소는 200 `NOT_FOUND`이고 같은 주소의 매물 등록은 201) (HTTP, 기존 파일)
- [X] T030 [P] [US2] 화면 `web/tests/unit/location-map.test.tsx`에 추가(FR-002, FR-016, SC-002): US2-1(등록 화면을 열면 단지 주소로 한 번 요청), US2-2(첫 글자를 바꾸면 벗어나기 전에 앞 지도와 안내가 없고 요청도 없음, 벗어나면 요청이 한 번, 값을 바꾸지 않고 벗어나면 요청 없이 지도가 남음, 가에서 나로 바꿔 벗어난 뒤 가로 되돌려 벗어나면 가를 다시 요청함, 가에서 글자를 바꿨다가 입력란을 벗어나지 않고 가로 되돌린 뒤 벗어나면 가를 한 번 다시 요청해 지도가 보임), US2-3(빈 주소와 101자는 요청 없이 지도 자리가 비고, 저장을 누르면 004의 주소 안내), US2-4(못 찾음 안내가 보여도 등록과 수정이 저장되어 매물 상세가 열림), US2-5(위치 응답을 붙잡은 채 등록과 수정이 저장됨), US2-10과 FR-016(주소를 바꾸고 벗어나면서 저장을 눌러도 저장 요청이 한 번 나감, 그림 칸과 글 칸이 비어 있음, 안내, 지도에서 모두 있음), US2-7(수정 모드는 저장된 주소로 한 번 요청하고, 동시 수정 충돌 뒤 다시 불러오면 새 주소로 요청). 버튼이 실제로 움직이지 않는 것은 jsdom에 배치가 없어 T037이 확인한다 (웹 화면, 기존 파일)

**Checkpoint**: 등록 화면, 수정 모드, 매물 상세에서 지도를 보고 저장할 수 있습니다. `PENDING_005`가 없어지고 전체 서버 테스트가 통과합니다. quickstart "키가 있을 때" 1~9의 동작이 완성됩니다.

---

## Phase 5: User Story 3 - 하루 상한과 지도 서비스 오류에도 매물을 계속 관리한다 (Priority: P2)

**Goal**: 사용자마다 하루 상한을 두고, 상한과 오류를 지도 자리의 안내로만 알립니다.

**Independent Test**: 상한을 채운 사용자의 다음 요청이 지오코더를 호출하지 않는지, 다른 사용자는 영향이 없는지, 다음 날 다시 되는지, 오류에도 저장이 되는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T031 [US3] B3(세는 규칙) `src/test/java/estate/listing/application/LocationLimiterTest.java`(FR-008, SC-003, US3-1~US3-4): 상한 3에서 세 번 참, 네 번째 거짓, 다른 사용자는 참. 스레드 여러 개가 동시에 시작해 상한의 몇 배를 요청하면 참이 정확히 상한만큼(여러 번 반복). 한국 시간 23:59:59에 상한을 채우면 거짓이고 00:00:00에 다시 참(UTC 날짜가 바뀌는 09:00에는 다시 시작하지 않음). 시각은 `MutableClock`으로 옮긴다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (단위, 새 파일, 사유: 상한을 검증하는 기존 파일이 없음)
- [X] T032 [US3] B3(경로 몫)를 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`에 추가(FR-008, FR-009, SC-003): 모든 사례는 각각 새 사용자로 나누고 `MutableClock.freezeToday()`로 시각을 멈춘다. 두 경로를 섞어 상한 3을 채운 뒤 다음 요청은 200 `LIMIT_EXCEEDED`이고 나머지 필드 null, 지오코더 호출이 늘지 않음. 같은 가구의 다른 구성원은 `FOUND`. 401, 403, 404, 400, 409로 거절된 요청은 세지 않음(거절 뒤에도 세 번 됨). `ERROR`로 끝난 요청은 셈(`ERROR` 한 번과 성공 두 번 뒤 네 번째가 `LIMIT_EXCEEDED`). 도로명까지 두 번 호출한 요청은 한 번으로 셈(세 번 요청하면 지오코더가 받은 요청은 여섯 번이고 네 번째가 `LIMIT_EXCEEDED`). 상한에 도달해도 매물 등록, 수정, 상태 바꾸기, 삭제가 됨. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)

### 구현

- [X] T033 [US3] 상한 `src/main/java/estate/listing/application/LocationLimiter.java`를 만든다(research R5): `synchronized boolean tryAcquire(long userId)`, `Clock`과 Asia/Seoul의 날짜가 바뀌면 모두 비움, 횟수가 `daily-limit-per-user`보다 작을 때만 1 올림. `ListingLocationService`에서 키 확인 다음, 지오코더 호출 앞에 호출하고 거짓이면 `LIMIT_EXCEEDED`. T031, T032가 통과한다. `synchronized`를 없앤 구현과 지오코더 호출 뒤에 세는 구현에서 T031이나 T032가 실패하는지 변이로 확인하고 되돌린다

### 시나리오 테스트

- [X] T034 [P] [US3] 서버 `src/test/java/estate/listing/ListingLocationTest.java`에 추가: US3-5(지오코더 `ERROR`와 시간 초과는 200 `UNAVAILABLE`), US3-6(`OVER_REQUEST_LIMIT`는 200 `LIMIT_EXCEEDED`), US3-3(`MutableClock.freezeToday()`로 시각을 멈춘 뒤 상한 3을 채우고 `advance`로 다음 날로 옮기면 다시 `FOUND`). 사례마다 새 사용자로 나눈다. US3-8은 키 하나가 빈 설정으로 서비스를 직접 만들어(`ListingService`는 컨텍스트의 것) 저장된 매물의 위치를 상한보다 많은 네 번 요청해도 모두 `UNAVAILABLE`이고 `LIMIT_EXCEEDED`가 아니며 가짜 지오코더가 받은 요청이 0회인지 확인한다(키 없음은 세지 않음). 키가 빈 기본값으로 서버가 시작하는 것은 `TestSupportConfiguration`을 사용하지 않는 기존 `@IntegrationTest`(`src/test/java/estate/skeleton/FlywayMigrationTest.java` 등)의 통과로 확인하고, 애플리케이션을 새로 띄우지 않는다 (HTTP, US3-8은 서비스, 기존 파일) (T039 뒤: 시간 초과 사례는 `GeocoderClientTest`와 `ListingLocationSecurityTest`의 시간 초과 사례와 겹쳐 이 파일에서 뺐다)
- [X] T035 [P] [US3] 화면 `web/tests/unit/location-map.test.tsx`에 추가(SC-002): US3-1(`LIMIT_EXCEEDED` 안내가 보이고 등록과 수정이 저장됨), US3-5(`UNAVAILABLE`과 500과 네트워크 오류의 안내. `UNAVAILABLE`에서 등록과 수정이 저장됨), US3-8(키 없는 서버의 응답인 `UNAVAILABLE`에서 상태 바꾸기와 삭제도 됨), US3-7(이미지의 `error` 이벤트 뒤 안내가 보이고 출처와 찾은 주소가 사라짐), 실패 뒤 화면이 스스로 다시 요청하지 않음 (웹 화면, 기존 파일)

**Checkpoint**: 세 스토리가 모두 동작합니다. quickstart "하루 상한" 10~12와 "키가 없을 때" 13~14의 동작이 완성됩니다.

---

## Phase 6: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면 확인

- [X] T036 e2e 준비 `web/tests/e2e/fake-geocoder.mjs`(research R9의 응답 표, 9091 포트, node 내장 `http`. quickstart의 손 확인도 함께 사용), `src/main/resources/application-e2e.yml`(`estate.geocoder.base-url` `http://localhost:9091/req/address`, 가짜 키 둘), `web/scripts/e2e.sh`(9091 포트 확인, 앱보다 먼저 띄우고 응답을 기다린 뒤 끝나면 정리), `web/playwright.config.ts`(브라우저 실행 인자 `--host-resolver-rules=MAP api.vworld.kr ~NOTFOUND`. 지도 이미지를 가로채지 않는 기존 e2e가 등록 화면을 열어도 브이월드에 요청이 나가지 않게 함). 기존 e2e 셋이 그대로 통과한다 (전체 흐름, 새 파일, 사유: e2e와 손 확인이 함께 사용하는 가짜 지오코더가 없음)
- [X] T037 Playwright `web/tests/e2e/map-location.spec.ts`(SC-001, SC-002, SC-006, FR-006, FR-015, FR-016, US2-10): 지도 이미지 요청(`https://api.vworld.kr/**`)을 가짜 PNG로 응답하게 가로채고, 매물 등록 화면에서 단지 주소의 지도를 본 뒤 못 찾는 주소로 바꿔 안내를 보고 저장하고, 매물 상세에서 같은 안내를, 수정 모드에서 주소를 바꿔 저장한 뒤 매물 상세에서 지도와 찾은 주소를 본다. 다시 수정 모드를 열어 지도가 보이는 상태에서 주소를 바꾸고 다른 곳을 누르지 않은 채 "매물 저장"을 한 번 눌러 저장된다. 매물 등록 화면을 다시 열어 지도가 보이는 상태에서 주소를 바꾸고 다른 곳을 누르지 않은 채 "매물 등록"을 한 번 눌러도 등록된다. 지도 자리의 높이가 지도, 안내, 비어 있음에서 같다. CSP 위반이 콘솔에 없고, 지도가 보이는 등록 화면과 수정 모드와 매물 상세가 360px에서 가로 스크롤이 없으며, 세 화면의 모든 버튼이 가려지지 않고 눌린다(`click({ trial: true })`) (전체 흐름, 새 파일, 사유: 지도 흐름을 검증하는 기존 e2e 파일이 없음)
- [X] T038 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다
- [X] T039 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 005가 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 보안 경계 테스트(B1~B6)는 삭제와 병합 대상이 아니다. 대상은 `src/test/java/estate/listing/geocoder/GeocoderClientTest.java`, `src/test/java/estate/listing/ListingLocationTest.java`, `src/test/java/estate/listing/application/LocationLimiterTest.java`, `src/test/java/estate/support/FakeGeocoderServer.java`, `web/tests/unit/location-map.test.tsx`, `web/tests/unit/api-mock.ts`이고, 보안 경계 테스트 파일(`src/test/java/estate/listing/security/ListingLocationSecurityTest.java`, `web/tests/unit/listing-security.test.tsx`)은 복사한 헬퍼를 공유 위치로 옮기는 것만 한다 (단위와 HTTP와 웹 화면, 기존 파일) (정리 결과: 겹친 사례 넷을 삭제하거나 병합하고 복사한 지원 코드 셋을 공유 위치로 옮김. 정리 전후 변이 131개에서 검출 115개로 같고 손실 0. 리뷰 지적으로 "지도 표시 키 없음" 행은 되살림)
- [X] T040 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III)
- [X] T041 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T042의 리뷰어에게 전달한다
- [X] T042 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). 좌표와 찾은 주소를 저장하는 곳이 없고 새 마이그레이션이 없는지 함께 본다(FR-007). 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다 (결과: 리뷰어 둘 모두 승인, 반영이 필요한 지적 없음. 작은 지적 셋을 반영: 테스트 이름의 명세 ID 둘, research R7에 키 없음은 로그에 남기지 않음을 적음, 이 문서의 T005와 T034에 정리 뒤 상태를 적음. 결정 기록 0015의 "한 사람이 하루 호출 한도를 다 사용할 수 없습니다"는 사용자 번호 기준으로 좁혀야 해 `docs/*` 브랜치에서 수정)
- [X] T043 quickstart의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~5를 확인한다 (결과: 2026-12-25에 다섯 단계 모두 기대대로. 가짜 키로 실제 지도 서비스에 그림 요청을 보내지 않으려고 e2e와 같은 브라우저 설정(지도 그림 주소의 이름 풀이를 막음)으로 확인해, 1번의 그림 요청은 실패하고 같은 안내가 보임)
- [ ] T044 실제 키 확인(research R10): `.env`에 `VWORLD_GEOCODER_KEY`와 `VWORLD_MAP_KEY`가 있으면 여섯 항목(서버 호출이 되는지, 응답의 모양, 지도와 마커, 시군구 없는 지번 주소와 도로명 주소의 결과, 로그, 지도 이미지 응답의 캐시 헤더)을 확인한다. 결과는 research R10에 되는지 안 되는지와 관심 지역과 같은 지역인지 여부만 적고, 주소, 좌표, 찾은 주소, 지역 이름, 키는 적지 않는다. 지도 이미지 응답의 캐시 헤더가 저장을 허용하면 이용 조건과 대조해 처리할 방법을 결정 기록 0015에 적는다. 서버 호출이 거절되면 먼저 `VWORLD_DOMAIN`에 발급할 때 입력한 서비스 주소를 넣어 다시 확인하고, 그래도 거절되면 결정 기록 0015와 spec의 FR-008, FR-013을 다시 정할 때까지 두 키를 비워 둔다. 키가 없으면 넘김으로 적고 완료로 표시하지 않으며, 1단계 출시(`main` 머지) 전에 반드시 확인한다. 확인하기 전에는 두 키를 비워 둬 지도 자리에 안내만 보이는 상태가 기본이다 (넘김: `.env`에 키 둘이 없어 실행하지 못함. 1단계 출시 전에 저장소 소유자가 키를 발급받은 뒤 확인)
- [ ] T045 사용자가 실제 구글 두 계정으로 quickstart "화면에서 확인하기" 1~15를 확인한다(사용자 작업. 브이월드 키가 없으면 13~15만 하고 1~12는 T044와 함께 1단계 출시 전에 확인). 결과를 기록한다 (넘김: 저장소 소유자가 머지 뒤에 확인. 1~12는 T044와 함께)
- [ ] T046 T042~T045에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 005 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T046 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다
**머지 조건**: T046의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 이 검사는 결과 파일과 머지 커밋으로 남으므로 작업 줄로 두지 않습니다(완료 표시를 하려면 검사 뒤에 커밋해야 해 통과 기록이 마지막 커밋과 어긋납니다).

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T004"]
  setup --> found["Foundational T005~T011"]
  found --> us1["US1 T012~T021"]
  us1 --> us2["US2 T022~T030"]
  us2 --> us3["US3 T031~T035"]
  us3 --> polish["Polish T036~T046"]
```

- T005(가짜 지오코더)는 T003의 설정 이름에 기대고, T006과 이후의 서버 테스트는 모두 T005에 기댑니다. 테스트를 먼저 작성하는 작업(T006, T012, T013, T022, T023, T031, T032)은 구현이 생길 때까지 컴파일되지 않거나 실패합니다. T006은 T007의 클래스 이름과 시그니처를 먼저 정해 두고 작성합니다.
- US2는 US1의 서비스, 컨트롤러, 지도 컴포넌트에 메서드와 사용처를 추가하므로 US1 뒤입니다.
- US3의 상한은 두 경로가 함께 사용하므로 두 경로가 모두 생긴 뒤입니다. 상한이 생기기 전의 US1, US2 상태는 배포하지 않습니다.
- T033 뒤에는 한 사용자가 위치 요청을 세 번까지만 할 수 있으므로(테스트 설정), 앞 단계의 서버 테스트도 처음부터 맨 위 규칙(테스트마다 새 사용자, 한 사용자는 세 번 이하)대로 작성합니다.
- T036은 T037보다 먼저이고, T039(테스트 정리) 뒤나 T042~T045에서 코드나 테스트가 바뀌면 T046 전에 T038(전체 테스트와 e2e)을 다시 실행합니다.
- Polish의 끝은 T041(리뷰 전 검사), T042(최종 리뷰와 반영), T043~T045(화면과 키 확인), T046(백로그 완료 커밋), 그 커밋에서 `scripts/verify/pre-review --branch` 통과(머지 조건), 머지 순서입니다.

## Parallel Example

```text
# Foundational에서 함께
T008 CSP 기대값   T010 웹 API 호출   T011 웹 테스트 기본 응답

# US1 보안 경계 테스트를 구현과 다른 쪽이 작성
T012와 T013 서버(같은 파일이라 차례로)   T014 화면

# US1 구현이 끝난 뒤 함께
T020 서버 시나리오   T021 화면 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다.
3. US1을 마치면 이미 등록한 매물의 위치를 볼 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3을 차례로 마칩니다. US2 끝에서 `PENDING_005`가 없어졌는지 확인합니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
