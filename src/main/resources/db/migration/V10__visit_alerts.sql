alter table notification_setting
    add column visit_alert_on boolean not null default true,
    add column visit_alert_lead_hours integer not null default 24
        constraint notification_setting_visit_alert_lead_hours_check check (visit_alert_lead_hours in (3, 24, 48));

alter table notification_delivery
    alter column trade_id drop not null,
    add column listing_id bigint constraint notification_delivery_listing_id_fkey references listing (id),
    add column visit_at timestamptz,
    drop constraint notification_delivery_kind_check,
    add constraint notification_delivery_kind_check check (
        (kind in ('거래 신규', '거래 해제') and trade_id is not null and listing_id is null and visit_at is null)
        or (kind = '방문' and trade_id is null and listing_id is not null and visit_at is not null)),
    add constraint notification_delivery_user_listing_visit_key unique (user_id, listing_id, visit_at);
