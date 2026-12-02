#!/usr/bin/env python3
"""PreToolUse hook: test-writer 말고 다른 서브에이전트가 테스트 파일을 고치지 못하게 막는다.

막는 조건: 입력에 agent_type이나 agent_id가 있고(서브에이전트 안, 또는 --agent로 띄운 세션) agent_type이
test-writer가 아니며, 쓰기 도구가 src/test, web/tests, web/e2e 아래 파일을 대상으로 할 때.
이유는 stderr로 내고 종료 코드 2로 막는다. 둘 다 없는 호출(메인 세션)은 막지 않는다.
경로는 대소문자를 구분하지 않고(macOS), 심볼릭 링크를 푼 경로도 함께 본다. 프로젝트 루트 기준이 아니라
전체 경로에서 위 세 폴더를 찾으므로 다른 워크트리의 테스트 경로도 막는다.
Bash로 파일을 쓰는 것은 이 hook이 보지 못한다.
"""
import json
import os
import re
import sys

ALLOWED_AGENT = "test-writer"
PROTECTED = re.compile(r"/(src/test|web/tests|web/e2e)/", re.IGNORECASE)


def main() -> int:
    try:
        data = json.load(sys.stdin)
    except ValueError:
        return 0  # 알 수 없는 입력으로 쓰기 전체를 막지 않는다
    if not isinstance(data, dict):
        return 0
    agent = data.get("agent_type")
    if agent == ALLOWED_AGENT or not (agent or data.get("agent_id")):
        return 0
    agent = agent or "종류를 알 수 없는 서브에이전트"
    tool_input = data.get("tool_input")
    if not isinstance(tool_input, dict):
        return 0
    path = tool_input.get("file_path") or tool_input.get("notebook_path")
    if not isinstance(path, str) or not path:
        return 0
    if not os.path.isabs(path):
        path = os.path.join(data.get("cwd") or os.getcwd(), path)
    candidates = (os.path.normpath(path), os.path.realpath(path))
    if any(PROTECTED.search(c.replace(os.sep, "/")) for c in candidates):
        print(
            f"테스트 파일({path})은 {ALLOWED_AGENT} 서브에이전트만 고칠 수 있습니다. "
            f"현재 에이전트({agent})는 src/test, web/tests, web/e2e 아래를 고치지 않습니다. "
            "테스트가 틀렸거나 막힌다고 보이면 고치지 말고 BLOCKED나 NEEDS_CONTEXT로 부모에게 보고하세요.",
            file=sys.stderr,
        )
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
