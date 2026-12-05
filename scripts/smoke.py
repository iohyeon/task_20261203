#!/usr/bin/env python3
"""Check the public and internal endpoints of the local Compose stack."""

import argparse
import json
import subprocess
from urllib.error import HTTPError
from urllib.request import ProxyHandler, build_opener


opener = build_opener(ProxyHandler({}))


def get(base, path, expected_status):
    url = base.rstrip("/") + path
    try:
        with opener.open(url, timeout=5) as response:
            status = response.status
            content_type = response.headers.get_content_type()
            result = json.load(response)
    except HTTPError as error:
        with error:
            status = error.code
            content_type = error.headers.get_content_type()
            result = json.load(error)
    return validate_response(path, expected_status, status, content_type, result)


def get_outage(base, path):
    """그룹 장애 중 허용되는 503 또는 504를 받고 어느 쪽이었는지 출력한다."""
    url = base.rstrip("/") + path
    try:
        with opener.open(url, timeout=5) as response:
            raise SystemExit(f"{path}: {response.status} while the group service is down")
    except HTTPError as error:
        with error:
            status = error.code
            content_type = error.headers.get_content_type()
            result = json.load(error)
    expect(status in (503, 504), f"{path}: {status} instead of 503 or 504")
    expect(content_type.split(";", 1)[0] == "application/problem+json", f"{path}: unexpected content type")
    print(f"HTTP {status} {path} ({result.get('code')})")
    return result


def get_group(path, expected_status):
    command = [
        "docker", "compose", "exec", "-T", "member-service",
        "curl", "--noproxy", "*", "--silent", "--show-error", "--max-time", "5",
        "--write-out", "\n%{http_code}\n%{content_type}",
        "http://group-service:8080" + path,
    ]
    response = subprocess.run(command, capture_output=True, text=True, check=True, timeout=15)
    body, status, content_type = response.stdout.rsplit("\n", 2)
    return validate_response(path, expected_status, int(status), content_type, json.loads(body))


def validate_response(path, expected_status, status, content_type, result):
    expect(status == expected_status, f"{path}: {status} instead of {expected_status}")
    expected_type = "application/json" if status == 200 else "application/problem+json"
    expect(content_type.split(";", 1)[0] == expected_type, f"{path}: unexpected content type")
    print(f"HTTP {expected_status} {path}")
    return result


def expect(condition, message):
    if not condition:
        raise SystemExit(message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--member", default="http://127.0.0.1:8080")
    parser.add_argument("--group-down", action="store_true")
    args = parser.parse_args()
    member = args.member

    absent = get(member, "/api/member?id=unknown", 404)
    expect(absent["code"] == "MEMBER_NOT_FOUND", "wrong member not-found code")
    empty = get(member, "/api/members?page=10&size=2", 200)
    expect(empty == {"members": []}, "expected empty page")

    if args.group_down:
        # 컨테이너가 사라진 직후에는 DNS 이름이 풀리지 않아 503 GROUP_UNAVAILABLE이 나온다.
        # 네트워크가 정리되는 짧은 순간에는 연결 시간 초과로 504 GROUP_TIMEOUT이 먼저 나올 수 있다.
        for path in ("/api/member?id=m001", "/api/members?page=0&size=2"):
            result = get_outage(member, path)
            expect(result["code"] in {"GROUP_UNAVAILABLE", "GROUP_TIMEOUT"}, f"{path}: unexpected outage code")
        print("Group outage behavior verified")
        return

    page = get(member, "/api/members?page=0&size=2&sort=asc", 200)
    expect(page == {"members": [
        {"id": "m001", "name": "Alex", "group": "Design", "permission": "Editor"},
        {"id": "m002", "name": "Alex", "group": "Design", "permission": "Viewer"},
    ]}, "ascending summary did not match demo data")
    page = get(member, "/api/members?page=0&size=2&sort=desc", 200)
    expect([item["id"] for item in page["members"]] == ["m005", "m004"], "wrong descending page")
    invalid = get(member, "/api/members?sort=email", 400)
    expect(invalid["code"] == "INVALID_REQUEST", "wrong invalid sort code")

    detail = get(member, "/api/member?id=m001", 200)
    expect(detail == {
        "id": "m001",
        "name": "Alex",
        "email": "alex@example.invalid",
        "address": "Seoul, Demo Street",
        "registeredDate": "2026-08-15 13:00",
        "group": {
            "id": "g001",
            "name": "Design",
            "registeredDate": "2026-08-16 09:30",
            "pricing": "Premium",
            "permission": "Editor",
        },
    }, "member detail did not match demo data or date contract")

    summary = get_group("/api/groups/summary?memberIds=m001&memberIds=m003", 200)
    expect(summary == {"groups": [
        {"groupId": "g001", "groupName": "Design", "totalMemberCount": 3,
         "members": [{"memberId": "m001", "permission": "Editor"}]},
        {"groupId": "g002", "groupName": "Review", "totalMemberCount": 1,
         "members": [{"memberId": "m003", "permission": "Admin"}]},
    ]}, "summary joined the wrong members or counted only requested members")

    internal_detail = get_group("/api/group?memberId=m001", 200)
    expect(internal_detail == {
        "memberId": "m001",
        "groupId": "g001",
        "groupName": "Design",
        "registeredDate": "2026-08-16 09:30",
        "pricing": "Premium",
        "permission": "Editor",
    }, "internal detail did not match demo data")

    absent_group = get_group("/api/group?memberId=unknown", 404)
    expect(absent_group["code"] == "GROUP_MEMBERSHIP_NOT_FOUND", "wrong group not-found code")
    print("All four API contracts verified")


if __name__ == "__main__":
    main()
