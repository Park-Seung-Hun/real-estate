-- 메일 발송(개선 후보의 P5)을 일으킬 새 거래와 '신규' 이력을 넣는다. sessions.mjs가 모든 사용자의 관심 단지로 넣은 첫 단지에만 넣으므로
-- 만들어지는 메일은 사용자 수 곱하기 count다. sessions.mjs 뒤에 실행한다(관심 단지로 넣은 뒤에 관측한 거래만 알린다).
--   perf.sh sql alerts -v count=10
-- 만드는 것: trade와 trade_history의 행 count개. 지우는 것: 없음
\set first_complex '(select id from complex order by name collate "ucs_basic", id limit 1)'
with added as (
    insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, first_seen_at)
    select nextval('trade_id_seq'), :first_complex, :'now'::date - 3, 7, 84.97,
           -- 실행마다 다른 금액이라 식별 키가 겹치지 않고 메일도 서로 다르다
           1000000 + currval('trade_id_seq'), false, 1, :'now'::timestamptz
    from generate_series(1, :count)
    returning id, first_seen_at
), history as (
    insert into trade_history (id, trade_id, change_type, observed_at)
    select nextval('trade_history_id_seq'), id, '신규', first_seen_at from added
    returning 1
)
select count(*) as "넣은 거래" from history;
