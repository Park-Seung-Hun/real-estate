create sequence listing_id_seq;
create sequence asking_price_id_seq;

create table interest_complex (
    household_id bigint not null references household (id),
    complex_id bigint not null references complex (id),
    added_at timestamptz not null,
    constraint interest_complex_pk primary key (household_id, complex_id)
);

-- dong, ho, address에는 평문이 아니라 암호문을 저장한다
create table listing (
    id bigint primary key,
    household_id bigint not null references household (id),
    complex_id bigint not null references complex (id),
    dong bytea not null,
    ho bytea,
    exclusive_area numeric(5, 2) not null,
    address bytea not null,
    visit_at timestamptz,
    status text not null,
    version integer not null default 0,
    constraint listing_exclusive_area_range check (exclusive_area between 1.00 and 999.99),
    constraint listing_status_check check (status in ('검토 중', '보류', '포기', '계약')),
    constraint listing_version_check check (version >= 0)
);

create index listing_household_complex_idx on listing (household_id, complex_id);

create table asking_price (
    id bigint primary key,
    listing_id bigint not null references listing (id),
    amount bigint not null,
    source text not null,
    checked_on date not null,
    constraint asking_price_amount_range check (amount between 1 and 9999999),
    constraint asking_price_source_check check (source in ('네이버 부동산', '호갱노노', 'KB부동산', '직방', '중개사무소', '기타'))
);

create index asking_price_listing_idx on asking_price (listing_id);
