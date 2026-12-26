# Implementation Plan: 008 사진

**Branch**: `008-visit-photos` | **Date**: 2026-12-25 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/008-visit-photos/spec.md`

## Summary

가구 구성원이 자기 임장 기록에 사진을 추가하고 삭제하며 매물 상세에서 함께 보는 기능입니다. 매물과 기록 모듈(`estate.listing`)에 테이블 하나(`visit_photo`)와 경로 셋을 추가하고, 007의 기록 목록에 사진 번호를 추가합니다. 기록은 007 그대로 먼저 저장하고 사진은 한 장에 한 요청으로 업로드합니다. 화면이 사진을 바로 세우고 줄여 JPEG로 보내면, 서버가 그림을 풀지 않고 메타데이터 구간을 삭제한 뒤 암호화해 사진 버킷에 저장하고, 가구 행과 매물 행을 007과 같은 순서로 잠가 다시 확인한 다음 행을 저장합니다. 기록 삭제, 매물 삭제, 가구 삭제는 사진 행을 함께 삭제하고 커밋한 뒤 파일을 삭제하며, 남은 파일은 하루 한 번 대조해 정리합니다. 정리는 대상을 모두 모은 뒤 삭제하고, 사진 버킷이 다른 데이터베이스와 짝지어져 있거나 대상이 상한을 넘으면 삭제하지 않습니다. 짝은 버킷에 둔 표식으로 확인하고, 짝이 맞지 않으면 업로드도 저장하지 않으며 삭제 뒤의 파일 삭제도 하지 않습니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

## Technical Context

**Language/Version**: Java 25(서버), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드). 007과 같습니다

**Primary Dependencies**: 007과 같습니다(Spring Boot 4.1.2, Spring Security, Spring Data JPA, Flyway, React, React Router, Vite). 새 의존성은 없습니다. S3 호환 저장소는 003이 추가한 AWS SDK 2.59.4로 호출합니다

**Storage**: PostgreSQL 18. 008의 테이블은 `visit_photo`([data-model.md](data-model.md)), 마이그레이션 `V8__visit_photos.sql`. 사진 파일은 S3 호환 저장소의 사진 버킷(로컬은 003의 Garage)입니다. 새 환경 변수는 `ESTATE_PHOTO_S3_`로 시작하는 다섯 개이고 이 가운데 키 둘은 모든 환경에 필요합니다([research R8](research.md#r8-설정과-로컬-garage))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식. 파일 저장소는 어댑터만 Garage 컨테이너로, 나머지는 메모리 구현으로 확인합니다. 동시 요청은 007처럼 다른 연결의 행 잠금으로 줄을 세웁니다

**Target Platform**: 007과 같습니다(서버는 JVM 하나, 화면은 휴대폰 웹 브라우저)

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 사용자 두 명이라 처리량 목표는 없습니다. 사진 한 장은 긴 변 2,048픽셀이라 대개 1MB 안팎으로 예상합니다(측정하지 않은 추정). 작은 그림 자리에도 같은 크기를 다운로드하게 하는 것은 개선 후보에 적습니다

**Constraints**: 다른 가구의 사진은 없는 것과 같은 404(FR-012), 추가와 삭제는 작성자만(FR-010), 메타데이터가 저장되지 않음(FR-004), 사진과 오브젝트 키가 로그와 오류에 없음(FR-019), 파일 저장소가 멈춰도 기록과 매물은 동작(FR-020), 저장소를 호출하는 동안 행을 잠그지 않음(research R5), 사진 버킷이 다른 데이터베이스와 짝지어져 있거나 삭제 대상이 상한을 넘으면 정리가 삭제하지 않음(FR-023), 짝이 맞지 않으면 업로드를 저장하지 않고 삭제 뒤에도 파일을 남김(FR-024), 휴대폰 폭에서 가로 스크롤 없음(FR-022)

**Scale/Scope**: API 3개 추가와 1개 수정(기록 목록), 삭제 연쇄 3곳(기록, 매물, 가구), 예약 작업 1개, 화면 0개 추가와 3개 수정(임장 기록 작성, 임장 기록 수정, 매물 상세)

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 외부 자료를 가져오지 않습니다 | 통과 |
| II. 자체 화면 입력 | 사진은 서비스 화면에서 고릅니다. 바뀐 화면을 Playwright로 360px에서 가로 스크롤 없이 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 테스트 사진은 코드로 만든 작은 그림이고 이미지 파일을 저장소에 두지 않습니다. 파일 저장소의 접근 키는 환경 변수나 `.env`에 두고 `.env.example`에는 이름만 추가합니다. 테스트 키는 가짜 값입니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 저장소, 버킷, 키 형식, 암호화, 저장과 삭제의 순서, 하루 한 번 정리는 결정 기록 0012와 0014 그대로입니다. 계약은 API 공통 규칙을 따르고 data-model.md는 이 기능의 테이블만 적습니다. 용어는 설계 문서 지도의 용어 표를 따르고, 표에서 쓰지 않기로 한 이름을 문서와 코드 주석에 사용하지 않습니다. 백로그의 순서(007 다음, 같은 자리를 바꾸는 009보다 먼저)와 경계를 따르고 지도, 호가 이력, 알림을 만들지 않습니다. 설계 문서와 다르거나 설계 문서가 비워 둔 것(기록과 따로 업로드, 메타데이터, 장수와 크기, 삭제 연쇄에서 오브젝트 키를 넘기지 않음, 정리의 두 장치(버킷의 짝 표식, 한 실행의 상한)와 짝이 맞지 않는 업로드의 거절)은 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것)에 모았고 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트를 둡니다(tasks에서 짝지음). 보안 경계 테스트 열한 묶음([research R11](research.md#r11-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 데이터베이스가 걸린 테스트는 실제 PostgreSQL입니다. 휴대폰 브라우저에서만 확인되는 것은 사용자 확인 작업에 둡니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | 축소본, 사진 설명, 순서 바꾸기, 가구 전체의 장수 상한을 만들지 않습니다. `PhotoStore` 인터페이스는 C4 컴포넌트가 정한 아웃바운드 어댑터의 자리이고 테스트의 메모리 구현이 함께 사용합니다. 설정 아홉 개는 모두 이번에 사용합니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, JPA 기본에 잠금과 삭제 연쇄와 여러 행 조회만 SQL(결정 기록 0016), React(결정 기록 0017). 정리는 API 서버 안의 예약 작업입니다(결정 기록 0005, 0014) | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약의 경로 넷과 표기 넷은 [research R2](research.md#r2-업로드-방식과-경로)의 표와 같고, 다시 적은 007 경로의 `x-` 값은 007 계약과 같습니다. data-model의 유니크 제약은 설계 문서 수정 목록에 있습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/008-visit-photos/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 문구 표, 설계 문서와 달라진 것
├── data-model.md        # 008이 만드는 테이블 하나와 사진 파일, 짝 표식
├── quickstart.md        # 화면 확인 순서(두 계정, 가짜 로그인, 휴대폰)
├── contracts/
│   └── openapi.yaml     # 새 경로 셋과 007 경로 하나
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── common/
│   ├── crypto/ColumnCipher.java                # 바이트를 받는 메서드 추가
│   ├── storage/S3Clients.java                  # S3 호환 클라이언트 만들기(003에서 옮김, 새로 만듦)
│   └── web/ProblemCode.java                    # 코드 하나 추가
├── trade/raw/RawStoreConfiguration.java        # S3Clients 사용(동작은 그대로)
└── listing/
    ├── domain/
    │   ├── VisitPhoto.java                     # 새로 만듦
    │   └── VisitPhotoRepository.java           # 새로 만듦
    ├── photo/
    │   ├── PhotoProperties.java                # 새로 만듦
    │   ├── PhotoConfiguration.java             # 새로 만듦
    │   ├── PhotoStore.java                     # 새로 만듦
    │   ├── S3PhotoStore.java                   # 새로 만듦
    │   ├── PhotoBucketPair.java                # 버킷과 데이터베이스의 짝 표식 확인(새로 만듦)
    │   └── JpegMetadata.java                   # 새로 만듦
    ├── application/
    │   ├── VisitPhotoService.java              # 업로드, 보기, 사진 삭제(새로 만듦)
    │   ├── VisitPhotoFiles.java                # 행 삭제와 커밋 뒤 파일 삭제, 정리(새로 만듦)
    │   ├── VisitLogService.java                # 기록 삭제의 사진, 목록의 사진 번호, 확인 메서드 공유
    │   ├── ListingService.java                 # 매물 삭제의 사진
    │   └── HouseholdListings.java              # 가구 삭제의 사진
    └── web/VisitPhotoController.java           # 새 경로 셋(새로 만듦)
# 기록 목록 응답은 007의 screen/VisitLogScreenController.java에 필드 하나 추가

src/main/resources/
├── application.yml, application-local.yml, application-e2e.yml   # estate.photos, 읽지 않은 본문의 상한(application.yml)
└── db/migration/V8__visit_photos.sql           # 시퀀스, 테이블, 인덱스

src/test/java/estate/
├── support/                                    # FakePhotoStore, Jpegs, VisitPhotos, ApplicationYml(새로 만듦), GarageContainer, IntegrationTest, TestSupportConfiguration, LoginIntegrationTest
├── common/crypto/ColumnCipherTest.java         # 바이트 암호화
├── schema/ListingSchemaTest.java               # 새 제약
├── trade/collect/CollectionScheduleTest.java   # 도우미를 support로 옮김(검사는 그대로)
├── listing/
│   ├── photo/                                  # JpegMetadataTest, S3PhotoStoreTest, PhotoPropertiesTest(새로 만듦)
│   ├── VisitPhotoTest.java                     # 사진 시나리오(새로 만듦)
│   ├── VisitPhotoCleanupTest.java              # 정리(새로 만듦)
│   └── security/                               # VisitPhotoSecurityTest(새로 만듦), 잠금 순서, 삭제 연쇄
└── household/security/                         # 가구 삭제 연쇄, 계약 대조

web/
├── src/
│   ├── api/client.ts                           # 호출 둘, Blob 본문, 오류 코드, visitPhotoIds
│   ├── photo.ts                                # 사진을 바로 세우고 줄여 JPEG로(새로 만듦)
│   ├── styles/app.css                          # 사진 줄과 자리
│   └── pages/
│       ├── VisitPhoto.tsx                      # 저장된 사진 하나(새로 만듦)
│       ├── VisitPhotoFields.tsx                # 작성 화면의 사진 자리(새로 만듦)
│       ├── VisitLogFormPage.tsx                # 저장 뒤 업로드, 잠긴 입력란
│       └── VisitLogs.tsx                       # 기록 카드의 사진
├── scripts/e2e.sh                              # 사진 버킷 준비와 비우기, 키
└── tests/
    ├── unit/                                   # visit-photo(새로 만듦), listing-security, visit-log(모의 응답의 필드), api-mock(요청 머리글과 Blob 본문)
    └── e2e/visit-photo.spec.ts                 # 대표 흐름과 360px(새로 만듦)

scripts/garage-init.sh                          # API 서버용 키와 사진 버킷 권한, 버킷 생성 재시도, e2e용 버킷 비우기, 짝 표식 삭제
.env.example                                    # 키 둘의 이름
```

