#!/usr/bin/env python3
"""Keep native JSONL private and prepare a review copy with the confirmed sensitive strings masked."""

import argparse
import json
import os
import re
import sys
import tempfile
from pathlib import Path
from urllib.parse import quote


ROOT = Path(__file__).resolve().parents[1]
PRIVATE = ROOT / ".ai-logs-private"
# 확인한 민감정보만 가리고 원본의 다른 바이트는 유지한다.
REPLACEMENT = b"***"
SESSION_ID = re.compile(r"[A-Za-z0-9_-]{1,96}\Z")
PATTERNS = {
    "email": re.compile(rb"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"),
    "bearer": re.compile(rb"(?i)\bbearer[ \t]+[A-Za-z0-9._~+/=-]{12,}"),
    "github-token": re.compile(rb"(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{30,})"),
    "private-key": re.compile(rb"-{5}BEGIN (?:[A-Z0-9]+ )*PRIVATE KEY-{5}"),
    "cookie-header": re.compile(rb"(?i)(?:set-cookie|cookie):[ \t]+(?!\*{3})[^ \t]"),
    "aws-access-key-id": re.compile(rb"\b(?:AKIA|ASIA)[A-Z0-9]{16}\b"),
}


def records(data):
    if not data or not data.endswith(b"\n"):
        raise ValueError("JSONL is empty or not yet flushed")
    rows = [json.loads(line) for line in data.split(b"\n")[:-1]]
    if any(not isinstance(row, dict) for row in rows):
        raise ValueError("JSONL must contain objects")
    return rows


def name_for(session):
    if not SESSION_ID.fullmatch(session):
        raise ValueError("invalid session identifier")
    return session + ".jsonl"


def write_private(path, data):
    PRIVATE.mkdir(mode=0o700, exist_ok=True)
    if PRIVATE.is_symlink() or path.parent.is_symlink():
        raise ValueError("private archive directories must not be symbolic links")
    path.parent.mkdir(mode=0o700, exist_ok=True)
    if not path.resolve().is_relative_to(PRIVATE.resolve()):
        raise ValueError("destination must stay in the private archive")
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as tmp:
        temp_path = Path(tmp.name)
    try:
        temp_path.write_bytes(data)
        os.replace(temp_path, path)
    finally:
        temp_path.unlink(missing_ok=True)


def snapshot(source, session):
    destination = PRIVATE / "raw" / name_for(session)
    if destination.is_symlink():
        raise ValueError("snapshot destination must not be a symbolic link")
    data = source.read_bytes()
    records(data)
    if destination.exists() and destination.stat().st_size > len(data):
        raise ValueError("refusing to replace a larger snapshot")
    if destination.exists() and data == destination.read_bytes():
        return destination
    write_private(destination, data)
    return destination


def hook():
    event = json.load(sys.stdin)
    if event.get("hook_event_name") not in {"Stop", "SessionEnd"}:
        return
    cwd = event.get("cwd")
    if not cwd or not Path(cwd).resolve().is_relative_to(ROOT):
        return
    transcript = event.get("transcript_path")
    session = event.get("session_id")
    if not transcript or not session:
        raise ValueError("hook did not report a native transcript or session ID")
    snapshot(Path(transcript), session)


def needles(path):
    literals = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(literals, list) or any(
        not isinstance(item, str) or not item.strip() or item == "***"
        for item in literals
    ):
        raise ValueError("mask list must contain nonempty sensitive strings")
    variants = set()
    for item in literals:
        for ascii_mode in (True, False):
            variants.add(json.dumps(item, ensure_ascii=ascii_mode)[1:-1].encode("utf-8"))
        # 경로나 URL 안에 퍼센트 인코딩으로 들어간 같은 문자열도 가린다.
        encoded = quote(item, safe="")
        if encoded != item:
            variants.add(encoded.encode("utf-8"))
            variants.add(encoded.lower().encode("utf-8"))
    return sorted(variants, key=lambda value: (-len(value), value))


def envelope(row):
    payload = row.get("payload")
    payload = payload if isinstance(payload, dict) else {}
    return row.keys(), row.get("type"), row.get("timestamp"), payload.get("type"), payload.get("role")


def mask_bytes(data, literals):
    before = records(data)
    values = needles(literals)
    if values:
        pattern = re.compile(b"|".join(re.escape(candidate) for candidate in values))
        data = pattern.sub(REPLACEMENT, data)
    after = records(data)
    if [envelope(item) for item in before] != [envelope(item) for item in after]:
        raise ValueError("masks would change the native event envelope")
    return data


