-- 쓰이지 않는 세션 행을 채워 테이블을 실제 크기로 만들거나(개선 후보의 P1), 만료된 행을 만들어 정리 시간을 잰다(S4).
-- 속성은 지금 있는 세션 하나의 것을 복사하므로 sessions.mjs 뒤에 실행한다. 쿠키 값이 없어 로그인에는 쓸 수 없다.
--   perf.sh sql session-rows -v count=3000 -v expired=false
-- 만드는 것: spring_session과 spring_session_attributes의 행 count개(principal_name은 'filler'). 지우는 것: 없음
begin;
with rows as (
    select gen_random_uuid()::text as id, (extract(epoch from :'now'::timestamptz) * 1000)::bigint as at
    from generate_series(1, :count)
), sessions as (
    insert into spring_session (primary_id, session_id, creation_time, last_access_time, max_inactive_interval, expiry_time, principal_name)
    select id, encode(sha256(id::bytea), 'hex'), at, at, 604800, at + case when :'expired'::boolean then -1000 else 604800000 end, 'filler'
    from rows
    returning primary_id
)
select count(*) as "넣은 세션" from sessions;
insert into spring_session_attributes (session_primary_id, attribute_name, attribute_bytes)
select filler.primary_id, sample.attribute_name, sample.attribute_bytes
from spring_session filler
cross join (select a.* from spring_session_attributes a join spring_session s on s.primary_id = a.session_primary_id
            where s.principal_name <> 'filler' limit 1) sample
where filler.principal_name = 'filler'
on conflict do nothing;
commit;
analyze spring_session, spring_session_attributes;
