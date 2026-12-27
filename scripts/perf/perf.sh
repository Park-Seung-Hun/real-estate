#!/usr/bin/env bash
# 성능과 서버 두 대 측정의 준비와 정리. 저장소 루트에서 scripts/perf/perf.sh 로 실행한다. macOS에서만 확인했다(stat의 인자가 다름).
#
# 사용법
#   perf.sh db-create                    데이터베이스 estate_perf를 새로 만들고 e2e용 사진 버킷을 비운다
#   perf.sh up 1 [선택] [-- 앱 인자]      앱 한 대(8081)
#   perf.sh up 2 [선택] [-- 앱 인자]      앱 두 대(8082는 a, 8083은 b)와 프록시(8081)
#       --sql-log                        앱 로그에 SQL 문장을 남긴다(값은 남지 않음). 사실 확인용이고 부하 측정에는 쓰지 않는다
#       --split-keys login|column        b에만 다른 임시 쿠키 키나 열 키를 준다(두 대일 때만)
#       --proxy "인자"                   proxy.mjs에 넘길 인자. 예: --proxy "--rule ^/login/oauth2/code/=b"
#       -- --estate.x.y=z                앱에 그대로 넘긴다. 아래 기본값과 같은 이름이면 기본값 대신 쓴다
#   perf.sh down                         up이 띄운 것만 멈춘다. 데이터베이스와 버킷은 남긴다
#   perf.sh sql 이름 [psql 인자]          sql/이름.sql을 estate_perf에서 실행한다. 예: perf.sh sql seed -v rows=300000
#   perf.sh sample 초 이름               그 시간 동안 연결 수, 커밋 수, CPU를 build/perf/이름.db.csv와 이름.cpu.txt에 적는다
#   perf.sh sqlcount 시작줄 [a|b]         앱 로그의 시작줄 다음부터 SQL 종류별 수를 센다(--sql-log로 띄웠을 때)
#   perf.sh loglines [a|b]               앱 로그의 지금 줄 수
#   perf.sh db-drop                      데이터베이스 estate_perf와 build/perf의 키, 세션, 사진을 삭제하고 e2e용 버킷을 비운다
#
# 만드는 것: 데이터베이스 estate_perf, build/perf/(로그, PID, 측정용 열 키와 쿠키 키, 세션 쿠키, 결과),
#            컨테이너 mock-oauth2, 앱과 가짜 서버와 프록시 프로세스, e2e용 사진 버킷 estate-photos-e2e의 파일
# 지우는 것: db-create와 db-drop이 estate_perf를 삭제하고 estate-photos-e2e를 비운다. down이 mock-oauth2 컨테이너를 삭제한다
# 건드리지 않는 것: 데이터베이스 estate, 개발용 버킷의 파일, postgres와 garage 컨테이너(떠 있지 않으면 실패하고 띄우지 않는다)
#
# 저장소 키는 garage에서 읽어 이 프로세스의 환경 변수로만 넘기고 화면과 파일에 쓰지 않는다.
# 열 키와 쿠키 키는 앱을 다시 띄워도 같아야 해 build/perf/keys(권한 600)에 둔다. 가짜 자료에만 쓰는 새로 만든 값이다.
# e2e와 포트, 사진 버킷을 함께 쓰므로 e2e와 동시에 실행하지 않는다.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
STATE="$ROOT/build/perf"
readonly DB=estate_perf
readonly BUCKET=estate-photos-e2e
# 개발용 컨테이너를 띄운 compose 프로젝트. 워크트리에서 실행해도 같은 컨테이너를 가리킨다. 저장소를 내려받은 폴더의 이름이 다르면 이 환경 변수로 바꾼다
export COMPOSE_PROJECT_NAME="${COMPOSE_PROJECT_NAME:-real-estate}"

