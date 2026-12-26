#!/usr/bin/env bash
# Playwright e2e: 테스트 키 생성, postgres와 garage와 가짜 구글 서버와 가짜 메일 서버(mailpit) 컨테이너, 가짜 지오코더, e2e 프로필 앱 jar를 띄우고 테스트 뒤 정리한다.
# e2e용 사진 버킷(estate-photos-e2e)은 실행마다 비운다. 개발용 버킷은 건드리지 않는다.
# 키(사진 버킷 키 포함)와 구글 값은 화면과 파일에 쓰지 않고 이 프로세스의 환경 변수로만 앱에 넘긴다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
WEB="$ROOT/web"
PORT=8081
MOCK_PORT=9090
GEOCODER_PORT=9091
SMTP_PORT=1025
MAILPIT_PORT=8025
LOG_DIR="$WEB/test-results"
APP_LOG="$LOG_DIR/app.log"
dc() { docker compose -f "$ROOT/compose.yaml" "$@"; }

APP_PID=""
GEOCODER_PID=""
POSTGRES_STARTED=0
GARAGE_STARTED=0
STARTED=0

cleanup() {
  local code=$?
  trap - EXIT INT TERM
  [ "$STARTED" = 1 ] || exit "$code"
  if [ -n "$APP_PID" ] && kill -0 "$APP_PID" 2>/dev/null; then
    kill "$APP_PID" 2>/dev/null || true
    wait "$APP_PID" 2>/dev/null || true
  fi
  if [ -n "$GEOCODER_PID" ] && kill -0 "$GEOCODER_PID" 2>/dev/null; then
    kill "$GEOCODER_PID" 2>/dev/null || true
    wait "$GEOCODER_PID" 2>/dev/null || true
  fi
  dc --profile e2e rm -sf mock-oauth2 mailpit >/dev/null || echo "mock-oauth2, mailpit 정리 실패" >&2
  if [ "$POSTGRES_STARTED" = 1 ]; then dc stop postgres >/dev/null || echo "postgres 정리 실패" >&2; fi
  if [ "$GARAGE_STARTED" = 1 ]; then dc stop garage >/dev/null || echo "garage 정리 실패" >&2; fi
  exit "$code"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

fail() { echo "e2e: $*" >&2; exit 1; }

# 아무것도 띄우기 전에 준비물부터 확인한다
JAR="$(ls "$ROOT"/build/libs/*.jar 2>/dev/null | grep -v -- '-plain\.jar$' | head -n 1 || true)"
[ -n "$JAR" ] || fail "앱 jar가 없습니다. 저장소 루트에서 ./gradlew bootJar 를 먼저 실행하세요."
for p in "$PORT" "$MOCK_PORT" "$GEOCODER_PORT" "$SMTP_PORT" "$MAILPIT_PORT"; do
  if lsof -nP -iTCP:"$p" -sTCP:LISTEN >/dev/null 2>&1; then fail "포트 $p 를 이미 쓰고 있어 아무것도 띄우지 않았습니다."; fi
done
(cd "$WEB" && node -e "import('@playwright/test').then(m => process.exit(require('fs').existsSync(m.chromium.executablePath()) ? 0 : 1))") \
  || fail "Playwright 브라우저가 없습니다. cd web && npx playwright install chromium 을 먼저 실행하세요."

mkdir -p "$LOG_DIR"
STARTED=1

running="$(dc ps --status running --services)" || fail "떠 있는 컨테이너 목록을 받지 못했습니다."
if grep -qx garage <<<"$running"; then
  echo "garage는 이미 떠 있어 그대로 둡니다."
else
  GARAGE_STARTED=1
fi
# e2e용 사진 버킷과 키를 준비하고 버킷을 비운다. 출력에 키가 있으므로 변수로만 받는다
garage_output="$(cd "$ROOT" && scripts/garage-init.sh --e2e)" \
  || fail "e2e용 사진 버킷을 준비하지 못했습니다. 이유는 바로 위 garage-init 줄에 있습니다."
photo_key() { printf '%s\n' "$garage_output" | sed -n "s/^ESTATE_PHOTO_S3_$1=//p"; }

if grep -qx postgres <<<"$running"; then
  echo "postgres는 이미 떠 있어 그대로 둡니다."
else
  dc up -d --wait postgres
  POSTGRES_STARTED=1
fi

# 실행마다 깨끗한 데이터베이스. 로컬 개발용 estate는 건드리지 않는다
psql_estate() { dc exec -T postgres psql -v ON_ERROR_STOP=1 -U estate -d estate -c "$1" >/dev/null; }
psql_estate 'DROP DATABASE IF EXISTS estate_e2e WITH (FORCE)'
psql_estate 'CREATE DATABASE estate_e2e'

dc --profile e2e up -d mock-oauth2
for _ in $(seq 60); do
  curl -fs -o /dev/null "http://localhost:$MOCK_PORT/google/.well-known/openid-configuration" && break
  sleep 1
done
curl -fs -o /dev/null "http://localhost:$MOCK_PORT/google/.well-known/openid-configuration" || fail "가짜 구글 서버가 60초 안에 뜨지 않았습니다."

dc --profile e2e up -d mailpit
for _ in $(seq 60); do
  curl -fs -o /dev/null "http://localhost:$MAILPIT_PORT/readyz" && break
  sleep 1
done
curl -fs -o /dev/null "http://localhost:$MAILPIT_PORT/readyz" || fail "가짜 메일 서버가 60초 안에 뜨지 않았습니다."

node "$WEB/tests/e2e/fake-geocoder.mjs" &
GEOCODER_PID=$!
for _ in $(seq 60); do
  kill -0 "$GEOCODER_PID" 2>/dev/null || break
  curl -fs -o /dev/null "http://localhost:$GEOCODER_PORT/req/address" && break
  sleep 1
done
curl -fs -o /dev/null "http://localhost:$GEOCODER_PORT/req/address" || fail "가짜 지오코더가 60초 안에 뜨지 않았습니다."

# 셸에 메일 서버나 계정의 환경 변수가 있어도 메일이 밖으로 나가지 않게, 환경 변수보다 우선하는 명령행 인자로 정한다
ESTATE_COLUMN_KEYS="1:$(openssl rand -base64 32)" \
ESTATE_COLUMN_KEY_ACTIVE=1 \
ESTATE_LOGIN_COOKIE_KEY="$(openssl rand -base64 32)" \
GOOGLE_CLIENT_ID=e2e-client-id \
GOOGLE_CLIENT_SECRET=e2e-client-secret \
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/estate_e2e \
SPRING_DATASOURCE_USERNAME=estate \
SPRING_DATASOURCE_PASSWORD=estate \
ESTATE_PHOTO_S3_ACCESS_KEY="$(photo_key ACCESS_KEY)" \
ESTATE_PHOTO_S3_SECRET_KEY="$(photo_key SECRET_KEY)" \
  java -jar "$JAR" --spring.profiles.active=e2e --server.port="$PORT" \
  --estate.mail.host=localhost --spring.mail.host=localhost --spring.mail.port="$SMTP_PORT" \
  --spring.mail.username= --spring.mail.password= >"$APP_LOG" 2>&1 &
APP_PID=$!

ready=0
for _ in $(seq 60); do
  kill -0 "$APP_PID" 2>/dev/null || break
  if [ "$(curl -s -o /dev/null -w '%{http_code}' "http://localhost:$PORT/api/v1/me" || true)" = 401 ]; then ready=1; break; fi
  sleep 1
done
if [ "$ready" != 1 ]; then
  echo "앱이 60초 안에 뜨지 않았습니다. 로그 끝부분($APP_LOG):" >&2
  tail -n 40 "$APP_LOG" >&2
  exit 1
fi

# 수집을 거치지 않고 가짜 단지 하나와 거래 45건(84.97, 7일 간격이라 모두 5년 안), 114.50의 거래 5건(해제된 거래와 그 해제 전 행 포함)을 넣는다. 스키마는 앱의 Flyway가 만든 뒤다.
# 단지 이름, 건수, 114.50의 면적과 금액은 tests/e2e/support.ts의 SEED_COMPLEX, SEED_TRADE_COUNT,
# SEED_TREND_AREA, SEED_TREND_AMOUNTS, SEED_CANCELED_AMOUNT와 같아야 한다.
dc exec -T postgres psql -v ON_ERROR_STOP=1 -U estate -d estate_e2e >/dev/null <<'SQL'
insert into complex (id, apt_seq, name, sgg_cd, umd_nm, jibun)
values (nextval('complex_id_seq'), '99999-fake-e2e', '예시마을 1단지', '99999', '예시동', '123-4');
insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, first_seen_at)
select nextval('trade_id_seq'), c.id, current_date - n * 7, n, 84.97, 90000, false, 1, now()
from complex c, generate_series(1, 45) n
where c.apt_seq = '99999-fake-e2e';
insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, first_seen_at)
select nextval('trade_id_seq'), c.id, current_date - t.n, t.floor, 114.50, t.amount, t.canceled, 1, now()
from complex c, (values (5, 9, 160000, true), (5, 9, 160000, false), (10, 11, 150000, false),
                        (40, 12, 145000, false), (70, 13, 140000, false)) as t(n, floor, amount, canceled)
where c.apt_seq = '99999-fake-e2e';
SQL

cd "$WEB"
E2E_BASE_URL="http://localhost:$PORT" npx playwright test
