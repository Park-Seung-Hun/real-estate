# C4 컨테이너

이 문서는 서비스를 따로 실행하는 단위와 데이터를 저장하는 단위로 나눠 보여 줍니다. C4에서는 이런 단위를 컨테이너라고 부르며, Docker 컨테이너와는 다른 뜻입니다. [C4 시스템 컨텍스트](c4-context.md)에서 시스템 하나로 그린 서비스를 1단계 구성과 목표 구성 두 장으로 나눠 그렸습니다.

- 무엇을 한 애플리케이션으로 두고 무엇을 따로 실행하는지는 [결정 기록 0005](../adr/0005-modular-monolith.md)에 있습니다.
- Kafka, Redis, Kubernetes를 어느 단계에 어떤 조건으로 넣는지는 [결정 기록 0004](../adr/0004-staged-adoption.md)에 있습니다.
- 외부 시스템의 호출 단위와 호출 한도는 C4 시스템 컨텍스트의 표에 있습니다.

다이어그램은 Mermaid flowchart로 그렸습니다. 진한 파랑은 사람, 파랑은 컨테이너, 연한 파랑은 1단계 애플리케이션 안의 모듈, 회색은 외부 시스템이고, 점선 화살표는 아직 정하지 않은 관계입니다. 4단계에서 측정한 뒤 정하는 캐시가 여기에 해당합니다.

## 1단계 구성

