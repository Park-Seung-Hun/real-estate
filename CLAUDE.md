# 작업 가이드

이 저장소는 아파트 임장 기록과 실거래 알림을 다루는 개인용 서비스다. 1단계 기능(001~010)과 성능 개선(011)을 모두 구현해 `develop/v1`에 머지했고 출시를 준비하는 중이다. 공개 저장소다.

세션을 시작하면 아래 인계 문서부터 읽고 이어서 작업한다. 이 문서는 비공개 폴더에 있어 공개 저장소에서는 보이지 않는다.

@.private/handoff.md

## 공개와 비공개

| 위치 | 공개 여부 | 담는 것 |
|---|---|---|
| `README.md` | 공개 | 무엇을 왜 만드는지, 실행 방법, 주요 결정 요약 |
| `docs/` | 공개 | PRD, C4 다이어그램, 데이터 모델, 핵심 흐름, 결정 기록 |
| `.private/` | 비공개(gitignore) | 인계 문서, 작업 계획, 진행 원장, 조사 원자료, 실제 임장 기록 |

- 이 프로젝트를 만드는 개인적인 목적과 조사 과정은 `.private/`에만 둔다. 공개 문서에는 서비스 자체의 문제와 결정만 쓴다.
- 실제 임장 기록, 주소, 사진, API 인증키는 저장소에 올리지 않는다. 예시와 테스트는 가짜 데이터로 만든다.
- 공개 문서를 커밋하기 전에 실제 데이터와 인증키가 섞이지 않았는지 확인한다.

## 데이터 출처

- 기관이 공개하는 공식 API만 쓴다. 부동산 앱 화면 수집, 매물 호가 수집, KB 시세 수집은 하지 않는다.
- 블로그나 카페 후기는 저장하지 않는다. 필요하면 화면을 열 때 공식 검색 API로 링크만 보여 준다.
- 출처별 이용 조건과 호출 한도는 인계 문서의 데이터 출처 절에 있다.

## 설계 문서

- 작성 계획은 `.private/plans/설계문서_계획.md`에 있다. 문서 하나를 마치면 사용자 확인을 받고 다음 문서로 넘어간다.
- 다이어그램은 Mermaid로 그린다. C4는 시스템 컨텍스트, 컨테이너, 컴포넌트 세 단계로 나누고, 1단계 구성과 최종 목표 구성을 따로 그린다.

## 구현

