# Tasks: 008 사진

**Input**: `specs/008-visit-photos/`의 spec.md, plan.md, research.md, data-model.md, contracts/openapi.yaml, quickstart.md

**Tests**: constitution V에 따라 테스트 작업을 둡니다. 테스트 작업마다 검증하는 spec 시나리오(US번호-시나리오 번호), FR, SC를 적었습니다. 아래 규칙은 모든 테스트 작업에 적용됩니다([테스트 작성 규칙](../../docs/test-policy.md)).

- 새 테스트의 이름은 기능 번호를 붙인 명세 ID로 시작합니다(예: `008/FR-003: ...`, 시나리오는 `008/US1-1: ...`). 기존 테스트의 이름을 바꿀 때도 같습니다. 웹 테스트 이름은 `it.each`의 `$필드`로 만들지 않고 글자로 적습니다.
- 테스트 지원 코드는 `src/test/java/estate/support/`와 `web/tests/unit/`의 공유 파일, `web/tests/e2e/support.ts`에 두고 복사하지 않습니다.
- 경계값은 가장 낮은 계층에서 한 번 검증하고, 상위 계층은 대표 사례 하나만 둡니다. 예외 처리기와 보안 필터가 만드는 오류 본문은 MockMvc로 확인하고, 파일 저장소 장애의 500처럼 `sendError`로 끝나는 것과 본문을 읽기 전에 거절한 큰 요청만 실제 서버(`RANDOM_PORT`)로 확인합니다.
- "보안 경계" 묶음(research R11의 B1~B11)은 구현과 다른 쪽이 spec과 설계 문서(결정 기록 0011, 0012, 0014, 데이터 모델, C4 컴포넌트, 핵심 흐름, API 공통 규칙)와 이 기능의 계약에서 작성하고, 같은 단계의 구현 작업보다 먼저 작성합니다.
- 순서 테스트는 `HouseholdLock.holding`(가구 행)이나 `holdingListing`(매물 행)으로 행을 잠그고 `awaitWaiting(n)`으로 요청을 하나씩 줄 세운 뒤 잠금을 해제합니다. 구현 작업은 잠금 호출을 삭제한 구현에서 그 테스트가 실패하는지 변이로 확인하고 원래 코드로 복구합니다.
- 테스트 사진은 코드로 만든 작은 그림이고 메타데이터 자리에는 지어낸 글자를 넣습니다. 이미지 파일과 실제 사진을 저장소에 두지 않습니다. 자료도 가짜만 사용합니다("예시마을 1단지", "101동 1203호").
- 007이 만드는 클래스와 메서드는 007 문서의 이름으로 적었습니다. 코드의 이름이 다르면 코드를 따릅니다.

구현 단계(Setup, Foundational, US1~US4)를 마칠 때마다 새 파일까지 커밋하고 `scripts/verify/pre-review`를 실행해, 통과한 뒤 그 단계의 리뷰를 맡깁니다(CLAUDE.md 구현 절). 단계마다 커밋하기 전에 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 실제 사진, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 파일 저장소의 접근 키, 실제 이메일이 없는지 확인합니다(constitution III).

**Organization**: 사용자 스토리별 단계이고 spec의 순서(US1~US4)입니다. 008은 나누지 않습니다. 사진 행이 하나라도 있으면 기록 삭제가 외래 키에 걸리므로, 삭제 연쇄의 구현은 업로드보다 앞선 Foundational에 둡니다. US3은 그 연쇄가 겹치는 요청과 저장소 장애에서도 맞는지 확인하는 단계입니다.

## Format: `[ID] [P?] [Story] Description`

- **[P]**: 다른 파일을 다루고 끝나지 않은 작업에 기대지 않아 함께 진행할 수 있음
- **[Story]**: 사용자 스토리(US1~US4)
- 경로는 저장소 루트 기준입니다.

---

## 구현 전

**Purpose**: constitution IV의 순서 조건(설계 문서를 먼저 수정)과 CLAUDE.md 구현 절의 점검. 005, 006, 007이 `develop/v1`에 머지된 뒤 시작합니다.

- [X] T001 `docs/*` 브랜치(005~007이 머지된 `develop/v1`에서 만든 워크트리)에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 열여덟 행을 모두 수정하고(수정하기 전에 표의 "지금 내용"을 그때의 문서와 다시 대조함), 마지막 커밋에서 `scripts/verify/pre-review --branch`를 통과시켜 `develop/v1`에 `--no-ff` 머지한 뒤, 이 브랜치를 `git rebase develop/v1`로 그 위에 올린다. rebase 전에 `specs/008-visit-photos/`의 문서가 모두 커밋되어 있어야 한다. 대상: `docs/adr/0014-file-storage.md`(1번), `docs/adr/0012-personal-data-storage.md`(2번), `docs/architecture/flows.md`(3~8번, 18번), `docs/architecture/c4-component.md`(9번), `docs/architecture/data-model.md`(10, 11번), `docs/architecture/api-conventions.md`(12, 13번), `docs/design/wireframes.md`(14, 15번), `docs/backlog.md`(16번), `docs/improvement-candidates.md`(17번). rebase한 뒤 `src/main/resources/db/migration/`에 V8이거나 그보다 큰 번호가 없는지, 007이 사진 자리라고 남긴 주석이 세 곳(기록 삭제, 매물 삭제, 가구 삭제)에 있는지 확인한다
- [X] T002 `specs/008-visit-photos/checklists/requirements.md`의 미완료 항목이 없는지 확인한다(CLAUDE.md 구현 절)

---

## Phase 1: Setup

**Purpose**: 계약 대조 테스트의 임시 목록, 설정과 저장소 클라이언트, 로컬 Garage와 e2e의 사진 버킷

