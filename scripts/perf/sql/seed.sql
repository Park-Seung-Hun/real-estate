-- 가짜 단지와 거래, 이력을 넣는다. 스키마가 있는 빈 estate_perf에서 한 번 실행한다(두 번째는 단지 번호가 겹쳐 실패하고 되돌아간다).
--   perf.sh sql seed -v rows=300000 [-v months=60] [-v regions=25]
-- rows는 목표이고 실제 수는 반올림 때문에 조금 다르다. 끝에 실제 수를 출력한다.
-- 만드는 것: complex, trade, trade_history, fetch_range의 행. 지우는 것: 없음(perf.sh db-create로 처음부터 다시 만든다)
--
-- 분포의 근거(한 자치구 60개월, specs/004-interest-listings/research.md의 R2와 R4, specs/006-asking-price-compare/research.md의 머리말과 R3)
--   거래 11,589행, 단지 487곳, 단지와 면적 조합 1,102개, 조합 하나에 많아야 255행
--   유효한 거래가 다섯 건 이상인 조합 465개(42%), 해제 행 518개(4.5%)이고 그 가운데 377개는 해제 전 행이 함께 있음
--   등기일이 있는 비율 81%(1년 넘게 지난 계약 8,035건 가운데 6,527건, docs/adr/0009-refetch-window.md)
-- 조합마다의 거래 수는 위 평균과 42%를 함께 맞추는 로그 정규 분포(mu 1.32, sigma 1.43)이고 255에서 자른다. 분포의 모양은 추정이다.
-- 큰 조합을 같은 단지에 모아, 단지 전체를 읽는 조회(면적 구분, 최근 한 건)에 불리하게 만들었다(실제 모임 정도는 모름).
-- 지역 25곳은 같은 분포를 되풀이한다. 자치구마다의 차이는 자료가 없어 넣지 않았다.
\if :{?months} \else \set months 60 \endif
\if :{?regions} \else \set regions 25 \endif
begin;
select setseed(0.42) \g /dev/null

create temp table combo on commit drop as
with drawn as materialized (
    select r, least(exp(1.32 + 1.43 * random_normal()), 255) as x
    from generate_series(1, :regions) r, generate_series(1, 1102)
), ranked as (
    select r, x, (row_number() over (partition by r order by x desc))::int as j, sum(x) over (partition by r) as total
    from drawn
)
-- 앞의 128곳은 면적 셋, 나머지 359곳은 둘: 단지 487곳에 조합 1,102개
select r,
       case when j <= 384 then (j - 1) / 3 + 1 else 128 + (j - 385) / 2 + 1 end as c,
       case when j <= 384 then (j - 1) % 3 else (j - 385) % 2 end as area_no,
       greatest(1, round((x / total)::numeric * :rows / :regions / 1.033))::int as n
from ranked;

-- 이름 순서가 거래 수의 순서다. 01번부터 지역 수만큼은 각 지역에서 거래가 가장 많은 단지다
insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)
select nextval('complex_id_seq'), 99000 + r || '-' || c, '예시마을 ' || lpad(((c - 1) * :regions + r)::text, 5, '0') || '단지',
       (99000 + r)::text, '예시동', c::text
from generate_series(1, 487) c, generate_series(1, :regions) r
order by c, r;

create temp table base on commit drop as
select complex.id as complex_id, combo.r,
       (:'now'::timestamptz at time zone 'Asia/Seoul')::date
           - (random() * (:months * 30.4375 - 1))::int as deal_date,
       1 + (random() * 24)::int as floor,
       (array[84.97, 59.98, 114.85])[combo.area_no + 1] + case when combo.c % 6 = 0 then 0.0032 else 0 end as area,
       50000 + (random() * 150000)::int as amount,
       random() as cancel_draw, random() as registry_draw, random() as lag_draw, random() as shuffle
from combo
join complex on complex.apt_seq = 99000 + combo.r || '-' || combo.c
cross join lateral generate_series(1, combo.n);

-- 초기 적재처럼 지역과 달의 순서로 넣어, 한 단지의 행이 테이블 여러 자리에 흩어지게 한다
insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, cancel_date,
                   registry_date, apt_dong, first_seen_at)
select nextval('trade_id_seq'), complex_id, deal_date, floor, area, amount, canceled, 1,
       case when canceled then deal_date + 16 end,
       case when registered then deal_date + 30 + (registry_draw * 100)::int end,
       case when registered then '101' end,
       -- 1년 안의 계약은 평균 7일쯤 뒤에 처음 보인 것으로, 그 전은 초기 적재한 것으로 둔다
       case when deal_date > :'now'::timestamptz - interval '365 days'
            then least(deal_date + interval '1 day' + lag_draw * interval '12 days',
                       :'now'::timestamptz - lag_draw * interval '1 day')
            else :'now'::timestamptz - interval '365 days' end
from (
    select base.*, twin.canceled,
           not twin.canceled and registry_draw < 0.81 and deal_date < :'now'::timestamptz - interval '135 days' as registered
    from base
    -- 3.3%는 해제 전 행과 해제 행이 함께, 1.2%는 해제 행만 있다
    cross join lateral (values (false), (true)) as twin (canceled)
    where case when twin.canceled then cancel_draw < 0.045 else cancel_draw >= 0.012 end
    order by r, date_trunc('month', deal_date), shuffle
) as ordered
on conflict do nothing;

insert into trade_history (id, trade_id, change_type, observed_at)
select nextval('trade_history_id_seq'), trade_id, change_type, observed_at
from (
    select id as trade_id, case when canceled then '해제' else '신규' end as change_type, first_seen_at as observed_at
    from trade where first_seen_at > :'now'::timestamptz - interval '365 days'
    union all
    select id, '등기', registry_date + interval '1 day'
    from trade where registry_date between :'now'::timestamptz - interval '365 days' and :'now'::timestamptz - interval '2 days'
    order by observed_at
) as observed;

insert into fetch_range (lawd_cd, deal_ymd, status, fetched_at)
select (99000 + r)::text, to_char(:'now'::timestamptz - m * interval '1 month', 'YYYYMM'), '성공', :'now'::timestamptz
from generate_series(1, :regions) r, generate_series(0, :months - 1) m;
commit;
vacuum analyze;

select (select count(*) from complex) as "단지", (select count(*) from trade) as "거래",
       (select count(*) from trade where canceled) as "해제", (select count(*) from trade_history) as "이력",
       (select max(n) from (select count(*) as n from trade group by complex_id, round(exclusive_area, 2)) as t) as "조합 최대",
       (select max(n) from (select count(*) as n from trade group by complex_id) as t) as "단지 최대",
       pg_size_pretty(pg_total_relation_size('trade')) as "trade 크기";
