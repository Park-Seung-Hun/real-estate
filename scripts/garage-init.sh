#!/usr/bin/env bash
# 로컬 Garage(compose.yaml의 garage 서비스)를 처음 쓸 수 있게 준비한다. 여러 번 실행해도 안전하다.
# 레이아웃 지정, 버킷 둘(원본 응답, 사진) 생성, 버킷마다 그 버킷에만 읽기/쓰기 권한이 있는 키 하나 생성을 한다.
#   옵션 없음  개발용 버킷을 준비하고 .env에 넣을 네 줄을 출력한다
#   --e2e      사진 버킷을 estate-photos-e2e로 고정해 준비하고 그 버킷의 파일을 모두 삭제한다
#   --unpair   개발용 사진 버킷의 짝 표식(database-fingerprint)만 삭제한다. 이 버킷을 쓰는 앱을 모두 멈춘 뒤 실행한다
set -euo pipefail

fail() { echo "garage-init: $*" >&2; exit 1; }

[ "$#" -le 1 ] || fail "옵션은 하나만 줄 수 있습니다(--e2e 또는 --unpair)."
MODE="${1-}"
case "$MODE" in
    "" | --e2e | --unpair) ;;
    *) fail "모르는 옵션입니다. --e2e나 --unpair만 줄 수 있습니다." ;;
esac
trap 'echo "garage-init: ${LINENO}번째 줄의 명령이 실패해 준비를 마치지 못했습니다." >&2' ERR

RAW_BUCKET="${ESTATE_RAW_S3_BUCKET:-estate-raw}"
PHOTO_BUCKET="${ESTATE_PHOTO_S3_BUCKET:-estate-photos}"
# 비우는 버킷이라 환경 변수로 바꿀 수 없다
E2E_PHOTO_BUCKET="estate-photos-e2e"
# 세 버킷(원본 응답, 개발용 사진, e2e용 사진)의 이름은 어느 옵션에서나 서로 달라야 한다.
# 겹치면 한 키가 다른 용도의 버킷에 권한을 얻고, 그 버킷의 파일이 사진 정리나 e2e 비우기의 대상이 된다
[ "$RAW_BUCKET" != "$PHOTO_BUCKET" ] || fail "원본 응답 버킷과 개발용 사진 버킷의 이름이 같습니다. 서로 다른 이름을 주세요."
[ "$RAW_BUCKET" != "$E2E_PHOTO_BUCKET" ] || fail "원본 응답 버킷에 e2e용 사진 버킷의 이름을 줄 수 없습니다. e2e 준비가 그 버킷을 비웁니다."
[ "$PHOTO_BUCKET" != "$E2E_PHOTO_BUCKET" ] || fail "개발용 사진 버킷에 e2e용 사진 버킷의 이름을 줄 수 없습니다. e2e 준비가 그 버킷을 비웁니다."
if [ "$MODE" = --e2e ]; then PHOTO_BUCKET="$E2E_PHOTO_BUCKET"; fi
KEY_NAME="collector"
PHOTO_KEY_NAME="api-$PHOTO_BUCKET"

g() { docker compose exec -T garage /garage "$@" 2>/dev/null; }

# 사진 버킷 키로 S3 API를 호출한다. 표준 입력으로 curl 설정의 url 줄을 받는다.
# 키는 프로세스 목록에 보이지 않게 인자가 아니라 표준 입력으로 준다.
# -q는 첫 인자일 때만 ~/.curlrc를 읽지 않게 한다. --path-as-is가 없으면 키의 ../를 줄여 다른 파일로 요청이 간다
s3() {
    { printf 'user = "%s:%s"\n' "$photo_access_key" "$photo_secret_key"; cat; } \
        | curl -q -sf --fail-early --globoff --path-as-is --max-time 30 --aws-sigv4 'aws:amz:garage:s3' -X "$1" -K -
}