- [X] T003 [P] B9(FR-011): 계약 대조 테스트 `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에 핸들러가 아직 없는 연산의 임시 목록 `PENDING_008`(`post /api/v1/household/visit-logs/{visitLogId}/photos`, `get`과 `delete /api/v1/household/visit-photos/{visitPhotoId}`)을 두고, 핸들러 없는 계약 연산이 이 목록과 정확히 같음을 확인하게 한다. T027이 둘을 빼고 T036이 목록과 함께 원래 검사(`isEmpty`)로 바꿔 놓는다. 검사의 이름은 바꾸지 않는다. 구현과 다른 쪽이 작성 (HTTP, 기존 파일)
- [X] T004 [P] 통합 테스트의 설정과 테스트용 Garage 키를 추가한다(FR-014): T006보다 먼저 한다. `src/test/java/estate/support/IntegrationTest.java`의 속성에 가짜 `estate.photos` 값(endpoint, region, bucket, access-key, secret-key)과 `estate.photos.cleanup-cron=-`, `src/test/java/estate/support/GarageContainer.java`에 사진 버킷에만 읽기와 쓰기가 있는 가짜 키 하나. `IntegrationTest`를 거치지 않고 앱 전체를 띄우는 테스트가 있는지 검색해, 있으면 같은 속성을 추가한다. collector 키의 권한은 바꾸지 않는다 (HTTP와 서비스, 기존 파일)
- [X] T005 [P] `src/test/java/estate/listing/photo/PhotoPropertiesTest.java`(FR-006, FR-014, FR-020, FR-023, research R8): endpoint, region, bucket, access-key, secret-key가 하나씩 비면 어느 설정인지만 알리는 예외(두 키의 값은 메시지에 없음), `timeout`과 `max-upload-size`가 0 이하이거나 `cleanup-max-delete`가 1보다 작으면 예외, `toString`에 두 키의 값이 없음 (단위, 새 파일, 사유: 새 설정이고 `CollectorPropertiesTest`는 수집 설정만 다룸)
- [X] T006 설정과 클라이언트를 만든다(research R1, R3, R7, R8. T004 뒤, T007과 같은 커밋): `src/main/java/estate/listing/photo/PhotoProperties.java`(`estate.photos`), `src/main/java/estate/common/storage/S3Clients.java`(`src/main/java/estate/trade/raw/RawStoreConfiguration.java`의 `s3Client`가 하던 일을 옮기고 전체 시간 상한을 선택 값으로 받음. `RawStoreConfiguration.s3Client`는 이것을 호출하고 원본 응답 쪽의 동작은 그대로), `src/main/java/estate/common/web/ProblemCode.java`에 `VISIT_PHOTO_LIMIT`(문구는 research R3), `src/main/resources/application.yml`(기본값 `timeout` 10초, `max-upload-size` 5MB, `cleanup-cron` `0 0 4 * * *`, `cleanup-max-delete` 100. 그리고 본문을 읽기 전에 거절한 큰 업로드에도 응답이 가도록 `server.tomcat.max-swallow-size` 10MB), `application-local.yml`(로컬 Garage, `estate-photos`), `application-e2e.yml`(로컬 Garage. 버킷은 환경 변수로 바꿀 수 없게 `estate-photos-e2e`를 값으로 적음), `.env.example`에 `ESTATE_PHOTO_S3_ACCESS_KEY`와 `ESTATE_PHOTO_S3_SECRET_KEY`의 이름과 설명. 짝 표식의 키는 설정으로 두지 않는다(T014의 상수). T005와 003의 `S3RawResponseStoreTest`가 통과하고, `PhotoProperties`가 등록된 상태에서 앞 기능의 서버 테스트가 통과한다
- [X] T007 로컬과 e2e의 사진 버킷을 준비한다(research R7, R8. T006과 같은 커밋): `scripts/garage-init.sh`가 사진 버킷에만 읽기와 쓰기가 있는 키 `api-{버킷 이름}`을 만들고 두 줄을 더 출력하게 하며(여러 번 실행해도 안전함, collector 키의 권한은 그대로), 버킷 생성이 실패하면 0.5초 간격으로 열 번까지 다시 시도하고 그래도 실패하면 이유 한 줄을 표준 오류로 알리고 끝나게 한다. `--e2e`를 주면 사진 버킷을 `estate-photos-e2e`로 고정하고(환경 변수로 바꿀 수 없음) 그 버킷의 파일을 짝 표식까지 모두 삭제해 비운다. 다른 버킷을 비우는 방법은 두지 않는다. `--unpair`를 주면 개발용 사진 버킷의 짝 표식(`database-fingerprint`) 하나만 삭제하고 사진 파일은 바꾸지 않으며, 표식이 없어도 성공한다. 두 옵션을 함께 주거나 모르는 옵션을 주면 아무것도 하지 않고 이유 한 줄을 알리고 끝난다. `web/scripts/e2e.sh`는 포트를 확인한 뒤 `scripts/garage-init.sh --e2e`를 저장소 루트에서 실행해 받은 키 둘을 환경 변수로만 앱에 넘기고, 이 스크립트가 실패하면 그 이유를 한 줄로 알리고 멈추며, garage가 떠 있지 않았을 때만 끝나고 멈추게 한다. 키 값을 화면과 파일에 남기지 않는다(`garage-init.sh`가 `.env`에 넣으라고 출력하는 줄은 예외). 앱을 띄우지 않고 스크립트만으로 확인한다: 옵션 없이와 `--e2e`로 번갈아 두 번씩 실행해도 각 버킷의 키가 그대로 나온다. e2e용 키로 개발용 버킷의 목록을 요청하면 거절된다. 두 버킷에 가짜 파일과 가짜 표식을 하나씩 넣고 `--e2e`로 실행하면 e2e용 버킷만 표식까지 비고 개발용 버킷의 파일과 표식은 남는다. 이어서 `--unpair`를 두 번 실행하면 개발용 버킷의 표식만 없어지고 가짜 파일은 남는다(확인 뒤 그 가짜 파일을 삭제. 개발용 버킷에 이미 표식이 있으면 확인하기 전에 값을 받아 두었다가 다시 넣음). 필수 설정이 적용된 e2e의 통과는 T014 뒤라 Phase 2의 Checkpoint에서 확인한다 (결과: 2026-12-26에 따로 띄운 Garage에서 이 확인을 스크립트로 실행해 확인 38개가 모두 통과했다. 최종 리뷰 뒤 이름이 겹친 버킷을 거절하는 확인을 더한 스크립트로 다시 실행해도 같았다)

---

## Phase 2: Foundational

**Purpose**: 테이블, 사진 바이트를 다루는 함수, 파일 저장소 어댑터, 삭제 연쇄, 화면이 함께 사용하는 함수. 이 단계가 끝나야 사용자 스토리를 시작합니다.

- [X] T008 `src/test/java/estate/schema/ListingSchemaTest.java`에 새 제약을 추가한다(FR-015, data-model.md): 같은 `storage_key` 둘 거절, `visit_log_id`와 `storage_key`가 null이면 거절, 사진이 있는 기록의 삭제가 외래 키로 거절됨. `cleanUp`에 `visit_photo` 삭제를 추가한다 (서비스, 기존 파일)
- [X] T009 마이그레이션 `src/main/resources/db/migration/V8__visit_photos.sql`(data-model.md): 시퀀스 `visit_photo_id_seq`, 테이블 `visit_photo (id bigint 기본 키, visit_log_id bigint not null references visit_log(id), storage_key text not null)`, 유니크 제약 `visit_photo_storage_key_key (storage_key)`, 인덱스 `visit_photo_visit_log_id_idx (visit_log_id)`. 외래 키에 연쇄 삭제를 두지 않는다. 엔티티 `src/main/java/estate/listing/domain/VisitPhoto.java`(번호는 `visit_photo_id_seq`, `allocationSize = 1`)와 `src/main/java/estate/listing/domain/VisitPhotoRepository.java`를 만든다. T008이 통과한다
- [X] T010 [P] `src/test/java/estate/common/crypto/ColumnCipherTest.java`에 바이트 암호화를 추가한다(FR-014): 임의의 바이트(0과 255 포함)와 빈 바이트가 왕복하고, 다른 추가 인증 데이터로는 복호화되지 않으며, 글자 메서드로 암호화한 기존 값이 그대로 복호화됨. 짧거나 바뀐 암호문의 거절은 `ColumnCipherHardeningTest`가 이미 보므로 대표 하나만 둔다 (단위, 기존 파일)
- [X] T011 [P] B4: `src/test/java/estate/listing/photo/JpegMetadataTest.java`와 테스트 사진을 만드는 `src/test/java/estate/support/Jpegs.java`(FR-004, FR-006, US1-5, SC-002, research R4의 규칙). 사진은 코드로 만든 작은 그림이다. 메타데이터 삭제: APP0부터 APP15까지 구간마다 가짜 글자를 넣은 매개변수 사례(EXIF, XMP, 색 프로필은 그 구간의 실제 머리 글자를 붙임), COM, 점진식 사진의 스캔 사이에 낀 APPn, 끝 표시 뒤의 바이트에서 넣은 글자가 결과에 없고 푼 그림의 모든 픽셀이 원본과 같음(기본형과 점진형, 색과 회색을 포함). 그대로 통과: 메타데이터가 없는 사진, 재시작 간격(DRI와 RST)이 있는 사진, 구간 표시 앞에 채움 바이트가 있는 사진, 그림 자료 안의 재시작 표식 앞에 이어진 `0xFF`가 있는 사진이 통과하고 푼 그림의 픽셀이 같음. 크기: 가로와 세로 각각 1과 2,048은 됨, 0과 2,049는 거절. 거절: 구간 사이의 잡음 바이트, 길이가 거짓인 구간(파일 끝을 넘김, 2보다 작음. 옮기는 구간과 버리는 구간 각각), 그림 크기 구간이 없거나 둘이거나 SOS보다 뒤, SOS가 없음, 색 성분 4개, 허용하지 않은 구간(산술 부호화의 SOF9와 DAC, 무손실의 SOF3, DNL, 계층식의 DHP), 두 번째 SOI, 그림 자료 밖의 RST0과 `0xFF00`, 끝 표시가 없음, 구간 가운데서 잘림, 그림 자료 가운데서 잘림, 빈 바이트, 두 바이트, PNG, 글자는 모두 거절되고 예외가 나지 않음. 바이트를 무작위(고정 시드)로 바꾼 만 개에서 예외가 나지 않음. 같은 압축 구간을 수천 번 반복한 파일이 1초 안에 끝남. 구현과 다른 쪽이 spec과 research의 규칙에서 작성 (단위, 새 파일, 사유: JPEG를 다루는 기존 파일과 공유 도우미가 없음)
- [X] T012 [P] B7, B10(어댑터 몫): `src/test/java/estate/listing/photo/S3PhotoStoreTest.java`(FR-014, FR-015, FR-018, FR-019, FR-020, FR-023, SC-005, SC-007): `GarageContainer`의 사진 버킷용 키로 저장한 바이트를 그대로 읽음, 짝 표식의 키(`database-fingerprint`)로도 저장한 글자를 바로 다시 읽고 다시 저장하면 새 값이 나옴, 없는 키의 읽기는 빈 값, 없는 키가 섞인 묶음 삭제가 성공하고 다른 파일은 그대로, 파일 1,001개를 저장하면 목록이 여러 페이지로 끝까지 오고 업로드 시각이 있으며 한 번의 삭제 호출로 모두 없어짐, 빈 목록의 삭제는 요청을 보내지 않음, 이 키로 원본 응답 버킷의 읽기와 쓰기와 목록이 403. 없는 버킷과 연결되지 않는 주소에서 저장, 읽기, 삭제, 목록이 원인 없는 예외가 되고, 예외 메시지와 로그(`OutputCaptureExtension`)에 오브젝트 키와 버킷 이름과 주소와 비밀 키가 없음. 응답하지 않는 주소는 준 시간 상한(1초) 뒤 2초 안에 예외로 끝남. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 새 파일, 사유: 사진 버킷 어댑터를 검증하는 기존 파일이 없고 `S3RawResponseStoreTest`는 다른 모듈의 어댑터임)
- [X] T013 사진 바이트를 다루는 함수를 만든다: `src/main/java/estate/listing/photo/JpegMetadata.java`(research R4의 읽는 순서와 구간 표 그대로. 종류를 먼저 가린 뒤 옮기거나 버리는 구간의 길이만 읽음. 허용한 구간만 옮기고 거절은 빈 값. 그림을 풀지 않음), `src/main/java/estate/common/crypto/ColumnCipher.java`에 `encrypt(byte[], String)`과 `decryptBytes(byte[], String)`(글자 메서드가 이 둘을 호출하고 형식과 실패 메시지는 그대로). T010, T011과 기존 `ColumnCipherTest`, `ColumnCipherHardeningTest`가 통과한다
- [X] T014 파일 저장소 어댑터 `src/main/java/estate/listing/photo/PhotoStore.java`(저장, 읽기, 묶음 삭제, 페이지마다의 목록), `src/main/java/estate/listing/photo/S3PhotoStore.java`(`S3Clients`와 설정의 `timeout`, 삭제는 1,000개씩, 응답에 삭제하지 못한 키가 있으면 실패, SDK 예외는 종류와 HTTP 상태만 담은 예외로 바꿈, 닫을 때 클라이언트를 닫음), `src/main/java/estate/listing/photo/PhotoBucketPair.java`(research R7의 짝 표식 규칙. 키는 상수 `database-fingerprint`, fingerprint는 `pg_control_system()`의 `system_identifier`와 `current_database()`를 `/`로 이어 붙인 글자. `PhotoStore`의 읽기와 저장을 그대로 사용함. 표식이 없으면 만들고 다시 읽어 확인, 다르면 fingerprint 값 없는 WARN 한 줄을 남기고 저장소 오류와 같은 예외. 생성자는 public이고 `JdbcClient`와 `PhotoStore`를 받음. 확인 결과를 필드에 기억하지 않고 호출마다 표식을 읽음. 삭제 뒤의 파일 삭제가 쓰는 확인은 표식을 만들지 않고 미리 읽은 fingerprint와 같은지만 답하며, 없거나 다르거나 읽지 못하면 아니라고 답하고 다르면 같은 WARN 한 줄을 남김. 저장소를 호출하는 동안 데이터베이스 연결을 사용하지 않음), `src/main/java/estate/listing/photo/PhotoConfiguration.java`(`PhotoStore` 빈 하나, `S3Client` 빈은 두지 않음)를 만든다. T012와 앞 기능의 서버 테스트가 통과한다. `PhotoBucketPair`의 동작은 T021과 T044가 확인한다
- [X] T015 테스트 지원 코드를 만든다(운영 코드와 기존 테스트는 바꾸지 않음): `src/test/java/estate/support/FakePhotoStore.java`(메모리 저장소. 업로드 시각은 `MutableClock`, 저장된 바이트와 시각 읽기와 바꾸기, 다음 호출이나 모든 호출이나 정한 번째 호출 실패시키기, 저장하는 가운데 실행할 동작 넣기, 여러 페이지로 나눠 주기, 삭제 호출 기록. 짝 표식은 사진 파일과 나눠, 파일의 수와 목록과 위의 실패와 동작 넣기에 들지 않게 하고, 표식의 값 넣기와 읽기와 삭제, 표식 읽기만 실패시키기, 표식을 저장한 직후 실행할 동작 넣기, 표식을 읽은 횟수를 따로 둠. 모든 호출의 실패는 표식에도 적용됨. 운영 코드가 받는 목록에는 표식도 들어 있음), `src/test/java/estate/support/VisitPhotos.java`(사진 행과 파일을 바로 넣기(표식이 없으면 이 데이터베이스의 fingerprint로 표식도 넣음), 기록의 행과 파일 읽기, API로 업로드와 삭제. API 도우미는 T026과 T035 뒤에 동작), `src/test/java/estate/support/ApplicationYml.java`(환경 변수와 테스트 속성 없이 `application.yml`만으로 자리표시자를 푸는 도우미. `CollectionScheduleTest`의 private 메서드와 같은 동작). 세 파일이 컴파일된다 (HTTP와 서비스, 새 파일, 사유: 메모리 저장소와 사진 행을 다루는 공유 도우미가 없고, 설정값을 푸는 도우미는 `CollectionScheduleTest` 안에만 있어 함께 사용할 수 없음)
- [X] T016 기존 테스트 설정을 새 지원 코드에 맞춘다: `src/test/java/estate/support/TestSupportConfiguration.java`가 `FakePhotoStore`를 `@Primary` 빈으로 두고, `src/test/java/estate/support/LoginIntegrationTest.java`의 `Reset`이 `visit_photo`를 `visit_log_check` 앞에서 삭제하고 메모리 저장소를 표식까지 비우며(클래스 주석의 순서도 수정), `src/test/java/estate/trade/collect/CollectionScheduleTest.java`가 자기 private 도우미 대신 `ApplicationYml`을 사용한다(검사하는 동작과 이름은 그대로). 앞 기능의 서버 테스트가 통과한다 (HTTP와 서비스, 기존 파일)
- [X] T017 B6(행과 파일): `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`(FR-015, SC-005, US3-1, US3-2)에 기록 삭제가 그 기록의 사진 행과 파일만 삭제하고 같은 매물의 다른 기록과 다른 매물과 다른 가구의 행과 파일은 그대로임, 매물 삭제가 그 매물의 모든 기록의 행과 파일을 삭제함, 다른 구성원의 기록이 있어 409이면 행과 파일이 모두 그대로임. `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`(FR-015, US3-3)에 두 구성원의 기록, 작성자가 비워진 기록, 관심 단지에서 뺀 단지의 기록에 사진이 있는 가구 A를 삭제하면 A의 행과 파일이 모두 없고 가구 B의 것은 그대로임. 기존 `snapshot`에 `visit_photo`를 추가한다. 사진은 `VisitPhotos`로 바로 넣는다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일. 결과: 가구 삭제 테스트의 사진 행 확인은 `snapshot`에 넣지 않고, 두 테스트가 함께 쓰는 `src/test/java/estate/support/VisitPhotos.java`의 `expectExactly`(삭제 전)와 `expectOnly`(삭제 뒤)가 같은 열(`id`, `visit_log_id`, `storage_key`)과 파일 키로 함. 같은 확인 줄이 두 파일에 복사되지 않게 하려는 것)
- [X] T018 삭제 연쇄를 만든다(research R6): `src/main/java/estate/listing/application/VisitPhotoFiles.java`의 `deleteOf(기록 번호들)`(트랜잭션 필수, `delete ... returning storage_key`, fingerprint는 삭제한 사진이 있을 때만 트랜잭션 안에서 읽어 두고(실패하면 예외를 삼키지 않아 삭제가 롤백됨) 커밋 뒤 `PhotoBucketPair`로 표식이 그 fingerprint와 같을 때만 파일 삭제, 표식이 없거나 다르거나 읽지 못하면 파일을 남기고 표식을 만들지 않음, 파일 삭제 실패와 파일을 남긴 경우는 삼키고 건수와 오류 종류만 경고. 생성자는 public이고 `PhotoBucketPair`를 인자로 받음). `src/main/java/estate/listing/application/VisitLogService.java`의 기록 삭제, `src/main/java/estate/listing/application/ListingService.java`의 `delete`, `src/main/java/estate/listing/application/HouseholdListings.java`의 `deleteAllOf`가 체크 결과를 삭제하기 전에 호출하고, 007이 남긴 세 자리의 008 주석을 삭제한다. `HouseholdService`는 바꾸지 않는다. T017과 앞 기능의 서버 테스트가 통과한다
- [X] T019 [P] 화면의 함수를 만든다(contracts/openapi.yaml, research R4, R9): `web/src/photo.ts`(고른 파일을 회전을 반영하고 긴 변 2,048픽셀 이하로 줄인 JPEG와 `data:` 미리보기로 바꿈. 읽지 못하면 빈 값), `web/src/api/client.ts`에 `VisitLog.visitPhotoIds`, 업로드와 사진 삭제 호출, `Blob` 본문을 `image/jpeg`로 보내기, 10장 오류 코드 확인 함수, 보기 주소를 만드는 함수 (결과: 새 기록에 사진을 붙이려면 기록 번호가 필요해 `createVisitLog`가 201 본문의 `visitLogId`를 돌려주게 바꾸고, 그 반환 형식에 맞춰 `web/src/pages/VisitLogFormPage.tsx`의 `send`가 받는 함수의 형식을 넓힘. 화면의 동작은 그대로)
- [X] T020 [P] 007의 화면 테스트가 흉내 낸 기록에 `visitPhotoIds` 빈 배열을 추가하고(`web/tests/unit/visit-log.test.tsx`, `web/tests/unit/listing-security.test.tsx`. rebase한 뒤 기록 목록을 흉내 내는 다른 파일이 있는지 검색해 함께 수정), `web/tests/unit/api-mock.ts`의 `ApiCall`이 요청의 머리글도 기록하고 본문은 문자열과 함께 `Blob`도 그대로 기록하게 한다(T023과 T031이 사용). 검사하는 동작과 이름은 바꾸지 않는다. `listing-security.test.tsx`는 보안 경계 테스트라 구현과 다른 쪽이 수정한다 (웹 화면, 기존 파일)

**Checkpoint**: 사진 행과 파일이 있는 기록, 매물, 가구를 삭제하면 행과 파일이 함께 없어집니다. 사진을 추가하는 방법은 아직 없습니다. 앞 기능의 서버 테스트와 화면 테스트가 통과하고, 필수 설정과 저장소 빈(T014)이 적용된 앱을 T007이 준비한 버킷과 키로 띄운 e2e가 통과합니다.

---

## Phase 3: User Story 1 - 임장 기록에 사진을 추가하고 함께 본다 (Priority: P1)

**Goal**: 작성 화면에서 고른 사진이 기록과 함께 저장되고 두 사람이 매물 상세에서 봅니다.

**Independent Test**: 구성원 둘인 가구에서 한 사람의 사진을 두 사람 모두 순서대로 보고, 메타데이터가 없으며, 실패한 업로드를 이어서 하고, 다른 가구 사람은 볼 수 없는지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T021 [US1] B1, B2, B3, B7, B10, B11(업로드와 보기 몫) `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`(FR-010~FR-014, FR-016, FR-019, FR-023, FR-024, SC-002, SC-004, SC-006, SC-007, US1-14~US1-17, US1-19, US3-6): 다른 가구의 사진과 기록, 없는 번호, 0, 숫자가 아닌 값, `long` 범위를 넘는 값의 보기와 업로드가 계약 예시와 같은 404 본문이고, 사진이 아닌 본문이어도 404이며 행과 파일이 늘지 않음. 실제 서버에서 2MB를 넘고 업로드 상한 안인 본문을 다른 가구의 기록과 없는 기록에 업로드하면 둘 다 연결이 끊기지 않고 404와 같은 본문이 옴. owner가 member의 기록에, member가 owner의 기록에, 누구든 작성자가 비워진 기록에 업로드하면 사진이 아닌 본문이어도 403 `PERMISSION_DENIED`이고, 보기는 같은 가구의 두 사람 모두 됨. 사진이 있는 기록을 남긴 member가 나가거나 제거된 뒤의 보기는 403 `NO_HOUSEHOLD`이고, 다른 가구에 들어간 뒤에는 404. 로그인 없음 401, 가구 없음 403 `NO_HOUSEHOLD`, 업로드의 Origin이 다르면 403 `ORIGIN_REJECTED`. 내 기록의 사진이 아닌 본문은 400(pointer `#`, 계약의 문구), 뺀 단지면 올바른 본문이 409 `COMPLEX_NOT_INTEREST`이고 사진이 아닌 본문은 400이 먼저, 10장인 뺀 단지의 기록도 `COMPLEX_NOT_INTEREST`가 먼저. 뺀 단지의 보기는 409이고 다른 가구 사람에게는 404. 저장된 파일은 원본도 메타데이터를 삭제한 JPEG도 포함하지 않는 바이트이고, 정해진 형식으로 복호화하면 메타데이터가 없음. 한 사진의 파일을 다른 사진의 오브젝트 키 자리에 넣으면 보기가 실패하고 그림이 나오지 않음. 데이터베이스에서 두 가구의 사진 행의 `storage_key`를 맞바꾸면 두 가구 모두 보기가 없는 사진과 같은 404이고 응답에 다른 가구의 사진 바이트가 없음. 목록과 업로드와 보기의 응답에 오브젝트 키와 저장소 주소가 없고, 보기 응답의 머리글이 research R3의 표와 같음(`Content-Type`은 `image/jpeg`, `X-Content-Type-Options`는 `nosniff`, `Cache-Control`은 `no-cache, no-store, max-age=0, must-revalidate`, `Content-Disposition`은 파일 이름 없는 `inline`, `Content-Security-Policy`는 다른 응답과 같은 값). 업로드 성공, 400, 409, 보기 성공, 복호화 실패, 가구 부분이 다른 키, 저장과 읽기가 실패한 500(실제 서버로 본문까지)의 응답과 로그(`estate` 로거 DEBUG 포함)에 가짜 메타데이터 글자와 오브젝트 키가 없음. 저장이 실패한 500에서 행이 늘지 않음. 업로드에 한 번 성공해 사진과 표식이 있는 버킷의 짝 표식을 다른 fingerprint로 바꾸고 다시 업로드하면 500(실제 서버로 본문까지, `code` 없음)이고 파일과 행이 늘지 않으며 표식이 그대로이고, 로그에 버킷이 다른 데이터베이스와 짝지어져 있다는 WARN 한 줄이 있으며 두 fingerprint의 값이 로그와 응답에 없음. 그 상태에서 이미 저장된 사진의 보기는 200이고, 사진이 아닌 본문의 400과 남의 기록의 403은 그대로임. 표식이 없으면 업로드가 이 데이터베이스의 fingerprint(`pg_control_system()`과 `current_database()`를 테스트가 직접 조회한 값)으로 표식을 만들고 201. 표식을 읽지 못하면 500이고 파일과 행이 늘지 않음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 새 파일, 사유: 새 자원의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠. 결과: 로그를 붙잡는 도우미 둘(`atDebugLevel`, `logSince`)은 `src/test/java/estate/listing/security/ListingLocationSecurityTest.java`에 있던 것을 `src/test/java/estate/support/LogCapture.java`(새 파일)로 옮겨 두 테스트 클래스가 함께 씀. 같은 도우미가 두 파일에 복사되지 않게 하려는 것)
- [X] T022 [US1] B5(제거, 나가기, 장수 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-005, FR-017, SC-008, US1-18): 가구 행을 잠그고 구성원 제거, 그 구성원의 업로드 순서로 줄 세우면 제거 204, 업로드 403 `NO_HOUSEHOLD`이고 사진 행이 없으며 저장한 파일은 남아 있음. 나가기가 앞서도 같음. 업로드, 제거 순서면 201과 204이고 그 사진이 작성자가 비워진 기록에 남음. 사진이 9장인 기록에서 매물 행을 잠그고 업로드 둘을 줄 세우면 201과 409 `VISIT_PHOTO_LIMIT`이고 행이 10개. 업로드가 파일을 저장하는 동안에는 가구 행과 매물 행이 잠겨 있지 않음(메모리 저장소의 저장 가운데서 다른 연결이 두 행을 바로 잠글 수 있음). 삭제와 겹치는 순서는 T040이 본다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T023 [P] [US1] B8(업로드 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-021, research R10): 업로드의 401과 403 `NO_HOUSEHOLD`는 화면을 떠난 뒤 와도 007과 같은 처리, 404는 "이미 삭제된 임장 기록입니다." 뒤 매물 상세, 409 `COMPLEX_NOT_INTEREST`는 단지 상세, 사진 세 장 가운데 첫 업로드의 응답 전에 화면을 떠나면 나머지 두 장의 요청이 없고 늦게 온 201과 500이 화면을 바꾸지 않음. 고른 파일의 이름과 내용이 주소, `localStorage`, `sessionStorage`, 요청의 머리글에 없음. 응답을 미룬 요청은 나간 것을 먼저 기다린다. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T024 [US1] `src/main/java/estate/listing/application/VisitPhotoService.java`에 업로드와 보기를 만든다(research R3, R5): 업로드는 기록 찾기(404), 작성자(403), 본문을 `max-upload-size`보다 1바이트 많이까지만 읽기, `JpegMetadata`(400), 관심 단지(409), 장수(409), `PhotoBucketPair`의 짝 확인(맞지 않거나 읽지 못하면 파일을 저장하지 않고 500), 오브젝트 키 `{household_id}/{임의 UUID}`로 암호화해 파일 저장, 이어서 한 트랜잭션에서 007의 기록 수정과 같은 잠금과 확인(가구 행 공유 잠금, 구성원 다시 확인, 매물 행 `for update`, 기록 다시 읽기, 작성자), 관심 단지, 장수를 확인하고 행 저장. 파일을 저장하는 동안 트랜잭션을 열지 않고, 저장한 뒤의 트랜잭션은 `TransactionTemplate`으로 연다(같은 클래스의 `@Transactional` 메서드를 호출하면 트랜잭션이 열리지 않음). 보기는 행을 읽어 가구(404), `storage_key`의 가구 부분이 세션 가구와 같은지(다르면 404와 오브젝트 키 없는 경고), 관심 단지(409)를 이 순서로 확인한 뒤 파일을 읽어 복호화하고, 파일이 없으면 404와 오브젝트 키 없는 경고. 007의 `src/main/java/estate/listing/application/VisitLogService.java`에 있는 잠금과 확인은 복사하지 않고 메서드 하나로 함께 사용한다
- [X] T025 [US1] 기록 목록에 사진 번호를 추가한다(contracts/openapi.yaml): `src/main/java/estate/listing/application/VisitLogService.java`의 목록이 그 매물의 기록 번호로 사진 번호를 한 번에 읽어 번호 오름차순으로 담고, `src/main/java/estate/screen/VisitLogScreenController.java`의 응답에 `visitPhotoIds`(없으면 빈 배열)를 추가한다
- [X] T026 [US1] `src/main/java/estate/listing/web/VisitPhotoController.java`에 `POST /api/v1/household/visit-logs/{visitLogId}/photos`(`@Access(VISIT_LOG_WRITE)`, 본문은 `InputStream`, 201)와 `GET /api/v1/household/visit-photos/{visitPhotoId}`(`@Access(HOUSEHOLD_READ)`, `image/jpeg`, `Content-Disposition: inline`)를 만든다. 번호는 `PathIds.parse`다. T021, T022가 통과한다. 가구 행 공유 잠금, 구성원 다시 확인, 매물 행 잠금, 잠근 뒤의 장수 확인을 하나씩 삭제한 구현에서 T022가 실패하는지 변이로 확인하고, `storage_key`의 가구 부분 확인을 삭제한 구현, 업로드의 짝 확인을 삭제한 구현, `server.tomcat.max-swallow-size`를 뺀 설정에서 T021이 실패하는지도 확인한 뒤 원래 코드로 복구한다 (리뷰 뒤 multipart로 표시한 업로드의 본문이 접근 확인 전에 해석되지 않도록 `application.yml`에서 multipart 해석을 껐다)
- [X] T027 [US1] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`의 `PENDING_008`에서 T026이 만든 둘을 뺀다(FR-011). 보안 경계 테스트라 구현과 다른 쪽이 수정한다 (HTTP, 기존 파일)
- [X] T028 [US1] 매물 상세의 사진을 만든다(research R9, R10): `web/src/pages/VisitPhoto.tsx`(96x72 그림, 새 탭으로 여는 링크, `loading="lazy"`, 불러오지 못하면 같은 크기의 자리에 문구), `web/src/pages/VisitLogs.tsx`의 체크리스트 결과와 메모 사이에 사진 줄(없으면 자리 없음), `web/src/styles/app.css`(줄 바꿈, 크기 고정, `object-fit: cover`). 005와 006이 추가한 영역은 그대로 둔다
- [X] T029 [US1] 작성 화면의 사진을 만든다(research R4의 파일 선택 형식, R9, R10): `web/src/pages/VisitPhotoFields.tsx`("사진 추가", 고른 파일을 하나씩 읽어 읽을 수 없는 파일은 세지 않고 남은 자리까지 추가, 고른 사진과 "빼기", 저장된 사진, 사진 안내)와 `web/src/pages/VisitLogFormPage.tsx`(고른 사진의 상태, 기록 저장 뒤 한 장씩 업로드, 진행 표시, 실패하면 멈추고 남은 사진 유지, 폼 안내의 남은 장수는 빼거나 더 고를 때 다시 세고 없어지면 안내도 없앰, 기록을 저장한 뒤 입력란과 "항목 편집" 비활성, 다시 누르면 남은 사진만 업로드, 화면을 떠나면 다음 사진을 보내지 않음). 응답을 기다리거나 사진을 줄이는 동안 버튼은 R10대로 비활성이다. 저장된 사진의 "삭제"는 T037에서 추가한다. T023과 007의 화면 테스트가 통과한다 (리뷰 뒤 입력란의 비활성을 기록 저장 요청을 보낸 때부터로 앞당겼고, 저장이 실패하면 다시 활성이다)

### 시나리오 테스트

- [X] T030 [P] [US1] 서버 `src/test/java/estate/listing/VisitPhotoTest.java`(FR-005~FR-007, FR-009, FR-013): US1-2(세 장을 차례로 업로드하면 201이고 목록의 `visitPhotoIds`가 업로드 순서이며, 기록의 `updatedAt`이 시계를 옮긴 뒤 업로드해도 그대로), US1-3(두 구성원 모두 두 기록의 사진을 받고 그림이 업로드한 것과 픽셀이 같음, 사진 없는 기록은 빈 배열), US1-4(이미 두 장인 기록에 추가하면 뒤에 붙음), FR-005의 대표 하나(10장인 기록에 업로드하면 409 `VISIT_PHOTO_LIMIT`이고 행과 파일이 늘지 않음), FR-006의 용량(설정한 상한과 같은 크기는 201, 1바이트 넘으면 400이고 파일이 늘지 않음. 상한은 이 클래스의 속성으로 작게 바꾸고, 크기는 설명 구간으로 맞춤. 용량은 요청 본문의 스트림을 읽으며 세므로 이 파일이 이 규칙의 가장 낮은 계층임), US1-17의 뒷부분(단지를 다시 추가하면 사진이 그대로 보임), 매물 상태가 계약이어도 201(Edge Cases), 행을 읽은 뒤 파일이 없어진 사진의 보기는 404(research R5와 계약) (HTTP, 새 파일, 사유: 사진 경로를 검증하는 기존 파일이 없음)
- [X] T031 [P] [US1] 화면 `web/tests/unit/visit-photo.test.tsx`(FR-001~FR-003, FR-005~FR-007, FR-021, FR-024, SC-001, SC-003. `web/src/photo.ts`는 모의로 바꿈): US1-1(고른 순서의 그림 셋과 "1번 사진 빼기"처럼 순서가 붙은 이름, 저장 전 요청 없음), US1-2(기록 저장, 사진 세 요청이 앞 응답 뒤에 하나씩, 본문이 줄인 JPEG이고 머리글이 `image/jpeg`, 진행 문구, 모두 끝난 뒤 매물 상세로 007과 같은 이동), US1-3(매물 상세의 사진 순서와 자리, 없는 기록에는 자리 없음), US1-4(수정 모드에서 저장된 사진 뒤에 고른 사진), US1-7(여덟 장에 세 장을 고르면 두 장만 추가되고 10장 안내), US1-8(읽지 못한 파일은 빠지고 안내, 저장된 여덟 장에 [읽을 수 없는 파일, 사진, 사진]을 고르면 두 장이 추가되어 합계 열 장이고 사용할 수 없는 사진 안내가 보임, [읽을 수 없는 파일, 사진, 사진, 사진]을 고르면 두 장만 추가되고 10장 안내만 보임), 사진 안내가 다음에 사진을 고르거나 빼거나 저장할 때 사라짐, US1-9와 US1-19의 화면 안내(세 번째가 500이면 네 번째 요청이 없고, 문구의 남은 수 3, 방문일과 체크리스트와 메모와 점수와 "항목 편집"이 비활성, 다시 누르면 기록 요청 없이 남은 셋만, 끝나면 매물 상세), 실패 뒤 한 장을 빼면 문구의 남은 수가 2로 바뀌고 모두 빼면 안내가 사라지며 입력란은 계속 비활성, 실패 뒤 한 장을 더 고르면 문구의 남은 수가 4로 바뀌고 다시 누르면 기록 요청 없이 넷이 모두 업로드됨, 남은 사진을 모두 빼고 누르면 요청 없이 매물 상세, 업로드의 네트워크 끊김과 403 `PERMISSION_DENIED`도 500처럼 멈추고 남은 사진과 폼 안내를 보임, 업로드의 400은 폼 안내와 함께 사용할 수 없다는 안내, 409 `VISIT_PHOTO_LIMIT`은 10장 안내, US1-10(기록 저장의 400과 500이면 업로드 요청이 없고 입력과 사진 유지), US1-11("항목 편집"을 다녀와도 고른 사진 유지), US1-12(링크가 새 탭이고 주소가 보기 경로), US1-13(그림의 `error` 뒤 그 자리에 문구, 다른 사진은 그대로), 사진을 줄이는 동안과 저장과 업로드 응답 전에 R10의 버튼이 모두 비활성이고 두 번 눌러도 요청 하나, 같은 파일을 빼고 다시 고를 수 있음 (웹 화면, 새 파일, 사유: 사진 화면을 검증하는 기존 파일이 없고 `visit-log.test.tsx`는 기록 입력을 다룸)

**Checkpoint**: 두 구성원이 사진을 추가하고 함께 봅니다. quickstart 1~11의 동작이 완성됩니다.

---

## Phase 4: User Story 2 - 내 기록의 사진을 삭제한다 (Priority: P2)

**Goal**: 작성자가 수정 모드에서 사진 하나를 바로 삭제합니다.

**Independent Test**: 세 장 가운데 하나를 삭제하면 행과 파일이 하나씩 없어지고, 수정일이 그대로이며, 다른 구성원의 사진은 owner라도 403인지 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 먼저 작성)

- [X] T032 [US2] B1, B2, B3, B7, B11(삭제 몫)를 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`에 추가(FR-010~FR-013, FR-019, FR-024, SC-004, SC-007, US1-19, US2-4, US2-5): 다른 가구의 사진과 없는 번호들의 삭제가 같은 404이고 행과 파일이 그대로. owner가 member의 사진을, member가 owner의 사진을, 누구든 작성자가 비워진 기록의 사진을 삭제하면 403 `PERMISSION_DENIED`이고 행과 파일이 그대로. 로그인 없음 401, 가구 없음 403, Origin이 다르면 403. 뺀 단지의 내 사진은 409이고 그대로, 뺀 단지의 남의 사진은 403. 삭제한 사진의 보기는 404. 짝 표식이 다른 fingerprint이면 내 사진의 삭제는 204이고 행은 없어지며 파일과 표식은 그대로이고, 로그에 버킷이 다른 데이터베이스와 짝지어져 있다는 WARN 한 줄이 있으며 두 fingerprint의 값과 오브젝트 키가 없음. 표식이 없을 때도 204이고 파일이 그대로이며 표식이 만들어지지 않음. 성공과 파일 삭제 실패의 로그에 오브젝트 키가 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T033 [US2] B5(사진 삭제 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-017, US2-7): 가구 행을 잠그고 구성원 제거, 그 구성원의 사진 삭제 순서면 204와 403 `NO_HOUSEHOLD`이고 행과 파일이 남음. 나가기가 앞서도 같음. 사진 삭제, 제거 순서면 204와 204이고 그 사진이 없음. 가구 삭제가 앞서면 403. 매물 행을 잠그고 같은 사진의 삭제 둘을 줄 세우면 204와 404. 기록 삭제가 앞서면 사진 삭제가 404. 매물 행을 잠그고 매물 삭제, 그 매물의 사진 삭제 순서면 204와 404이고 행과 파일이 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T034 [P] [US2] B8(삭제 몫)를 `web/tests/unit/listing-security.test.tsx`에 추가(FR-021, US2-5): 사진 삭제의 401과 403 `NO_HOUSEHOLD`는 떠난 뒤 와도 007과 같은 처리, 409 `COMPLEX_NOT_INTEREST`는 단지 상세, 떠난 뒤 온 204와 500은 화면을 바꾸지 않음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (웹 화면, 기존 파일)

