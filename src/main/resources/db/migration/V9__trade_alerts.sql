create sequence notification_delivery_id_seq;

create table notification_setting (
    user_id bigint constraint notification_setting_pkey primary key references "user" (id),
    -- 거래 알림을 켠 시각. 비면 꺼진 것이다
    trade_alert_on_at timestamptz
);

create table notification_delivery (
    id bigint primary key,
    -- 탈퇴와 겹친 만들기를 제약 이름으로 구분한다
    user_id bigint not null constraint notification_delivery_user_id_fkey references "user" (id),
    kind text not null,
    trade_id bigint not null references trade (id),
    created_at timestamptz not null,
    sent_at timestamptz,
    constraint notification_delivery_user_trade_kind_key unique (user_id, trade_id, kind),
    constraint notification_delivery_kind_check check (kind in ('거래 신규', '거래 해제'))
);

-- 이미 있는 사용자는 지금 켠 것으로 채워, 앞에서 수집된 거래를 알리지 않는다
insert into notification_setting select id, now() from "user";

create index trade_history_observed_at_idx on trade_history (observed_at);