# e2e용 사진 버킷만 비운다. 목록은 한 번에 1,000개까지 와서 빌 때까지 되풀이한다
empty_e2e_bucket() {
    local listing keys previous=""
    while :; do
        listing="$(echo "url = \"$S3_URL/$E2E_PHOTO_BUCKET?encoding-type=url&list-type=2\"" | s3 GET)" \
            || fail "$E2E_PHOTO_BUCKET 버킷의 목록을 받지 못했습니다."
        # 경로의 /가 %2F로 남으면 Garage가 서명을 거절한다
        keys="$(tr '<' '\n' <<<"$listing" | sed -n 's/^Key>//p' | sed 's|%2F|/|g')"
        [ -n "$keys" ] || break
        [ "$keys" != "$previous" ] || fail "$E2E_PHOTO_BUCKET 버킷의 파일이 삭제되지 않습니다."
        previous="$keys"
        sed "s|.*|url = \"$S3_URL/$E2E_PHOTO_BUCKET/&\"|" <<<"$keys" | s3 DELETE \
            || fail "$E2E_PHOTO_BUCKET 버킷의 파일을 삭제하지 못했습니다."
    done
}

# 다른 폴더(워크트리)에서 실행해도 이미 있는 컨테이너를 다시 만들지 않는다
docker compose up -d --no-recreate garage

# 컨테이너가 명령을 받을 때까지 기다린다
for _ in $(seq 1 30); do
    g status >/dev/null && break
    sleep 1
done

# 노드에 역할이 없을 때만 레이아웃을 지정하고 적용한다
if g status | grep -q "NO ROLE ASSIGNED"; then
    node_id="$(g status | awk '/^[0-9a-f]{16} /{print $1; exit}')"
    g layout assign -z local -c 1GB "$node_id" >/dev/null
    g layout apply --version 1 >/dev/null
fi

# 레이아웃을 적용한 직후에는 버킷 생성이 잠깐 실패할 수 있다
for bucket in "$RAW_BUCKET" "$PHOTO_BUCKET"; do
    retries=0
    until g bucket info "$bucket" >/dev/null || g bucket create "$bucket" >/dev/null; do
        [ "$retries" -lt 10 ] || fail "$bucket 버킷 생성이 열 번 다시 시도해도 실패했습니다."
        retries=$((retries + 1))
        sleep 0.5
    done
done

g key info "$KEY_NAME" >/dev/null || g key create "$KEY_NAME" >/dev/null
# 원본 응답 버킷에만 읽기와 쓰기를 준다. 사진 버킷에는 권한을 주지 않는다
g bucket allow "$RAW_BUCKET" --key "$KEY_NAME" --read --write >/dev/null

g key info "$PHOTO_KEY_NAME" >/dev/null || g key create "$PHOTO_KEY_NAME" >/dev/null
# API 서버용 키는 이름에 든 사진 버킷에만 읽기와 쓰기를 준다
g bucket allow "$PHOTO_BUCKET" --key "$PHOTO_KEY_NAME" --read --write >/dev/null

raw_access_key="$(g key info "$KEY_NAME" --key-id)"
raw_secret_key="$(g key info "$KEY_NAME" --secret-key)"
photo_access_key="$(g key info "$PHOTO_KEY_NAME" --key-id)"
photo_secret_key="$(g key info "$PHOTO_KEY_NAME" --secret-key)"
# 키를 만든 그 컨테이너에만 요청이 가게 주소를 compose에서 구한다
S3_URL="http://$(docker compose port garage 3900)"

if [ "$MODE" = --unpair ]; then
    # 없는 표식의 삭제도 S3는 성공으로 답한다
    echo "url = \"$S3_URL/$PHOTO_BUCKET/database-fingerprint\"" | s3 DELETE \
        || fail "$PHOTO_BUCKET 버킷의 짝 표식을 삭제하지 못했습니다."
    echo "$PHOTO_BUCKET 버킷의 짝 표식을 삭제했습니다."
    exit 0
fi

if [ "$MODE" = --e2e ]; then
    empty_e2e_bucket
    echo "$E2E_PHOTO_BUCKET 버킷을 준비하고 비웠습니다. 아래 사진 키 두 줄은 e2e용이라 .env에 넣지 않습니다."
else
    echo "준비가 끝났습니다. 아래 네 줄을 .env에 넣으세요."
fi
echo "ESTATE_RAW_S3_ACCESS_KEY=$raw_access_key"
echo "ESTATE_RAW_S3_SECRET_KEY=$raw_secret_key"
echo "ESTATE_PHOTO_S3_ACCESS_KEY=$photo_access_key"
echo "ESTATE_PHOTO_S3_SECRET_KEY=$photo_secret_key"