fail() { echo "perf: $*" >&2; exit 1; }
[ -f "$ROOT/compose.yaml" ] || fail "저장소 루트를 찾지 못했습니다. 저장소 안의 scripts/perf/perf.sh 를 실행하세요."
dc() { docker compose -f "$ROOT/compose.yaml" "$@"; }
pg() { dc exec -T postgres psql -X -v ON_ERROR_STOP=1 -U estate "$@"; }
now_utc() { date -u +%Y-%m-%dT%H:%M:%SZ; }

require_containers() {
  local running
  running="$(dc ps --status running --services)" || fail "떠 있는 컨테이너 목록을 받지 못했습니다."
  grep -qx postgres <<<"$running" || fail "postgres 컨테이너가 떠 있지 않습니다."
  grep -qx garage <<<"$running" || fail "garage 컨테이너가 떠 있지 않습니다."
}

empty_bucket() {
  # 출력에 저장소 키가 있어 버린다. 실패한 이유는 표준 오류로 나온다
  (cd "$ROOT" && scripts/garage-init.sh --e2e) >/dev/null || fail "e2e용 사진 버킷을 비우지 못했습니다."
}

require_down() { [ ! -s "$STATE/pids" ] || fail "앱이 떠 있는 것으로 기록돼 있습니다. perf.sh down 을 먼저 실행하세요."; }

db_create() {
  require_containers
  require_down
  mkdir -p "$STATE"
  # estate에 연결하지 않으려고 관리용 데이터베이스 postgres로 연결한다
  pg -q -d postgres -c "drop database if exists $DB with (force)" -c "create database $DB"
  empty_bucket
  rm -f "$STATE/keys" "$STATE/sessions.tsv"
  (umask 077 && {
    echo "COLUMN_A=$(openssl rand -base64 32)"
    echo "COLUMN_B=$(openssl rand -base64 32)"
    echo "LOGIN_A=$(openssl rand -base64 32)"
    echo "LOGIN_B=$(openssl rand -base64 32)"
  } >"$STATE/keys")
  echo "$DB 를 만들었습니다. 테이블은 perf.sh up 이 띄운 앱의 Flyway가 만듭니다."
}

db_drop() {
  require_containers
  require_down
  pg -q -d postgres -c "drop database if exists $DB with (force)"
  empty_bucket
  rm -rf "$STATE/keys" "$STATE/sessions.tsv" "$STATE/photos"
  echo "$DB 를 삭제했습니다. 측정 결과와 로그는 $STATE 에 남아 있습니다."
}

key() { sed -n "s/^$1=//p" "$STATE/keys"; }

# PID와, 그 PID가 아직 내가 띄운 프로세스인지 볼 표식을 적는다
remember() { printf '%s\t%s\n' "$1" "$2" >>"$STATE/pids"; }

wait_for() { # 이름 PID 주소 기대상태 로그
  local code
  for _ in $(seq 90); do
    kill -0 "$2" 2>/dev/null || break
    code="$(curl -s -o /dev/null -w '%{http_code}' "$3" || true)"
    if [ "$code" = "$4" ]; then return 0; fi
    sleep 1
  done
  tail -n 40 "$5" >&2
  fail "$1 이 90초 안에 뜨지 않았습니다. perf.sh down 으로 정리하세요."
}

SPLIT=""
SQL_LOG=0
EXTRA=()

# 같은 이름을 두 번 주면 Spring이 두 값을 쉼표로 이으므로, 사용자가 준 이름의 기본값은 뺀다
add_default() { # --이름 값
  local given
  for given in ${EXTRA[@]+"${EXTRA[@]}"}; do
    case "$given" in "$1="*) return 0 ;; esac
  done
  ARGS+=("$1=$2")
}

