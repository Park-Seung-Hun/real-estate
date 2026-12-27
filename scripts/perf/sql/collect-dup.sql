-- 두 서버의 수집이 겹친 결과를 센다(개선 후보의 S8). cron을 매분 0초로 두었을 때 같은 분의 이력을 한 실행으로 본다.
--   perf.sh sql collect-dup
-- 읽기만 한다.
\echo '1. 한 실행에서 같은 거래에 같은 이력이 두 번 이상 남은 수(0이어야 한다)'
select change_type, count(*) as "거래 수", sum(n) as "이력 수"
from (select trade_id, change_type, date_trunc('minute', observed_at) as run, count(*) as n
      from trade_history h join trade t on t.id = h.trade_id join complex c on c.id = t.complex_id
      where c.sgg_cd = '99999'
      group by 1, 2, 3 having count(*) > 1) as repeated
group by change_type order by change_type;
\echo '2. 실행마다의 이력 수(한 대라면 change 단계 첫 실행이 등기 5, 사라짐 1, 신규 1, 해제 1)'
select date_trunc('minute', observed_at) as run, change_type, count(*)
from trade_history h join trade t on t.id = h.trade_id join complex c on c.id = t.complex_id
where c.sgg_cd = '99999' group by 1, 2 order by 1, 2;
\echo '3. 실패로 남은 범위(다른 서버가 같은 실행에서 성공했으면 0이어야 한다)'
select deal_ymd, status, fetched_at, failure_reason from fetch_range
where lawd_cd = '99999' and status = '실패' order by deal_ymd;
