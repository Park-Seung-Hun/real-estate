# Quickstart: 009 거래 알림

009를 로컬에서 띄워 확인하는 방법입니다. 값(키, 비밀번호, 실제 이메일, 실제 단지 이름과 주소)은 이 문서에 적지 않습니다. 명령은 따로 적지 않으면 저장소 루트에서 실행합니다.

확인은 세 가지입니다. 가짜 로그인과 가짜 메일 서버로 하는 확인은 구글 계정과 메일 계정이 없어도 됩니다. 실제 구글 계정으로 하는 확인도 메일은 가짜 메일 서버로 받습니다. 실제 메일 서버로 보내는 확인은 메일 발송 계정이 있어야 합니다.

## 준비물

[004 quickstart의 준비물](../004-interest-listings/quickstart.md#준비물)을 그대로 따릅니다. 아래가 더 필요합니다.

| 항목 | 기준 |
|---|---|
| 사진 버킷과 API 서버용 키 | 008부터 `ESTATE_PHOTO_S3_ACCESS_KEY`와 `ESTATE_PHOTO_S3_SECRET_KEY`가 없으면 앱이 시작하지 않습니다. [008 quickstart의 준비물](../008-visit-photos/quickstart.md#준비물)대로 만듭니다. 가짜 로그인으로 확인할 때는 아래 절의 명령으로 e2e용 키를 만듭니다 |
| 가짜 메일 서버 | `compose.yaml`의 `mailpit`입니다. 받은 메일은 밖으로 나가지 않고 `http://localhost:8025`에서 봅니다 |
| 실제 메일 서버(마지막 확인에만) | SMTP 587 포트와 STARTTLS를 지원하는 메일 계정. 구글 계정을 사용하면 앱 비밀번호가 필요합니다. 값은 `.env`에만 넣습니다 |

환경 변수 이름은 `.env.example`에 있고 뜻은 [plan의 설정 표](plan.md#설정)와 같습니다. `ESTATE_MAIL_HOST`를 비워 두면 알림을 정하지도 보내지도 않는 것이 기본 상태입니다.

## 가짜 로그인으로 확인하기

구글 계정 없이 앱을 띄웁니다. e2e 스크립트(`web/scripts/e2e.sh`)가 하는 일을 손으로 나눈 것입니다. e2e 프로필은 메일 서버를 Mailpit으로, 실행 간격을 5초로 둡니다. 데이터베이스나 Garage 컨테이너를 다른 compose 프로젝트 이름으로 띄웠으면 아래 `docker compose` 명령과 `scripts/garage-init.sh`에 그 이름을 `COMPOSE_PROJECT_NAME`으로 줍니다. 스크립트도 안에서 `docker compose`를 실행하므로, 주지 않으면 Garage를 하나 더 띄우려다 포트가 겹쳐 실패할 수 있습니다.

```bash
docker compose --profile e2e up -d --wait postgres
docker compose --profile e2e up -d mock-oauth2 mailpit
docker compose exec -T postgres psql -U estate -d estate -c 'CREATE DATABASE estate_manual'
```

e2e용 사진 버킷을 비우고 그 버킷의 키를 만듭니다. 개발용 버킷은 바꾸지 않습니다. 출력의 `ESTATE_PHOTO_S3_ACCESS_KEY`와 `ESTATE_PHOTO_S3_SECRET_KEY`를 아래 `java -jar` 앞의 같은 이름에 넣습니다. 이 두 값은 파일에 저장하지 않습니다.

```bash
scripts/garage-init.sh --e2e
```

005의 가짜 지오코더는 띄우지 않아도 이 확인에 영향이 없습니다.

```bash
./gradlew bootJar
ESTATE_PHOTO_S3_ACCESS_KEY=<출력의 값> ESTATE_PHOTO_S3_SECRET_KEY=<출력의 값> \
ESTATE_COLUMN_KEYS="1:$(openssl rand -base64 32)" ESTATE_COLUMN_KEY_ACTIVE=1 \
ESTATE_LOGIN_COOKIE_KEY="$(openssl rand -base64 32)" \
GOOGLE_CLIENT_ID=e2e-client-id GOOGLE_CLIENT_SECRET=e2e-client-secret \
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/estate_manual \
SPRING_DATASOURCE_USERNAME=estate SPRING_DATASOURCE_PASSWORD=estate \
java -jar "$(ls build/libs/*.jar | grep -v plain | head -n 1)" --spring.profiles.active=e2e --server.port=8081 \
  --estate.mail.host=localhost --spring.mail.host=localhost --spring.mail.port=1025 \
  --spring.mail.username= --spring.mail.password=
```

마지막 두 줄은 셸에 다른 메일 서버의 환경 변수가 있어도 메일이 Mailpit으로만 가게 합니다.

앱이 뜬 뒤 e2e 스크립트의 `insert into complex`와 `insert into trade` 문장을 `estate_manual`에 넣어 가짜 단지 "예시마을 1단지"를 만듭니다. 새 거래는 아래 SQL로 넣습니다. 실행할 때마다 `92000`을 다른 금액으로 바꿉니다. 해제는 `false`를 `true`로, `'신규'`를 `'해제'`로 바꿉니다.

```sql
with t as (
  insert into trade (id, complex_id, deal_date, floor, exclusive_area, amount, canceled, same_key_count, first_seen_at)
  select nextval('trade_id_seq'), id, current_date - 3, 7, 84.97, 92000, false, 1, now()
  from complex where apt_seq = '99999-fake-e2e'
  returning id, first_seen_at)
insert into trade_history (id, trade_id, change_type, observed_at)
select nextval('trade_history_id_seq'), id, '신규', first_seen_at from t;
```

브라우저 둘로 `http://localhost:8081`을 열고 개발자 도구의 기기 화면에서 너비를 360px로 둡니다. "사람 가"는 일반 창, "사람 나"는 시크릿 창입니다. 가짜 로그인 화면의 claims에 `{"email": "ga@example.com", "email_verified": true, "name": "가"}`처럼 넣습니다.

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | 사람 가로 로그인해 가구를 만들고 예시마을 1단지를 관심 단지로 추가. 사람 나를 `email_verified`를 `false`로 넣어 초대 링크로 들어오게 하기 | 두 사람의 관심 단지 목록에 "알림 설정" 버튼이 있고 가로 스크롤이 없습니다 |
| 2 | 사람 나의 창에서 "알림 설정" | "구글에서 검증되지 않은 이메일이라 알림을 보내지 않습니다"가 보이고 "거래 알림"이 켜져 있습니다 |
| 3 | 사람 가의 창에서 "알림 설정" | 그 문장이 없고 "알림은 구글 로그인 이메일로 보냅니다"와 켜진 "거래 알림"이 보입니다 |
| 4 | 새 거래를 SQL로 넣고 10초 뒤 `http://localhost:8025` 보기 | 사람 가의 주소로 "[거래 알림] 예시마을 1단지 새 거래" 한 통이 있고, 사람 나의 주소로는 없습니다. 본문에 계약일, 84.97m2, 7층, 92,000만원, 단지 상세 링크가 있고 주소, 동, 호는 없습니다 |
| 5 | 1분쯤 더 기다리기 | 메일이 늘지 않습니다 |
| 6 | 사람 가를 로그아웃하고 메일의 링크 열기 | 로그인 화면이 보이고, 로그인하면 예시마을 1단지의 단지 상세가 열립니다 |
| 7 | 사람 가의 알림 설정에서 체크를 풀고 "저장" | "저장했습니다."가 보입니다. 체크를 다시 누르면 그 문장이 사라집니다. 저장하지 않고 `<`로 나갔다 다시 열면 꺼져 있습니다 |
| 8 | 새 거래를 하나 더 넣고 10초쯤 기다린 뒤, 알림 설정에서 켜고 "저장"하고 다시 기다리기 | 끈 동안 넣은 거래의 메일은 오지 않습니다 |
| 9 | 해제를 하나 넣기 | "[거래 알림] 예시마을 1단지 거래 해제" 한 통이 옵니다 |
| 10 | `docker compose --profile e2e stop mailpit`으로 메일 서버를 멈추고 새 거래를 넣은 뒤, 10초쯤 기다렸다 `docker compose --profile e2e start mailpit` | 멈춘 동안 앱 로그에 "알림 발송 실패"와 예외 클래스 이름만 있고 메일 주소는 없습니다. 다시 켜면 그 거래의 메일이 한 통 옵니다(Mailpit을 멈추면 앞의 메일은 사라집니다) |
| 11 | 사람 가가 단지 상세에서 "관심 단지에서 빼기" | 잠깐 보이는 알림 끝에 "이 단지의 거래 알림은 멈춥니다."가 있습니다. 새 거래를 넣어도 메일이 오지 않습니다 |
| 12 | 사람 나가 가구를 나간 뒤 가구 없음 화면에서 "탈퇴" | 확인 화면의 삭제되는 자료에 "알림 설정, 알림 발송 기록"이 있고 탈퇴됩니다 |

끝나면 앱을 멈추고 `estate_manual` 데이터베이스와 `mock-oauth2`, `mailpit` 컨테이너를 삭제합니다. Garage는 `docker compose stop garage`로 멈추거나, 계속 사용하면 그대로 둡니다.

## 실제 구글 계정으로 확인하기

앱 띄우기는 004와 같습니다([앱 띄우기](../004-interest-listings/quickstart.md#앱-띄우기)). 앱을 다시 띄우면 Flyway가 `V9__trade_alerts.sql`을 적용합니다. 메일이 밖으로 나가지 않게 `.env`에 아래를 넣고 Mailpit을 띄웁니다.

```text
ESTATE_MAIL_HOST=localhost
ESTATE_MAIL_PORT=1025
ESTATE_MAIL_STARTTLS=false
ESTATE_MAIL_FROM=alerts@example.com
ESTATE_PUBLIC_ORIGIN=http://localhost:8080
ESTATE_NOTIFICATION_INTERVAL=10s
```

```bash
docker compose --profile e2e up -d mailpit
```

시작 상태는 계정 가가 owner, 계정 나가 member인 가구 하나와 관심 단지 하나입니다. 새 거래는 위 SQL에서 `where apt_seq = ...`를 `where id = <단지 상세 주소의 번호>`로 바꿔 로컬 데이터베이스(`estate`)에 넣습니다. 넣은 가짜 거래는 확인 뒤 삭제합니다.

각 단계의 기대 결과가 다르면 그 단계와 화면을 알려 주세요. Mailpit 화면에는 실제 이메일과 단지 이름이 보이므로 확인 결과를 공개 문서나 이슈에 옮길 때는 적지 않습니다.

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | 이 기능이 생기기 전에 로그인했던 계정 가로 "알림 설정" 열기 | "거래 알림"이 켜져 있고, 검증되지 않은 이메일 문장이 없습니다. 가로 스크롤이 없습니다 |
| 2 | 앱을 띄우고 10초쯤 뒤 Mailpit 보기 | 이미 수집되어 있던 거래의 메일이 없습니다 |
| 3 | 새 거래를 넣고 10초쯤 기다리기 | 계정 가와 계정 나의 구글 이메일로 한 통씩 있습니다 |
| 4 | 메일의 링크를 일반 창과 시크릿 창(로그아웃한 상태)에서 열기 | 일반 창은 단지 상세가 바로 열리고, 시크릿 창은 구글 로그인 뒤 단지 상세가 열립니다 |
| 5 | 계정 나만 거래 알림을 끄고 새 거래 넣기 | 계정 가에게만 옵니다. 계정 가의 알림 설정은 켜진 그대로입니다 |
| 6 | 계정 나가 가구를 나간 뒤 새 거래 넣기 | 계정 가에게만 옵니다. 계정 나가 3의 링크를 열면 가구 없음 화면입니다 |
| 7 | 앱을 띄운 터미널의 출력에서 두 이메일 주소 찾기 | 한 번도 나오지 않습니다 |

확인이 끝나면 넣은 가짜 거래의 발송 기록, 이력, 거래를 이 순서로 삭제하고, `.env`의 `ESTATE_MAIL_HOST`를 비웁니다. 금액은 넣은 값으로 바꿉니다.

```sql
create temp table fake as select id from trade where complex_id = <단지 번호> and amount in (92000) and deal_date = current_date - 3 and floor = 7;
delete from notification_delivery where trade_id in (select id from fake);
delete from trade_history where trade_id in (select id from fake);
delete from trade where id in (select id from fake);
```

삭제하기 전에 `select * from trade where id in (select id from fake)`로 넣은 행만 있는지 봅니다. 수집한 거래가 섞여 있으면 삭제하지 않습니다.

## 실제 메일 서버로 보내기

메일 발송 계정이 있을 때만 합니다. 없으면 넘김으로 적고 1단계 출시(`main` 머지) 전에 반드시 확인합니다([research R12](research.md#r12-실제-메일-발송-확인)). `.env`의 `ESTATE_MAIL_HOST`, `ESTATE_MAIL_PORT`(587), `ESTATE_MAIL_USERNAME`, `ESTATE_MAIL_PASSWORD`, `ESTATE_MAIL_FROM`에 계정의 값을 넣고 `ESTATE_MAIL_STARTTLS`를 `true`로 바꿉니다. 비워 두면 기본값이 적용되지 않습니다. 메일이 실제 메일함으로 갑니다.

| 순서 | 할 일 | 기대 결과 |
|---|---|---|
| 1 | 비밀번호를 일부러 틀리게 넣고 새 거래 넣기 | 앱 로그에 "알림 발송 실패"와 예외 클래스 이름만 있고 메일은 오지 않습니다 |
| 2 | 비밀번호를 바르게 수정해 다시 띄우기 | 1에서 넣은 거래의 메일이 두 사람의 실제 메일함에 한 통씩 옵니다. 한글이 깨지지 않습니다 |
| 3 | 메일함의 위치 보기 | 스팸함이 아니라 받은편지함입니다. 다르면 알려 주세요 |
| 4 | 앱을 띄운 터미널의 출력에서 이메일 주소, 발신 주소, 비밀번호 찾기 | 한 번도 나오지 않습니다 |

## 자동 테스트

```bash
./gradlew test --rerun
```

```bash
cd web && npx vitest run
```

화면 e2e는 Mailpit 컨테이너를 함께 띄우고 메일을 밖으로 보내지 않습니다.

```bash
./gradlew bootJar
```

```bash
cd web && npm run e2e
```

로컬 데이터베이스 컨테이너를 다른 compose 프로젝트 이름으로 띄웠으면 그 이름을 `COMPOSE_PROJECT_NAME`으로 줍니다.