**Structure Decision**: 사진은 [C4 컴포넌트](../../docs/architecture/c4-component.md)가 매물과 기록 모듈로 정했으므로 `estate.listing`에 두고, 바깥 시스템을 호출하는 어댑터는 005의 `listing/geocoder`처럼 하위 패키지 `listing/photo`에 둡니다. 새 테스트 이름은 `008/`을 붙입니다. 005와 006이 같은 화면에 추가하는 지도, 호가, 비교 영역은 바꾸지 않습니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | JPEG의 구조와 크기 경계값, 메타데이터 삭제, 바이트 암호화, 설정의 빈 값과 비밀값 가리기 | 새 파일 `src/test/java/estate/listing/photo/JpegMetadataTest.java`(사유: JPEG를 다루는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/photo/PhotoPropertiesTest.java`(사유: 새 설정이고 `CollectorPropertiesTest`는 수집 설정만 다룸), 기존 `src/test/java/estate/common/crypto/ColumnCipherTest.java` |
| 서비스(실제 PostgreSQL, 실제 S3 호환 저장소) | 새 테이블의 제약, 파일 저장소 어댑터와 버킷 권한(B7, B10의 어댑터 몫), 정리와 두 장치(짝 표식, 상한. B11의 정리 몫). 정리는 요청이 아니라 메서드를 직접 호출함 | 기존 `src/test/java/estate/schema/ListingSchemaTest.java`, 새 파일 `src/test/java/estate/listing/photo/S3PhotoStoreTest.java`(사유: 사진 버킷 어댑터를 검증하는 기존 파일이 없고 `S3RawResponseStoreTest`는 다른 모듈의 어댑터임), 새 파일 `src/test/java/estate/listing/VisitPhotoCleanupTest.java`(사유: 정리는 요청이 아니라 예약 작업이라 경로 테스트와 준비가 다름), 새 지원 파일 `src/test/java/estate/support/ApplicationYml.java`(사유: `application.yml`만으로 설정값을 푸는 도우미가 `CollectionScheduleTest`의 private 메서드라 함께 사용할 수 없음), 기존 `src/test/java/estate/trade/collect/CollectionScheduleTest.java`(그 도우미를 옮김) |
| HTTP | 사진 시나리오, 삭제 연쇄, 저장소 장애, 큰 본문의 거절 응답, 짝이 맞지 않는 버킷의 업로드 거절과 삭제가 파일을 남기는 것. 보안 경계 B1~B3, B5~B7, B9, B10, B11의 업로드와 보기와 삭제 몫. 용량 상한의 경계값도 여기서 한 번 봄(용량은 요청 본문의 스트림을 읽으며 세므로 이보다 낮은 계층에 그 규칙만 따로 없음) | 새 파일 `src/test/java/estate/listing/VisitPhotoTest.java`(사유: 사진 경로를 검증하는 기존 파일이 없음), 새 파일 `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`(사유: 새 자원의 보안 경계 테스트를 구현 쪽 테스트와 따로 둠), 새 지원 파일 `src/test/java/estate/support/FakePhotoStore.java`, `Jpegs.java`, `VisitPhotos.java`(사유: 메모리 저장소와 테스트 사진과 사진 행을 다루는 공유 도우미가 없음), 기존 `src/test/java/estate/listing/security/LockOrderSecurityTest.java`, `src/test/java/estate/listing/security/DeleteCascadeSecurityTest.java`, `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`, `src/test/java/estate/household/security/AccessAnnotationSecurityTest.java` |
| 웹 화면 | 고르기, 업로드와 실패와 다시 업로드, 삭제, 목록의 사진, 응답 처리(B8) | 새 파일 `web/tests/unit/visit-photo.test.tsx`(사유: 사진 화면을 검증하는 기존 파일이 없고 007의 `visit-log.test.tsx`는 기록 입력을 다룸), 기존 `web/tests/unit/listing-security.test.tsx`, `web/tests/unit/visit-log.test.tsx`(모의 응답의 필드), `web/tests/unit/api-mock.ts` |
| 전체 흐름 | 실제 브라우저에서 사진을 줄여 업로드하고, 다른 구성원이 보고, 삭제하는 흐름 하나와 메타데이터 없음, 360px 가로 스크롤 | 새 파일 `web/tests/e2e/visit-photo.spec.ts`(사유: 사진 흐름을 검증하는 기존 e2e 파일이 없음) |

## 구현 전에 할 것

- 005, 006, 007이 `develop/v1`에 머지된 뒤 이 브랜치를 그 위로 rebase하고 시작합니다. 007의 클래스와 메서드 이름이 이 문서와 다르면 코드의 이름을 따르고, 이 폴더의 문서에서 이름만 맞춥니다.
- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표의 열여덟 행을 먼저 수정해 머지합니다(constitution IV, tasks T001).
- 008 계약이 브랜치에 들어온 때부터 계약 대조 테스트(`AccessAnnotationSecurityTest`)가 핸들러 없는 연산 셋 때문에 실패합니다. 첫 구현 단계에서 임시 목록을 두고, 마지막 경로가 생긴 단계에서 목록을 삭제합니다.
- 사진 행이 하나라도 있으면 기록 삭제가 외래 키에 걸리므로, 삭제 연쇄를 업로드보다 먼저 만듭니다(Foundational).
- 설정을 추가한 커밋부터 사진 버킷의 키가 없으면 앱이 시작하지 않습니다. `PhotoProperties`는 만드는 순간 `EstateApplication`의 `@ConfigurationPropertiesScan`으로 등록되기 때문입니다. 그래서 통합 테스트의 설정(tasks T004)을 먼저 추가하고, e2e 스크립트와 Garage 준비(T007)는 설정(T006)과 같은 커밋에 넣습니다. 로컬 `.env`에 키 둘을 추가하는 방법은 [quickstart](quickstart.md#준비물)에 있습니다.

## Complexity Tracking

위반이 없습니다.
