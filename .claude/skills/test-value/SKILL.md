---
name: test-value
description: 테스트를 쓰는 Step을 계획하거나, 테스트를 리뷰하거나, 기능을 마치며 테스트를 정리할 때 부른다. 새 테스트가 기존 테스트에 무엇을 더하는지 PIT 변이 검증과 증가량, 명세 대조 스크립트로 재는 명령, 기준값, 정리 절차, 측정 결과를 누구에게 보여 줄지를 정한다.
---

# test-value

`plan-workflow` 1절이 찾는 "새 테스트가 기존 테스트에 무엇을 더하는지 측정하는 도구를 정한 프로젝트 특화 스킬"이다. 테스트를 어떻게 쓰는지에 관한 규칙 본문은 [`docs/test-policy.md`](../../../docs/test-policy.md)에 있고 이 문서는 그 규칙을 옮겨 적지 않는다. 이 문서는 그 규칙을 지켰는지 재는 명령과 기준값, 그리고 측정 결과를 계획과 리뷰에 쓰는 방법만 정한다.

이 스킬은 측정하고 보고만 한다. 측정 결과만으로 테스트를 자동 삭제하지 않고, 삭제나 병합은 아래 정리 Step에서 사람이 읽을 수 있는 근거를 붙여 한다. 커버리지 비율 목표나 "커버리지를 늘려야 한다"는 게이트는 두지 않는다.

배경: 2026-12-02 측정에서 테스트가 운영 코드의 4배(`src/test/java` 19,759줄, `src/main/java` 4,932줄)였고, 같은 경계값을 여러 계층에서 반복하며 같은 헬퍼(`https()`)가 24개 파일에 복사되어 있었다. 측정치의 출처는 `.private/research/테스트_기준선.md`(S0)와 `.private/plans/test-measurement_계획.md`의 "결과" 절(S1)이다.

## 측정 명령

스크립트는 저장소 루트에서 `scripts/test-value/<이름>`으로 실행한다. 실행 전제는 둘이다. `web/dist/index.html`이 있어야 하고(없으면 `cd web && npm ci && npm run build`, 없을 때 `mutate-changed`와 `unique-kills run`은 종료 2), 테스트 컨테이너 이미지 pull이 끝난 상태에서 잰다(S0에서 `postgres:18` pull 6분38초가 한 클래스의 실행 시간에 포함됐다).

