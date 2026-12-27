-- 개선 후보의 P3와 P5, S4의 조회를 실행 계획과 함께 실행한다. 문장은 src/main/java/estate의 SQL을 $n으로 바꿔 옮긴 것이라, 코드가 바뀌면 함께 바꾼다.
--   perf.sh sql explain [-v mode=force_custom_plan|force_generic_plan] > 결과 파일
-- mode: PostgreSQL 드라이버는 같은 연결에서 다섯 번 실행한 문장을 서버 준비 문장으로 바꾸고, 그 뒤 플래너가 값에 상관없는 계획(generic)을
-- 고를 수 있다. 그래서 두 방식을 모두 잰다. 처음 실행은 캐시가 비어 있으므로 두 번 실행해 둘째를 적는다.
-- 만드는 것과 지우는 것: 없음(세션 정리 DELETE는 되돌린다)
\if :{?mode} \else \set mode force_custom_plan \endif
set plan_cache_mode = :mode;
set timezone = 'Asia/Seoul';
\pset format unaligned
\pset tuples_only on
\echo mode :mode

-- 큰 단지: 거래가 가장 많은 단지. 보통 단지: 거래 수가 가운데인 단지
select complex_id as big from trade group by complex_id order by count(*) desc, complex_id limit 1 \gset
select complex_id as mid from (select complex_id, row_number() over (order by count(*), complex_id) as n, count(*) over () as total
                               from trade group by complex_id) as t where n = (total + 1) / 2 \gset
select round(exclusive_area, 2) as big_area from trade where complex_id = :big group by 1 order by count(*) desc limit 1 \gset
select round(exclusive_area, 2) as mid_area from trade where complex_id = :mid group by 1 order by count(*) desc limit 1 \gset
-- 관심 단지 스무 곳: 큰 순서로 열 곳과 고르게 고른 열 곳
select array_agg(id)::text as ids from (select id from (select id, row_number() over (order by name collate "ucs_basic") as n from complex) as t
                                        where n <= 10 or n % 1000 = 500 order by n limit 20) as picked \gset
select t.id as trade_id from trade_history h join trade t on t.id = h.trade_id where h.change_type = '신규' order by h.id desc limit 1 \gset

prepare q1(bigint) as
select distinct round(exclusive_area, 2) as area from trade where complex_id = $1 and same_key_count > 0 order by 1;
prepare q2(bigint, numeric, date, int) as
select id, deal_date, floor, round(exclusive_area, 2) as exclusive_area, amount, canceled, same_key_count
from trade where complex_id = $1 and round(exclusive_area, 2) = $2 and same_key_count > 0 and deal_date >= $3
order by deal_date desc, id desc limit $4;
prepare q3(bigint[]) as
select distinct on (complex_id) complex_id, deal_date, round(exclusive_area, 2) as exclusive_area, amount, canceled
from trade where complex_id = any($1) and same_key_count > 0 order by complex_id, deal_date desc, id desc;
prepare q4(bigint, numeric, date, date) as
select t.id, t.deal_date, t.floor, t.amount, t.same_key_count - coalesce(c.same_key_count, 0) as valid_count
from trade t
left join trade c on c.canceled and c.complex_id = t.complex_id and c.deal_date = t.deal_date
    and c.floor = t.floor and c.exclusive_area = t.exclusive_area and c.amount = t.amount
where t.complex_id = $1 and not t.canceled and t.same_key_count - coalesce(c.same_key_count, 0) >= 1
  and round(t.exclusive_area, 2) = $2 and t.deal_date between $3 and $4
order by t.deal_date desc, t.id desc limit 5;
prepare q5(bigint, numeric, date, date) as
select t.id, t.deal_date, t.floor, t.amount, t.same_key_count - coalesce(c.same_key_count, 0) as valid_count
from trade t
left join trade c on c.canceled and c.complex_id = t.complex_id and c.deal_date = t.deal_date
    and c.floor = t.floor and c.exclusive_area = t.exclusive_area and c.amount = t.amount
where t.complex_id = $1 and not t.canceled and t.same_key_count - coalesce(c.same_key_count, 0) >= 1
  and round(t.exclusive_area, 2) = $2 and t.deal_date between $3 and $4
