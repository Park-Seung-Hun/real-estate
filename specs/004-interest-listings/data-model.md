# Data Model: 004 관심 단지와 매물, 방문 일정

004가 만드는 테이블은 셋입니다. 열의 형식, 출처, 저장 방식의 기준은 설계 문서의 [데이터 모델: 매물과 기록](../../docs/architecture/data-model.md#매물과-기록)이고, 이 문서는 004가 그 위에 정하는 것(시퀀스, 제약 이름, 체크 제약, 열 하나 추가, 쓰는 규칙)만 적습니다. 마이그레이션은 `V4__interest_listings.sql` 하나입니다. 001, 002, 003의 테이블은 바꾸지 않고, `complex`와 `trade`는 읽기만 합니다.

| 테이블 | 기준 절 | 004에서 하는 일 |
|---|---|---|
| `interest_complex` | [`interest_complex`](../../docs/architecture/data-model.md#interest_complex) | 임장 후보로 추가와 매물 등록 때 만들고, 관심 단지에서 빼기와 가구 삭제 때 삭제합니다 |
| `listing` | [`listing`](../../docs/architecture/data-model.md#listing) | 매물 등록 때 만들고, 매물 수정과 상태 변경 때 바꾸고, 매물 삭제와 가구 삭제 때 삭제합니다 |
| `asking_price` | [`asking_price`](../../docs/architecture/data-model.md#asking_price) | 매물 등록 때 첫 호가 한 행을 만들고, 매물 삭제와 가구 삭제 때 삭제합니다. 수정하지 않습니다 |

`checklist_item`, `visit_log`, `visit_log_check`, `visit_photo`(007, 008)와 알림 테이블(009, 010)은 만들지 않습니다(백로그 경계 규칙).

```mermaid
erDiagram
  household ||--o{ interest_complex : "단지를 고른다"
  complex ||--o{ interest_complex : "후보가 된다"
  household ||--o{ listing : "매물을 등록한다"
  complex ||--o{ listing : "매물이 속한다"
  listing ||--|{ asking_price : "호가 이력이 남는다"
```

## `interest_complex`

| 열 | 형식 | 004의 규칙 |
|---|---|---|
| `household_id` | bigint, 비울 수 없음, `household(id)` 참조 | 고른 가구 |
| `complex_id` | bigint, 비울 수 없음, `complex(id)` 참조 | 고른 단지 |
| `added_at` | timestamptz, 비울 수 없음 | 행을 만든 시각(주입한 `Clock`). 이미 있는 행에 다시 추가하면 바꾸지 않고, 뺐다가 다시 추가하면 새 행의 시각입니다(spec FR-010, FR-011). 009의 거래 알림이 이 시각 뒤의 변경만 보냅니다 |

- 기본 키 `interest_complex_pk (household_id, complex_id)`. 추가는 `insert ... on conflict do nothing`입니다([research R6](research.md#r6-등록-추가-빼기와-잠금)).
- 외래 키는 연쇄 삭제가 없습니다. 가구 삭제가 이 행을 먼저 삭제합니다([research R7](research.md#r7-삭제-연쇄)). `complex` 행은 삭제되지 않습니다(003).

## `listing`

| 열 | 형식 | 004의 규칙 |
|---|---|---|
| `id` | bigint, 기본 키 | 시퀀스 `listing_id_seq`. 암호화 AAD에 필요해 삽입 전에 `nextval`로 받습니다 |
| `household_id` | bigint, 비울 수 없음, `household(id)` 참조 | 세션 멤버십의 가구 |
| `complex_id` | bigint, 비울 수 없음, `complex(id)` 참조 | 등록 본문의 단지. 수정하지 않습니다 |
| `dong` | bytea, 비울 수 없음 | 앞뒤 공백을 뺀 1~20자를 암호화. AAD `listing.dong:{id}` |
| `ho` | bytea, 비울 수 있음 | 앞뒤 공백을 뺀 1~20자를 암호화. AAD `listing.ho:{id}`. 비었으면 null |
| `exclusive_area` | numeric(5, 2), 비울 수 없음 | 받은 값(소수 넷째 자리까지)을 소수 둘째 자리로 반올림한 값, 1.00~999.99. 체크 제약 `listing_exclusive_area_range` |
| `address` | bytea, 비울 수 없음 | 앞뒤 공백을 뺀 1~100자를 암호화. AAD `listing.address:{id}` |
| `visit_at` | timestamptz, 비울 수 있음 | 한국 시간 `YYYY-MM-DDTHH:mm`을 해석한 값. 초는 0 |
| `status` | text, 비울 수 없음 | 체크 제약 `listing_status_check (status in ('검토 중', '보류', '포기', '계약'))`. 등록 때 `검토 중` |
| `version` | integer, 비울 수 없음, 기본값 0 | 설계 데이터 모델에 없는 열입니다. 매물 수정과 상태 변경 때 1씩 올리고, 수정 본문의 값과 다르면 409 `LISTING_MODIFIED`([research R5](research.md#r5-동시-수정-충돌)). 체크 제약 `version >= 0`. 구현 전에 설계 데이터 모델에 추가합니다([research R13](research.md#r13-설계-문서와-달라진-것)) |

- 인덱스 `listing_household_complex_idx (household_id, complex_id)`. 단지 상세의 매물 목록, 관심 단지 목록의 매물 수, 남은 매물 수, 가구 삭제의 매물 잠금이 이 순서로 찾습니다.
- 암호문 형식은 001의 `ColumnCipher`(키 버전, nonce, 암호문, 태그)입니다. 평문은 로그와 오류 응답에 쓰지 않습니다([research R9](research.md#r9-암호화와-로그)).
- 반올림은 서버가 저장 전에 합니다(`RoundingMode.HALF_UP`, [research R8](research.md#r8-입력-검증과-타입-제약)). 거래의 `trade.exclusive_area`(자릿수 제한 없음)와는 `round(trade.exclusive_area, 2)`로 비교합니다(2026-12-01 저장소 소유자 결정). 설계 데이터 모델의 `numeric`을 `numeric(5, 2)`로 좁히는 것과 반올림 규칙은 구현 전에 설계 문서에 적습니다([research R13](research.md#r13-설계-문서와-달라진-것)).
- 매물 수정, 상태 변경, 삭제는 이 행을 `select ... where id = :id and household_id = :mine for update`로 잠근 뒤 합니다. 가구 삭제는 가구 행을 잠근 뒤 그 가구의 매물 행을 `order by id for update`로 잠급니다.
- 외래 키는 연쇄 삭제가 없습니다.

## `asking_price`

| 열 | 형식 | 004의 규칙 |
|---|---|---|
| `id` | bigint, 기본 키 | 시퀀스 `asking_price_id_seq`(JPA `@GeneratedValue(strategy = SEQUENCE)`, `allocationSize = 1`) |
| `listing_id` | bigint, 비울 수 없음, `listing(id)` 참조 | 매물 |
| `amount` | bigint, 비울 수 없음 | 1~9,999,999(만원). 체크 제약 `asking_price_amount_range` |
| `source` | text, 비울 수 없음 | 체크 제약 `asking_price_source_check (source in ('네이버 부동산', '호갱노노', 'KB부동산', '직방', '중개사무소', '기타'))` |
| `checked_on` | date, 비울 수 없음 | 한국 시간 오늘 이전(서버 검증. 데이터베이스 제약으로 두지 않음, 오늘이 시각에 따라 바뀌므로) |

- 인덱스 `asking_price_listing_idx (listing_id)`. 현재 호가는 `where listing_id = :id order by checked_on desc, id desc limit 1`입니다(설계 데이터 모델의 "같은 날이면 나중에 저장한 행").
- 004는 매물 등록 때 한 행만 만듭니다. 호가 추가는 006입니다.

## 읽기만 하는 테이블

| 테이블 | 읽는 모듈과 조회 | 읽는 열과 조건 |
|---|---|---|
| `complex` | 단지 조회 `ComplexQueries` | 단지 하나: `id`, `name`, `umd_nm`, `jibun`(주소 처음 값은 `umd_nm`과 `jibun`을 공백으로 이음, `jibun`이 없으면 `umd_nm`만). 단지 목록: `id`, `name`을 `order by name collate "ucs_basic", id`(코드 포인트 순서, [research R2](research.md)) |
| `trade` | 실거래 추이 조회 `TradeQueries` | 면적 구분: `distinct round(exclusive_area, 2)`, 조건 `same_key_count > 0`(5년 조건 없음). 실거래 목록의 면적 조건은 `round(exclusive_area, 2) = :area`. 실거래 목록 한 페이지: `id`, `deal_date`, `floor`, `exclusive_area`, `amount`, `canceled`, `same_key_count`, 커서 조건과 정렬은 [research R4](research.md#r4-실거래-목록과-이어-불러오기). 단지별 최근 한 건: `distinct on (complex_id)`, 조건 `same_key_count > 0` |

- `trade`에 인덱스를 추가하지 않습니다([research R4](research.md#r4-실거래-목록과-이어-불러오기)). 003의 유니크 제약 `trade_identity_key`가 `complex_id`로 시작해 단지별 조회는 그 인덱스를 사용할 수 있습니다.

## 마이그레이션 `V4__interest_listings.sql`

- 시퀀스 `listing_id_seq`, `asking_price_id_seq`.
- 위 세 테이블과 제약, 인덱스 둘.
- 이미 있는 행을 채우는 처리는 없습니다(새 테이블만 만듦).