start_app() { # 이름 포트
  local name="$1" port="$2" log="$STATE/app-$1.log" column login pid
  column="$(key COLUMN_A)"
  login="$(key LOGIN_A)"
  if [ "$name" = b ] && [ "$SPLIT" = column ]; then column="$(key COLUMN_B)"; fi
  if [ "$name" = b ] && [ "$SPLIT" = login ]; then login="$(key LOGIN_B)"; fi
  ARGS=(--spring.profiles.active=e2e "--server.port=$port")
  add_default --spring.mail.host localhost
  add_default --spring.mail.port 1026
  add_default --estate.mail.host localhost
  # 정한 시나리오에서만 예약 작업이 돌게 한다. 세션 정리(매분)는 라이브러리 기본값 그대로다
  add_default --estate.notification.interval 24h
  add_default --estate.photos.cleanup-cron -
  add_default --estate.collector.cron -
  add_default --estate.collector.regions ""
  if [ "$SQL_LOG" = 1 ]; then
    ARGS+=(--logging.level.org.springframework.jdbc.core.JdbcTemplate=DEBUG --logging.level.org.hibernate.SQL=DEBUG
      --logging.level.org.springframework.orm.jpa.JpaTransactionManager=DEBUG)
  fi
  (
    # 셸에 실제 서비스의 값이 있어도 앱에 넘어가지 않게 지운다
    for v in $(compgen -e | grep -E '^(ESTATE|SPRING|SERVER|LOGGING|GOOGLE|VWORLD|DATA_GO_KR|LAWD)_' || true); do unset "$v"; done
    export ESTATE_COLUMN_KEYS="1:$column" ESTATE_COLUMN_KEY_ACTIVE=1 ESTATE_LOGIN_COOKIE_KEY="$login"
    export GOOGLE_CLIENT_ID=e2e-client-id GOOGLE_CLIENT_SECRET=e2e-client-secret
    export SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:5432/$DB"
    export SPRING_DATASOURCE_USERNAME=estate SPRING_DATASOURCE_PASSWORD=estate
    export ESTATE_PHOTO_S3_ACCESS_KEY="$PHOTO_ACCESS" ESTATE_PHOTO_S3_SECRET_KEY="$PHOTO_SECRET"
    # shellcheck disable=SC2086
    exec nohup java ${PERF_JAVA_OPTS:--Xmx1g} -jar "$JAR" "${ARGS[@]}" ${EXTRA[@]+"${EXTRA[@]}"}
  ) >"$log" 2>&1 &
  pid=$!
  remember "$pid" "--server.port=$port"
  wait_for "앱 $name" "$pid" "http://localhost:$port/api/v1/me" 401 "$log"
  echo "앱 $name: 포트 $port, PID $pid, 로그 $log"
}

start_node() { # 이름 스크립트 주소 기대상태 [인자...]
  local name="$1" script="$2" url="$3" expected="$4" log="$STATE/$1.log" pid
  shift 4
  nohup node "$script" "$@" >"$log" 2>&1 &
  pid=$!
  remember "$pid" "$script"
  wait_for "$name" "$pid" "$url" "$expected" "$log"
}