order by t.deal_date, t.id;
prepare q6(text, date, date) as
select t.id, c.apt_seq, t.deal_date, t.floor, t.exclusive_area, t.amount, t.canceled, t.same_key_count,
       t.cancel_date, t.registry_date, t.apt_dong
from trade t join complex c on c.id = t.complex_id
where c.sgg_cd = $1 and t.deal_date >= $2 and t.deal_date < $3;
prepare q7(timestamptz) as
select h.trade_id, t.complex_id, h.change_type, h.observed_at, t.first_seen_at
from trade_history h join trade t on t.id = h.trade_id
where h.change_type in ('신규', '해제') and h.observed_at = t.first_seen_at and h.observed_at >= $1
  and exists (select 1 from interest_complex i
              join household_member m on m.household_id = i.household_id
              join "user" u on u.id = m.user_id
              join notification_setting s on s.user_id = u.id
              where i.complex_id = t.complex_id and u.email_verified and h.observed_at > i.added_at
                and h.observed_at > m.joined_at and h.observed_at > s.trade_alert_on_at
                and not exists (select 1 from notification_delivery d where d.user_id = u.id and d.trade_id = h.trade_id
                                  and d.kind = case h.change_type when '신규' then '거래 신규' else '거래 해제' end))
order by h.id;
prepare q8(bigint) as
select t.complex_id, c.name, t.deal_date, t.exclusive_area, t.floor, t.amount, t.first_seen_at
from trade t join complex c on c.id = t.complex_id where t.id = $1;
prepare recipients(bigint) as
select u.id, u.email_verified, m.joined_at, i.added_at from interest_complex i
join household_member m on m.household_id = i.household_id join "user" u on u.id = m.user_id
where i.complex_id = $1 order by u.id;
prepare pending(timestamptz, timestamptz) as
select id, user_id, kind, trade_id, listing_id, visit_at from notification_delivery
where sent_at is null and (trade_id is not null and created_at >= $1 or visit_at > $2) order by id;
prepare visits(timestamptz, timestamptz) as
select l.id, u.id as user_id, l.visit_at, u.email_verified
from listing l
join interest_complex i on i.household_id = l.household_id and i.complex_id = l.complex_id
join household_member m on m.household_id = l.household_id
join "user" u on u.id = m.user_id
where l.visit_at > $1 and l.visit_at <= $2 order by l.visit_at, l.id, u.id;

\set plan 'explain (analyze, buffers, settings)'
\echo '== Q1 면적 구분, 큰 단지'
:plan execute q1(:big);
\echo '== Q2 목록 첫 페이지, 큰 단지'
:plan execute q2(:big, :big_area, current_date - interval '5 years', 21);
\echo '== Q2 목록 첫 페이지, 보통 단지'
:plan execute q2(:mid, :mid_area, current_date - interval '5 years', 21);
\echo '== Q3 관심 단지 스무 곳의 최근 한 건'
:plan execute q3(:'ids');
\echo '== Q4 호가 비교, 큰 단지'
:plan execute q4(:big, :big_area, current_date - interval '5 years', current_date);
\echo '== Q5 추이, 큰 단지'
:plan execute q5(:big, :big_area, current_date - interval '5 years', current_date);
\echo '== Q5 추이, 보통 단지'
:plan execute q5(:mid, :mid_area, current_date - interval '5 years', current_date);
\echo '== Q6 변경 감지, 지난달'
:plan execute q6('99001', date_trunc('month', current_date) - interval '1 month', date_trunc('month', current_date));
\echo '== Q7 거래 알림 판정'
:plan execute q7(now() - interval '3 days');
\echo '== Q8 메일 내용'
:plan execute q8(:trade_id);
\echo '== 받는 사람, 큰 단지'
:plan execute recipients(:big);
\echo '== 보내지 않은 발송 기록'
:plan execute pending(now() - interval '3 days', now());
\echo '== 방문 알림 대상'
:plan execute visits(now(), now() + interval '48 hours');
\echo '== 전 단지 이름(관심 단지 목록과 단지 추가가 매번 읽음)'
:plan select id, name from complex order by name collate "ucs_basic", id;
\echo '== 만료 세션 정리(되돌림)'
begin;
:plan delete from spring_session where expiry_time < extract(epoch from now()) * 1000;
rollback;