### 구현

- [X] T035 [US2] 사진 삭제를 만든다(research R5): `src/main/java/estate/listing/application/VisitPhotoFiles.java`에 `deleteOne(사진 번호)`(`deleteOf`와 같은 커밋 뒤 삭제), `src/main/java/estate/listing/application/VisitPhotoService.java`의 삭제(가구 행 공유 잠금, 구성원 다시 확인, 사진의 매물 행 `for update of l`(가구 조건), 사진과 기록 다시 읽기(404), 작성자(403), 관심 단지(409)), `src/main/java/estate/listing/web/VisitPhotoController.java`의 `DELETE /api/v1/household/visit-photos/{visitPhotoId}`(`@Access(VISIT_LOG_WRITE)`, 204). T032, T033이 통과한다. 가구 행과 매물 행의 잠금과 구성원 다시 확인과 잠근 뒤의 다시 읽기를 하나씩 삭제한 구현에서 T033이 실패하는지 변이로 확인하고 원래 코드로 복구한다
- [X] T036 [US2] `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`에서 `PENDING_008`을 삭제하고 핸들러 없는 계약 연산이 비었는지 보는 원래 검사로 바꿔 놓는다(FR-011). 검사는 T003 전과 같게 한다. 보안 경계 테스트라 구현과 다른 쪽이 수정한다 (HTTP, 기존 파일)
- [X] T037 [US2] `web/src/pages/VisitPhotoFields.tsx`와 `web/src/pages/VisitLogFormPage.tsx`에 저장된 사진의 "삭제"와 확인 창(007의 기록 삭제 확인 창과 같은 모양)을 추가한다(research R9, R10): 204와 404면 그 사진을 화면에서 없애고, 그 밖의 실패면 창을 닫고 사진 안내에 문구를 보인다. 응답 전에는 R10의 버튼이 비활성이다. 새 기록에서도 기록을 저장한 뒤에는 저장된 사진의 "삭제"를 보인다. T034가 통과한다

