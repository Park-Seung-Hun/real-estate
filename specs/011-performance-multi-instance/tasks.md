# Tasks: 011 성능과 여러 대 실행 개선

**Input**: `specs/011-performance-multi-instance/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `011/FR-003: ...`, 시나리오는 `011/US1-1: ...`). 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다. 앞 기능 테스트의 기대값을 바꿔 그 기능의 명세 문장과 달라지면 이름의 ID를 그 기대값을 정한 011의 ID로 바꾸고, 확인하는 동작이 그대로면 이름을 바꾸지 않습니다. 이미 있는 테스트가 011의 요구사항을 그대로 검증하면 이름에 011의 ID를 추가합니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/`의 공유 파일에 두고 복사하지 않습니다.
- 경계값은 그 규칙을 실행하는 가장 낮은 계층에서 한 번 검증합니다. 이어 붙인 본문의 경계는 `JpegMetadataTest`가 보고, 위 계층은 대표 사례 하나만 둡니다.
- "보안 경계" 묶음(research R10의 B1~B8)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, 0014, API 공통 규칙, 핵심 흐름)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다.
- 사진은 코드로 만든 그림만, 단지 이름과 주소와 이메일은 가짜 값("예시마을 1단지", `example.com`)만 사용합니다.
- 테스트 파일(`src/test`, `web/tests`)은 테스트를 맡은 쪽만 수정합니다. 그래서 구현 작업 줄에는 테스트 파일 수정을 넣지 않고 따로 둡니다.
- 예약 작업은 테스트에서 저절로 시작되지 않습니다. 테스트가 `CollectionRun.run`, `NotificationRun.run`, `VisitPhotoFiles.cleanUp`을 직접 호출합니다.
- 서버를 여러 대로 실행하는 확인과 부하를 주는 확인은 `scripts/perf/`로 하는 손 확인이고 자동 테스트에 넣지 않습니다.

구현 단계(Setup과 Foundational, US1~US4)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1~US4)입니다. 011은 나누지 않습니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검