- 기능은 SpecKit으로 spec, plan, tasks를 만든다. 순서는 `/speckit-specify`, 필요하면 `/speckit-clarify`, `/speckit-plan`, `/speckit-tasks`이고, 마지막에 `/speckit-analyze`로 세 문서를 점검한다.
- SpecKit 명령은 실행 전에 넘길 프롬프트 전문을 사용자에게 보여 주고 승인받는다.
- 구현에는 `/speckit-implement`를 사용하지 않는다. 구현 전에 `specs/NNN-이름/checklists/`의 미완료 항목을 확인하고, tasks.md 순서대로 단계마다 검토를 거쳐 구현하며, 끝낸 작업은 tasks.md에 `[X]`로 표시한다. 코드가 처음 들어가는 기능은 무시 파일(`.gitignore` 등)도 확인한다. 기능을 마치기 전에 전체 테스트를 통과시키고, 기능 브랜치 전체를 spec, plan, tasks와 대조하는 최종 리뷰를 한다.
- 구현 단계마다 리뷰 전에 `scripts/verify/pre-review`를 실행하고, 통과한 뒤 리뷰를 맡긴다. 기능을 마칠 때는 `--branch`를 붙여 실행한다. 상세는 [리뷰 기준](docs/review-criteria.md#리뷰-전-검사)의 "리뷰 전 검사" 절에 있다.
- 기능을 마치기 전에 같은 브랜치에서 테스트 정리 단계를 거친다. 규칙은 [테스트 작성 규칙](docs/test-policy.md)을 따른다. 측정 명령과 절차는 `test-value` 스킬(`.claude/skills/test-value/SKILL.md`)을 참조한다.
- `/speckit-plan`과 `/speckit-tasks`에 넘길 프롬프트에는 [테스트 작성 규칙](docs/test-policy.md)을 따르라는 문장을 입력한다(plan은 테스트 계층 배분 표, tasks는 테스트 작업의 계층과 대상 파일 표기).
- SpecKit이 설치한 파일(`.specify/` 아래 템플릿, 스크립트, 워크플로, `.claude/skills/speckit-*`)은 고치지 않는다. constitution은 `/speckit-constitution`으로만 고친다. 프로젝트 규칙은 `docs/`와 이 문서에 둔다(2026-12-02 사용자 결정).
- spec, plan, tasks 없이 하는 작업은 출시한 버전의 버그 수정(`hotfix/*`), 설정과 도구(`chore/*`), 문서(`docs/*`)뿐이다.
- spec, plan, tasks 없이 한 수정이 기능 동작을 바꾸면, 그 기능의 `specs/NNN-이름/spec.md`에서 해당 요구사항을 같은 브랜치에서 직접 고친다. 자세한 절차는 이런 수정이 처음 생길 때 정한다.

## 브랜치

버전별 개발 브랜치를 두는 gitflow를 쓰되, release 브랜치는 두지 않는다.

| 브랜치 | 만드는 곳 | `--no-ff` 머지 대상 | 담는 것 |
|---|---|---|---|
| `main` | | | 출시한 상태만 둔다. 머지 커밋에 `vN.0.0` 태그를 단다 |
| `develop/vN` | 이전 버전 태그가 달린 `main` | `main` | 단계 N(1~4)의 개발. 단계 전체를 마치면 한 번 머지한다 |
| `NNN-기능이름` | `develop/vN` | `develop/vN` | SpecKit 기능 하나. 이름은 `specs/` 아래 폴더 이름과 같다 |
| `docs/*`, `chore/*` | `develop/vN` | `develop/vN` | 문서, 설정과 도구 |
| `hotfix/vN.0.x` | `main` | `main`, 진행 중인 `develop/vN` | 출시한 버전의 버그 수정. `main`에 머지하고 태그를 단다 |

- `main`에는 직접 커밋하지 않는다. 첫 커밋(초기 설정)만 예외였다.
- 이름 없는 `develop` 브랜치는 두지 않는다. git은 `develop`과 `develop/v1`을 함께 만들 수 없다.
- `develop/vN`은 한 번에 하나만 연다. 다음 단계의 브랜치는 이전 단계를 `main`에 머지하고 태그를 단 뒤 만든다.
- 출시 전 마무리(버전 번호, 변경 기록)는 `develop/vN`의 마지막 커밋으로 한다.
- 머지는 모두 `--no-ff`로 하고, 머지한 브랜치는 지운다.
- PC마다 한 번 `git config core.hooksPath .githooks`를 설정한다. `.githooks/prepare-commit-msg`가 `develop/vN`에 머지할 때 머지되는 커밋의 `scripts/verify/pre-review --branch` 통과 기록을 확인하고, 없으면 머지를 멈춘다. `--no-ff` 머지에만 걸리고 `--no-verify`로는 건너뛰지 못한다. 확인을 건너뛰려면 `PRE_REVIEW_BYPASS="사유" git merge ...`처럼 사유를 넣고, 건너뛴 사유를 머지 커밋 메시지에 적는다. 기능 004는 검사 결과를 기록만 하고 이 방법으로 머지하며, 머지 차단은 기능 005부터 적용한다(2026-12-25 사용자 결정).
- 기능 브랜치(`NNN-기능이름`, `docs/*`, `chore/*`)에 `develop/vN`의 새 커밋이 필요하면 `git rebase develop/vN`으로 가져온다. 병합 커밋이 쌓이지 않아 브랜치가 `develop/vN` 위에 일직선으로 놓이고, `develop/vN`에 넣을 때 `--no-ff` 머지 한 번으로 기능 하나가 한 덩어리로 보인다. origin에 push한 뒤에도 rebase하고 `git push --force-with-lease`로 올린다. 다른 PC에서는 `git fetch` 뒤 `git reset --hard origin/<브랜치>`로 맞춘다. 기능 브랜치는 한 사람만 쓰기 때문이다.
- 여러 문서나 파일에 걸친 작업은 브랜치를 워크트리로 체크아웃해 `.worktrees/<브랜치 이름>`에서 한다. `.private/`는 git이 추적하지 않아 워크트리에는 없으므로 원래 체크아웃의 `.private/`에서 읽는다.
- SpecKit은 브랜치를 만들지 않는다(git extension을 설치하지 않았다). 기능 브랜치는 워크트리와 함께 직접 만들고, 그 워크트리 안에서 `/speckit-specify`를 실행한다. 번호는 `develop/vN`의 `specs/`에 있는 마지막 번호 다음을 쓴다.

```
git worktree add .worktrees/001-login -b 001-login develop/v1
```