### 시나리오 테스트

- [X] T038 [P] [US2] 서버 `src/test/java/estate/listing/VisitPhotoTest.java`에 추가(FR-008, FR-009, SC-005): US2-1(세 장 가운데 둘째를 삭제하면 204이고 목록이 나머지 둘을 원래 순서로 담으며 그 파일만 없고, 시계를 옮긴 뒤 삭제해도 기록의 `updatedAt`이 그대로이고 오래된 로그인이어도 재인증을 요구하지 않음), 삭제한 뒤 다시 업로드하면 맨 뒤에 붙음 (HTTP, 기존 파일)
- [X] T039 [P] [US2] 화면 `web/tests/unit/visit-photo.test.tsx`에 추가(FR-008, FR-021): US2-1(확인 창의 문구, 취소하면 요청 없음, 삭제하면 그 사진만 없어지고 입력한 값은 그대로), US2-2("빼기"는 확인 창 없이 없어지고 저장해도 업로드되지 않음), US2-3(404면 안내 없이 없어짐), US2-6(500과 네트워크 오류면 창이 닫히고 안내, 사진과 입력 유지, 다시 누를 수 있음), 응답 전 두 번 눌러도 요청 하나이고 "기록 저장", "사진 추가", "빼기", "삭제", "기록 삭제", "항목 편집"이 모두 비활성("항목 편집"이 있는 새 기록과 "기록 삭제"가 있는 수정 모드로 나눠 확인), 사진 안내가 사진을 삭제할 때 사라짐, 새 기록의 업로드가 실패한 뒤 이미 업로드한 사진에도 "삭제"가 있음 (웹 화면, 기존 파일)

