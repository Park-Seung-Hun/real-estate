# Data Model: 005 지도와 위치

이 기능은 테이블, 열, 마이그레이션을 추가하지 않습니다. 읽는 테이블의 열, 형식, 저장 방식의 기준은 설계 문서의 [데이터 모델: 매물과 기록](../../docs/architecture/data-model.md#매물과-기록)입니다. 좌표와 찾은 주소는 저장하지 않고([결정 기록 0015](../../docs/adr/0015-geocoder.md)), 하루 상한은 API 서버 메모리에서 셉니다([research R5](research.md#r5-하루-상한)). 새 마이그레이션 파일이 없으므로 Flyway의 마지막 버전은 004의 `V4__interest_listings.sql` 그대로입니다.

## 읽기만 하는 테이블

| 테이블 | 기준 절 | 읽는 열 | 읽는 방법 |
|---|---|---|---|
| `listing` | [`listing`](../../docs/architecture/data-model.md#listing) | `household_id`, `complex_id`, `address` | 004의 `ListingService.find`가 이 가구의 매물을 읽고 주소를 복호화합니다. 새 SQL이 없습니다 |
| `interest_complex` | [`interest_complex`](../../docs/architecture/data-model.md#interest_complex) | `(household_id, complex_id)` | 같은 메서드가 관심 단지인지 확인합니다 |

## 메모리에 두는 값

| 값 | 형식 | 규칙 |
|---|---|---|
| 세는 날짜 | 날짜 하나 | `Clock`과 Asia/Seoul로 구한 오늘. 오늘과 다르면 아래 횟수를 모두 비우고 오늘로 바꿉니다 |
| 사용자별 횟수 | 사용자 번호(long)마다 정수 | 0부터 `estate.geocoder.daily-limit-per-user`까지. 지오코더를 호출하기 전에 1 올리고, 상한이면 올리지 않고 거절합니다 |

- 서버를 다시 시작하면 비워집니다.
- 사용자가 탈퇴해도 그날의 횟수는 날짜가 바뀔 때 함께 비워집니다. 사용자 번호와 횟수 말고 다른 값은 담지 않습니다.

## 응답 값 `MapLocation`

저장하지 않는 값이고 계약은 [contracts/openapi.yaml](contracts/openapi.yaml)입니다.

| 필드 | 형식 | 규칙 |
|---|---|---|
| `result` | `FOUND`, `NOT_FOUND`, `LIMIT_EXCEEDED`, `UNAVAILABLE` | [research R3](research.md#r3-경로와-결과-값)의 표 |
| `lat`, `lng` | 숫자(위도, 경도) | `FOUND`일 때만 값, 아니면 null |
| `matchedAddress` | 문자열 | `FOUND`이고 지도 서비스가 전체 주소를 주었을 때만 값, 아니면 null |
| `mapKey` | 문자열 | `FOUND`일 때만 지도 표시 키, 아니면 null. 지오코더 키는 담지 않습니다 |
| `mapDomain` | 문자열 | `FOUND`이고 등록한 서비스 주소(`estate.geocoder.domain`)가 설정되어 있을 때만 그 값, 아니면 null |