| 명령 | 언제 쓰나 | 걸리는 시간 | 결과 읽는 법 |
|---|---|---|---|
| `mutate-changed [--base REF] [--classes GLOB,...] [--tests GLOB] [--name NAME] [--timeout MS] [--threads N]` | 기능마다 실행하는 게이트. 테스트 작성 Step의 완료 확인. 행렬을 끈다. `--classes`를 지정하지 않으면 `--base`(기본 `develop/v1`)와의 병합 기준점부터 작업 트리까지 바뀐 main 클래스가 대상이다 | S1: `estate.user.domain.*`과 `estate.user.application.*` 두 실행 합 1분44초 | 마지막 줄 `mutations= detected= survived= no_coverage= timed_out= other=`와 "검출되지 않은 변이" 목록(상태, 클래스.메서드, 줄, 변이자). 보고서는 `build/reports/pitest-<NAME>/` |
| `unique-kills run --root PKG [--tests GLOB] [--name NAME] [--targets GLOB,...] [--limit-min N] [--timeout MS]` | 정리 Step의 전후 측정. 행렬을 켜고 `--root` 아래 하위 패키지마다 따로 실행한다 | S0(행렬 켬, threads 2): `estate.user.domain` 10분5초, `estate.user.application` 2분13초. `estate.user` 전체를 한 번에 실행하면 30분 안에 끝나지 않았다 | 대상 하나가 `--limit-min`(기본 30분)을 넘으면 종료 1로 멈추고 `--targets`로 더 잘게 나누라고 안내한다. 보고서는 `build/reports/pitest-<NAME>-<대상>/mutations.xml` |
| `unique-kills report XML... [--tests-dir DIR]` | 정리 후보 표에 쓸 테스트 클래스별 고유 검출 수 | PIT를 실행하지 않고 XML만 읽는다 | 클래스별 검출과 고유 검출. A는 고유 0이지만 검출은 하는 클래스, B1은 대상 코드를 실행했지만 검출 0, B2는 이 범위에서 실행되지 않은 클래스(`--tests-dir`를 줄 때만). 행렬을 끈 XML이면 종료 1 |
| `unique-kills compare --before XML... --after XML...` | 정리 전후를 변이별로 비교 | XML만 읽는다 | 종료 0은 정리 전에 검출하던 변이를 정리 뒤에도 모두 검출하고 한쪽에만 있는 변이가 없음, 3은 손실이나 한쪽에만 있는 변이가 있음, 1은 읽기 실패, 2는 사용법 오류 |
| `growth-report BASE HEAD`, `growth-report --merge COMMIT`, `growth-report --root-to COMMIT` | 기능 브랜치가 더한 테스트 양과 복사 헬퍼 | git과 소스만 읽는다(시간을 재지 않음) | 테스트 파일 A, M, D, R 수, 구간 추가 줄 수와 test/main 비율, HEAD 시점 `src/test/java` 전체의 복사 헬퍼 그룹(같은 이름, 시그니처, 본문이 둘 이상 파일에) |
| `spec-trace [--feature ID] [--tests-dir DIR]` | 테스트 `@DisplayName`의 명세 ID를 `spec.md`와 대조 | 소스만 읽는다(시간을 재지 않음) | "명세에 없는 ID를 가리키는 테스트"와 "테스트가 없는 요구사항"(이 기능 패키지의 DisplayName이 가리키지 않은 FR, SC, 시나리오) |
| `dup-report [--min-tokens N]` | 여러 테스트 파일에 걸친 복사 블록(PMD CPD). `growth-report`가 못 보는 부분 복사 | 2026-12-03 측정에서 수십 초 | 교차 파일 블록만 나열하고 파일 안 반복은 개수만 센다(임계값 없음). 식별자와 리터럴 차이는 무시하므로 글자까지 같은 복사만은 아니다. 기본 80토큰, 최소 20 |
| JaCoCo: `./gradlew test -PskipWeb` 뒤 `build/reports/jacoco/test/html/index.html` | 아무 테스트도 실행하지 않는 운영 코드를 찾는 보조 용도. 임계값 없음 | S1: 766건 1분30초 | 줄 커버리지 0인 클래스와 메서드만 본다. 비율은 기준으로 쓰지 않는다 |

## 기준값

| 항목 | 값 | 근거 |
|---|---|---|
| 변경 클래스의 생존(SURVIVED) 변이 | 0건(컨텍스트 생성 시점 코드는 아래 한계 표대로 손 확인 결과로 판정) | S0, S1 세 범위 모두 0 |
| 무커버(NO_COVERAGE) 변이 | 변이 수의 5% 이하, 변이마다 사유 | S1 `estate.user.domain` 1/44 = 2.3%, `estate.user.application` 1/20 = 5.0% |
| 검출 비율(분모는 전체 변이) | 95% 이상 | S0, S1 최소 95.0%(`estate.user.application`) |
| TIMED_OUT | 0건 | PIT는 시간 초과를 검출로 센다. S0에서 기본 timeout 4초로 `estate.user`를 실행했을 때 30분 동안 시간 초과 경고가 26건 나왔고, 30000으로 올린 두 실행은 TIMED_OUT 변이가 0건이었다. 있으면 `--timeout`을 올려 다시 실행한다(`mutate-changed`와 `unique-kills run` 모두 옵션이 있다) |
| 새 테스트 클래스 하나의 실행 시간 | 20초 이하, 넘으면 tasks에 사유 | S0 가장 느린 클래스 `FailureIsolationTest` 15.3초(이미지 캐시된 상태). 시간은 `build/test-results/test/TEST-<클래스>.xml`의 `time` 속성으로 본다 |
| 기능 브랜치가 더한 복사 헬퍼 | 0 | S1 `growth-report`의 `https(MockHttpServletRequestBuilder)` 24개 파일 사례. 복사 헬퍼 목록은 HEAD 시점 전체라서 `growth-report --root-to <기준 브랜치>`의 그룹별 파일 수와 비교해 늘어난 것을 센다 |
| 명세에 없는 ID를 가리키는 DisplayName | 0건 | S1 `spec-trace` 001, 002, 003 모두 0 |