up() {
  local count="${1-}" proxy_args="" p
  case "$count" in 1 | 2) shift ;; *) fail "up 다음에 1이나 2를 주세요." ;; esac
  while [ "$#" -gt 0 ]; do
    case "$1" in
      --sql-log) SQL_LOG=1; shift ;;
      --split-keys)
        SPLIT="${2-}"
        case "$count$SPLIT" in 2login | 2column) ;; *) fail "--split-keys는 두 대일 때 login이나 column만 됩니다." ;; esac
        shift 2 ;;
      --proxy) proxy_args="${2-}"; shift 2 ;;
      --) shift; EXTRA=("$@"); break ;;
      *) fail "모르는 선택: $1" ;;
    esac
  done
  require_containers
  require_down
  [ -s "$STATE/keys" ] || fail "perf.sh db-create 를 먼저 실행하세요."
  JAR="$(ls -t "$ROOT"/build/libs/*.jar 2>/dev/null | grep -v -- '-plain\.jar$' | head -n 1 || true)"
  [ -n "$JAR" ] || fail "앱 jar가 없습니다. ./gradlew bootJar 를 먼저 실행하세요."
  echo "jar: $JAR ($(stat -f %Sm "$JAR"))"
  for p in 8081 8082 8083 9090 9091 9092 1026; do
    if lsof -nP -iTCP:"$p" -sTCP:LISTEN >/dev/null 2>&1; then fail "포트 $p 를 이미 쓰고 있어 아무것도 띄우지 않았습니다."; fi
  done
  PHOTO_ACCESS="$(dc exec -T garage /garage key info "api-$BUCKET" --key-id 2>/dev/null)" || fail "e2e용 사진 버킷의 키가 없습니다. db-create를 먼저 실행하세요."
  PHOTO_SECRET="$(dc exec -T garage /garage key info "api-$BUCKET" --secret-key 2>/dev/null)" || fail "e2e용 사진 버킷의 키를 읽지 못했습니다."

  : >"$STATE/pids"
  touch "$STATE/mock-started"
  dc --profile e2e up -d mock-oauth2
  for _ in $(seq 60); do
    curl -fs -o /dev/null http://localhost:9090/google/.well-known/openid-configuration && break
    sleep 1
  done
  curl -fs -o /dev/null http://localhost:9090/google/.well-known/openid-configuration \
    || fail "가짜 구글 서버가 60초 안에 뜨지 않았습니다. perf.sh down 으로 정리하세요."
  start_node geocoder "$ROOT/web/tests/e2e/fake-geocoder.mjs" http://localhost:9091/req/address 200
  start_node fakes "$HERE/fake-servers.mjs" http://localhost:9092/admin/stats 200
  if [ "$count" = 1 ]; then
    start_app a 8081
  else
    # 첫 앱이 Flyway를 마친 뒤 둘째를 띄운다
    start_app a 8082
    start_app b 8083
    # shellcheck disable=SC2086
    start_node proxy "$HERE/proxy.mjs" http://localhost:8081/api/v1/me 401 $proxy_args
  fi
  echo "준비됨: http://localhost:8081"
}

down() {
  local pid mark
  if [ -f "$STATE/pids" ]; then
    while IFS=$'\t' read -r pid mark; do
      # PID가 다른 프로세스에 다시 쓰였으면 건드리지 않는다
      if ps -ww -o command= -p "$pid" | grep -qF -- "$mark"; then
        kill "$pid"
        for _ in $(seq 40); do
          kill -0 "$pid" 2>/dev/null || break
          sleep 0.5
        done
        if kill -0 "$pid" 2>/dev/null; then echo "PID $pid 가 20초 안에 끝나지 않았습니다." >&2; fi
      fi
    done <"$STATE/pids"
    rm -f "$STATE/pids"
  fi
  if [ -f "$STATE/mock-started" ]; then
    dc --profile e2e rm -sf mock-oauth2
    rm -f "$STATE/mock-started"
  fi
}

run_sql() {
  local name="${1-}"
  [ -f "$HERE/sql/$name.sql" ] || fail "sql/$name.sql 이 없습니다."
  shift
  # 컨테이너의 시계가 아니라 앱과 같은 이 PC의 시계를 쓴다. 초 아래를 버리면 sessions.mjs 바로 뒤의 alerts가
  # 관심 단지로 넣은 때보다 앞선 거래가 되어 메일이 가지 않는다. date는 밀리초를 적지 못해 node를 쓴다
  pg -d "$DB" -v "now=$(node -p 'new Date().toISOString()')" "$@" <"$HERE/sql/$name.sql"
}

