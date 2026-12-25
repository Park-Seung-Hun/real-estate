create sequence checklist_item_id_seq;
create sequence visit_log_id_seq;

create table checklist_item (
    id bigint primary key,
    household_id bigint not null references household (id),
    label text not null,
    sort_order integer not null,
    constraint checklist_item_household_label_key unique (household_id, label)
);

create table visit_log (
    id bigint primary key,
    listing_id bigint not null references listing (id),
    author_id bigint references "user" (id),
    visited_on date not null,
    score integer,
    memo text,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint visit_log_listing_author_date_key unique (listing_id, author_id, visited_on),
    constraint visit_log_score_range check (score between 1 and 5)
);

create table visit_log_check (
    visit_log_id bigint not null references visit_log (id),
    item_label text not null,
    sort_order integer not null,
    checked boolean not null,
    constraint visit_log_check_pk primary key (visit_log_id, item_label)
);

-- 이미 있는 가구에 기본 항목을 채운다
insert into checklist_item (id, household_id, label, sort_order)
select nextval('checklist_item_id_seq'), household.id, item.label, item.sort_order
from household
cross join (values
    ('채광', 1),
    ('통풍', 2),
    ('소음', 3),
    ('누수와 결로', 4),
    ('수압과 배수', 5),
    ('주차', 6),
    ('엘리베이터', 7),
    ('조망과 향', 8),
    ('동 위치', 9),
    ('주변 환경', 10)
) as item (label, sort_order);
