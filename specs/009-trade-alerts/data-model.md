# Data Model: 009 거래 알림

009가 만드는 테이블은 둘입니다. 열의 형식, 출처, 저장 방식의 기준은 설계 문서의 [데이터 모델: 알림](../../docs/architecture/data-model.md#알림)이고, 이 문서는 009가 그 위에 정하는 것(시퀀스, 제약 이름, 이번에 만들지 않는 열, 값을 기록하는 규칙)만 적습니다. 마이그레이션은 `V9__trade_alerts.sql` 하나입니다.

| 테이블 | 기준 절 | 009에서 하는 일 |
|---|---|---|
| `notification_setting` | [`notification_setting`](../../docs/architecture/data-model.md#notification_setting) | 로그인과 저장 때 행이 없으면 만들고, 저장 때 바꾸고, 조회 때는 읽기만 하고, 탈퇴 때 삭제합니다 |
| `notification_delivery` | [`notification_delivery`](../../docs/architecture/data-model.md#notification_delivery) | 거래 알림 판정이 만들고, 보낸 뒤 보낸 시각을 기록하고, 탈퇴 때 삭제합니다 |
| `trade_history` | [003 data-model](../003-trade-collection/data-model.md) | 읽기만 합니다. 인덱스 하나를 추가합니다 |

방문 알림의 열(`visit_alert_on`, `visit_alert_lead_hours`, `listing_id`, `visit_at`)과 종류 값 `방문`은 만들지 않습니다. 010이 추가하고 이미 있는 행의 값을 채웁니다(백로그 경계 규칙).

```mermaid
erDiagram
  user ||--|| notification_setting : "설정이 있다"
  user ||--o{ notification_delivery : "알림을 받는다"
  trade ||--o{ notification_delivery : "거래 알림이 된다"
```

## `notification_setting`

| 열 | 형식 | 009의 규칙 |
|---|---|---|
| `user_id` | bigint, 기본 키 `notification_setting_pkey`, `"user"(id)` 참조 | 설정의 주인. 사용자마다 한 행 |
| `trade_alert_on_at` | timestamptz, 비울 수 있음 | 거래 알림을 켠 시각(주입한 `Clock`). 비면 꺼진 것입니다. 바뀌는 규칙은 아래 표 |

| 동작 | `trade_alert_on_at` |
|---|---|
| 로그인 때 행이 없음(첫 로그인 포함) | 행을 만든 시각. 이미 있는 행은 바꾸지 않음 |
| 저장 때 행이 없음 | 행을 만든 시각으로 만든 뒤 아래 저장 규칙을 적용 |
| 알림 설정 조회 | 바꾸지 않음. 행이 없으면 만들지 않고 켜짐으로 응답 |
| 마이그레이션(이미 있는 사용자) | 마이그레이션을 적용한 시각 |
| 꺼진 상태에서 켜고 저장 | 저장한 시각 |
| 켜진 채로 저장 | 그대로 |
| 끄고 저장 | 비움 |

행이 없으면 만드는 일은 `insert ... on conflict (user_id) do nothing` 한 문장이고, 저장은 JPA로 그 행을 `for update`로 잠그고 읽어 위 표대로 바꿉니다([research R8](research.md#r8-알림-설정)). 행이 없는 사용자는 다음 로그인이나 저장으로 행이 생길 때까지 거래 알림을 받지 않습니다.

## `notification_delivery`

| 열 | 형식 | 009의 규칙 |
|---|---|---|
| `id` | bigint, 기본 키 | 시퀀스 `notification_delivery_id_seq`. 번호가 작은 것부터 보내고, 보내는 순서는 이 번호로만 정합니다 |
| `user_id` | bigint, 비울 수 없음, `"user"(id)` 참조(외래 키 `notification_delivery_user_id_fkey`) | 수신자. 메일 주소는 저장하지 않습니다. 탈퇴와 겹친 만들기는 이 제약의 이름으로 구분합니다 |
| `kind` | text, 비울 수 없음 | 체크 제약 `notification_delivery_kind_check (kind in ('거래 신규', '거래 해제'))` |
| `trade_id` | bigint, 비울 수 없음, `trade(id)` 참조 | 어느 거래인지. 설계 문서에서는 비울 수 있는 열이고, 010이 방문 알림 행을 넣을 때 비울 수 있게 바꿉니다 |
| `created_at` | timestamptz, 비울 수 없음 | 행을 만든 시각(주입한 `Clock`). 여기서 3일이 지나면 재발송하지 않습니다 |
| `sent_at` | timestamptz, 비울 수 있음 | 보낸 것을 확인한 시각. 비어 있으면 아직 보내지 못한 것이거나 보내지 않기로 한 것입니다 |

- 유니크 제약 `notification_delivery_user_trade_kind_key (user_id, trade_id, kind)`. 만들기는 `insert ... on conflict on constraint notification_delivery_user_trade_kind_key do nothing`입니다([research R6](research.md#r6-발송-기록과-보내기)). 탈퇴의 삭제와 사용자 행의 외래 키 확인도 `user_id`로 시작하는 이 제약의 인덱스를 사용합니다.
- 만들기에서 `notification_delivery_user_id_fkey`의 위반(SQLSTATE 23503)만 그 행을 건너뛰고, 체크 제약, NOT NULL, 다른 외래 키의 위반은 실행을 멈춥니다.
- 외래 키는 둘 다 연쇄 삭제가 없습니다. 탈퇴가 이 행을 먼저 삭제합니다. `trade` 행은 삭제되지 않습니다(003).
- 저장된 이력의 종류와 짝은 `신규`와 `거래 신규`, `해제`와 `거래 해제`입니다.

```mermaid
stateDiagram-v2
  [*] --> 대기: 판정이 행을 만듦(sent_at 비움)
  대기 --> 보냄: 메일이 접수됨(sent_at 기록)
  대기 --> 대기: 메일 실패, 또는 다시 확인에서 조건이 맞지 않음
  대기 --> 기한지남: created_at에서 3일이 지남(sent_at 빈 채 남음)
  보냄 --> [*]: 탈퇴
  대기 --> [*]: 탈퇴
  기한지남 --> [*]: 탈퇴
```

상태는 열이 아니라 `sent_at`과 `created_at`으로 구분합니다.

## 읽기만 하는 테이블

| 테이블 | 읽는 자리 | 읽는 열과 조건 |
|---|---|---|
| `trade_history`, `trade` | 거래 변경 수신 어댑터 | `change_type in ('신규', '해제')`, `observed_at = trade.first_seen_at`, `observed_at >= 지금 - 3일`, 그리고 아래 조건을 만족하는 수신자 가운데 그 종류의 발송 기록이 없는 사람이 있음. 반환은 `trade_id`, `complex_id`, `change_type`, `observed_at`, `first_seen_at` |
| `interest_complex`, `household_member`, `"user"` | 거래 변경 수신 어댑터, 조회 어댑터(수신자) | 단지 하나를 관심 단지로 둔 가구의 현재 구성원과 `added_at`, `joined_at`, `email_verified`. 수신자 조건은 `email_verified`, `trade_alert_on_at`이 비지 않음, `observed_at`이 `added_at`, `joined_at`, `trade_alert_on_at`보다 뒤(`>`). 켠 시각은 거래 변경 수신 어댑터가 함께 읽고, 판정과 보내기 전 다시 확인에서는 발송 기록(`Deliveries`)의 SQL이 `notification_setting`에서 읽습니다 |
| `trade`, `complex` | 조회 어댑터(보낼 거래) | `trade.id`로 `complex_id`, `complex.name`, `deal_date`, `exclusive_area`, `floor`, `amount`, `first_seen_at` |
| `"user"` | 조회 어댑터(받을 주소) | `login_email`(암호문, `email_verified`가 참인 행만). 받을 주소 조회가 AAD `user.login_email:{번호}`로 복호화 |

매물(`listing`), 호가(`asking_price`), 임장 기록과 사진 테이블은 읽지 않습니다.

## 인덱스

`trade_history_observed_at_idx (observed_at)`. 판정이 실행마다 최근 3일의 이력만 읽습니다. 003이 이 기능에 넘긴 것입니다([research R3](research.md#r3-테이블과-인덱스)).

## 삭제 연쇄

| 동작 | 알림 테이블 |
|---|---|
| 탈퇴 | 사용자 행을 `for update`로 잠근 뒤 그 사람의 `notification_delivery`, `notification_setting` 순서로 삭제하고 사용자 행을 삭제 |
| 가구 삭제, 가구 나가기, 구성원 제거 | 바뀌지 않음 |
| 관심 단지에서 빼기, 매물 삭제 | 바뀌지 않음 |

발송 기록 만들기는 사용자 행에 외래 키 확인 잠금을 걸어 탈퇴의 `for update`와 차례로 처리됩니다([핵심 흐름](../../docs/architecture/flows.md#삭제-연쇄와-겹칠-때)).

## 마이그레이션 `V9__trade_alerts.sql`

- 시퀀스 `notification_delivery_id_seq`, 위 두 테이블과 제약.
- 이미 있는 사용자마다 `notification_setting` 한 행을 넣습니다. `trade_alert_on_at`은 `now()`입니다.
- 인덱스 `trade_history_observed_at_idx`.
- 앞 기능의 V5부터 V8까지가 없거나 비어 있어도 적용됩니다. 001부터 004의 테이블만 참조합니다.