이 값들은 S0의 세 범위(`estate.common.reauth` 6개, `estate.user.domain` 44개, `estate.user.application` 20개)와 S1의 재측정 두 범위(64개)에서 나왔다. `security`, `web`, `session`처럼 통합 테스트가 덮는 패키지는 아직 표본에 없으므로 표본이 늘면 값을 다시 본다.

## 테스트를 쓰는 Step의 acceptance

`acceptance`에는 테스트 사례 개수 대신 위 기준값을 적는다. 예: "`mutate-changed --classes 'estate.household.domain.*' --tests 'estate.household.*'`의 SURVIVED 0건, 무커버는 변이 수의 5% 이하이고 변이마다 사유가 보고에 있다, TIMED_OUT 0건, 새 테스트 클래스마다 20초 이하." 대상 glob은 계획을 세우는 메인이 정한다. 대상 클래스가 이미 있을 때(구현 Step이 끝난 뒤의 테스트 보강) 쓴다. 대상 클래스를 만드는 Step은 같은 명령을 그 Step의 완료 확인으로만 쓴다.

일꾼 지시서에는 아래 문단의 자리표시를 채워 그대로 넣는다.

> 테스트를 쓴 뒤 저장소 루트에서 `scripts/test-value/mutate-changed --classes '<대상 클래스 glob>' --tests '<테스트 glob>' --name <Step 이름>`을 직접 실행해 결과를 확인한다. 완료 기준은 <기준값>이다. "검출되지 않은 변이" 목록의 SURVIVED와 NO_COVERAGE를 없애되, 그 변이를 검출하는 데 필요한 검증만 더하고 불필요한 테스트를 늘리지 않는다. 같은 대상을 검증하는 테스트 클래스가 이미 있으면 새 클래스를 만들지 않고 그 클래스에 추가한다. 생성자, `@Bean` 메서드처럼 컨텍스트를 만들 때만 실행되는 코드의 생존("실행 테스트 1개" 표시)은 테스트를 더해 없애려 하지 말고 변이마다 보고에 적어 손 확인을 요청한다. 없앨 수 없는 무커버 변이는 변이마다 사유를 보고에 적는다. 보고에 마지막 줄(`mutations=... timed_out=... other=...`)을 그대로 옮긴다.

## 측정 결과를 누구에게 보여 주나

`plan-workflow` 4절의 "측정 결과를 일부만 보여 준 Step" 규칙을 이 프로젝트에 맞춘 것이다. reviewer는 읽기 전용이라 직접 측정하지 않으므로 메인이 측정한다.

| Step | 일꾼이 보는 것 | reviewer가 받는 것 |
|---|---|---|
| 테스트 작성 | 자기 대상 클래스의 `mutate-changed` 결과(일꾼이 직접 실행) | 메인이 같은 명령을 새 테스트를 더하기 전과 후 두 벌로 실행한 전체 결과(상태별 개수, 생존과 무커버 목록) |
| 정리 | 후보 표만: `spec-trace`, `growth-report` 결과, `unique-kills report`의 클래스별 고유 검출 수 | 정리 전후 `unique-kills report` 두 벌과 `unique-kills compare` 출력 |

정리 일꾼에게는 `mutations.xml`의 내용도 경로도 전달하지 않는다.

