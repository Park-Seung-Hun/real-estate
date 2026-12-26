# Data Model: 010 방문 알림

010은 새 테이블을 만들지 않고 009의 두 테이블에 열과 제약을 추가합니다. 열의 형식, 출처, 저장 방식의 기준은 설계 문서의 [데이터 모델: 알림](../../docs/architecture/data-model.md#알림)이고, 이 문서는 010이 그 위에 정하는 것(기본값, 제약 이름, 값을 기록하는 규칙)만 적습니다. 009가 정한 열과 규칙은 [009 data-model](../009-trade-alerts/data-model.md)에 있습니다. 마이그레이션은 `V10__visit_alerts.sql` 하나입니다.

| 테이블 | 기준 절 | 010에서 하는 일 |
|---|---|---|
| `notification_setting` | [`notification_setting`](../../docs/architecture/data-model.md#notification_setting) | 열 둘을 추가합니다. 알림 설정 저장이 바꾸고, 조회와 방문 알림 판정이 읽습니다 |
| `notification_delivery` | [`notification_delivery`](../../docs/architecture/data-model.md#notification_delivery) | 열 둘과 제약을 추가합니다. 방문 알림 판정이 행을 만들고, 매물 삭제와 가구 삭제가 삭제합니다 |

```mermaid
erDiagram
  user ||--|| notification_setting : "설정이 있다"
  user ||--o{ notification_delivery : "알림을 받는다"
  trade |o--o{ notification_delivery : "거래 알림이 된다"
  listing |o--o{ notification_delivery : "방문 알림이 된다"
```

## `notification_setting`

| 열 | 형식 | 010의 규칙 |
|---|---|---|
| `visit_alert_on` | boolean, 비울 수 없음, 기본값 참 | 방문 알림을 받을지. 켠 시각은 저장하지 않습니다 |
| `visit_alert_lead_hours` | integer, 비울 수 없음, 기본값 24, 체크 제약 `notification_setting_visit_alert_lead_hours_check (visit_alert_lead_hours in (3, 24, 48))` | 방문 몇 시간 전부터 보낼지 |

| 동작 | 두 열 |
|---|---|
| 마이그레이션(이미 있는 행) | 참과 24. `trade_alert_on_at`은 바꾸지 않음 |
| 설정 행이 없어 만듦(009의 `ensure`) | 열의 기본값(참과 24) |
| 저장 | 요청의 값 둘. 방문 알림을 끄고 저장해도 시점은 요청의 값으로 저장 |
| 조회 | 바꾸지 않음. 행이 없으면 만들지 않고 참과 24를 응답 |

`trade_alert_on_at`의 규칙은 009와 같습니다. 방문 알림이나 시점만 바꿔 저장하면 거래 알림은 켜진 채로 저장한 것이라 바뀌지 않습니다.

## `notification_delivery`

| 열 | 형식 | 010의 규칙 |
|---|---|---|
| `kind` | text, 비울 수 없음 | 값 `방문`을 추가합니다 |
| `trade_id` | bigint, 비울 수 있음(009에서는 비울 수 없음), `trade(id)` 참조 | 방문 알림 행에서는 비웁니다 |
| `listing_id` | bigint, 비울 수 있음, `listing(id)` 참조(외래 키 `notification_delivery_listing_id_fkey`) | 어느 매물인지. 거래 알림 행에서는 비웁니다. 매물 삭제와 겹친 만들기는 이 제약의 이름으로 구분합니다 |
| `visit_at` | timestamptz, 비울 수 있음 | 판정할 때 매물에 저장되어 있던 방문 일시의 복사. 거래 알림 행에서는 비웁니다 |

- 체크 제약 `notification_delivery_kind_check`를 아래 짝을 검사하는 것으로 바꿉니다.

  | `kind` | `trade_id` | `listing_id` | `visit_at` |
  |---|---|---|---|
  | `거래 신규`, `거래 해제` | 있음 | 비움 | 비움 |
  | `방문` | 비움 | 있음 | 있음 |

- 유니크 제약 `notification_delivery_user_listing_visit_key (user_id, listing_id, visit_at)`를 추가합니다. 방문 알림의 만들기는 `insert ... on conflict on constraint notification_delivery_user_listing_visit_key do nothing`입니다.
- 만들기에서 `notification_delivery_user_id_fkey`와 `notification_delivery_listing_id_fkey`의 위반(SQLSTATE 23503)만 그 행을 건너뜁니다. 거래 알림과 방문 알림의 만들기가 이 처리를 메서드 하나로 함께 사용합니다. 체크 제약과 다른 무결성 오류는 실행을 멈춥니다(009와 같음).
- 외래 키에 연쇄 삭제가 없습니다. 매물 삭제와 가구 삭제가 이 행을 먼저 삭제합니다.
- 새 인덱스는 없습니다([research R2](research.md#r2-테이블과-마이그레이션)).

방문 알림 행의 상태입니다. 상태는 열이 아니라 `sent_at`과 `visit_at`으로 구분합니다.

```mermaid
stateDiagram-v2
  [*] --> 대기: 고른 시점이 되어 판정이 행을 만듦
  대기 --> 보냄: 메일이 접수됨(sent_at 기록)
  대기 --> 대기: 메일 실패, 또는 다시 확인에서 조건이 맞지 않음
  대기 --> 기한지남: visit_at이 됨(sent_at 빈 채 남음)
  보냄 --> [*]: 매물 삭제, 가구 삭제, 탈퇴
  대기 --> [*]: 매물 삭제, 가구 삭제, 탈퇴
  기한지남 --> [*]: 매물 삭제, 가구 삭제, 탈퇴
```

## 읽기만 하는 테이블

| 테이블 | 읽는 자리 | 읽는 열과 조건 |
|---|---|---|
| `listing`, `interest_complex`, `household_member`, `"user"` | 조회 어댑터(방문 알림 대상) | `listing.visit_at`이 현재 시각보다 뒤이고 현재 시각 + 48시간 이하, 같은 가구와 단지의 `interest_complex` 행이 있음, 매물의 `household_id`에 속한 현재 구성원. 반환은 매물 번호, 사용자 번호, `visit_at`, `email_verified` |
| 위와 같음, `complex` | 조회 어댑터(보낼 방문) | 매물 번호와 사용자 번호로 같은 조건(방문 일시의 범위는 없음). 반환은 단지 번호, `complex.name`, `visit_at`, `email_verified` |

- `listing`의 `dong`, `ho`, `address`(암호문), `exclusive_area`, `status`는 읽지 않습니다. 호가, 임장 기록, 사진 테이블도 읽지 않습니다.
- 받을 주소(`"user".login_email`)는 009의 받을 주소 조회가 읽습니다.
- `visit_alert_on`과 `visit_alert_lead_hours`는 발송 기록(`Deliveries`)의 SQL이 읽습니다. 설정 행이 없는 사람은 수신자가 아닙니다. 조회는 켜짐과 하루 전으로 응답하지만 메일은 가지 않고, 다음 로그인이나 저장이 행을 만든 뒤부터 대상이 됩니다(009와 같음).

## 삭제 연쇄

| 동작 | 알림 테이블 |
|---|---|
| 매물 삭제 | 매물 행을 `for update`로 잠그고 거절 확인을 마친 뒤, 그 매물의 `notification_delivery`를 수신자와 관계없이 먼저 삭제. 같은 가구의 다른 매물의 방문 알림 행과 거래 알림 행은 바뀌지 않음 |
| 가구 삭제 | 가구 행을 잠근 뒤 그 가구의 매물 행을 `for update`로 잠그고 번호를 받아, 그 가구의 모든 매물의 `notification_delivery`를 먼저 삭제. 거래 알림 행, 다른 가구의 행, `notification_setting`은 바뀌지 않음 |
| 탈퇴 | 009와 같음. 그 사람의 방문 알림 행도 함께 삭제 |
| 가구 나가기, 구성원 제거, 관심 단지에서 빼기 | 바뀌지 않음 |

방문 알림 행을 만들면 매물 행에 외래 키 확인 잠금이 걸려 매물 행의 `for update`와 차례로 처리됩니다([핵심 흐름](../../docs/architecture/flows.md#삭제-연쇄와-겹칠-때)).

## 마이그레이션 `V10__visit_alerts.sql`

- `notification_setting`에 위 두 열을 기본값과 함께 추가합니다. 이미 있는 행은 이때 채워집니다.
- `notification_delivery`의 `trade_id`에서 NOT NULL을 없애고, 위 두 열을 추가하고, `notification_delivery_kind_check`를 삭제한 뒤 다시 만들고, 유니크 제약을 추가합니다. 이미 있는 거래 알림 행은 새 체크 제약을 만족합니다.
- 이미 지난 방문이나 앞으로의 방문에 대한 발송 기록은 넣지 않습니다. 적용한 뒤 첫 실행이 48시간 안의 방문을 판정합니다.
