# Data Model: 007 임장 기록

007이 만드는 테이블은 셋입니다. 열의 형식, 출처, 저장 방식의 기준은 설계 문서의 [데이터 모델: 매물과 기록](../../docs/architecture/data-model.md#매물과-기록)이고, 이 문서는 007이 그 위에 정하는 것(시퀀스, 제약 이름, 열 하나 추가, 값을 정하는 규칙)만 적습니다. 마이그레이션은 `V7__visit_logs.sql` 하나입니다([research R8](research.md#r8-기본-항목과-v7)). 앞 기능의 테이블은 바꾸지 않습니다.

| 테이블 | 기준 절 | 007에서 하는 일 |
|---|---|---|
| `checklist_item` | [`checklist_item`](../../docs/architecture/data-model.md#checklist_item) | 가구를 만들 때와 V7에서 기본 항목을 만들고, 체크리스트 저장 때 전체를 바꾸고, 가구 삭제 때 삭제합니다 |
| `visit_log` | [`visit_log`](../../docs/architecture/data-model.md#visit_log) | 작성 때 만들고, 수정과 삭제를 하고, 나가기와 제거 때 작성자를 비우고, 매물 삭제와 가구 삭제 때 삭제합니다 |
| `visit_log_check` | [`visit_log_check`](../../docs/architecture/data-model.md#visit_log_check) | 기록과 함께 만들고 바꾸고 삭제합니다 |

`visit_photo`(008)와 알림 테이블(009, 010)은 만들지 않습니다(백로그 경계 규칙).

```mermaid
erDiagram
  household ||--o{ checklist_item : "항목을 정한다"
  listing ||--o{ visit_log : "기록이 남는다"
  user |o--o{ visit_log : "기록을 작성한다"
  visit_log ||--o{ visit_log_check : "항목을 체크한다"
```

## `checklist_item`

| 열 | 형식 | 007의 규칙 |
|---|---|---|
| `id` | bigint, 기본 키 | 시퀀스 `checklist_item_id_seq`. 체크리스트를 저장해도 있던 항목의 번호는 유지합니다 |
| `household_id` | bigint, 비울 수 없음, `household(id)` 참조 | 세션 멤버십의 가구 |
| `label` | text, 비울 수 없음 | 앞뒤 공백을 뺀 1~20자(코드 포인트). U+0000과 짝이 없는 서로게이트는 받지 않습니다 |
| `sort_order` | integer, 비울 수 없음 | 1부터 본문 순서대로 |

- 유니크 제약 `checklist_item_household_label_key (household_id, label)`. 이 제약의 인덱스가 가구의 항목을 조회할 때도 사용됩니다.
- 항목은 가구마다 0개에서 30개입니다. 개수는 데이터베이스 제약으로 두지 않고 저장할 때 확인합니다.
- 기본 항목의 이름과 순서는 [체크리스트 기본 항목](../../docs/architecture/data-model.md#체크리스트-기본-항목)입니다.
- 이 테이블을 참조하는 테이블은 없습니다.

## `visit_log`

| 열 | 형식 | 007의 규칙 |
|---|---|---|
| `id` | bigint, 기본 키 | 시퀀스 `visit_log_id_seq`. 같은 방문일에서 나중에 저장한 기록의 번호가 큽니다 |
| `listing_id` | bigint, 비울 수 없음, `listing(id)` 참조 | 경로의 매물. 수정하지 않습니다 |
| `author_id` | bigint, 비울 수 있음, `"user"(id)` 참조 | 저장할 때 세션 사용자. 가구를 나가거나 제거되면 비우고 다시 채우지 않습니다 |
| `visited_on` | date, 비울 수 없음 | 한국 시간 오늘까지. 저장할 때 확인하고 데이터베이스 제약으로 두지 않습니다 |
| `score` | integer, 비울 수 있음 | 체크 제약 `visit_log_score_range (score between 1 and 5)` |
| `memo` | text, 비울 수 있음 | 앞뒤 공백을 뺀 1~2,000자. 비었으면 null. 평문입니다(결정 기록 0012). 로그와 오류 응답에 남기지 않습니다 |
| `created_at` | timestamptz, 비울 수 없음 | 주입한 `Clock`의 시각을 마이크로초로 자른 값 |
| `updated_at` | timestamptz, 비울 수 없음 | 처음에는 `created_at`과 같은 값. 작성자가 수정할 때만 바꾸고 작성자를 비울 때는 바꾸지 않습니다 |

- 유니크 제약 `visit_log_listing_author_date_key (listing_id, author_id, visited_on)`. `author_id`가 null인 행끼리는 걸리지 않습니다. 이 제약의 인덱스가 매물의 기록을 조회하고 삭제할 때도 사용됩니다.
- 가구는 `listing.household_id`로 정하고 열로 두지 않습니다.

## `visit_log_check`

| 열 | 형식 | 007의 규칙 |
|---|---|---|
| `visit_log_id` | bigint, 비울 수 없음, `visit_log(id)` 참조 | |
| `item_label` | text, 비울 수 없음 | 저장하는 순간의 `checklist_item.label` 복사. 그 뒤 바꾸지 않습니다 |
| `sort_order` | integer, 비울 수 없음 | 저장하는 순간의 `checklist_item.sort_order` 복사. 설계 데이터 모델에 없는 열이라 구현 전에 추가합니다([설계 문서와 달라진 것](research.md#설계-문서와-달라진-것) 1번) |
| `checked` | boolean, 비울 수 없음 | 수정 때 이 열만 바뀝니다 |

- 기본 키 `visit_log_check_pk (visit_log_id, item_label)`.
- 항목이 0개인 가구의 기록에는 행이 없습니다.

## 삭제와 보존

기준은 설계 문서의 [삭제와 보존](../../docs/architecture/data-model.md#삭제와-보존)이고 순서와 잠금은 [research R6](research.md#r6-잠금)과 [R9](research.md#r9-삭제-연쇄와-거절)입니다. 외래 키에 연쇄 삭제는 없습니다.

| 동작 | 이 기능의 테이블에 하는 일 |
|---|---|
| 매물 삭제(남의 기록이 없을 때) | 그 매물의 `visit_log_check`, `visit_log` 삭제 |
| 구성원 제거, 가구 나가기 | 그 사람의 `visit_log.author_id` 비우기 |
| 가구 삭제 | 그 가구의 `visit_log_check`, `visit_log`, `checklist_item` 삭제 |
| 탈퇴, 관심 단지에서 빼기 | 바꾸지 않음 |
| 체크리스트 항목 삭제 | `checklist_item`만 삭제. 저장한 체크 결과는 남음 |