**Checkpoint**: 작성자가 사진을 추가하고 삭제합니다. `PENDING_008`이 없어지고 전체 서버 테스트가 통과합니다. quickstart 12~14의 동작이 완성됩니다.

---

## Phase 5: User Story 3 - 기록, 매물, 가구를 삭제하면 사진도 삭제된다 (Priority: P2)

**Goal**: Foundational에서 만든 삭제 연쇄가 업로드와 겹치거나 저장소가 멈춰도 spec대로 동작합니다.

**Independent Test**: 업로드와 삭제를 두 순서로 줄 세우고, 삭제가 롤백되거나 저장소가 실패할 때의 행과 파일을 확인합니다.

### 보안 경계 테스트 (구현과 다른 쪽이 작성)

- [X] T040 [US3] B5(삭제와 겹치는 몫)를 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`에 추가(FR-017, US3-7): 매물 행을 잠그고 기록 삭제, 그 기록에 업로드 순서면 204와 404이고 사진 행이 없으며 업로드한 파일 하나만 남음. 업로드, 기록 삭제 순서면 201과 204이고 행과 파일이 모두 없음. 매물 삭제도 두 순서가 같음. 가구 행을 잠그고 가구 삭제, 업로드 순서면 204와 403 `NO_HOUSEHOLD`이고 업로드한 파일 하나만 남음. 업로드, 가구 삭제 순서면 201과 204이고 행과 파일이 모두 없음. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, 기존 파일)
- [X] T041 [US3] B6(롤백과 저장소 장애 몫)를 `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`와 `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`에 추가(FR-015, FR-019, FR-020, FR-024, SC-007, US3-4, US3-5): 테스트 동안만 둔 트리거로 기록, 매물, 가구 행의 삭제를 실패시키면 사진 행과 파일이 모두 그대로이고 파일 삭제 호출이 없음. 파일 저장소가 실패하면 기록, 매물, 가구, 사진의 삭제가 모두 204이고 행이 없으며, 로그에 건수가 있고 오브젝트 키가 없음. 짝 표식이 다른 fingerprint이거나 없거나 표식 읽기가 실패하면 기록, 매물, 가구의 삭제가 모두 204이고 행이 없으며 파일은 모두 그대로이고 삭제 호출이 없으며 표식이 만들어지거나 바뀌지 않음. fingerprint 조회가 실패하는 `PhotoBucketPair`(연결을 주지 않는 `DataSource`의 `JdbcClient`로 만듦)를 넣어 직접 만든 `VisitPhotoFiles`의 `deleteOf`와 `deleteOne`을 트랜잭션 안에서 호출하면 예외가 밖으로 나와 롤백되고 사진 행과 파일이 그대로이며 저장소 호출이 없음(네 삭제가 모두 이 두 메서드를 지남). 사진이 없는 기록의 `deleteOf`는 같은 `PhotoBucketPair`로도 예외 없이 끝남. 구현과 다른 쪽이 spec과 설계 문서에서 작성 (HTTP, fingerprint 조회 실패 사례만 서비스, 기존 파일)

### 확인과 시나리오 테스트

- [X] T042 [US3] `src/main/java/estate/listing/application/VisitPhotoFiles.java`의 커밋 뒤 삭제를 트랜잭션 안의 삭제로 바꾼 구현, 파일 삭제 실패를 삼키지 않는 구현, `src/main/java/estate/listing/application/VisitPhotoService.java`에서 잠근 뒤 기록을 다시 읽지 않는 구현에서 T040이나 T041이 실패하는지 변이로 확인하고 원래 코드로 복구한다. T040과 T041이 찾은 구현 결함이 있으면 이 작업에서 수정한다
- [X] T043 [P] [US3] 서버 `src/test/java/estate/listing/VisitPhotoTest.java`에 추가(FR-016, FR-020, SC-009, US3-6): 사진이 있는 기록을 남긴 member가 나가거나 제거된 뒤 owner의 목록에 그 사진 번호가 있고 보기가 됨(나간 사람의 거절은 T021이 봄). 파일 저장소가 모든 호출에서 실패하는 동안 매물 조회, 기록 목록, 사진 없는 기록 작성, 기록 수정, 기록 삭제가 모두 성공함 (HTTP, 기존 파일) (테스트 정리 뒤: 제거된 뒤 owner의 목록을 보던 사례 `photoStaysAfterMemberRemoval`은 삭제했다. 제거 뒤 남은 사람의 보기는 `VisitPhotoSecurityTest.removedMemberCannotView`, 제거 뒤의 사진 행과 파일은 `LockOrderSecurityTest.memberRemovalAfterUploadKeepsPhoto`, 목록의 사진 번호는 나가기 사례 `photoStaysAfterMemberLeaves`가 확인한다. 제거와 나가기는 둘 다 작성자만 비우고 사진은 바꾸지 않는다)

**Checkpoint**: 삭제와 나가기가 사진이 있는 상태로도 spec대로 동작합니다. quickstart 15~18의 동작이 완성됩니다.

---

## Phase 6: User Story 4 - 남은 사진 파일을 하루 한 번 정리한다 (Priority: P3)

**Goal**: 어느 기록에도 붙지 않은 채 하루가 지난 파일만 삭제합니다.

**Independent Test**: 세 종류의 파일을 두고 정리를 실행해 하루가 지난 붙지 않은 파일만 없어지는지 확인합니다.

- [X] T044 [US4] B11: `src/test/java/estate/listing/VisitPhotoCleanupTest.java`(FR-018, FR-019, FR-023, SC-006, SC-007, US4-1~US4-5): 정리 메서드를 직접 호출한다. 상한은 이 클래스의 속성으로 1,001로 두고, 따로 적지 않은 사례는 짝 표식이 이 데이터베이스의 fingerprint이고 행이 있는 사진이 하나 있다. 행이 있는 하루가 지난 파일, 행이 없는 24시간 된 파일(경계), 행이 없는 24시간에서 1초 모자란 파일 가운데 둘째만 없어짐. 여러 페이지에 걸친 파일을 끝까지 대조함. 첫 페이지에 삭제 대상이 있고 둘째 페이지의 목록 조회가 실패하거나, 데이터베이스 조회가 실패하면(테스트 동안만 테이블 이름을 바꿈) 삭제 호출이 없고 예외가 밖으로 나오지 않으며, 다음 실행이 삭제함. 두 묶음(1,000개와 1개) 가운데 첫 묶음의 삭제가 실패하면 그 묶음의 파일은 모두 남고 다음 묶음은 삭제되며, 다음 실행이 남은 것을 삭제함. 짝이 맞으면 행이 하나도 없어도 대상을 삭제함. 표식이 다른 fingerprint이면 삭제 호출이 없고 표식이 그대로이며, WARN 한 줄에 버킷이 다른 데이터베이스와 짝지어져 있다는 것만 있고 대상 수와 두 fingerprint의 값이 없음. 이어서 표식을 삭제하고 실행하면 이 데이터베이스의 fingerprint로 표식을 만들고 대상을 삭제함(앞 실행의 결과를 기억하지 않음). 표식이 없으면 만들고 진행함. 표식을 만든 직후 다른 fingerprint로 바뀌면 삭제하지 않음. 표식을 읽지 못하면 삭제 호출이 없고 예외가 밖으로 나오지 않음. fingerprint 조회가 실패하는 `JdbcClient`(연결을 주지 않는 `DataSource`로 만듦)와 가짜 저장소로 `PhotoBucketPair`를 직접 만들어 호출하면 표식을 읽지 못한 때와 같은 예외이고 저장소에 아무것도 쓰지 않음(업로드와 정리가 그 예외를 다루는 것은 표식 읽기 실패 사례가 확인함). 짝이 맞아 삭제한 실행 뒤에 표식을 다른 fingerprint로 바꾸면 다음 실행은 삭제하지 않음(실행마다 표식을 읽음). 하루가 지난 표식도 삭제되지 않고 대상 수에 들지 않음. 대상이 상한을 하나 넘으면 아무것도 삭제하지 않고, 상한과 같으면 모두 삭제함. 상한에 걸린 실행의 로그는 WARN이고 대상 수만 있으며 오브젝트 키가 없음. 삭제를 시작한 실행의 로그에 삭제한 수와 삭제하지 못한 수가 있고 오브젝트 키가 없음. `application.yml`만으로 푼 예약의 기본 시각이 매일 04:00이고 시간대가 Asia/Seoul이며(다음 실행 시각을 계산해 확인) 상한의 기본값이 100임(`ApplicationYml` 사용). `cleanup-cron`이 `-`인 컨텍스트(통합 테스트의 속성)에는 예약 처리기가 있어도 `cleanUp`의 예약이 등록되지 않음(`ScheduledTaskHolder`의 목록에 없음). 구현과 다른 쪽이 spec과 설계 문서에서 작성 (서비스, 새 파일, 사유: 정리는 요청이 아니라 예약 작업이라 경로 테스트와 준비가 다름)
- [X] T045 [US4] `src/main/java/estate/listing/application/VisitPhotoFiles.java`에 `cleanUp()`(`@Scheduled(cron = "${estate.photos.cleanup-cron}", zone = "Asia/Seoul")`)을 만든다. 순서는 research R7의 표와 같다: `PhotoBucketPair`로 짝을 확인하고, 맞지 않거나 읽지 못하면 삭제하지 않고 끝낸다(짝이 맞지 않는다는 WARN은 `PhotoBucketPair`가 남긴 한 줄뿐). 표식의 키를 제외한 목록의 모든 페이지에서 주입한 `Clock`에서 24시간을 뺀 시각이거나 그보다 이른 파일만 골라 그 키의 행을 한 번에 조회하고 행이 없는 키를 모은다. 목록이나 행 조회가 실패하면 삭제하지 않고 끝낸다. 대상이 `cleanup-max-delete`를 넘으면 대상 수만 WARN으로 남기고 끝낸다. 그다음 1,000개씩 묶어 `PhotoStore`의 묶음 삭제를 호출하고, 묶음 하나가 실패하면 남기고 다음 묶음을 이어 간다. T044가 통과한다. 짝 확인, 만든 표식을 다시 읽는 확인, 표식 키의 제외, 행 조회, 24시간 조건, 상한 확인을 하나씩 삭제한 구현과 페이지마다 바로 삭제하는 구현에서 T044가 실패하는지 변이로 확인하고 원래 코드로 복구한다

**Checkpoint**: 네 스토리가 모두 동작합니다.

---

## Phase 7: Polish & Cross-Cutting Concerns

**Purpose**: 대표 흐름, 전체 테스트, 테스트 정리, 점검과 리뷰, 화면 확인

- [X] T046 Playwright `web/tests/e2e/visit-photo.spec.ts`(FR-001, FR-002, FR-004, FR-006~FR-008, FR-022, SC-001, SC-002, SC-010, US1-2, US1-5, US1-6, US1-8, US1-12, US2-1): 브라우저의 `canvas`로 만든 그림에 가짜 메타데이터 글자와 회전 정보를 넣어 사용한다. owner가 회전 정보가 있는 JPEG, 가로 4,000과 세로 3,000의 PNG, 사진이 아닌 파일을 함께 골라 저장하면 앞의 둘만 추가되고 안내가 보이며, 매물 상세에 두 장이 순서대로 보인다. 보기 경로로 받은 첫 사진은 가로와 세로가 바뀌어 바로 서 있고 둘째는 2,048과 1,536이며, 둘 다 가짜 글자가 없다. 사진을 누르면 새 탭에 그림이 보이고(세션 쿠키가 새 탭의 요청에도 전송됨) 매물 상세는 그대로다. member가 두 장을 보고, owner가 수정 모드에서 한 장을 삭제하면 한 장이 남는다. 사진 10장이 있는 매물 상세, 작성, 수정, 사진 삭제 확인 창, 업로드 실패 안내가 보이는 작성 화면(업로드 요청만 실패시킴)이 360px에서 `web/tests/e2e/support.ts`의 `expectMobileLayout`을 통과한다(비활성인 버튼은 007이 추가한 인자로 제외) (전체 흐름, 새 파일, 사유: 사진 흐름을 검증하는 기존 e2e 파일이 없음)
- [X] T047 전체 테스트 `./gradlew test --rerun`, `cd web && npx vitest run`, `./gradlew bootJar` 뒤 `cd web && npm run e2e`가 모두 통과한다 (결과: 2026-12-26에 최종 리뷰 반영 뒤의 커밋에서 서버 전체 1,370건 실패 0 건너뜀 1, 화면 24개 파일 883건 통과, `./gradlew bootJar` 뒤 e2e 15건 통과. 그 뒤 Garage 준비 스크립트와 문서만 바뀌어 e2e를 다시 실행했고 15건 통과)
- [X] T048 테스트 정리(`docs/test-policy.md` 규칙 6, `test-value` 스킬의 정리 단계): 008이 추가한 테스트의 반복한 경계값과 복사한 헬퍼를 정리하고 정리 전후를 `unique-kills`로 비교한다. 보안 경계 테스트(B1~B11)는 삭제와 병합 대상이 아니다. 정리 전후를 측정하는 패키지는 `estate.listing`과 `estate.common`이고 테스트 폴더는 `src/test/java/estate/listing/`, `src/test/java/estate/common/`이다(`web/tests/unit/`은 변이로 측정하지 않음. `src/test/java/estate/schema/ListingSchemaTest.java`는 마이그레이션의 제약을 검증해 변이에 드러나지 않으므로 정리 전의 제약 사례가 모두 남았는지 직접 대조함). 정리 대상은 `src/test/java/estate/listing/VisitPhotoTest.java`, `src/test/java/estate/listing/photo/PhotoPropertiesTest.java`, `src/test/java/estate/common/crypto/ColumnCipherTest.java`, `src/test/java/estate/schema/ListingSchemaTest.java`, `src/test/java/estate/support/FakePhotoStore.java`, `src/test/java/estate/support/Jpegs.java`, `src/test/java/estate/support/VisitPhotos.java`, `src/test/java/estate/support/ApplicationYml.java`, `web/tests/unit/visit-photo.test.tsx`이고, 보안 경계 테스트 파일(`src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`, `src/test/java/estate/listing/security/LockOrderSecurityTest.java`, `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`, `src/test/java/estate/listing/photo/JpegMetadataTest.java`, `src/test/java/estate/listing/photo/S3PhotoStoreTest.java`, `src/test/java/estate/listing/VisitPhotoCleanupTest.java`, `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`, `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java`, `web/tests/unit/listing-security.test.tsx`)은 복사한 헬퍼를 공유 위치로 옮기는 것만 하며, 이 파일을 수정하게 되면 구현과 다른 쪽이 수정한다 (단위와 서비스와 HTTP와 웹 화면, 기존 파일) (결과: 서버는 `VisitPhotoTest`의 두 사례를 삭제해 13건에서 11건이 됐다. `newPhotoFollowsTheSavedOnes`가 보던 순서는 `photoUploadedAfterDeletionIsLast`가 확인하고, `photoStaysAfterMemberRemoval`이 보던 것은 T043에 적은 세 사례가 확인한다. 그림 비교, 삭제 확인, 바이트를 글자로 바꾸는 도우미를 `src/test/java/estate/support/`로 옮겼다. 화면은 `visit-photo.test.tsx`의 다섯 사례를 남은 네 사례가 이어받아 35건에서 30건이 됐다. "읽을 수 없는 파일과 사진을 함께 고르면"과 "저장된 여덟 장에 읽을 수 없는 파일 하나와 사진 세 장을 고르면"은 "저장된 여덟 장에 읽을 수 없는 파일 하나와 사진 두 장을 고르면"이, "저장된 사진이 여덟 장이면 고른 세 장 가운데 앞의 두 장만"은 "저장된 여덟 장에 사진 세 장과 읽을 수 없는 파일을 이 순서로 고르면"이, "매물 상세의 사진을 누르면"은 "매물 상세의 두 사람의 기록마다"가, "수정 화면의 저장된 사진을 누르면"은 "수정 화면의 저장된 사진은 보기 경로를 새 탭으로 여는 링크이고"가 이어받았다. 순서 확인과 사진 삭제 확인 도우미는 `web/tests/unit/`의 공유 파일로 옮겼다. `unique-kills compare`는 변이 302개에서 검출 286개로 전후가 같고 손실이 없다. `JpegMetadata`는 변이마다 통합 테스트 열세 클래스를 돌리면 대상 하나의 시간 상한을 넘겨 `JpegMetadataTest`, `VisitPhotoTest`, `VisitPhotoSecurityTest` 세 클래스로 쟀다. 손으로 넣은 변이는 서버 9개와 화면 10개를 남은 테스트가 모두 잡았다. `PhotoPropertiesTest`, `ColumnCipherTest`, `ListingSchemaTest`(21건), `ApplicationYml`은 바꾸지 않았다)
- [X] T049 커밋 전 점검: 스테이징한 뒤 공개 저장소 점검 명령을 실행하고, 이미지 파일, 실제 단지 이름, 실제 주소, 관심 지역 이름, 인증키, 파일 저장소의 접근 키, 실제 이메일이 저장소 파일에 없는지 검색한다(값이 아니라 위치만 출력, constitution III) (결과: 브랜치가 바꾼 파일에 이미지 파일이 없고 저장소 전체에 비트맵 이미지가 없다. 더한 줄에서 키와 이메일의 꼴로 걸린 여섯 곳은 자리표시와 테스트용 가짜 값이었다. 커밋마다 공개 저장소 점검을 실행했다)
- [X] T050 최종 리뷰 전 검사: 여기까지의 변경을 커밋하고 `scripts/verify/pre-review --branch`가 통과한다. 결과 파일의 경로를 T051의 리뷰어에게 전달한다 (결과: 2026-12-26에 통과. 최종 리뷰 반영 뒤에는 머지할 마지막 커밋에서 다시 실행한다)
- [X] T051 브랜치 최종 리뷰: 기능 브랜치 전체를 spec, plan, research, tasks, contracts와 대조한다(CLAUDE.md 구현 절, `docs/review-criteria.md`). `scripts/test-value/mutate-changed`의 결과를 테스트 검증력 점검과 대조한다. 잠금과 파일 저장소 호출의 순서, 삭제 연쇄의 빠진 곳, 정리가 붙어 있는 파일을 삭제할 수 있는 경로(두 장치와 막지 못하는 틈 넷), 짝 표식을 확인하지 않고 사진 파일을 저장하거나 삭제하거나 정리하는 경로, e2e용이 아닌 버킷을 비울 수 있는 경로, 오브젝트 키가 로그로 나가는 경로를 함께 본다. 리뷰가 지적한 것을 반영하거나 판단과 근거를 기록한다 (결과: 리뷰어 셋 모두 승인이었고 Critical과 Important 지적은 없었다. Minor 지적에서 반영한 것: Garage 준비 스크립트가 세 버킷(원본 응답, 개발용 사진, e2e용 사진) 가운데 이름이 겹친 것을 거절, 업로드 상한과 시간 상한의 기본값과 `max-swallow-size`가 업로드 상한보다 큰지를 확인하는 사례, research R6, R7, R8, R12의 문장, 이 문서의 조사와 결과 기록. 코드를 바꾸지 않고 문서에 적은 것: 정리는 표식을 뺀 모든 오브젝트를 사진 파일로 보므로 사진 버킷에는 사진과 표식만 둔다(R7), 삭제 뒤 표식을 읽지 못해 파일을 남긴 경고는 종류를 "짝 확인 실패"로만 적는다(R6). 반영분은 리뷰어 둘이 두 차례 검토해 두 번 모두 승인했다)
- [X] T052 quickstart의 "가짜 로그인으로 확인하기"를 따라 앱을 e2e 프로필로 띄워 1~18과, 정리가 실행된 뒤에도 붙어 있는 사진이 그대로 보이는지 확인한다 (결과: 2026-12-26에 1~18이 모두 기대대로였고, 정리가 두 번 실행된 뒤에도 나간 구성원의 사진이 보였다. 9~11은 저장소를 멈추지 않고 브라우저에서 요청을 가로채 확인했다. 정리 뒤의 확인에 쓴 사진은 올린 지 하루가 안 돼, 행이 있는 파일을 남기는 규칙까지는 이 확인으로 가르지 못한다. 그 규칙은 `VisitPhotoCleanupTest`가 확인한다)
- [ ] T053 사용자가 실제 구글 두 계정으로 quickstart "화면에서 확인하기" 1~18을 확인한다(사용자 작업). 위치 정보가 있는 휴대폰 사진을 사용하고, 로컬 `.env`에 사진 버킷의 키 둘을 먼저 넣는다. 결과를 기록한다 (넘김: 저장소 소유자가 머지 뒤에 확인)
- [X] T054 T051~T053에서 바뀐 것을 모두 커밋한 뒤 `docs/backlog.md`의 008 상태를 완료로 바꾸고, 휴대폰에서만 확인되는 것(quickstart 19~21)을 1단계 출시(`main` 머지) 전에 확인해야 한다고 같은 문서의 008 자리에 적어 커밋한다(머지 직전). `tasks.md`의 T054 완료 표시도 이 커밋에 넣는다. `develop/v1` 위로 rebase할 것이 있으면 이 커밋 전에 한다

**머지 조건**: T054의 커밋에서 `scripts/verify/pre-review --branch`를 다시 실행해 통과해야 머지합니다. 머지 훅은 머지하는 마지막 커밋의 통과 기록을 확인하므로, 통과한 뒤에는 커밋하지 않고 머지합니다. 실패하면 수정해 커밋하고 다시 실행합니다. 머지한 뒤에는 백로그의 규칙대로 008 이슈에 머지 커밋 링크를 남기고 닫습니다. 완료 표시를 하려면 검사 뒤에 커밋해야 해 통과 기록이 마지막 커밋과 어긋나므로 작업 줄로 두지 않습니다.

---

## Dependencies & Execution Order

```mermaid
flowchart LR
  pre["구현 전 T001~T002"] --> setup["Setup T003~T007"]
  setup --> found["Foundational T008~T020"]
  found --> us1["US1 T021~T031"]
  us1 --> us2["US2 T032~T039"]
  us2 --> us3["US3 T040~T043"]
  us3 --> us4["US4 T044~T045"]
  us4 --> polish["Polish T046~T054"]
