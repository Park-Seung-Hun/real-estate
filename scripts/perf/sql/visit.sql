-- 수집이 도는 동안 방문 시각이 지난 알림이 빠지는지 볼 때(개선 후보의 P5) 사용자 한 명의 매물에 가까운 방문 일시를 넣는다. sessions.mjs 뒤에 실행한다.
--   perf.sh sql visit -v seconds=90
-- 바꾸는 것: 번호가 가장 작은 매물의 visit_at. 만드는 행과 지우는 행: 없음
update listing set visit_at = :'now'::timestamptz + make_interval(secs => :seconds)
where id = (select min(id) from listing)
returning id as "매물", visit_at as "방문 일시";