def sidecar_files(session):
    """세션 JSONL이 가리키는 큰 도구 결과 파일(tool-results)의 원본 사본 목록."""
    folder = PRIVATE / "raw" / (session + "-sidecar")
    return sorted(path for path in folder.rglob("*") if path.is_file()) if folder.is_dir() else []


def mask_plain(data, literals):
    values = needles(literals)
    if values:
        pattern = re.compile(b"|".join(re.escape(candidate) for candidate in values))
        data = pattern.sub(REPLACEMENT, data)
    return data


def mask(session, literals):
    name = name_for(session)
    data = mask_bytes((PRIVATE / "raw" / name).read_bytes(), literals)
    destination = PRIVATE / "drafts" / name
    write_private(destination, data)
    for source in sidecar_files(session):
        relative = source.relative_to(PRIVATE / "raw" / (session + "-sidecar"))
        target = PRIVATE / "drafts" / (session + "-sidecar") / relative
        target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
        write_private(target, mask_plain(source.read_bytes(), literals))
    return destination


def verify(session, literals, candidate):
    raw = PRIVATE / "raw" / name_for(session)
    if candidate.read_bytes() != mask_bytes(raw.read_bytes(), literals):
        raise ValueError("candidate differs from the original with only the supplied masks")
    sidecar_root = PRIVATE / "raw" / (session + "-sidecar")
    for source in sidecar_files(session):
        relative = source.relative_to(sidecar_root)
        copy = candidate.parent / (candidate.stem + "-sidecar") / relative
        if not copy.exists() or copy.read_bytes() != mask_plain(source.read_bytes(), literals):
            raise ValueError(f"sidecar copy differs or is missing: {relative}")


def remask(paths, literals):
    """원본을 따로 보관하지 않은 사본에 같은 치환을 적용한다. 이벤트 구조가 바뀌면 거부한다."""
    for path in paths:
        data = path.read_bytes()
        masked = mask_bytes(data, literals) if path.suffix == ".jsonl" else mask_plain(data, literals)
        if masked != data:
            path.write_bytes(masked)
            print(f"remasked {path}")


def audit(paths, literals):
    findings = 0
    values = needles(literals) if literals else []
    for path in paths:
        with path.open("rb") as stream:
            for line_no, line in enumerate(stream, 1):
                categories = [key for key, regex in PATTERNS.items() if regex.search(line)]
                if any(value in line for value in values):
                    categories.append("configured-sensitive-value")
                for category in categories:
                    print(f"{path.name}:{line_no} {category}")
                findings += len(categories)
    return 1 if findings else 0


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)
    sub.add_parser("hook")
    capture = sub.add_parser("snapshot")
    capture.add_argument("--source", required=True, type=Path)
    capture.add_argument("--session", required=True)
    prepare = sub.add_parser("mask")
    prepare.add_argument("--session", required=True)
    prepare.add_argument("--literals", required=True, type=Path)
    compare = sub.add_parser("verify")
    compare.add_argument("--session", required=True)
    compare.add_argument("--literals", required=True, type=Path)
    compare.add_argument("candidate", type=Path)
    again = sub.add_parser("remask")
    again.add_argument("--literals", required=True, type=Path)
    again.add_argument("paths", nargs="+", type=Path)
    check = sub.add_parser("audit")
    check.add_argument("--literals", type=Path)
    check.add_argument("paths", nargs="+", type=Path)
    args = parser.parse_args()
    if args.command == "hook":
        hook()
    elif args.command == "snapshot":
        print(snapshot(args.source, args.session).relative_to(ROOT))
    elif args.command == "mask":
        print(mask(args.session, args.literals).relative_to(ROOT))
    elif args.command == "remask":
        remask(args.paths, args.literals)
    elif args.command == "verify":
        verify(args.session, args.literals, args.candidate)
        print("Verified original with only the supplied masks")
    else:
        return audit(args.paths, args.literals)
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, TypeError) as exc:
        # Do not echo the transcript, sensitive literal or raw filesystem error.
        reason = str(exc) if type(exc) is ValueError else type(exc).__name__
        print(f"AI log capture or review failed: {reason}", file=sys.stderr)
        sys.exit(2)
