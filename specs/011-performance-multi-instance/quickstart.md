# Quickstart: 011 성능과 여러 대 실행 개선

011을 로컬에서 띄워 확인하는 방법입니다. 값(키, 비밀번호, 실제 이메일, 실제 단지 이름과 주소)은 이 문서에 적지 않습니다. 명령은 따로 적지 않으면 저장소 루트에서 실행합니다. 새 환경 변수는 없습니다.

확인은 셋입니다.

| 확인 | 무엇을 | 누가 |
|---|---|---|
| [가짜 로그인으로 확인하기](#가짜-로그인으로-확인하기) | 사진과 화면 파일이 바뀐 대로 보이고 요청되는지 | 구현한 쪽 |
| [수정한 뒤 다시 측정하기](#수정한-뒤-다시-측정하기) | SC-001~SC-005와 SC-008의 값, 지도 상한을 나눈 값의 합(FR-023) | 구현한 쪽 |
| [실제 구글 계정으로 확인하기](#실제-구글-계정으로-확인하기) | 앞 기능의 화면이 그대로인지 | 저장소 소유자 |

## 가짜 로그인으로 확인하기

[008 quickstart의 "가짜 로그인으로 확인하기"](../008-visit-photos/quickstart.md#가짜-로그인으로-확인하기)와 같이 컨테이너와 e2e 프로필의 앱을 띄우고 가짜 단지 "예시마을 1단지"를 만듭니다. `http://localhost:8081`을 열고 개발자 도구의 기기 화면에서 너비를 360px로 두고, Network 탭에서 "Disable cache"를 꺼 둡니다. 이 선택이 켜져 있으면 화면 파일을 늘 다시 다운로드합니다.

사진은 긴 변이 2,048픽셀을 넘는 아무 사진 하나와, 긴 변이 384픽셀보다 작은 그림 하나를 사용합니다. 사람이나 주소가 나온 사진은 사용하지 않습니다.

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | 로그인해 가구를 만들고, 예시마을 1단지에 가짜 매물을 등록하고, 큰 사진과 작은 그림을 붙여 임장 기록 저장 | 업로드 요청이 사진마다 하나이고 모두 201입니다. 새 문구가 없습니다 |
| 2 | 매물 상세에서 두 사진 보기 | 작은 그림 두 장이 96x72로 보이고 가로 스크롤이 없습니다. Network의 두 요청은 주소가 `/thumbnail`로 끝나고, 큰 사진의 것도 수십 KB 이하입니다 |
| 3 | 큰 사진을 누르기 | 새 탭에 크게 보입니다. 주소가 `/thumbnail`로 끝나지 않습니다 |
| 4 | 기록의 "수정"을 눌러 수정 화면 열기 | 작은 그림이 같은 `/thumbnail` 주소로 보입니다 |
| 5 | 매물 상세를 새로 고치기 | Network에서 `/assets/`의 JS와 CSS가 "disk cache"나 "memory cache"입니다. 사진 요청은 다시 나갑니다 |
| 6 | Network에서 `/thumbnail` 요청과 `/api/v1/me` 요청의 응답 머리글 보기 | `Cache-Control`에 `no-store`가 있습니다 |
| 7 | 주소창에 `http://localhost:8081/assets/none.js` 열기 | 화면이 아니라 404의 JSON이 보입니다 |
| 8 | 주소창에 매물 상세의 주소를 바로 열기 | 매물 상세가 열립니다 |
| 9 | 사진 하나를 삭제하고, 2에서 복사한 그 사진의 `/thumbnail` 주소를 새 탭에서 열기 | 404의 JSON이 보입니다 |
| 10 | 시크릿 창에서 남은 사진의 `/thumbnail` 주소 열기 | 401의 JSON이 보입니다 |
| 11 | 앱 로그 보기 | 이 확인에서 생긴 WARN과 ERROR가 없고, 오브젝트 키(UUID)가 없습니다. 가짜 지오코더를 띄우지 않았으면 지도 위치를 찾지 못했다는 WARN(`지오코더 호출 실패`)은 제외하고 봅니다 |

끝나면 앱을 멈추고 만든 데이터베이스와 컨테이너를 008 quickstart대로 정리합니다.

## 수정한 뒤 다시 측정하기

`scripts/perf/`의 도구를 사용합니다. 도구는 측정용 데이터베이스 `estate_perf`와 e2e용 사진 버킷만 사용하고, 개발용 데이터베이스와 버킷은 건드리지 않습니다. e2e와 포트와 버킷을 함께 사용하므로 e2e와 동시에 실행하지 않습니다. 측정하는 동안 이 PC에서 다른 무거운 일을 하지 않습니다.

값에는 "가짜 거래로 만든 추정 규모이고 개발용 PC 한 대에서 측정"했다는 조건을 함께 적습니다.

### 준비

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | postgres와 garage 컨테이너가 떠 있는지 확인하고 `./gradlew bootJar` | jar가 만들어집니다 |
| 2 | `scripts/perf/perf.sh db-create`, `scripts/perf/perf.sh up 1`, `scripts/perf/perf.sh sql seed -v rows=289725`(지역은 기본값 25곳) | 앱이 8081에 뜨고 가짜 거래 약 29만 행이 들어갑니다 |
| 3 | `java scripts/perf/Photos.java --noise 33`, `node scripts/perf/sessions.mjs --count 100 --photos 10` | 사진 한 장이 약 700KB이고, 첫 사용자의 매물에 사진 열 장이 있습니다 |

거래 수는 수정하기 전의 값을 측정한 때와 같습니다. 서버 두 대의 수정하기 전 값만 더 작은 자료(지역 한 곳)에서 측정했고, 수집은 두 서버의 원본 저장이 함께 시작하게 맞춰 겹치게 했습니다(맞추지 않은 세 번에서도 이력이 중복됨). 수정한 뒤에는 응답을 늦춰 겹치게 합니다. 두 대의 확인은 수집이 가짜 지역의 가짜 응답만 읽고, 발송이 새로 넣은 거래만 보내고, 나머지는 새로 만든 사용자의 요청만 보므로 거래 수에 영향받지 않습니다.

수집을 활성화하는 앱 인자는 아래와 같습니다. 원본 응답 버킷도 가짜 서버라 개발용 버킷에 닿지 않습니다.

```bash
COL=(--estate.collector.regions=99999 --estate.collector.service-key=fake '--estate.collector.cron=0 * * * * *'
  --estate.collector.base-url=http://localhost:9092/trade --estate.collector.raw.endpoint=http://localhost:9092
  --estate.collector.raw.region=garage --estate.collector.raw.bucket=fake-raw
  --estate.collector.raw.access-key=fake --estate.collector.raw.secret-key=fake)
```

### 화면(SC-004, SC-005)

| 순서 | 할 일 | 기대 결과 | 수정하기 전 |
|---|---|---|---|
| 4 | `node scripts/perf/screen.mjs listing` | "처음"과 "다시"의 사진 바이트가 모두 5MB 이하이고 못 그린 사진이 0입니다 | 7,074,390 |
| 5 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 1 --sql-log`, `node scripts/perf/screen.mjs home` | "다시"의 정적 파일이 모두 캐시이고 바이트가 0입니다 | 322,500 |
| 6 | 5의 "다시"가 적은 로그 시작 줄로 `scripts/perf/perf.sh sqlcount {시작 줄}` | 세션 SELECT 5, UPDATE 4입니다. 화면 파일 둘의 몫(SELECT 4, UPDATE 2)이 없어집니다 | SELECT 9, UPDATE 6 |

### 수집과 알림이 서로 기다리지 않음(SC-002, SC-003)

| 순서 | 할 일 | 기대 결과 | 수정하기 전 |
|---|---|---|---|
| 7 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 1 -- --estate.notification.interval=10s "${COL[@]}"`. 로그에 `종류=범위 확장`과 `성공=60`이 나올 때까지 기다리기 | 60개월을 채웁니다. 그 뒤 수집은 매분 0초에 여섯 범위입니다 | |
| 8 | 아래 "긴 수집 한 번"을 세 번 되풀이하고, 그 순서 2에서 `scripts/perf/perf.sh sql visit -v seconds=90` 실행 | 세 번 모두 `mails`가 1이고, `firstMail`이 `종류=매일 수집` 요약 로그보다 앞서며 `visit`이 출력한 방문 일시보다 60초 이상 앞섭니다(방문 일시를 바꾼 때부터 발송 간격의 세 배인 30초 안) | 세 번 모두 오지 않음 |
| 9 | "긴 수집 한 번"을 한 번 하고, 그 순서 2에서 `date -u`에 이어 `scripts/perf/perf.sh sql alerts -v count=1` 실행 | `mails`가 100(준비에서 만든 100명에게 한 통씩)이고 `duplicateMails`가 0이며, `lastMail`이 요약 로그보다 앞서고 `date -u`의 시각부터 30초 안입니다 | 측정하지 않음. 코드로는 수집이 끝난 뒤에 발송함 |
| 10 | 거래 지연이 0이고 앞 수집의 요약 로그가 나온 것을 확인하고, `curl -X POST 'localhost:9092/admin/smtp?delay=300'`. 어느 분의 28초쯤에 한 번 `curl -X POST localhost:9092/admin/reset`과 `scripts/perf/perf.sh sql alerts -v count=10`. 다음 0초와 통계의 `firstTradeCall`을 비교. 1,000통이 모두 끝나 "알림 발송" 로그가 나온 뒤에 다음 순서로 넘어감(남은 메일이 13에서 재발송되지 않게 함) | 메일 1,000통을 보내는 동안 수집의 첫 호출이 0초에서 5초 안입니다 | 293.9초 |

긴 수집 한 번은 아래와 같습니다. 여섯 범위의 응답을 20초씩 늦춰 약 2분 걸립니다.

1. 앞 수집의 `종류=매일 수집` 요약 로그가 나온 뒤 처음 오는 28초쯤에 `curl -X POST 'localhost:9092/admin/trades?delay=20000'`과 `curl -X POST localhost:9092/admin/reset`을 한 번씩 호출합니다. 통계를 비우지 않으면 앞 수집의 호출이 남아 `tradeCalls`가 1이 되는 때를 알 수 없고, 수집이 쉬는 동안 넣은 알림은 수정하지 않은 코드에서도 옵니다.
2. 다음 0초에 수집이 시작해 `curl localhost:9092/admin/stats`의 `tradeCalls`가 1이 되면 바로 표의 명령을 실행합니다.
3. 이 수집의 `종류=매일 수집` 요약 로그가 나올 때까지 기다린 뒤 통계를 봅니다. 통계의 시각은 UTC라 앱 로그와 비교할 때 시간대를 맞춥니다.
4. `curl -X POST 'localhost:9092/admin/trades?delay=0'`으로 지연을 없앱니다. 요약 로그가 나오기 전에 없애면 수집이 짧아집니다.

### 서버 두 대(SC-001, SC-008, FR-023)

| 순서 | 할 일 | 기대 결과 | 수정하기 전 |
|---|---|---|---|
| 11 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 2 -- "${COL[@]}"`, `curl -X POST 'localhost:9092/admin/trades?delay=300'` | 두 앱과 프록시가 뜹니다. `/admin/barrier`는 활성화하지 않습니다. 잠금이 있으면 한 서버만 저장하므로 기다리기만 합니다 | |
| 12 | 매분 30초쯤 응답 내용을 바꾸며(`/admin/reset`, `/admin/trades?stage=change&round=N`, 다음 분에는 `stage=base`) N을 1부터 10까지 되풀이. 실행이 끝날 때마다 `scripts/perf/perf.sh sql collect-dup`과 두 앱의 로그, 통계의 `tradeCalls` 보기 | 스무 번 모두 중복 이력 0행, 실패로 남은 범위 0, 호출 6, 요약 로그는 한 서버에만 있고 다른 서버에는 건너뛰었다는 로그 한 줄 | 열 번 모두 중복(합 90행), 실패로 바뀐 범위 둘, 호출 12 |
| 13 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 2 -- --estate.notification.interval=5s`, `curl -X POST 'localhost:9092/admin/smtp?delay=300'`, `scripts/perf/perf.sh sql alerts -v count=5`. 한 서버에 "알림 발송" 로그가 나온 뒤 발송 간격 하나(5초)를 더 기다려 통계 보기(약 3분) | 새로 간 메일이 500통(준비에서 만든 100명에게 5통씩)이고 통계의 `duplicateMails`가 0입니다. 두 서버의 "알림 발송" 로그에서 보낸 수의 합도 500입니다 | 중복 0 |
| 14 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 2`, `node scripts/perf/two-servers.mjs same --wait-reauth` | 모두 "통과"이고 종료 코드 0입니다. 축소본의 두 서버 보기와 삭제한 뒤의 404가 들어 있습니다. 매물을 새로 등록해 수신자 수를 바꾸므로 13보다 뒤에 합니다 | 축소본 말고는 모두 통과 |
| 15 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh up 2 -- --estate.geocoder.daily-limit-per-user=2`, `node scripts/perf/two-servers.mjs limit --per 2` | 전체 상한 5를 두 대로 나눈 값(내림해 2)입니다. 출력의 `total`이 4라 전체 상한 5를 넘지 않습니다. 이 명령은 합이 얼마든 종료 코드가 0이므로 `total`을 봅니다. 가짜 지오코더는 `up`이 띄우고 e2e 프로필이 가리키므로 다른 인자는 없습니다 | 나누지 않은 5에서 합 10 |
| 16 | `scripts/perf/perf.sh down`, `scripts/perf/perf.sh db-drop` | 데이터베이스와 측정용 파일이 없어집니다. 결과는 `build/perf/`에 남습니다 | |

측정한 값은 결정 기록 0019와 개선 후보의 해당 행에 적습니다.

## 실제 구글 계정으로 확인하기

앱을 다시 띄우면 바로 확인할 수 있습니다. 마이그레이션은 없습니다. 기대 결과가 다르면 그 단계와 화면을 알려 주세요. 확인 결과를 공개 문서나 이슈에 옮길 때 단지 이름과 이메일은 적지 않습니다.

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | 이 기능 전에 업로드한 사진이 있는 매물 상세 열기(없으면 건너뜀) | 작은 그림이 전과 같이 보입니다 |
| 2 | 사진 두 장을 붙여 임장 기록 저장 | 작은 그림이 흐리거나 눕지 않고 보입니다 |
| 3 | 작은 그림을 누르기 | 새 탭에 크고 선명한 사진이 보입니다 |
| 4 | 로그아웃하고 다시 로그인해 관심 단지 목록 열기 | 전과 같이 보입니다 |
| 5 | 붙인 사진을 삭제하고 기록 삭제 | 화면에서 없어지고 오류가 없습니다 |