- 이 파일에는 어떤 테스트가 어떤 변이를 검출하는지가 변이별로 있어서, 일꾼이 보이는 변이에 맞춰 테스트를 삭제할 수 있기 때문이다.
- 같은 작업 트리의 `build/reports/`에 남아 있으면 일꾼이 읽을 수 있다. 메인은 일꾼을 dispatch하기 전에 정리 전 보고서 폴더를 작업 트리 밖으로 옮기고, 일꾼 지시서에 `mutate-changed`와 `unique-kills`를 실행하지 말라고 적는다. 정리 뒤 비교의 `--before`는 옮긴 경로를 쓴다.
- 정리 뒤 비교에서 검출 손실이 나오면 손실된 변이의 클래스, 메서드, 줄, 변이자만 일꾼에게 전달해 해당 테스트를 복원하게 한다. 이 루프백은 2회까지이고, 그 뒤에도 손실이 남으면 자동 수정을 멈추고 사용자에게 올린다.

## 정리 Step

기능을 마치기 전, 구현과 테스트가 통과한 뒤에 Step 목록에 추가한다. 이 Step은 보안 민감 Step으로 보고 Opus reviewer와 codex 리뷰를 거친다.

1. 구현과 테스트가 모두 통과한 뒤 같은 기능 브랜치에서 시작한다.
2. 메인이 정리 전 측정을 실행한다. `unique-kills run --root <패키지> --name before-<기능>`(대상 하나가 30분을 넘으면 `--targets`로 더 잘게 나눈다), 이어서 그 보고서들로 `unique-kills report`, 그리고 `growth-report --root-to HEAD`와 `spec-trace --feature <기능>`.
3. 메인이 정리 후보 표를 만든다. 쓸모없어진 테스트와 과잉 테스트로 나누고, 항목마다 삭제, 병합, 유지 중 하나와 근거를 적는다(판단 기준은 아래 표).
4. 정리 전 보고서 폴더를 작업 트리 밖으로 옮긴다. 구현 일꾼과 다른 일꾼이 후보 표대로 정리하고, 지시서에 `mutate-changed`와 `unique-kills`를 실행하지 말라고 적는다.
5. 메인이 정리 후 측정 `unique-kills run --root <패키지> --name after-<기능>`을 정리 전과 같은 `--root`, `--tests`, `--targets`, `--timeout`으로 실행하고 `unique-kills compare --before <옮긴 정리 전 XML들> --after <정리 후 XML들>`로 정리 전후를 변이별로 비교한다. 종료 코드가 0이어야 한다. 3이면 "한쪽에만 있는 변이"부터 본다. 짝이 어긋난 상태의 손실은 거짓일 수 있기 때문이다. "한쪽에만 있는 변이"가 없고 "검출 손실"이 있으면 위 루프백으로 간다. "한쪽에만 있는 변이"가 있으면 정리가 아니라 비교 조건이 깨진 것(운영 코드나 대상 범위가 전후로 다름)이므로 일꾼에게 돌리지 않고 조건을 맞춰 정리 후 측정부터 다시 한다. 1과 2는 도구 오류이므로 메시지를 읽고 명령을 고친다. 컨텍스트 생성 시점 코드의 변이는 `compare`를 믿지 않는다. 전후 모두 미검출이라 검출하던 테스트를 삭제해도 손실로 보이지 않기 때문이다. 이런 코드를 다루는 테스트를 삭제하거나 병합했으면 그 변이를 손으로 적용해 확인한다.
6. 변이로 표현되지 않는 요구사항(보안 설정이 엔드포인트에 적용됐는지, 오류 응답 형식)은 `spec-trace` 목록과 사람이 대조한다. `*SecurityTest`는 엔드포인트마다 보안 설정이 적용됐는지 확인하는 통합 테스트를 하나 이상 남긴다.
7. 정리 뒤 `./gradlew test -PskipWeb` 전체가 통과하는지 확인한다.
8. 테스트를 삭제하거나 병합한 커밋의 메시지에 사유를 적는다. 사유는 명세에서 사라진 요구사항이거나, 같은 변이를 검출하는 남은 테스트의 이름이다.

| 종류 | 후보가 되는 조건 |
|---|---|
| 쓸모없어진 테스트 | 명세에 없는 ID를 가리킨다(`spec-trace`). 어떤 변이도 검출하지 않는다(`unique-kills report` B1). 운영 동작과 무관한 지원 코드를 스스로 검증한다 |
| 과잉 테스트 | 같은 경계값을 상위 계층에서 반복한다. 고유 검출이 0이다(A). 계약이 허용하지 않는 입력을 사용한다 |

