# Implementation Plan: 011 성능과 여러 대 실행 개선

**Branch**: `011-performance-multi-instance` | **Date**: 2026-12-27 | **Spec**: [spec.md](spec.md)

**Input**: Feature specification from `/specs/011-performance-multi-instance/spec.md`

## Summary

측정에서 문제로 나온 다섯을 수정합니다. 실거래 수집의 실행 전체를 알림 발송이 사용하는 것과 같은 권고 잠금으로 감싸 여러 서버에서 한 번만 실행하고, 예약 작업의 스레드를 셋으로 늘려 수집과 발송이 서로 기다리지 않게 합니다. 화면이 사진과 함께 긴 변 384픽셀의 축소본을 만들어 한 요청으로 업로드하고, 작은 그림 자리에 축소본을 보입니다. 이름에 해시가 있는 화면 파일은 브라우저가 1년 보관하게 합니다. 지도 상한은 코드를 수정하지 않고 여러 대로 실행할 때의 조건으로 적습니다. 새 테이블, 마이그레이션, 의존성, 환경 변수, 화면, 문구는 없고 새 API 경로는 축소본 보기 하나입니다. 기술 판단과 근거는 [research.md](research.md)에 있습니다.

| 수정할 것 | 방법 | 근거 |
|---|---|---|
| 여러 서버의 수집이 겹침 | 권고 잠금 3001을 획득한 서버만 수집 | [R2](research.md#r2-수집-잠금) |
| 수집과 알림 발송이 서로 기다림 | `spring.task.scheduling.pool.size: 3` | [R3](research.md#r3-예약-작업의-스레드) |
| 화면 파일을 매번 다시 다운로드함 | `/assets/`를 1년 보관, 만료 필터가 `/assets/`를 건너뜀 | [R4](research.md#r4-화면-파일의-보관) |
| 매물 상세의 사진이 무거움 | 축소본을 함께 저장하고 새 경로로 보임 | [R5](research.md#r5-축소본-만들기와-저장), [R6](research.md#r6-축소본-보기-삭제-정리), [R7](research.md#r7-화면) |
| 지도 상한을 서버마다 따로 셈 | 서버 수로 나눈 값을 설정하는 조건 | [R8](research.md#r8-여러-대로-실행할-때의-조건) |

## Technical Context

**Language/Version**: Java 25(서버와 측정 도구), TypeScript(웹 화면), Node 24 LTS 이상(웹 빌드와 측정 도구). 010과 같습니다

**Primary Dependencies**: 010과 같습니다(Spring Boot 4.1.2, Spring Session JDBC, `JdbcClient`, AWS SDK S3, React, Vite). 새 의존성은 없습니다

**Storage**: PostgreSQL 18(마이그레이션 없음. 마지막은 V10), S3 호환 저장소의 사진 버킷(축소본 파일 추가, [data-model.md](data-model.md))

**Testing**: [테스트 작성 규칙](../../docs/test-policy.md)의 공통 방식. 데이터베이스가 걸린 테스트는 Testcontainers의 PostgreSQL, 사진 저장소는 `FakePhotoStore`, 축소본 만들기는 Playwright의 Chromium. 두 대와 부하의 확인은 `scripts/perf/`로 하는 손 확인입니다

**Target Platform**: 서버는 JVM 하나가 기본이고, 조건을 지키면 여러 대로 실행할 수 있습니다. 화면은 휴대폰 웹 브라우저입니다

**Project Type**: 웹 서비스(API 서버와 같은 주소에서 서비스하는 SPA)

**Performance Goals**: 매물 상세가 다운로드하는 사진 5MB 이하(사진 열 장, SC-004), 다시 열 때 화면 파일 0바이트(SC-005), 메일 1,000통을 보내는 동안에도 수집이 5초 안에 시작(SC-003), 방문 알림과 거래 알림이 발송 간격의 세 배 안에 접수(SC-002)

**Constraints**: 겹친 수집에서 이력 중복 0, 성공을 실패로 바꾸지 않음(FR-001), 축소본의 권한 확인은 사진과 같은 코드(FR-014), 서버는 그림을 풀지 않음(008), 축소본을 사용할 수 없어도 업로드는 성공(FR-012), 정리가 정상 축소본을 삭제하지 않음(FR-016), 보관하는 응답에 쿠키 없음(FR-021), 업로드 용량 상한은 그대로

**Scale/Scope**: API 경로 하나 추가와 하나의 본문 확장, 예약 작업 셋, 화면 컴포넌트 하나와 사진 만들기 함수 하나, 측정 도구 열다섯 파일, 새 결정 기록 둘

## 설정

추가하는 환경 변수가 없습니다. `application.yml`에 값 하나를 추가합니다.

| 설정 | 값 | 바꿀 때 |
|---|---|---|
| `spring.task.scheduling.pool.size` | 3 | 예약 작업을 추가하거나 뺄 때 그 수에 맞춤 |

축소본의 긴 변(384픽셀)과 권고 잠금 번호(3001)는 설정이 아니라 코드의 상수입니다. 사진 정리의 상한(`estate.photos.cleanup-max-delete`)과 업로드 상한(`estate.photos.max-upload-size`)의 기본값은 바꾸지 않습니다.

## Constitution Check

*GATE: Must pass before Phase 0 research. Re-check after Phase 1 design.*

| 원칙 | 점검 질문에 대한 답 | 판정 |
|---|---|---|
| I. 공식 API만 사용 | 새로 읽는 외부 데이터가 없습니다. 측정 도구의 실거래 API는 로컬 가짜 서버이고 실제 API를 호출하지 않습니다 | 통과 |
| II. 자체 화면 입력 | 입력이 바뀌지 않습니다. 작은 그림이 바뀐 화면을 Playwright로 360px에서 확인합니다 | 통과 |
| III. 실제 데이터를 저장소에 두지 않음 | 측정 도구는 가짜 단지, 가짜 지역 코드 99999, 코드로 만든 사진, `example.com` 주소만 사용합니다. 측정용 키는 실행할 때 만들어 저장소에 넣지 않습니다. 커밋 전 점검은 tasks에 둡니다 | 통과 |
| IV. 설계 문서를 따름 | 바뀌는 자리를 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 스물다섯 행에 모았고 새 결정 기록 0018, 0019를 포함해 구현 전에 `docs/*` 브랜치에서 먼저 수정합니다. 0019와 개선 후보의 "수정한 뒤" 값만 구현 뒤 기능 브랜치에서 적습니다 | 조건부 통과(구현 전 `docs/*` 브랜치 머지가 조건) |
| V. 기능마다 테스트 | acceptance마다 테스트나 번호 붙은 손 확인을 둡니다(tasks에서 짝지음). 보안 경계 테스트 여덟 묶음([research R10](research.md#r10-테스트-방식과-보안-경계-테스트-대상))은 구현과 다른 쪽이 작성합니다. 수집 잠금은 실제 PostgreSQL로 확인하고 잠금을 뺀 변이가 실패하는지 봅니다 | 통과 |
| VI. 결정 없이 미리 만들지 않음 | Redis, 호출 횟수 합산, 세션 저장소 변경, 인덱스, 메일 동시 발송, 지도 상한의 공유 저장소를 만들지 않습니다. 권고 잠금의 공통 코드는 사용하는 곳이 둘이라 옮기고, 인터페이스는 두지 않습니다 | 통과 |
| 기술 제약 | Java 25, Spring Boot 4.1, PostgreSQL, React를 그대로 사용하고 Kafka, Redis, Kubernetes를 사용하지 않습니다 | 통과 |

Phase 1 설계 뒤 다시 확인했습니다. 계약은 008의 권한 표기를 그대로 사용하고 새 경로 하나만 추가합니다. data-model에 새 테이블이 없습니다. quickstart와 계약에는 실제 데이터가 없습니다. 원칙 IV의 조건은 위반이 아니라 순서 조건이라 Complexity Tracking은 비워 둡니다.

## Project Structure

### Documentation (this feature)

```text
specs/011-performance-multi-instance/
├── spec.md
├── plan.md              # 이 파일
├── research.md          # 기술 판단과 근거, 설계 문서와 달라진 것
├── data-model.md        # 사진 버킷의 축소본 파일, 권고 잠금 번호
├── quickstart.md        # 화면 확인, 수정한 뒤 다시 측정하기, 실제 계정 확인
├── contracts/
│   └── openapi.yaml     # 업로드 본문과 축소본 보기
├── checklists/
│   └── requirements.md
└── tasks.md             # /speckit-tasks가 만듦
```

### Source Code (repository root)

```text
src/main/java/estate/
├── common/
│   ├── AdvisoryLock.java                      # 새 파일. 알림 발송에서 옮긴 권고 잠금
│   └── web/SpaResourceConfig.java             # /assets/ 핸들러
├── notification/application/NotificationRun.java   # 공통 권고 잠금 사용(동작은 그대로)
├── trade/collect/
│   ├── CollectionRun.java                     # 권고 잠금, 건너뛴 로그
│   └── SchedulingConfiguration.java           # 주석(겹침을 막는 방법)
├── user/security/AbsoluteExpiryFilter.java    # /assets/를 건너뜀(디코딩한 경로로 판정)
└── listing/
    ├── photo/JpegMetadata.java                # 시작 자리와 긴 변 상한, 끝난 자리 반환
    ├── application/VisitPhotoService.java     # 축소본 저장과 보기
    ├── application/VisitPhotoFiles.java       # 축소본의 키, 삭제, 정리
    └── web/VisitPhotoController.java          # 축소본 보기 경로

src/main/resources/application.yml             # 스레드 수

src/test/java/estate/
├── support/                                   # Jpegs(이어 붙인 본문), VisitPhotos(사진마다의 파일 키 목록, 축소본이 있는 사진), 새 파일 AdvisoryLocks
├── trade/collect/CollectionScheduleTest.java  # 수집 잠금, 예약 작업의 스레드
├── notification/NotificationRunTest.java      # 수집 도중의 발송
├── common/web/SpaResourceConfigTest.java      # B7(실제 서버로도 요청)
├── listing/                                   # VisitPhotoTest, VisitPhotoCleanupTest(B5), photo/JpegMetadataTest(B3)
├── listing/security/                          # VisitPhotoSecurityTest(B1, B2, B3, B4, B6), DeleteCascadeSecurityTest(B6), LockOrderSecurityTest
└── household/security/                        # HouseholdDeletionCascadeSecurityTest(B6), AccessAnnotationSecurityTest(B8)

web/
├── src/
│   ├── photo.ts                               # 축소본 만들기
│   ├── api/client.ts                          # 축소본 주소
│   └── pages/VisitPhoto.tsx                   # 작은 그림의 주소
└── tests/
    ├── unit/visit-photo.test.tsx, unit/listing-page.tsx
    └── e2e/visit-photo.spec.ts, e2e/login.spec.ts

scripts/perf/                                  # 새 폴더. perf.sh, Load.java, Photos.java, lib.mjs, sessions.mjs, screen.mjs,
                                               # two-servers.mjs, fake-servers.mjs, proxy.mjs, sql/(alerts, collect-dup, explain, seed, session-rows, visit)
docs/                                          # 구현 전에 docs/* 브랜치에서(표 스물다섯 행), 수정한 뒤 값은 이 브랜치에서
```

**Structure Decision**: 새 모듈이나 최상위 패키지는 없습니다. 권고 잠금은 거래 모듈과 알림 모듈이 함께 사용하므로 공통 라이브러리(`estate.common`)에 둡니다. 축소본은 매물과 기록 모듈 안에서 사진 코드가 맡습니다. 측정 도구는 앱에 들어가지 않는 스크립트라 `scripts/` 아래에 둡니다.

## 테스트 계층 배분

[테스트 작성 규칙](../../docs/test-policy.md#테스트-계층-배분-표)의 표입니다.

| 계층 | 이 기능에서 검증하는 것 | 추가할 기존 클래스 또는 새 파일 |
|---|---|---|
| 단위 | 이어 붙인 본문의 해석 경계, 축소본의 크기 상한과 메타데이터 삭제, 큰 본문의 시간(B3) | 기존 `src/test/java/estate/listing/photo/JpegMetadataTest.java` |
| 서비스 | 수집 잠금의 순서와 해제, 건너뛴 로그, 예약 작업 셋의 동시 실행, 수집 도중의 거래 알림, 축소본의 정리(B5) | 기존 `src/test/java/estate/trade/collect/CollectionScheduleTest.java`, `src/test/java/estate/notification/NotificationRunTest.java`, `src/test/java/estate/listing/VisitPhotoCleanupTest.java`. 지원 코드는 새 파일 `src/test/java/estate/support/AdvisoryLocks.java`(사유: 권고 잠금을 세고 붙잡는 도우미를 수집과 알림의 테스트가 함께 사용함) |
| HTTP | 축소본의 업로드와 보기와 실패(대표 사례), 권한과 암호화와 저장 실패와 머리글과 삭제 연쇄(B1, B2, B4, B6), 화면 파일의 보관(B7), 계약 대조(B8) | 기존 `src/test/java/estate/listing/VisitPhotoTest.java`, `src/test/java/estate/listing/security/VisitPhotoSecurityTest.java`, `DeleteCascadeSecurityTest.java`, `LockOrderSecurityTest.java`, `src/test/java/estate/household/security/HouseholdDeletionCascadeSecurityTest.java`, `AccessAnnotationSecurityTest.java`, `src/test/java/estate/common/web/SpaResourceConfigTest.java` |
| 웹 화면 | 작은 그림은 축소본 주소, 링크는 사진 주소 | 기존 `web/tests/unit/visit-photo.test.tsx`(도우미는 `web/tests/unit/listing-page.tsx`) |
| 전체 흐름 | 브라우저가 만든 축소본의 크기와 비율, 축소본을 만들지 못해도 사진이 저장됨, 작은 그림이 축소본으로 보임, 360px, 화면을 다시 열 때 화면 파일을 요청하지 않음 | 기존 `web/tests/e2e/visit-photo.spec.ts`, `web/tests/e2e/login.spec.ts` |

여러 대 실행과 부하의 확인은 이 표에 없습니다. 자동 테스트가 아니라 [quickstart의 "수정한 뒤 다시 측정하기"](quickstart.md#수정한-뒤-다시-측정하기)로 사람이 실행합니다.

## 구현 전에 할 것

- `docs/*` 브랜치에서 [research의 "설계 문서와 달라진 것"](research.md#설계-문서와-달라진-것) 표 스물다섯 행을 먼저 수정해 머지하고, 이 브랜치를 그 위로 rebase합니다(constitution IV). 0019의 수정한 뒤 값은 이때 적지 않습니다.
- 이 폴더의 계약에 핸들러가 없는 연산이 하나 있어, `AccessAnnotationSecurityTest`가 임시 목록 없이는 실패합니다. 이 문서들을 커밋한 뒤 Setup의 첫 작업으로 목록을 둡니다.

## Complexity Tracking

위반이 없습니다.