- [X] T001 `docs/*` 브랜치(`develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 스물다섯 행을 모두 수정하고, 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. 대상: 새 문서 `docs/adr/0018-collection-lock.md`와 `docs/adr/0019-performance-baseline.md`(형식은 `docs/adr/README.md`), `docs/adr/README.md`, `docs/README.md`(문서 표, 용어 표), `docs/adr/0004-staged-adoption.md`, `docs/adr/0012-personal-data-storage.md`, `docs/adr/0014-file-storage.md`, `docs/adr/0015-geocoder.md`, `docs/adr/0017-web-stack.md`, `docs/architecture/c4-container.md`(여러 대로 실행할 때의 조건, FR-023), `docs/architecture/c4-component.md`, `docs/architecture/flows.md`, `docs/architecture/data-model.md`, `docs/architecture/api-conventions.md`, `docs/design/wireframes.md`, `docs/improvement-candidates.md`, `docs/backlog.md`, `docs/prd.md`(성공 기준). 두 결정 기록과 개선 후보의 측정값에는 "가짜 거래로 만든 추정 규모이고 개발용 PC 한 대에서 측정"했다고 함께 적는다. 수정한 뒤의 값은 적지 않고 011의 마지막 단계에서 적는다고 밝힌다(T034). 표에 없는데 같은 내용을 적은 자리가 있으면 함께 수정하고 표에 행을 추가한다
- [X] T002 `specs/011-performance-multi-instance/checklists/requirements.md`의 미완료 항목이 없는지, `src/main/resources/db/migration/`의 가장 큰 번호가 V10이고 이 기능에 새 마이그레이션이 필요 없는지, `web/public`이 없어 `/assets/`에 빌드 산출물만 들어가는지 확인한다(CLAUDE.md 구현 절, research R1, R4)

---

## Phase 1: Setup

**Purpose**: 계약 대조 테스트의 임시 목록과 여러 단계가 사용하는 테스트 지원. 새 의존성은 없습니다.

- [X] T003 B8(FR-014): `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 계약 연산의 임시 목록 `PENDING_011`(`get /api/v1/household/visit-photos/{visitPhotoId}/thumbnail`)을 두고, 핸들러 없는 계약 연산이 정확히 이 목록과 같은지 본다. 008이 `PENDING_008`로 한 것과 같은 방식이고 T021이 되돌린다. 구현과 다른 쪽이 수정 (HTTP, 기존 파일)
- [X] T004 [P] 권고 잠금의 테스트 지원(FR-002, FR-003의 테스트가 사용함): `src/test/java/estate/support/AdvisoryLocks.java`에 이 데이터베이스의 권고 잠금 수를 세는 메서드(`src/test/java/estate/notification/NotificationRunTest.java`의 private 도우미를 옮김), 번호를 받아 다른 연결에서 획득하고 닫으면 해제하는 메서드, 그 잠금의 연결을 데이터베이스에서 끊는 메서드를 둔다. `NotificationRunTest.java`는 옮긴 도우미를 사용하게 바꾸고 이름과 기대값은 그대로 둔다 (서비스, 새 파일, 사유: 권고 잠금을 세고 붙잡는 도우미를 수집과 알림의 테스트가 함께 사용함)
- [X] T005 [P] 사진의 테스트 지원(US3의 테스트가 사용함): `src/test/java/estate/support/Jpegs.java`에 사진 바이트 뒤에 축소본 바이트를 이어 붙인 업로드 본문을 만드는 메서드를 추가한다. `src/test/java/estate/support/VisitPhotos.java`의 사진이 자기 파일의 키 목록(축소본까지 있는 사진이면 사진과 축소본의 두 키, 아니면 사진의 키 하나)을 반환하게 하고, `expectExactly`, `expectOnly`, `expectRolledBack`, `expectFilesKept`가 남은 파일을 그 목록과 비교하게 한다. 축소본 파일까지 있는 사진 하나를 넣는 메서드와, 축소본을 이어 붙여 업로드한 사진을 두 키의 사진으로 바꾸는 메서드를 추가한다. 축소본이 있는지는 테스트가 정하고 저장소를 읽어 정하지 않는다. 접미사 `-thumbnail`은 운영 코드에서 가져오지 않고 글자로 적는다(research R10). 축소본이 없는 사진의 기대값은 그대로이고, `expectFilesKept`가 저장소가 받은 삭제 요청을 비교하는 부분은 T020에서 바꾼다 (서비스와 HTTP, 기존 파일)

---

## Phase 2: Foundational

**Purpose**: 수집과 알림 발송이 함께 사용할 권고 잠금. 동작은 바뀌지 않습니다.

- [X] T006 `src/main/java/estate/common/AdvisoryLock.java`를 만들어 `src/main/java/estate/notification/application/NotificationRun.java`의 잠금 코드를 옮긴다(research R2): 정적 메서드 `runIfFree(DataSource dataSource, long key, Runnable work)`이고, 전용 연결 하나에서 획득하고 같은 연결에서 해제하며, 획득하지 못하면 `work`를 실행하지 않고 false, 해제 실패는 `work`의 오류를 덮지 않고, `SQLException`은 번호만 적은 `IllegalStateException`으로 바꾼다. `NotificationRun`은 번호 9001과 `ready()` 확인을 그대로 두고 이 메서드를 호출한다. 생성자와 로그는 바꾸지 않는다. `NotificationRunTest`의 009/FR-011과 009/FR-012 사례가 수정 없이 통과한다

**Checkpoint**: 앞 기능의 서버 테스트가 모두 통과합니다. 동작에 보이는 변화는 없습니다.

---

## Phase 3: User Story 1 - 서버를 여러 대로 실행해도 실거래가 한 번만 수집된다 (Priority: P1)

**Goal**: 수집이 겹치면 한 서버만 수집하고 나머지는 로그 한 줄을 남기고 건너뜁니다(FR-001~FR-004).

**Independent Test**: 수집이 첫 요청을 보내는 동안 다른 수집을 시작해, 요청 수와 이력과 범위의 상태가 하나만 시작했을 때와 같은지 봅니다.

### 테스트

- [X] T007 [US1] `src/test/java/estate/trade/collect/CollectionScheduleTest.java`에 추가한다. (가) US1-1, US1-2, FR-001, FR-002: 재수집 기간 여섯 범위가 있고 신규와 등기와 사라짐이 하나씩 있는 응답에서, 가짜 API 서버가 첫 요청을 받았을 때(`onRequest`) `run.run(List.of(...))`을 호출하면 요청 6회, 요약 로그 한 줄, 거래마다 이력 한 행, 성공한 여섯 범위이고, 안쪽 실행은 "다른 수집이 실행 중이라 예약 실행을 건너뜁니다" INFO 한 줄만 남김(WARN과 ERROR 없음). 콜백은 요청마다 호출되므로 안쪽 실행을 한 번만 하게 하고, 가짜 서버가 콜백의 예외를 무시하므로 안쪽 실행의 예외를 잡아 두었다가 없었는지 확인한다. (나) FR-002: 다른 연결이 3001을 획득한 동안의 실행은 요청 0회, 원본 응답 파일 0개, `fetch_range`와 `trade_history`가 그대로. (다) FR-002: 3001을 획득하고 `fetch_range`를 다른 트랜잭션이 `access exclusive`로 잠근 동안에도 실행이 5초 안에 끝남(획득하기 전에 스냅숏을 읽는 구현이면 기다려 실패). (나)와 (다)는 T031이 한 사례로 합침. (라) US1-3, FR-003: 3001을 획득한 연결을 데이터베이스가 끊은 뒤의 실행은 수집함. (마) US1-5, FR-003: 스냅숏을 읽지 못해 예외로 끝난 실행 뒤에 권고 잠금이 남지 않고 다음 실행이 수집함(`fetch_range`의 이름을 바꿨다가 테스트가 실패해도 되돌림). (바) US1-4, FR-004: 3001을 다른 연결이 획득한 동안 지역이 빈 실행은 "수집할 지역이 없어"의 로그 한 줄만 남기고 건너뛰었다는 로그가 없음. 가짜 서버의 읽기 제한이 1초라 요청을 오래 붙잡지 않는다 (서비스, 기존 파일)

### 구현

- [X] T008 [US1] `src/main/java/estate/trade/collect/CollectionRun.java`의 생성자에 `DataSource`를 추가하고, `run(regions)`에서 지역이 비었는지 확인한 바로 뒤, 실행 시작 시각과 스냅숏을 읽기 전에 `AdvisoryLock.runIfFree`로 번호 3001을 획득해 나머지 전체(매일 수집, 초기 적재, 범위 확장)를 그 안에서 실행한다(research R2). false면 INFO 한 줄 "다른 수집이 실행 중이라 예약 실행을 건너뜁니다"를 남긴다. 요약 로그와 실패 기록은 바꾸지 않는다. T007이 통과한다. 잠금을 뺀 구현에서 T007의 (가)와 (나)가, 스냅숏을 읽은 뒤에 획득하는 구현에서 (다)가, 지역 확인보다 먼저 획득하는 구현에서 (바)가 실패하는지 변이로 확인하고 되돌린다

**Checkpoint**: 두 수집이 겹쳐도 결과가 하나일 때와 같습니다. 003의 테스트가 모두 통과합니다. 서버 두 대의 확인은 T033입니다.

---

## Phase 4: User Story 2 - 수집이 오래 걸려도 방문 알림이 온다 (Priority: P1)

**Goal**: 실거래 수집, 알림 발송, 사진 파일 정리가 서로 기다리지 않습니다(FR-005~FR-007).

**Independent Test**: 예약 작업의 스케줄러에서 작업 셋이 함께 실행되는지, 수집 도중에 발송이 여러 번 실행돼도 알림이 한 번씩 가는지 봅니다.

### 테스트

- [X] T009 [US2] `src/test/java/estate/trade/collect/CollectionScheduleTest.java`에 추가(US2-1, US2-2, FR-005): 앱이 예약 작업에 사용하는 `TaskScheduler`를 주입받아 바로 실행할 작업 셋을 예약하면 셋이 5초 안에 `CyclicBarrier`에서 만난다. 스레드가 둘 이하이면 만나지 못해 실패한다. 설정 값의 수를 비교하지 않는다. 끝나면 만나지 못한 작업도 남지 않게 정리한다 (서비스, 기존 파일)
- [X] T010 [P] [US2] `src/test/java/estate/notification/NotificationRunTest.java`에 추가(US2-3, FR-006): 끝난 범위의 새 거래와 해제가 있을 때 실행하면 거래마다 한 통이고, 그 뒤 다른 범위의 새 거래를 첫 실행보다 이른 `observed_at`으로 넣고 다시 실행하면 새 거래만 한 통이 더 오며, 한 번 더 실행해도 늘지 않는다. 발송 기록은 (사람, 거래, 종류)마다 하나다. 시간(SC-002)은 보지 않고 T033이 quickstart 8과 9로 본다. US2-4와 FR-007(두 발송이 겹치지 않음)은 앞 실행이 보내는 동안 다른 실행을 시작하는 009/FR-012 009/US3-7 사례가 그대로 보므로, 새 사례를 만들지 않고 그 이름에 `011/US2-4 011/FR-007`을 추가한다. 이 사례는 권고 잠금이 막는 부분을 본다. 한 서버 안에서 같은 작업이 겹치지 않는 것은 Spring의 예약 방식과 측정에서 확인한 것을 근거로 하고(research R3) 자동 테스트를 두지 않는다 (서비스, 기존 파일)

### 구현

- [X] T011 [US2] `src/main/resources/application.yml`에 `spring.task.scheduling.pool.size: 3`을 추가하고 예약 작업의 수(실거래 수집, 알림 발송, 사진 파일 정리)와 맞춘 값이라는 주석을 단다(research R3). `src/main/java/estate/trade/collect/SchedulingConfiguration.java`의 주석을 "같은 작업은 앞 실행이 끝난 뒤에 다음을 예약하므로 한 서버에서 겹치지 않고, 여러 서버의 수집과 알림 발송은 권고 잠금이 막는다"는 내용으로 수정한다. T009가 통과한다. 값을 2로 바꾼 구현에서 T009가 실패하는지 확인하고 되돌린다. T010은 이 작업 없이도 통과할 수 있으므로, 거래 변경을 마지막 실행 시각으로 거르게 바꾼 구현에서 T010이 실패하는지 변이로 확인하고 되돌린다

**Checkpoint**: 수집과 발송이 서로 기다리지 않습니다. 시간을 측정하는 확인(SC-002, SC-003)은 T033입니다.

---

## Phase 5: User Story 3 - 매물 상세의 사진이 가볍게 열린다 (Priority: P2)

**Goal**: 업로드할 때 축소본을 함께 저장하고 작은 그림 자리에 보입니다(FR-008~FR-018).

**Independent Test**: 사진을 업로드해 작은 그림이 축소본인지, 권한과 삭제와 정리가 사진과 같은지, 축소본이 없는 사진도 보이는지 봅니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T012 [P] [US3] B3(해석)를 `src/test/java/estate/listing/photo/JpegMetadataTest.java`에 추가(FR-010, FR-012, US3-4, US3-5): `JpegMetadata.strip(byte[] bytes, int from, int maxSide)`가 사진의 끝난 자리를 반환하고, 그 자리에서 다시 호출하면 축소본을 메타데이터 없이 반환하며 픽셀이 같음. 가로와 세로가 384인 축소본은 받고 385는 받지 않음. 이어 붙인 것이 없음, 사이에 1바이트가 낌, 잘린 JPEG, PNG, 글자, 다시 시작 자리가 배열의 끝이면 모두 빈 값이고 예외가 없음. 축소본의 끝 표시 뒤에 붙은 바이트는 결과에 없음. 이어 붙인 본문을 무작위로 바꿔도 예외가 없음(기존 사례와 같은 방식). 두 부분을 합쳐 5MB인 본문을 1초 안에 읽음. `strip(byte[])`를 부르던 기존 사례는 시작 0, 상한 2,048로 부르는 이 클래스의 도우미를 사용하게 바꾸고 이름과 기대값은 그대로 둠 (단위, 기존 파일)
- [X] T013 [P] [US3] B1을 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`에 추가(FR-014, US3-7, SC-006): 축소본 보기가 다른 가구의 사진, 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값에서 글자까지 같은 404. 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`, 가구를 나간 사람과 제거된 사람 403이고 다른 가구에 들어간 뒤 404. 뺀 단지 409 `COMPLEX_NOT_INTEREST`이고 다른 가구의 뺀 단지는 404가 먼저. 같은 가구의 다른 구성원은 200. 두 가구의 행의 `storage_key`를 맞바꾸면 두 가구 모두 404 (HTTP, 기존 파일)
- [X] T014 [US3] B2, B3(저장된 결과), B4를 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`에 추가(FR-010, FR-011, FR-014, FR-018, US3-4, US3-8, US3-11, SC-006): 가짜 메타데이터가 든 사진과 축소본을 업로드하면 축소본이 `{storage_key}-thumbnail`에 저장되고, 저장된 바이트에 업로드한 축소본도 메타데이터를 삭제한 축소본도 없으며, 그 키로 복호화한 내용과 축소본 보기의 응답에 메타데이터가 없음. 실제 서버에서 두 사진의 축소본 파일을 맞바꾸거나, 축소본을 그 사진의 자리로 옮기거나, 사진을 그 축소본의 자리로 옮기면 해당 보기가 code 없는 500이고 그림이 없음. 축소본 보기의 응답은 `image/jpeg`, 파일 이름 없는 `inline`, `nosniff`, 보관하지 않는 `Cache-Control`. `estate` 로거를 DEBUG로 바꿔도 축소본의 업로드와 보기의 성공, 404, 500에서 로그와 응답에 오브젝트 키와 메타데이터가 없음. 저장 실패를 실제 서버로 보는 `storeFailureIsServerError` 옆에, 축소본을 이어 붙인 업로드의 첫째 저장(축소본)이 실패한 경우와 둘째 저장(사진)이 실패한 경우를 추가함: 모두 code 없는 500이고 사진 행이 그대로이며, 첫째가 실패하면 파일도 그대로이고 둘째가 실패하면 `-thumbnail`로 끝나는 파일 하나만 늘어남. 그 파일을 정리가 삭제하는 것은 T015가 봄 (HTTP, 기존 파일)
- [X] T015 [P] [US3] B5를 `src/test/java/estate/listing/VisitPhotoCleanupTest.java`에 추가(FR-016, FR-017, US3-10, SC-007): 업로드한 지 이틀 된 정상 사진의 이틀 된 축소본은 남고, 사진 행이 없는 이틀 된 축소본은 삭제되고, 행이 없지만 하루가 지나지 않은 축소본은 남음. 목록이 한 개씩 나뉘어 사진과 그 축소본이 다른 페이지로 와도 같음. 삭제 대상이 사진과 축소본을 합친 파일 수로 상한과 같으면 모두 삭제하고 하나 넘으면 아무것도 삭제하지 않고 파일 수를 적은 WARN 한 줄 (서비스, 기존 파일)
- [X] T016 [US3] B6을 추가(FR-015, US3-9, SC-007): 축소본이 있는 사진과 없는 사진이 섞인 기록에서, 사진 삭제는 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`, 기록 삭제와 매물 삭제는 `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`, 가구 삭제는 `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`. 204이고 대상 사진의 두 파일이 없으며 다른 사진, 다른 기록, 다른 가구의 사진과 축소본은 남음. 삭제가 롤백되면 두 파일이 모두 남음(T005가 바꾼 `expectRolledBack`). 저장소의 삭제가 실패하거나 짝 표식이 다르면 204이고 두 파일이 남으며, WARN의 수는 사진의 수(T005와 T020이 바꾼 `expectFilesKept`) (HTTP, 기존 파일)

### 구현

- [X] T017 [US3] `src/main/java/estate/listing/photo/JpegMetadata.java`에 `strip(byte[] bytes, int from, int maxSide)`를 추가한다(research R5): 정리한 JPEG와 끝난 자리를 담은 record의 `Optional`을 반환하고, 끝난 자리는 끝 표시 바로 뒤다. 결과 버퍼는 `from` 뒤에 남은 길이로 잡는다. 부르는 곳이 없어지는 `strip(byte[])`와 상한 상수는 T019가 업로드를 바꾼 뒤 삭제한다. T012가 통과한다
- [X] T018 [US3] `src/main/java/estate/listing/application/VisitPhotoFiles.java`에 축소본의 키를 구하는 메서드(`{storage_key}-thumbnail`)를 두고, 커밋 뒤 삭제에서 사진마다 두 키를 함께 요청하고, 정리에서 접미사가 있는 키는 뗀 값을 `storage_key`와 대조한다(research R6). 유예, 상한, 묶음, 짝 확인, 로그 문구는 바꾸지 않고, 삭제하지 못했다는 WARN의 수는 사진의 수다. T015가 통과하고, T016은 T020까지 마치면 통과한다. 접미사를 떼지 않고 대조하는 구현과 행을 보지 않고 축소본을 늘 남기는 구현에서 T015가, 사진의 키만 요청하는 구현에서 T016이 실패하는지 변이로 확인하고 되돌린다
- [X] T019 [US3] `src/main/java/estate/listing/application/VisitPhotoService.java`의 업로드가 사진이 끝난 자리부터 상한 384로 축소본을 읽고, 있으면 축소본, 사진, 행 순서로 저장하게 하고, 축소본은 자기 키를 추가 인증 데이터로 암호화한다. 사용할 수 없으면 버리고 사진만 저장한다. 사진을 찾고 확인하는 부분을 private 메서드 하나로 모아 사진 보기와 축소본 보기가 함께 사용하고, 축소본 보기는 파일이 없으면 로그 없이 사진을 반환한다. `src/main/java/estate/listing/web/VisitPhotoController.java`에 `GET /api/v1/household/visit-photos/{visitPhotoId}/thumbnail`(`@Access(Permission.HOUSEHOLD_READ)`, 응답 머리글은 사진 보기와 같음)을 추가한다(계약, research R5, R6). T013과 T014가 통과한다. 축소본의 추가 인증 데이터로 `storage_key`를 사용하는 구현에서 T014가, 관심 단지 확인을 뺀 구현에서 T013이 실패하는지 변이로 확인하고 되돌린다

### 바뀐 기대값과 시나리오 테스트

- [X] T020 [US3] 저장소가 받은 삭제 요청을 정확히 비교하던 앞 기능의 테스트를 사진마다 두 키로 수정한다(FR-015): `src/test/java/estate/support/VisitPhotos.java`의 `expectFilesKept`가 비교하는 삭제 요청, `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`의 `deletionLeaksNoKey`, `src/test/java/estate/listing/security/LockOrderSecurityTest.java`의 `expectUploadedPhotoRemovedBy`. 삭제 요청은 축소본이 없는 사진에도 두 키다. 남은 파일의 비교는 T005에서 이미 바꿨으므로 그대로 두고, 남은 행과 WARN의 수의 기대값도 바꾸지 않는다. 보안 경계 테스트라 구현과 다른 쪽이 수정 (HTTP, 기존 파일)
- [X] T021 [US3] B8: `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_011`을 삭제하고 T003 전의 검사로 되돌린다(FR-014). 구현과 다른 쪽이 수정 (HTTP, 기존 파일)
- [X] T022 [US3] `src/test/java/estate/listing/VisitPhotoTest.java`에 추가: US3-1, FR-009(이어 붙인 업로드는 201이고 축소본 보기는 축소본, 사진 보기는 사진). US3-5, FR-012(가로가 384픽셀을 넘는 축소본의 업로드는 201이고 축소본 보기가 사진을 반환함. 축소본이 없거나 잘렸거나 다른 경계를 넘은 본문의 해석은 T012가, 축소본 없이 저장된 사진의 업로드와 보기는 008의 사례와 아래 US3-6이 봄. 사진은 상한 안이지만 합쳐 상한을 넘으면 400이고 파일과 행이 늘지 않음). US3-6, FR-013(축소본 없이 저장된 사진의 축소본 보기는 200이고 사진과 같으며 WARN이 없음. 사진 파일도 없으면 404와 WARN). WARN의 유무를 보려고 이 클래스에 출력 수집 확장(`OutputCaptureExtension`)을 추가한다. 저장 실패(US3-11, FR-018)는 T014가 본다 (HTTP, 기존 파일)
- [X] T023 [P] [US3] 화면 테스트(US3-2, FR-008): `web/tests/unit/listing-page.tsx`에 축소본 주소를 만드는 도우미를 추가하고, `web/tests/unit/visit-photo.test.tsx`에서 저장된 사진의 `img` 주소를 축소본으로, 링크는 사진 주소 그대로로 수정한다. 매물 상세와 수정 화면의 두 자리를 모두 본다. 기대값이 바뀐 사례의 이름에 `011/FR-008`을 넣는다. 고른 사진의 미리보기, 불러오지 못했을 때의 문구, 삭제 요청의 주소는 그대로다 (웹 화면, 기존 파일)
- [X] T024 [US3] 화면(FR-008, FR-009, research R7): `web/src/photo.ts`의 `toPhoto`가 사진을 만든 `canvas`에서 긴 변 384 이하의 JPEG를 한 번 더 만들어 사진 뒤에 이어 붙인 `Blob`을 반환한다. 비율을 지키고 작은 사진은 키우지 않으며, 축소본 만들기를 따로 감싸 `getContext`나 `toBlob`이 null이거나 예외가 나면 모두 사진만 반환한다. 미리보기는 사진으로 만든다. `web/src/api/client.ts`에 `visitPhotoThumbnailUrl`을 추가하고 `web/src/pages/VisitPhoto.tsx`의 `img`만 이 주소를 사용한다. T023이 통과한다
- [X] T025 [US3] `web/tests/e2e/visit-photo.spec.ts`를 수정하고 추가한다(US3-1, US3-2, US3-3, US3-5, FR-009, FR-012): 저장된 작은 그림의 가로 크기를 400x200을 돌린 그림은 192(192x384), 4,000x3,000은 384(384x288)로, 긴 변이 384보다 작은 80과 120은 그대로 기대하고, 새 탭의 사진과 보기 경로로 받은 사진은 지금처럼 저장된 크기(200x400, 2,048x1,536)인지 본다. 축소본을 직접 받아 방향의 색이 맞는지 본다. 불러오지 못하게 막는 주소를 축소본 주소로 바꾼다. 업로드 요청이 사진마다 하나인 것은 `web/tests/unit/visit-photo.test.tsx`의 업로드 사례가 본다. 업로드 전의 미리보기는 축소본이 아니라 사진(가로 2,048)인지 본다. 새 사례: 긴 변이 384보다 큰 사진 두 장을 고르고, 축소본의 `toBlob`이 첫 장에서는 null을 반환하고 둘째 장에서는 예외를 던지게 바꾸면, 두 장 모두 저장되고 안내가 없으며 작은 그림 자리에 저장된 크기의 사진이 보인다. 기대값이 바뀐 사례의 이름에 011의 ID를 넣는다 (전체 흐름, 기존 파일)

**Checkpoint**: 작은 그림이 축소본으로 보이고 권한, 암호화, 삭제, 정리가 사진과 같습니다. `PENDING_011`이 없습니다. 바이트를 측정하는 확인(SC-004)은 T033입니다.

---

## Phase 6: User Story 4 - 화면을 다시 열 때 바뀌지 않은 파일을 다시 다운로드하지 않는다 (Priority: P3)

**Goal**: 이름에 해시가 있는 화면 파일만 브라우저가 보관합니다(FR-019~FR-022).

**Independent Test**: 화면 파일, 화면 문서, 개인 자료, 없는 파일의 응답 머리글을 보고, 브라우저로 화면을 두 번 열어 두 번째에 화면 파일을 요청하지 않는지 봅니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T026 [US4] B7을 `src/test/java/estate/common/web/SpaResourceConfigTest.java`에 추가(US4-2, US4-3, US4-4, US4-5, FR-019, FR-020, FR-021, FR-022): 이 클래스를 실제 서버로도 요청할 수 있게 `RANDOM_PORT`로 바꾸고 공유 `RealServerClient`를 사용한다. 있는 사례는 MockMvc 그대로 둔다. 있는 화면 파일을 로그인 없음, 로그인, 모르는 세션 쿠키, 로그인한 지 30일이 지난 세션 쿠키로 요청하면 네 응답의 내용이 같고 `Cache-Control`이 `max-age=31536000, public, immutable`이며 `Set-Cookie`가 없음. 로그인한 지 30일이 지난 세션으로 실제 서버에 경로를 정규화하지 않고 보낸 `/assets/../api/v1/me`는 200이 아니고 응답에 이메일과 표시 이름이 없으며 세션이 정리됨(MockMvc는 서블릿 경로가 비어 있어 필터의 경로 판정을 실제 서버로만 확인함). 30일이 지난 다른 세션으로 실제 서버에 인코딩한 주소(`/%61ssets/{있는 파일}`)를 요청하면 200이고 `Cache-Control`이 위와 같은 1년 보관이며 `Set-Cookie`가 없음. 30일이 지난 세션으로 `/withdraw`를 열면 지금처럼 세션이 정리됨(정리하는 동작은 `src/test/java/estate/user/security/SessionExpirySecurityTest.java`의 사례가 보므로 그 이름에 `011/US4-4`를 추가하고, 필터가 이 경로를 건너뛰지 않는 것은 실제 서버로 봄). 없는 화면 파일(`/assets/none.js`)은 로그인과 관계없이 404 Problem이고 `index.html`이 아니며 `no-store`. `/`와 `/withdraw`의 `index.html`, `GET /api/v1/me`는 `no-store`(모든 API 응답이 같은 기본값을 사용하므로 매물 응답은 내 정보를 대표로 봄. 사진은 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`의 008 사례가 보므로 그 이름에 `011/US4-3`을 추가하고, 축소본은 T014가 봄). `index.html`이 가리키는 `/assets/` 파일이 모두 있고 이름에 해시가 있음 (HTTP, 기존 파일)

### 구현

- [X] T027 [US4] `src/main/java/estate/common/web/SpaResourceConfig.java`에 `/assets/**` 핸들러(위치 `classpath:/static/assets/`, 1년, `public`, `immutable`, `index.html`로 돌리는 해석기 없음)를 추가하고 클래스 주석을 맞춘다. `src/main/java/estate/user/security/AbsoluteExpiryFilter.java`가 `/assets/`로 시작하는 요청을 건너뛰게 하되, `getRequestURI`가 아니라 디코딩하고 정규화한 경로인 `getServletPath`로 판정한다. 로그인 콜백의 판정은 바꾸지 않는다. 보관되는 응답에 쿠키를 삭제하는 값이 담기지 않게 하려는 것이라고 주석에 적는다(research R4). T026이 통과하고 `src/test/java/estate/user/security/SessionExpirySecurityTest.java`가 기대값을 바꾸지 않고 통과한다. 필터를 수정하지 않은 구현에서 T026의 만료된 쿠키 사례가, `getRequestURI`로 판정하는 구현에서 인코딩한 주소의 사례가 실패하는지 변이로 확인하고 되돌린다
- [X] T028 [US4] `web/tests/e2e/login.spec.ts`에 추가(US4-1, FR-019, SC-005): 로그인한 뒤 첫 화면을 두 번 열면 두 번째에 `/assets/`의 JS와 CSS가 네트워크로 받은 바이트 0이고(브라우저의 resource timing) 화면이 그대로 보인다. `page.route`를 사용하면 브라우저의 보관이 꺼지므로 이 테스트에서 사용하지 않는다 (전체 흐름, 기존 파일)

**Checkpoint**: 네 스토리가 모두 동작합니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 화면 폭, 전체 확인, 측정 도구와 수정한 뒤의 값, 리뷰, 사용자 확인

- [X] T029 360px 확인(SC-009, FR-008): `web/tests/e2e/visit-photo.spec.ts`의 사진 10장 사례(008/FR-022, 008/SC-010)가 축소본으로도 매물 상세와 수정 화면에서 가로 스크롤 없이 통과하는지 보고 이름에 `011/SC-009`를 추가한다. 작은 그림 자리의 크기(96x72)를 보는 기존 확인은 그대로 둔다 (전체 흐름, 기존 파일)
- [X] T030 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다
- [X] T031 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 011이 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 측정하는 패키지는 `estate.common`, `estate.common.web`, `estate.trade.collect`, `estate.notification.application`, `estate.listing.photo`, `estate.listing.application`, `estate.listing.web`, `estate.user.security`이고(`web/tests/`는 변이로 측정하지 않음. 전후 비교는 정리한 테스트가 확인하는 `estate.trade.collect` 전체와 `AdvisoryLock`, `JpegMetadata`, `VisitPhoto`로 시작하는 클래스로 좁힘. 테스트가 바뀌지 않은 `estate.common.web`, `estate.notification.application`, `estate.user.security`는 뺌) 테스트 폴더는 `src/test/java/estate/common/`, `src/test/java/estate/trade/`, `src/test/java/estate/notification/`, `src/test/java/estate/listing/`, `src/test/java/estate/household/`, `src/test/java/estate/user/`이다. 정리 대상은 `CollectionScheduleTest.java`, `NotificationRunTest.java`, `VisitPhotoTest.java`, `src/test/java/estate/support/`의 `AdvisoryLocks.java`와 `Jpegs.java`와 `VisitPhotos.java`와 `LogCapture.java`, `web/tests/unit/visit-photo.test.tsx`, `web/tests/unit/listing-page.tsx`, `web/tests/e2e/visit-photo.spec.ts`, `web/tests/e2e/login.spec.ts`에서 011이 추가한 것이다. 보안 경계 테스트(`JpegMetadataTest.java`, `VisitPhotoSecurityTest.java`, `VisitPhotoCleanupTest.java`, `DeleteCascadeSecurityTest.java`, `LockOrderSecurityTest.java`, `HouseholdDeletionCascadeSecurityTest.java`, `AccessAnnotationSecurityTest.java`, `SpaResourceConfigTest.java`에서 011이 추가한 것)는 삭제하거나 합치지 않는다 (단위와 서비스와 HTTP와 웹 화면과 전체 흐름, 기존 파일)
- [X] T032 측정 도구를 `scripts/perf/`에 넣는다(FR-025, research R9): `perf.sh`, `Load.java`, `Photos.java`, `lib.mjs`, `sessions.mjs`, `screen.mjs`, `two-servers.mjs`, `fake-servers.mjs`, `proxy.mjs`와 `sql/`의 `alerts.sql`, `collect-dup.sql`, `explain.sql`, `seed.sql`, `session-rows.sql`, `visit.sql`. research R9의 표대로 바꾼다: `Photos.java`가 긴 변 384의 JPEG를 이어 붙임, `two-servers.mjs`의 `same`에 축소본의 보기와 삭제를 추가, `/admin/barrier`의 설명, 저장소에서 읽을 수 없는 문서를 가리키는 설명과 이름 삭제. `perf.sh`와 `sessions.mjs`가 만드는 `build/perf/`가 `.gitignore`에 걸리는지 확인한다. `java scripts/perf/Load.java --self-test`와 `bash -n scripts/perf/perf.sh`, `node --check`가 통과한다. 실제 데이터, 키, 이 PC의 경로가 없는지 검색한다
- [X] T033 수정한 뒤 다시 측정하기(SC-001, SC-002, SC-003, SC-004, SC-005, SC-008, FR-001, FR-005, FR-006, FR-023, FR-024, US1-1, US2-1, US2-2): [quickstart의 "수정한 뒤 다시 측정하기"](quickstart.md#수정한-뒤-다시-측정하기) 1~16을 차례로 실행하고 단계마다 값을 적어 둔다. 개발용 데이터베이스 `estate`와 개발용 사진 버킷은 건드리지 않고, 다른 측정이나 e2e와 함께 실행하지 않는다. quickstart의 기대 결과나 SC를 벗어난 값이 있으면 수정하고 T030부터 다시 한다
- [X] T034 T033의 값을 문서에 적는다(FR-025): `docs/adr/0019-performance-baseline.md`에 수정한 뒤의 값과 측정한 커밋과 조건, `docs/adr/0018-collection-lock.md`의 결과에 두 대로 다시 확인한 결과, `docs/improvement-candidates.md`의 P2, P4, P5, S6, S8 행에 전과 후의 값과 링크, `docs/architecture/c4-container.md`의 지도 상한 조건에 나눈 값의 합을 확인한 결과. "011의 마지막 단계에서 적는다"는 문장을 모두 없앤다. 새로 찾은 것은 개선 후보의 행으로만 적는다
- [X] T035 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 실제 이메일, 측정하며 만든 키와 세션이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III)
- [X] T036 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T037의 리뷰어에게 전달한다
- [X] T037 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, data-model, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). [research R10](research.md#r10-테스트-방식과-보안-경계-테스트-대상)의 "보안 점검이 볼 것"(`/assets/`의 공개 보관, 만료 필터가 건너뛰는 경로, 두 번째 JPEG의 크기와 시간 상한, 오류 응답의 보관)과 `docs/architecture/c4-container.md`의 조건 목록이 FR-023과 같은지 함께 본다. 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다
- [X] T038 [quickstart의 "가짜 로그인으로 확인하기"](quickstart.md#가짜-로그인으로-확인하기)를 따라 앱을 e2e 프로필로 띄워 1~11을 확인한다
- [ ] T039 사용자가 실제 구글 계정으로 [quickstart의 "실제 구글 계정으로 확인하기"](quickstart.md#실제-구글-계정으로-확인하기) 1~5를 확인한다(사용자 작업). 결과는 이 작업 줄 끝에 단계마다 되는지 안 되는지만 적는다(이메일과 단지 이름은 적지 않음) (넘김: 저장소 소유자가 머지 뒤에 확인)
- [ ] T040 T033~T039에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 011 상태를 완료로 바꿔 커밋한다(머지 직전). `tasks.md`의 T040 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T040의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 이 검사는 결과 파일과 머지 커밋으로 남으므로 작업 줄로 두지 않습니다.

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T005"]
  setup --> found["Foundational T006"]
  found --> us1["US1 T007~T008"]
  us1 --> us2["US2 T009~T011"]
  us2 --> us3["US3 T012~T025"]
  us3 --> us4["US4 T026~T028"]
  us4 --> polish["Polish T029~T040"]
```

- 스토리끼리 기대는 것은 US1과 US2뿐입니다. 스레드를 늘리기 전에 수집 잠금이 있어야, 여러 서버에서 겹침을 막는다는 `SchedulingConfiguration`의 설명이 맞습니다. US3과 US4는 Foundational 없이도 시작할 수 있지만 리뷰를 나누려고 차례로 합니다.
- 커밋 묶음: 아래 묶음은 테스트까지 한 커밋에 넣습니다. 묶음을 커밋할 때마다 서버 테스트와 웹 화면 테스트가 모두 통과해야 합니다. 보안 경계 테스트 파일은 구현과 다른 쪽이 작성하고 커밋만 함께 합니다.

  | 단계 | 한 커밋에 넣는 작업 | 나누면 안 되는 이유 |
  |---|---|---|
  | US1 | T007, T008 | T007은 T008의 잠금이 있어야 통과함 |
  | US2 | T009, T011 | T009는 스레드 수가 있어야 통과함 |
  | US3 서버 | T012~T021 | T012는 T017이 있어야 컴파일됨. T019만 있고 T018이 없으면 정리가 하루 지난 정상 축소본을 삭제하고 삭제 연쇄가 축소본을 남김. T018 뒤에는 앞 기능의 삭제 테스트가 T020 없이 실패하고, T019가 핸들러를 만들면 T021 없이 계약 대조가 실패함 |
  | US3 화면 | T023, T024, T025 | T024 뒤에는 앞 기능의 화면 테스트와 e2e가 T023, T025의 수정 없이 실패함 |
  | US4 | T026, T027 | T026은 T027이 있어야 통과함 |

  표에 없는 작업은 묶음과 따로 커밋해도 됩니다. T022는 US3 서버 묶음 뒤입니다. US3 화면 묶음은 서버 묶음 뒤에 커밋합니다. 서버에 축소본 보기가 없으면 작은 그림이 보이지 않기 때문입니다.
- T003은 이 폴더의 계약을 커밋한 뒤 가장 먼저 합니다. 그 전에는 계약 대조 테스트가 실패합니다.
- 테스트를 먼저 작성하는 작업(T007, T009, T012~T016, T023, T026)은 구현이 생길 때까지 컴파일되지 않거나 실패합니다. 클래스 이름과 메서드는 구현 작업에 적힌 것을 사용합니다. T013의 401과 403, T015의 "남는" 사례 일부, T010은 구현 전에도 통과할 수 있어 구현 작업의 변이로 테스트의 힘을 확인합니다.
- T007과 T009는 같은 파일이고, T013, T014, T016, T020도 같은 파일을 수정하므로 차례로 합니다. 이 묶음은 한 사람이 맡는 편이 낫습니다.
- T033은 T032의 도구와 네 스토리에 기댑니다. T034는 T033 뒤입니다. 테스트 정리(T031) 뒤나 T037~T039에서 코드나 테스트가 바뀌면 T040 전에 T030을 다시 실행하고, 바뀐 코드가 수집, 예약 작업, 사진, 화면 파일이면 T033의 해당 순서를 다시 측정하고 T034를 맞춥니다.

## Parallel Example

```text
# Setup에서 함께
T004 권고 잠금의 테스트 지원   T005 사진의 테스트 지원

# US3에서 함께(구현과 다른 쪽)
T012 해석 경계   T013 보기 권한   T015 정리

# US3 서버 묶음과 함께 작성(커밋은 뒤에)
T023 화면 테스트
```

## Implementation Strategy

1. T001(설계 문서와 결정 기록 0018, 0019의 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 보이는 변화는 아직 없습니다.
3. US1을 마치면 서버를 여러 대로 실행해도 이력이 틀어지지 않습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2를 마치면 한 대에서도 방문 알림이 수집을 기다리지 않습니다.
5. US3, US4를 차례로 마칩니다.
6. Polish에서 전체 테스트, 테스트 정리, 측정 도구와 수정한 뒤의 값, 점검, 최종 리뷰, 화면 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