후보 조건에 걸려도 그것만으로 삭제하지 않는다. 판단은 아래 한계를 함께 보고 한다.

## 도구의 한계

| 한계 | 해석 |
|---|---|
| PIT는 어노테이션과 설정 값은 변이하지 않고 설정 클래스 본문의 `void` 호출과 반환값만 변이한다 | 보안 설정을 확인하는 테스트는 고유 검출 0으로 나올 수 있다(`estate.user` 전체 측정에서 클래스 22개 중 12개가 고유 0). 고유 검출 0은 삭제 근거가 아니다. 같은 이유로 `compare`의 손실 0은 어노테이션과 설정 값이 적용됐는지를 보증하지 않으므로 엔드포인트별 보안 통합 테스트를 사람이 대조한다 |
| 컨텍스트를 만들 때만 실행되는 코드(설정 클래스의 `@Bean` 메서드, 생성자, `postProcess`)의 생존 변이는 거짓일 수 있다 | 캐시된 Spring 컨텍스트 때문에 그 줄이 처음 띄운 테스트 하나에만 연결돼 PIT가 그 테스트만 돌린다. 그런 코드의 생존이 `mutate-changed`에서 "실행 테스트 1개"로 표시되면 변이를 소스에 직접 적용해 해당 패키지 테스트를 돌려 판정한다(2026-12-03 `estate.user`의 생존 32개 가운데 14개가 거짓 생존이었다). 표시가 없다고 진짜 생존인 것은 아니다(컨텍스트 구성이 여럿이면 거짓 생존에도 테스트가 둘 이상 붙을 수 있다는 추정). 같은 이유로 Descartes 같은 다른 엔진의 이런 생존도 믿지 않는다 |
| 기존 클래스에는 생존 변이가 이미 있다 | `estate.user`의 `security`, `session`, `web`에 정리 전부터 생존 32, 무커버 11이 있었다. 손으로 확인한 뒤 거짓 생존, 동등, 실제 빈틈으로 갈라야 한다. 기준값 "생존 0"은 새로 바꾼 클래스에 적용하고, 컨텍스트 생성 시점 코드는 손 확인 결과로 판정한다. 기존 클래스는 정리 전 보고서를 기준으로 삼아 늘지 않는지만 `compare`로 본다(컨텍스트 생성 시점 코드는 `compare` 대상이 아니라 손 확인) |
| 행렬 실행은 변이마다 덮는 테스트를 모두 실행한다(S0 `domain` 변이당 113.7개, `application` 19.8개) | 느리므로 정리 Step에서만 쓴다. `unique-kills report`는 행렬을 켠 XML만 받는다. `compare`는 검출 여부만 보므로 행렬을 끈 XML도 받지만 정리 Step에서는 `report`와 같은 XML을 사용한다 |
| 통합 테스트는 변이마다 Spring 컨텍스트와 컨테이너를 새로 기동한다 | 기본 timeout에서는 시간 초과가 검출로 세어지므로 `--timeout`을 30000 이상으로 둔다(스크립트 기본값 30000) |
| `spec-trace`의 "테스트가 없는 요구사항"은 그 기능 패키지의 DisplayName만 센다 | 웹 테스트와 `common` 테스트가 가리키는 ID는 세지 않으므로 "테스트가 없다"가 아니라 "그 기능 패키지의 DisplayName에 없다"로 읽는다. `--feature`는 지금 001, 002, 003만 받는다. 004 이후 기능은 `scripts/test-value/spec-trace` 위쪽 `SPECS`와 `PACKAGE_FEATURE`에 기능과 패키지를 한 줄씩 더한 뒤 쓴다 |
| 웹(`web/`) 테스트 | 변이 검증은 이번 범위 밖이다 |

## 판단을 바꿀 조건

기능 브랜치에서 무커버 5%를 계속 넘기면 기준값을 다시 본다. 정리 Step이 `compare`에서 손실을 계속 내면 정리 후보의 판단 기준을 고친다.