sample() {
  local seconds="${1-}" name="${2-}" pid mark end loop
  case "$seconds" in '' | *[!0-9]*) fail "sample 초 이름" ;; esac
  [ -n "$name" ] || fail "sample 초 이름"
  end=$((SECONDS + seconds))
  (
    # 줄마다 시각, 이름(앱은 포트), CPU%, 메모리. 부하 생성기도 함께 적어 이 PC의 CPU를 얼마나 쓰는지 본다
    while [ "$SECONDS" -lt "$end" ]; do
      at="$(now_utc)"
      while IFS=$'\t' read -r pid mark; do
        ps -o %cpu=,rss= -p "$pid" | awk -v OFS='\t' -v at="$at" -v name="${mark##*[/=]}" '{ print at, name, $1, int($2 / 1024) "MB" }' || true
      done <"$STATE/pids"
      ps -axo %cpu=,rss=,command= | awk -v OFS='\t' -v at="$at" '$3 ~ /java$/ && /Load\.java/ { print at, "Load.java", $1, int($2 / 1024) "MB" }'
      docker stats --no-stream --format "$at\tpostgres\t{{.CPUPerc}}\t{{.MemUsage}}" "$(dc ps -q postgres)" | tr -d % || true
      sleep 1
    done
  ) >"$STATE/$name.cpu.txt" &
  loop=$!
  # xact_commit은 세션이 한가해질 때 늦게 더해지므로 앞뒤 값의 차이로만 읽는다
  echo 'at,connections,active,in_transaction,commits,blocks_read' >"$STATE/$name.db.csv"
  pg -q -t --csv -d "$DB" >>"$STATE/$name.db.csv" <<SQL
select now() as at, count(*) as connections, count(*) filter (where state = 'active') as active,
       count(*) filter (where state like 'idle in transaction%') as in_transaction,
       (select xact_commit from pg_stat_database where datname = '$DB') as commits,
       (select blks_read from pg_stat_database where datname = '$DB') as blocks_read
from pg_stat_activity where datname = '$DB' and pid <> pg_backend_pid()
\watch i=1 c=$seconds
SQL
  wait "$loop"
  awk -F'\t' '{ n[$2]++; cpu[$2] += $3; if ($3 > top[$2]) top[$2] = $3; all[$1] += $3 }
    END { for (name in n) printf "CPU%% %s: 평균 %.0f, 최대 %.0f\n", name, cpu[name] / n[name], top[name]
          for (at in all) if (all[at] > most) most = all[at]
          printf "CPU%% 합의 최대: %.0f\n", most }' "$STATE/$name.cpu.txt"
  awk -F, 'NR > 1 && NF > 1 { n++; active += $3; if ($3 > top) top = $3; if (n == 1) first = $5; last = $5 }
    END { printf "활성 연결: 평균 %.1f, 최대 %d. 커밋: 초당 %.0f\n", active / n, top, (n > 1 ? (last - first) / (n - 1) : 0) }' "$STATE/$name.db.csv"
  echo "적음: $STATE/$name.db.csv, $STATE/$name.cpu.txt"
}

sqlcount() {
  local from="${1-}" log="$STATE/app-${2:-a}.log" part
  case "$from" in '' | *[!0-9]*) fail "sqlcount 시작줄 [a|b]" ;; esac
  part="$(tail -n "+$((from + 1))" "$log")"
  count_of() { grep -cE "$1" <<<"$part" || true; }
  echo "세션 SELECT $(count_of 'SQL statement \[SELECT S\.PRIMARY_ID')"
  echo "세션 UPDATE $(count_of 'SQL statement \[UPDATE SPRING_SESSION( |$)')"
  echo "세션 DELETE $(count_of 'SQL statement \[DELETE FROM SPRING_SESSION( |$)')"
  echo "JdbcTemplate 전체 $(count_of 'Executing (prepared SQL statement|SQL query|SQL update) \[')"
  echo "Hibernate $(count_of 'org\.hibernate\.SQL')"
  echo "트랜잭션 $(count_of 'Creating new transaction with name')"
}

command="${1-}"
[ "$#" -eq 0 ] || shift
case "$command" in
  db-create) db_create ;;
  db-drop) db_drop ;;
  up) up "$@" ;;
  down) down ;;
  sql) run_sql "$@" ;;
  sample) sample "$@" ;;
  sqlcount) sqlcount "$@" ;;
  # macOS의 wc는 앞에 빈칸을 붙인다. sqlcount에 그대로 넘기게 뗀다
  loglines) wc -l <"$STATE/app-${1:-a}.log" | tr -d ' ' ;;
  *) sed -n '2,26p' "$0"; exit 2 ;;
esac
