# Data Model: 006 호가 이력과 실거래 비교

이 기능은 테이블, 열, 인덱스, 마이그레이션을 추가하지 않습니다([research R7](research.md#r7-마이그레이션-없음)). 열과 형식의 기준은 설계 문서의 [데이터 모델: 매물과 기록](../../docs/architecture/data-model.md#매물과-기록)과 거래 영역의 [`trade`](../../docs/architecture/data-model.md#trade)입니다. 여기에는 이 기능이 그 테이블을 어떻게 읽고 쓰는지만 적습니다.

## 쓰는 테이블

| 테이블 | 기준 절 | 하는 일 | 규칙 |
|---|---|---|---|
| `asking_price` | [`asking_price`](../../docs/architecture/data-model.md#asking_price) | 호가 추가마다 한 행 삽입 | 이미 있는 행을 수정하거나 삭제하지 않습니다. 매물 행을 잠근 트랜잭션에서 삽입합니다. 삭제는 004의 매물 삭제와 가구 삭제뿐입니다 |

`listing`은 `for update`로 잠그기만 하고 값을 바꾸지 않습니다. `version`도 그대로입니다([research R2](research.md#r2-호가-추가의-순서와-잠금)).

## 읽는 테이블

| 테이블 | 읽는 것 | 순서 |
|---|---|---|
| `asking_price` | 매물 하나의 모든 호가 | `checked_on` 내림차순, `id` 내림차순. 첫 행이 현재 호가입니다 |
| `trade` | 단지 하나와 면적 하나의 최근 5년 유효한 거래 | 비교는 `deal_date`, `id` 내림차순으로 5행, 추이는 오름차순으로 전부 |
| `interest_complex` | 그 단지가 이 가구의 관심 단지인지 | 해당 없음 |

## 유효한 거래

저장하지 않고 조회할 때 구합니다. 규칙의 기준은 spec FR-009이고 근거는 [research R3](research.md#r3-유효한-거래)입니다. 계약일이 한국 시간 오늘 이하인 거래만 유효한 거래이고, 이 기능은 그 가운데 오늘에서 5년 전 날부터의 거래를 읽습니다. 아래는 식별 키의 해제 여부만 다른 두 행의 건수에 따른 결과입니다. 해제된 행은 수집된 것만 셉니다.

| 해제되지 않은 행의 건수 | 해제된 행의 건수 | 보이는 행과 건수 |
|---|---|---|
| 1 | 행 없음 | 1건 |
| 1 | 1 | 없음 |
| 3 | 1 | 2건 |
| 3 | 2 | 1건 |
| 1 | 2 | 없음 |
| 0(사라진 거래) | 행 없음 | 없음 |
| 1 | 0(사라진 해제 거래) | 1건 |
| 행 없음 | 1 | 없음 |

## 응답에 추가하는 값

계약은 [contracts/openapi.yaml](contracts/openapi.yaml)입니다.

| 필드 | 있는 곳 | 형식 |
|---|---|---|
| `askingPrices` | 매물 조회와 매물 등록 응답 | `askingPriceId`, `amount`, `source`, `checkedOn`의 배열. 늘 하나 이상 |
| `recentTrades` | 매물 조회 응답 | `tradeId`, `dealDate`, `floor`, `amount`, `sameKeyCount`의 배열. 0개부터 5개 |
| `from`, `to`, `items` | 추이 응답 | 날짜 둘과 `dealDate`, `amount`, `sameKeyCount`의 배열 |
