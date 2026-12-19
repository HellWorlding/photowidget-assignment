#!/usr/bin/env python3
"""AI 대화 기록(제출물 ②)의 가린 사본을 만든다. 원본(logs/raw)은 고치지 않는다.

가리는 것: API 키 모양 문자열, 이메일 주소, 그리고 실행할 때 넘긴 값들(접근 코드 등 — 이 파일에는 적지 않는다).
사용: python3 logs/redact.py [가릴 값 ...]
      예) python3 logs/redact.py "$(cat ~/접근코드.txt)"
결과: logs/redacted/ 아래에 같은 구조로 쓰고, 파일마다 가린 개수를 출력한다.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent
SRC, DST = ROOT / "raw", ROOT / "redacted"

PATTERNS = [
    (re.compile(r"sk-ant-[A-Za-z0-9_\-]{20,}"), "[가림:ANTHROPIC_KEY]"),
    (re.compile(r"sk-(?:proj-)?[A-Za-z0-9_\-]{20,}"), "[가림:OPENAI_KEY]"),
    (re.compile(r"(?i)(ANTHROPIC_API_KEY|OPENAI_API_KEY|APP_SECURITY_ACCESS_CODE|DEMO_ACCESS_CODE)(\s*[=:]\s*)([^\s\"'\\]{4,})"), r"\1\2[가림]"),
    (re.compile(r"[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}"), "[가림:이메일]"),
]


def main() -> None:
    extra = [v for v in sys.argv[1:] if len(v) >= 4]
    total = 0
    for src in sorted(SRC.rglob("*")):
        if not src.is_file():
            continue
        text = src.read_text(encoding="utf-8", errors="replace")
        n = 0
        for rx, repl in PATTERNS:
            text, k = rx.subn(repl, text)
            n += k
        for v in extra:
            k = text.count(v)
            text = text.replace(v, "[가림:값]")
            n += k
        out = DST / src.relative_to(SRC)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(text, encoding="utf-8")
        total += n
        if n:
            print(f"{src.relative_to(SRC)}: {n}곳")
    print(f"합계 {total}곳 가림 → {DST}")


if __name__ == "__main__":
    main()