[PRD 기능 범위](../prd.md#기능-범위)의 1단계 기능을 실행하는 구성입니다.

```mermaid
%%{init: {'flowchart': {'wrappingWidth': 260}}}%%
flowchart TB
  users["본인과 가족 구성원<br/>매물과 임장 기록을 함께 보고<br/>평가와 메모를 각자 남기는 사용자"]
  web["웹 화면<br/>React SPA<br/>휴대폰 화면 폭 기준의 입력과 조회 화면"]
  map["지도 API(브이월드)"]

  subgraph app["애플리케이션(Java, Spring Boot, 한 프로세스)"]
    direction LR
    api["API 서버<br/>매물, 호가 이력, 임장 기록을<br/>저장하고 실거래를 조회"]
    collector["collector<br/>실거래를 매일 수집해<br/>바뀐 거래를 찾음"]
    notifier["알림 발송기<br/>알림 대상을 정하고<br/>메일 발송을 요청"]
  end

  subgraph stores[데이터 저장]
    direction LR
    photo["파일 저장소<br/>S3 호환 오브젝트 저장소<br/>(사진 버킷, 원본 응답 버킷)"]
    db[("데이터베이스<br/>PostgreSQL")]
  end

  trade["아파트 실거래가 API"]
  google["구글 계정(OpenID Connect)"]

  subgraph channels[알림 채널]
    mail["메일 발송 서비스<br/>SMTP, 업체는 설정으로 정함"]
  end

  users -->|"임장 기록, 매물 호가, 방문 일정을 입력하고<br/>실거래 추이를 조회"| web
  web -->|"매물 위치를 지도에 표시"| map
  api -->|"주소를 좌표로 변환<br/>(지도를 그릴 때마다 호출, 좌표를 저장하지 않음)"| map
  web -->|"입력 저장과 조회 요청"| api
  api -->|"임장 기록 사진 저장과 조회<br/>(사진 버킷, 늘 API 서버를 거침)"| photo
  api -->|"매물, 호가 이력, 임장 기록 저장과<br/>실거래 조회"| db
  collector -->|"실거래, 거래 이력, 수집에 실패한 범위 저장"| db
  collector -->|"원본 응답 파일 저장<br/>(원본 응답 버킷)"| photo
  api -->|"로그인과 재인증 확인"| google
  collector -->|"시군구 코드와 계약년월로<br/>매매 실거래 조회"| trade
  notifier -->|"거래 이력, 관심 단지, 방문 일정 조회,<br/>발송 기록 저장"| db
  notifier -->|"거래 알림과 방문 알림<br/>메일 발송 요청"| mail
  mail -->|"알림 메일 전달"| users

  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef container fill:#438dd5,stroke:#2e6295,color:#fff
  classDef module fill:#85bbf0,stroke:#5d82a8,color:#000
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  class users person
  class web,db,photo container
  class api,collector,notifier module
  class map,trade,mail,google ext
```

- API 서버, collector, 알림 발송기는 한 애플리케이션 안에서 모듈로 실행됩니다(결정 기록 0005). 애플리케이션이 멈추면 세 모듈이 함께 멈춥니다.
- collector는 새 거래와 해제를 거래 이력으로 데이터베이스에 쓰고, 알림 발송기가 그 거래 이력을 읽습니다. 둘은 서로 호출하지 않습니다. 모듈 경계는 [C4 컴포넌트](c4-component.md)에 있습니다.
- Kafka, Redis, Kubernetes는 1단계에 넣지 않습니다(결정 기록 0004).
- 사진 파일은 S3 호환 오브젝트 저장소의 사진 버킷에 두고, 화면은 저장소에 접근하지 않고 늘 API 서버를 거칩니다([결정 기록 0014](../adr/0014-file-storage.md)).
- 주소를 좌표로 변환하는 지오코더 API는 화면이 지도를 그릴 때마다 API 서버가 호출하고, 좌표와 찾은 주소는 저장하지 않습니다([결정 기록 0015](../adr/0015-geocoder.md)). 지도는 웹 화면이 정적 지도 이미지(StaticMap API)를 직접 불러와 표시합니다.

### 여러 대로 실행할 때의 조건

1단계는 한 대로 실행합니다. 첫 표의 마지막 행(프록시)은 한 대일 때도 적용하고, 나머지 조건은 애플리케이션을 여러 대로 실행할 때만 적용합니다. 근거 칸의 "측정"은 두 대로 실행해 확인한 것이고, "코드"와 "이끌어 냄"은 코드와 결정에서 이끌어 냈으며 실행해 확인하지 않은 것입니다.

| 조건 | 지키지 않으면 | 근거 |
|---|---|---|
| 같은 빌드를 실행 | 한 서버의 화면 문서가 가리키는 화면 파일이 다른 서버에 없어 404. 축소본을 저장하기 전의 버전은 하루 지난 축소본을 삭제할 수 있음 | [결정 기록 0017](../adr/0017-web-stack.md), [0014](../adr/0014-file-storage.md)에서 이끌어 냄(측정하지 않음) |
| 관심 지역과 지도 상한을 뺀 모든 설정(환경 변수)을 서버마다 같은 값으로 둠 | 같은 요청이나 작업의 결과가 처리한 서버에 따라 달라짐. 예는 아래 표에 있음 | 아래 표 |
| 같은 데이터베이스와 같은 사진 버킷 | 세션과 기록을 서로 모르고, 짝이 맞지 않는 버킷에는 업로드하지 못함 | [결정 기록 0013](../adr/0013-session.md), [0014](../adr/0014-file-storage.md) |
| 관심 지역을 같게 하거나 한 서버에만 설정 | 먼저 시작한 서버의 지역만 수집됨 | [결정 기록 0018](../adr/0018-collection-lock.md) |
| 시계를 NTP로 맞춤 | 재인증 5분과 만료 판단이 서버마다 다르고, 수집이 차례로 두 번 실행될 수 있음 | [결정 기록 0013](../adr/0013-session.md), [0018](../adr/0018-collection-lock.md). 측정하지 않음 |
| `ESTATE_GEOCODER_DAILY_LIMIT`을 서버 수로 나눈 값(내림)으로 | 사용자마다 하루 상한이 서버 수만큼 늘어남 | 측정(상한 5에 두 대면 10). 나눈 값의 합은 011(성능과 여러 대 실행 개선)의 마지막 단계에서 확인해 적음 |
| 처음에는 한 대를 먼저 기동 | 여러 대가 함께 데이터베이스 마이그레이션을 시작함. Flyway가 잠그지만 여러 대의 첫 기동은 확인하지 않음 | 확인하지 않아 순서로 피함 |
| 서버 수와 연결 풀 크기의 곱이 데이터베이스의 최대 연결 수 안 | 연결을 얻지 못한 요청이 실패함. 지금은 서버마다 10, PostgreSQL 기본 100 | 설정에서 계산 |
| 한 대라도 프록시 뒤에서 실행하면 HTTPS 머리글을 해석하는 설정(`server.forward-headers-strategy=framework`)을 둠 | HSTS와 Secure 판단이 맞지 않음 | [001 research R15](../../specs/001-login/research.md#r15-응답-보안-헤더). 여러 대가 아니어도 해당함 |

서버마다 다르면 틀어지는 설정의 예입니다. 측정한 것은 앞의 둘이고, 나머지는 코드에서 이끌어 냈으며 실행하지 않았습니다.

| 설정 | 다르면 | 근거 |
|---|---|---|
| `ESTATE_LOGIN_COOKIE_KEY` | 로그인과 재인증의 시작과 콜백을 다른 서버가 처리하면 실패. 앱 로그에 남지 않음 | 측정 |
| `ESTATE_COLUMN_KEYS`, `ESTATE_COLUMN_KEY_ACTIVE` | 다른 서버가 저장한 내 정보, 매물, 구성원 목록이 500이고 로그인과 재인증도 실패. 키를 바꾸는 동안의 순서는 [개선 후보](../improvement-candidates.md#서버를-여러-대로-늘리기-전에-맞출-것)의 S2에 있음 | 측정 |
| `ESTATE_COLLECTOR_CRON`(수집 시각) | 시계가 맞아도 수집이 차례로 두 번 실행되고 권고 잠금이 막지 못함([결정 기록 0018](../adr/0018-collection-lock.md)) | 코드 |
| `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` | 로그인을 시작한 서버와 콜백을 처리한 서버가 서로 다른 구글 클라이언트를 사용해 로그인이 실패함 | 코드 |
| `estate.web.allowed-origins`(허용 출처) | 상태를 바꾸는 요청이 한 서버에서만 403 | 코드 |
| `ESTATE_PUBLIC_ORIGIN`(서비스 주소) | 발송한 서버에 따라 알림 메일의 링크 주소가 달라짐 | 코드 |

## 목표 구성

4단계까지 마치고 결정 기록 0004의 도입 조건을 모두 만족했을 때의 구성입니다. 측정 결과 넣지 않기로 한 기술이 생기면 그 결정 기록에 맞춰 이 다이어그램을 고칩니다.

```mermaid
%%{init: {'flowchart': {'wrappingWidth': 260}}}%%
flowchart TB
  users["본인과 가족 구성원"]
  web["웹 화면<br/>React SPA"]

  subgraph k3s["k3s 클러스터(경량 Kubernetes)"]
    direction LR
    api["API 서버<br/>Java, Spring Boot<br/>순차 교체로 배포"]
    collector["collector<br/>Java, Spring Boot<br/>예약 작업으로 매일 실행"]
    notifier["알림 발송기<br/>Java, Spring Boot"]
  end

  db[("데이터베이스<br/>PostgreSQL")]
  kafka[("Kafka<br/>거래 변경 이벤트<br/>(신규, 해제, 정정)")]
  redis[("Redis<br/>수집 작업 락과 호출 횟수")]
  pub["공공데이터포털 API<br/>실거래가, 청약홈, 건축물대장,<br/>공동주택 정보, 공동주택 공시가격"]
  mail["메일 발송 서비스<br/>SMTP, 업체는 설정으로 정함"]

  otel["OpenTelemetry Collector"]
  subgraph obsStore[관측 데이터 저장]
    direction LR
    prom[("Prometheus<br/>지표")]
    loki[("Loki<br/>로그")]
    trace[("추적 저장소<br/>정하지 않음")]
  end
  grafana["Grafana<br/>대시보드"]
  alert["Alertmanager<br/>실패 알림 발송"]
  operator["운영자<br/>수집과 알림 발송의<br/>실패 알림 수신자"]

  users -->|"입력과 조회"| web
  web -->|"입력 저장과 조회 요청"| api
  k3s -->|"읽기와 쓰기"| db
  api -->|"거래 변경 이벤트를 읽어<br/>집계 갱신"| kafka
  collector -->|"거래 변경 이벤트 발행"| kafka
  notifier -->|"거래 변경 이벤트를 읽어<br/>알림 대상 계산"| kafka
  collector -->|"수집 작업 락,<br/>호출 횟수"| redis
  api -.->|"4단계에서 캐시를 택하면<br/>단지 추이 조회 캐시"| redis
  collector -->|"실거래, 청약 공고,<br/>단지 기본 정보, 공시가격 조회"| pub
  notifier -->|"알림 메일 발송 요청"| mail
  k3s -->|"지표, 로그, 추적"| otel
  otel -->|"저장"| obsStore
  grafana -->|"조회"| obsStore
  prom -->|"실패 경보"| alert
  alert -->|"실패 알림<br/>(채널 정하지 않음)"| operator
  operator -->|"대시보드 확인"| grafana
  db ~~~ otel

  classDef person fill:#08427b,stroke:#052e56,color:#fff
  classDef container fill:#438dd5,stroke:#2e6295,color:#fff
  classDef ext fill:#999999,stroke:#6b6b6b,color:#fff
  class users,operator person
  class web,api,collector,notifier,db,kafka,redis,otel,prom,loki,trace,grafana,alert container
  class pub,mail ext
```

- k3s(경량 Kubernetes 배포판) 클러스터에서 API 서버, collector, 알림 발송기를 따로 실행합니다. collector는 예약 작업(CronJob)으로 매일 실행하고, API 서버는 순차 교체(롤링 업데이트)로 배포합니다(PRD 기능 범위의 무중단 배포).
- PostgreSQL, Kafka, Redis, 관측 구성을 k3s 클러스터 안에서 실행할지는 배포 환경([PRD 열린 질문](../prd.md#열린-질문))을 정할 때 결정합니다.
- collector는 거래 변경 이벤트(신규, 해제, 정정)를 Kafka에 발행합니다. API 서버는 이 이벤트를 읽어 집계를 갱신하고, 알림 발송기는 같은 이벤트를 읽어 알림 대상을 계산합니다.
- collector는 Redis에 수집 작업 락과 외부 API 호출 횟수를 둡니다. 4단계에서 캐시를 택하면 API 서버가 단지 추이 조회 결과를 Redis에 캐시합니다(점선).
- 관측 구성은 2단계부터 있습니다. OpenTelemetry Collector가 애플리케이션(3단계부터는 API 서버, collector, 알림 발송기)의 지표, 로그, 추적을 받아 Prometheus(지표), Loki(로그), 추적 저장소에 저장합니다. OpenTelemetry Collector는 이 서비스의 collector와 다른 구성 요소입니다.
- 운영자는 Grafana 대시보드로 지표, 로그, 추적을 확인합니다. Prometheus의 경보 규칙 조건을 만족하는 지표가 있으면 Alertmanager가 운영자에게 실패 알림을 보냅니다.
- 추적 저장소와 운영자에게 보내는 실패 알림의 채널은 정하지 않았습니다([결정 기록 0003](../adr/0003-notification-channel.md)의 결과 절).
- 운영자는 C4 시스템 컨텍스트에 없습니다. 실패 알림 채널을 정하지 않아 컨텍스트에는 넣지 않았고, 이 다이어그램에는 실패 알림 수신자로 그렸습니다.
- 목표 다이어그램은 1단계와 달라지는 부분을 중심으로 그렸습니다. 1단계와 같아 뺀 것은 지도 API, 구글 계정, 파일 저장소, 메일이 사용자에게 전달되는 선입니다.
- 데이터베이스는 세 구성 요소가 함께 읽고 쓰므로 k3s 경계에서 선 하나로 그렸습니다. C4 시스템 컨텍스트 다이어그램의 공공데이터포털 API 다섯 개(공동주택 정보 API는 K-apt 기본 정보와 관리비 두 API를 하나로 그린 것)는 상자 하나로 묶었습니다. 보류 중인 카카오톡 메시지 API는 두 다이어그램에 모두 넣지 않았습니다.

## 컨테이너

API 서버, collector, 알림 발송기 행의 "멈추면 영향받는 기능"은 collector와 알림 발송기를 API 서버와 따로 실행하는 3단계부터의 영향입니다. 1단계와 2단계에는 애플리케이션 행이 적용됩니다.

| 컨테이너 | 기술 | 책임 | 멈추면 영향받는 기능 | 단계 |
|---|---|---|---|---|
| 웹 화면 | React, Vite, TypeScript([결정 기록 0017](../adr/0017-web-stack.md)). API 서버와 같은 주소에서 서비스합니다 | 휴대폰 화면 폭을 기준으로 입력 화면과 조회 화면을 보여 줍니다. 매물 위치를 지도에 표시합니다 | 모든 입력과 조회 | 1단계 |
| 애플리케이션 | Java, Spring Boot | API 서버, collector, 알림 발송기를 한 프로세스에서 모듈로 실행합니다 | 모든 기능. 세 모듈이 함께 멈춥니다 | 1단계와 2단계 |
| API 서버 | Java, Spring Boot | 화면이 호출하는 API에 응답합니다. 로그인과 가족 공유를 맡습니다. 매물, 방문 일정, 호가 이력, 임장 기록을 저장하고 조회합니다. 실거래 추이와 호가와 실거래 비교를 조회합니다. 지도를 그릴 때 지오코더 API를 호출해 좌표와 찾은 주소, 지도 표시 키와 등록한 서비스 주소를 화면에 반환합니다. 임장 기록 사진은 암호화해 파일 저장소에 저장하고 다운로드할 수 있게 합니다. 2단계부터 단지 기본 정보, 매물 비교, 계약 추정 표시, 자금 계산을 추가합니다. Kafka를 넣으면 거래 변경 이벤트를 읽어 집계를 갱신합니다 | 로그인과 가족 공유, 매물 등록과 방문 일정, 호가 직접 입력과 이력, 임장 기록과 사진, 지도 표시, 실거래 추이, 호가와 실거래 비교. 2단계부터 단지 기본 정보, 매물 비교, 계약 추정 표시, 자금 계산 | 1단계부터. 3단계 이후에도 한 애플리케이션으로 실행 |
| collector | Java, Spring Boot | 관심 지역 매매 실거래의 최근 5년치를 초기 적재로 수집하고, 그 뒤로 매일 최근 몇 달치를 재수집합니다. 재수집한 결과에서 바뀐 거래(신규, 해제, 등기, 사라짐)를 찾습니다. 정정은 옛 키의 `사라짐`과 새 키의 `신규` 한 쌍으로 나타납니다. 지역과 월 단위로 실패를 기록하고 실패한 범위만 다시 수집합니다. 수집한 원본 응답은 압축해 파일 저장소의 원본 응답 버킷에 보관합니다. 각 외부 API의 하루 호출 한도 안에서 호출합니다. 2단계부터 청약 공고, 단지 기본 정보, 공시가격을 수집합니다. Kafka를 넣으면 거래 변경 이벤트를 발행합니다 | 실거래 추이와 호가와 실거래 비교에 새 거래가 반영되지 않습니다. 새 거래와 해제를 찾지 못해 거래 알림도 보내지 않습니다. 2단계부터 단지 기본 정보 갱신과 새 청약 공고 알림도 멈춥니다 | 1단계부터. 3단계에 따로 실행 |
| 알림 발송기 | Java, Spring Boot | 관심 단지의 새 거래와 해제, 방문 일정을 보고 알림 대상을 정합니다. 같은 거래나 같은 일정의 알림을 같은 사람에게 두 번 보내지 않도록 발송 기록을 남깁니다. 발송 채널은 별도 모듈로 나눠, 채널을 추가해도 알림 판단 로직을 수정하지 않습니다([결정 기록 0003](../adr/0003-notification-channel.md)). 2단계부터 청약 알림을 보냅니다. Kafka를 넣으면 거래 변경 이벤트를 읽어 알림 대상을 계산합니다 | 거래 알림, 방문 알림. 2단계부터 청약 알림 | 1단계부터. 3단계에 따로 실행 |
| 데이터베이스 | PostgreSQL | 사용자, 매물, 방문 일정, 호가 이력, 임장 기록, 실거래, 수집에 실패한 범위, 알림 발송 기록을 저장합니다. 테이블과 키는 [데이터 모델](data-model.md)에 있습니다 | 모든 기능 | 1단계 |
| 파일 저장소 | S3 호환 오브젝트 저장소 | 임장 기록의 사진 파일을 사진 버킷에, collector가 수집한 원본 응답 파일을 원본 응답 버킷에 저장합니다. 두 버킷의 접근 키를 나눠 API 서버는 사진 버킷에만, collector는 원본 응답 버킷에만 접근합니다. 업체는 배포 환경을 정할 때 고릅니다([결정 기록 0014](../adr/0014-file-storage.md)) | 임장 기록의 사진 업로드와 보기. 원본 응답을 저장하지 못한 범위는 비교와 반영을 하지 않아 실거래 수집이 그 범위만 멈춥니다 | 1단계 |
| Kafka | Kafka | collector가 발행한 거래 변경 이벤트(신규, 해제, 정정)를 보관합니다. 컨슈머(집계 갱신, 알림)는 이 이벤트를 각자 읽고, 알림 규칙을 바꾸면 지난 이벤트를 다시 읽습니다 | 거래 알림, 실거래 추이의 집계 갱신 | 3단계. 결정 기록 0004의 조건을 만족하면 |
| Redis | Redis | 서버를 두 대로 실행할 때 수집 작업이 두 번 실행되지 않게 막는 락과, 외부 API 호출 횟수를 보관합니다. 4단계에서 캐시를 택하면 단지 추이 조회 결과도 캐시합니다 | 실거래 수집. 락과 호출 횟수를 확인하지 못할 때 수집을 멈출지는 3단계에서 정합니다. 4단계에서 캐시를 택하면 실거래 추이 조회도 영향을 받습니다 | 3단계(락과 호출 제한)와 4단계(캐시). 결정 기록 0004의 조건을 만족하면 |
| OpenTelemetry Collector | OpenTelemetry | 애플리케이션(3단계부터 API 서버, collector, 알림 발송기)의 지표, 로그, 추적을 받아 저장소로 보냅니다 | 운영 관측 전체 | 2단계 |
| Prometheus | Prometheus | 지표를 저장합니다. 경보 규칙 조건을 만족하는 지표가 있으면 Alertmanager에 경보를 보냅니다 | 운영 관측의 지표 조회와 실패 알림 | 2단계 |
| Loki | Loki | 로그를 저장합니다 | 운영 관측의 로그 조회 | 2단계 |
| 추적 저장소 | 정하지 않음 | 추적을 저장합니다 | 운영 관측의 추적 조회 | 정하지 않음 |
| Grafana | Grafana | 지표, 로그, 추적을 대시보드로 보여 줍니다 | 운영 관측의 대시보드 | 2단계 |
| Alertmanager | Alertmanager | Prometheus가 보낸 경보를 운영자에게 실패 알림으로 보냅니다. 채널은 정하지 않았습니다 | 운영 관측의 실패 알림 | 2단계 |

## 단계 사이의 변화

| 단계 | 바뀌는 구성 | 근거 |
|---|---|---|
| 1 | 웹 화면, 애플리케이션(API 서버, collector, 알림 발송기 모듈), PostgreSQL, 파일 저장소로 시작합니다 | PRD 1단계 기능, 결정 기록 0005 |
| 2 | collector가 청약홈, 건축물대장, 공동주택 정보, 공동주택 공시가격 API를 더 호출하고, 알림 발송기가 청약 알림을 보냅니다. 관측 구성(OpenTelemetry Collector, Prometheus, Loki, Grafana, Alertmanager)을 추가합니다 | PRD 2단계 기능(단지 기본 정보, 청약 알림, 자금 계산, 운영 관측) |
| 3 | collector와 알림 발송기를 API 서버와 따로 실행합니다. k3s, Kafka, Redis(락과 호출 제한)는 결정 기록 0004의 도입 조건을 측정한 뒤 도입합니다 | PRD 3단계 기능, 결정 기록 0004, 0005 |
| 4 | collector가 실거래 수집 범위를 서울 전체 10년치로 확장합니다. 단지별 추이 조회에는 인덱스, 파티셔닝, 집계 테이블, 캐시 중 측정해 고른 방법을 적용하고, 캐시를 고르면 Redis를 캐시로도 사용합니다 | PRD 4단계 기능, 결정 기록 0004 |