```

- T001은 005, 006, 007이 `develop/v1`에 머지된 뒤입니다. V8을 로컬 데이터베이스에 적용한 뒤에는 더 작은 번호의 마이그레이션을 추가할 수 없습니다.
- T004는 T006보다 먼저 합니다. `PhotoProperties`는 T006이 만드는 순간 `EstateApplication`의 `@ConfigurationPropertiesScan`으로 등록되어, 그때부터 설정이 없는 통합 테스트와 앱은 시작하지 않습니다. 같은 이유로 T007은 T006과 같은 커밋에 넣습니다. e2e의 통과는 저장소 빈을 등록하는 T014 뒤의 Checkpoint에서 확인합니다.
- T005는 T006이, T008은 T009가, T010과 T011은 T013이, T012는 T014가 생길 때까지 컴파일되지 않거나 실패합니다. 이름은 research R1의 표를 따릅니다. T013은 T010과 T011 뒤에 합니다.
- T015는 T009(테이블)와 T014(`PhotoStore`)에, T016은 T015에, T017은 T015와 T016에, T018은 T017에 기댑니다. T044는 T015와 T016에 기댑니다.
- 테스트를 먼저 작성하는 작업(T017, T021~T023, T032~T034, T044)은 그 단계의 구현이 생길 때까지 실패합니다. T040과 T041은 Foundational과 US1과 US2의 구현이 이미 있어 바로 통과할 수 있고, T042의 변이로 테스트가 맞는지 확인합니다.
- US2는 US1의 서비스와 작성 화면에, US3은 US1의 업로드와 US2의 삭제에 기댑니다. US4는 Foundational에만 기대므로 US1 뒤 아무 때나 할 수 있습니다.
- `LockOrderSecurityTest`를 수정하는 T022, T033, T040, `VisitPhotoSecurityTest`를 수정하는 T021, T032, `listing-security.test.tsx`를 수정하는 T020, T023, T034는 같은 파일이라 차례로 합니다.
- 009가 같은 자리(`ListingService.delete`, `HouseholdListings`)를 바꾸므로 008을 먼저 머지합니다.
- T048(테스트 정리) 뒤나 T051~T053에서 코드나 테스트가 바뀌면 T054 전에 T047(전체 테스트와 e2e)을 다시 실행합니다.

## Parallel Example

```text
# Foundational에서 함께
T010 바이트 암호화 테스트   T011 메타데이터 테스트   T012 저장소 어댑터 테스트   T019 화면 함수   T020 화면 테스트 준비

# US1 보안 경계 테스트를 구현과 다른 쪽이 작성
T021 서버 경계   T023 화면(T022는 T021 뒤에)

# US1 구현이 끝난 뒤 함께
T030 서버 시나리오   T031 화면 시나리오
```

## Implementation Strategy

1. T001(설계 문서 수정 머지와 rebase)과 T002를 마칩니다.
2. Setup과 Foundational을 마칩니다. 여기서 앞 기능의 전체 테스트와 e2e가 그대로 통과하는지 확인합니다.
3. US1을 마치면 사진을 추가하고 함께 볼 수 있습니다(MVP 확인 지점, 아직 머지하지 않음).
4. US2, US3, US4를 차례로 마칩니다. US2 끝에서 `PENDING_008`이 없어졌는지 확인합니다.
5. Polish에서 e2e, 전체 테스트, 테스트 정리, 점검, 최종 리뷰, 화면 확인, 백로그 완료 커밋을 마치고, 그 커밋에서 `scripts/verify/pre-review --branch`를 통과시킨 뒤 `develop/v1`에 머지합니다.
