"""mutate-changed와 unique-kills가 함께 쓰는 PIT 보고서 해석과 gradle 호출."""
import os
import re
import signal
import subprocess
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

# 사람이 보는 요약에서 항상 따로 세는 상태. 나머지는 "그 밖"으로 묶는다.
NAMED_STATUSES = ("KILLED", "SURVIVED", "NO_COVERAGE", "TIMED_OUT")

# 테스트 식별자: <클래스>.[engine:junit-jupiter]/[class:<FQN>]/[nested-class:...]/[method:...]
# 첫 [class:...]만 뽑으므로 @Nested 테스트는 바깥 클래스로 센다.
_CLASS_RE = re.compile(r"\[class:([^\]]+)\]")


class ReportError(Exception):
    """보고서를 읽을 수 없을 때(없음, 빈 파일, 파싱 실패, 변이 0건)."""


@dataclass(frozen=True)
class Mutation:
    status: str
    detected: bool
    mutated_class: str
    method: str
    line: int
    mutator: str  # 짧은 이름 (패키지 접두어 없음)
    killing: frozenset  # 검출한 테스트 클래스 FQN
    succeeding: frozenset  # 변이 후에도 통과한 테스트 클래스 FQN
    matrix: bool = True  # False면 행렬을 끈 실행의 항목이다(검출했는데 killingTests 대신 killingTest 하나만 있음)
    key: tuple = ()  # 같은 변이를 보고서 사이에서 알아보는 식별 키 (compare가 쓴다)
    tests_run: int = 0  # 이 변이를 확인하려고 PIT가 실행한 테스트 수


def _test_classes(text):
    found = set()
    for item in (text or "").split("|"):
        m = _CLASS_RE.search(item)
        if m:
            found.add(m.group(1))
    return frozenset(found)


def _child_texts(m, name):
    """<indexes>, <blocks> 같은 요소는 텍스트가 자식 요소(<index>, <block>)에 있어 자식 텍스트를 쉼표로 잇는다. 요소가 없거나 비면 빈 문자열."""
    e = m.find(name)
    return "" if e is None else ",".join(c.text or "" for c in e)


def read_mutations(path):
    """mutations.xml을 읽어 변이 목록을 돌려준다. 읽을 수 없으면 ReportError. 루트의 partial 속성은 PIT 1.30.2가 정상 종료한 실행에도 붙여서 보지 않는다."""
    path = Path(path)
    if not path.is_file():
        raise ReportError(f"{path}: 파일이 없습니다")
    if not path.read_bytes().strip():
        raise ReportError(f"{path}: 빈 파일입니다 (PIT가 끝나기 전에 멈춘 실행일 수 있습니다)")
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as e:
        raise ReportError(f"{path}: XML 파싱에 실패했습니다 ({e})")
    mutations = []
    for m in root.iter("mutation"):
        mutations.append(Mutation(
            status=m.get("status", ""),
            detected=m.get("detected") == "true",
            tests_run=int(m.get("numberOfTestsRun") or 0),
            mutated_class=m.findtext("mutatedClass", ""),
            method=m.findtext("mutatedMethod", ""),
            line=int(m.findtext("lineNumber") or 0),
            mutator=m.findtext("mutator", "").rsplit(".", 1)[-1],
            killing=_test_classes(m.findtext("killingTests")),
            succeeding=_test_classes(m.findtext("succeedingTests")),
            matrix=m.get("detected") != "true" or m.find("killingTests") is not None,
            key=(m.findtext("mutatedClass", ""), m.findtext("mutatedMethod", ""), m.findtext("methodDescription", ""),
                 m.findtext("lineNumber", ""), m.findtext("mutator", ""), _child_texts(m, "indexes"), _child_texts(m, "blocks")),
        ))
    if not mutations:
        raise ReportError(f"{path}: 변이가 0건입니다")
    return mutations


def status_counts(mutations):
    """상태별 개수. NAMED_STATUSES는 0이어도 넣고, 그 밖의 상태는 있는 것만 넣는다."""
    counts = Counter(m.status for m in mutations)
    return {s: counts.get(s, 0) for s in NAMED_STATUSES} | {s: n for s, n in counts.items() if s not in NAMED_STATUSES}


def require_web_dist():
    if not (ROOT / "web" / "dist" / "index.html").is_file():
        print("web/dist/index.html 이 없습니다. cd web && npm ci && npm run build 를 먼저 하세요", file=sys.stderr)
        sys.exit(2)


class GradleTimeout(Exception):
    pass


def _kill_group(proc):
    # gradle 클라이언트 프로세스 그룹을 종료한다. PIT 워커 JVM은 gradle 데몬 쪽 그룹이라 직접 죽이지 않고,
    # 클라이언트가 끊기면 데몬이 실행을 취소해 정리하는 데 기댄다. 먼저 정상 종료를 요청하고 안 되면 강제 종료한다
    for sig, wait in ((signal.SIGTERM, 20), (signal.SIGKILL, 10)):
        try:
            os.killpg(proc.pid, sig)
            proc.wait(timeout=wait)
            return
        except ProcessLookupError:
            return
        except subprocess.TimeoutExpired:
            pass


def run_gradle(args, limit_sec=None):
    """저장소 루트에서 ./gradlew <args>를 실행해 출력을 화면에 흘린다. 종료 코드를 돌려주고, 시간 상한을 넘으면 GradleTimeout."""
    require_web_dist()
    cmd = [str(ROOT / "gradlew"), *args]
    print("실행: ./gradlew " + " ".join(args), flush=True)
    # 새 세션으로 띄워야 killpg가 이 gradle 클라이언트만 겨냥한다
    proc = subprocess.Popen(cmd, cwd=ROOT, start_new_session=True)
    try:
        return proc.wait(timeout=limit_sec)
    except subprocess.TimeoutExpired:
        _kill_group(proc)
        raise GradleTimeout()
    except BaseException:
        _kill_group(proc)  # Ctrl-C 등으로 이 스크립트가 끝날 때 gradle을 남기지 않는다
        raise


def report_path(name):
    return ROOT / "build" / "reports" / f"pitest-{name}" / "mutations.xml"
