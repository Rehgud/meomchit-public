"""실행 중인 서버1의 이벤트 HTTP 계약을 빠르게 점검합니다."""
from __future__ import annotations

import argparse
import os
import sys
import uuid

import requests


def require_env(name: str) -> str:
    value = os.getenv(name)
    if not value:
        raise SystemExit(f"필수 환경변수가 없습니다: {name}")
    return value


def run_app_checks(
    base_url: str, app_key: str, payload: dict, event_id: str, analysis_id: str
) -> list[str]:
    headers = {"X-Api-Key": app_key}
    app_fallback = requests.post(
        f"{base_url}/v1/events", json=payload, headers=headers, timeout=5
    )
    app_fallback.raise_for_status()
    if app_fallback.json()["eventId"] != event_id:
        raise RuntimeError("앱 폴백 재보고가 기존 eventId를 반환하지 않았습니다.")

    listed = requests.get(
        f"{base_url}/v1/events",
        params={"childId": payload["childId"], "limit": 20},
        headers=headers,
        timeout=5,
    )
    listed.raise_for_status()
    matching = [
        event
        for event in listed.json()["events"]
        if event["analysisId"] == analysis_id
    ]
    if len(matching) != 1:
        raise RuntimeError("조회 결과에 생성 이벤트가 정확히 한 번 나타나지 않습니다.")

    blocked_domain = f"integration-{analysis_id[:8]}.example"
    block_response = requests.post(
        f"{base_url}/v1/guardian/block",
        json={
            "guardianId": "integration-guardian",
            "childId": payload["childId"],
            "domain": blocked_domain,
            "action": "BLOCK_DOMAIN",
        },
        headers=headers,
        timeout=5,
    )
    block_response.raise_for_status()
    policy = requests.get(
        f"{base_url}/v1/policy/{payload['childId']}", headers=headers, timeout=5
    )
    policy.raise_for_status()
    if blocked_domain not in policy.json()["blockedDomains"]:
        raise RuntimeError("원격 차단 결과가 정책 조회에 반영되지 않았습니다.")

    public_suffix = requests.post(
        f"{base_url}/v1/guardian/block",
        json={
            "guardianId": "integration-guardian",
            "childId": payload["childId"],
            "domain": "co.kr",
            "action": "BLOCK_DOMAIN",
        },
        headers=headers,
        timeout=5,
    )
    if public_suffix.status_code != 422:
        raise RuntimeError(
            f"공개 접미사 차단 거부 검증 오류: {public_suffix.status_code}"
        )
    return ["app-fallback", "list", "guardian-block", "policy-reflection", "public-suffix-guard"]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--base-url",
        default=os.getenv("CORE_SERVER_BASE_URL", "http://127.0.0.1:8000"),
    )
    args = parser.parse_args()
    base_url = args.base_url.rstrip("/")
    server_key = require_env("SERVER_TO_SERVER_API_KEY")
    app_key = os.getenv("APP_API_KEY")
    analysis_id = str(uuid.uuid4())
    payload = {
        "childId": "integration-child",
        "url": "https://integration.example/danger",
        "riskLevel": "WARNING",
        "analysisId": analysis_id,
    }

    health = requests.get(f"{base_url}/health", timeout=5)
    health.raise_for_status()
    if health.json().get("service") != "core":
        raise RuntimeError("서버1 Core 주소가 아닙니다. 코드 폴더와 8000/8001 포트를 확인하세요.")

    unauthorized = requests.post(f"{base_url}/v1/events", json=payload, timeout=5)
    if unauthorized.status_code != 401:
        raise RuntimeError(f"인증 실패 검증 오류: {unauthorized.status_code}")

    headers = {"X-Api-Key": server_key}
    first = requests.post(
        f"{base_url}/v1/events", json=payload, headers=headers, timeout=5
    )
    first.raise_for_status()
    if first.json().get("ok") is not True or not first.json().get("eventId"):
        raise RuntimeError("응답에 ok=true와 eventId가 없습니다. 스텁/잘못된 서버일 수 있습니다.")
    duplicate = requests.post(
        f"{base_url}/v1/events", json=payload, headers=headers, timeout=5
    )
    duplicate.raise_for_status()
    if first.json()["eventId"] != duplicate.json()["eventId"]:
        raise RuntimeError("중복 요청이 다른 eventId를 반환했습니다.")

    app_checks = (
        run_app_checks(base_url, app_key, payload, first.json()["eventId"], analysis_id)
        if app_key
        else []
    )

    openapi = requests.get(f"{base_url}/openapi.json", timeout=5)
    openapi.raise_for_status()
    paths = openapi.json()["paths"]
    if "/v1/events" not in paths or not {"get", "post"}.issubset(paths["/v1/events"]):
        raise RuntimeError("OpenAPI에 이벤트 POST/GET 계약이 없습니다.")
    if "/v1/policy/{child_id}" not in paths or "/v1/guardian/block" not in paths:
        raise RuntimeError("OpenAPI에 정책 조회/원격 차단 계약이 없습니다.")
    schemas = openapi.json()["components"]["schemas"]
    required = set(schemas["EventRequest"]["required"])
    # url 은 URL_RISK 에서만 필수다. 링크 없는 MESSAGE_SMISHING 은 url 없이 보낸다(4-1).
    expected_required = {"childId", "riskLevel", "analysisId"}
    if required != expected_required:
        raise RuntimeError(f"OpenAPI 필수 필드가 다릅니다: {sorted(required)}")
    if "eventId" not in schemas["EventResponse"]["required"]:
        raise RuntimeError("OpenAPI 이벤트 응답에 eventId 필수 필드가 없습니다.")
    if "fcmStatus" not in schemas["EventResponse"]["required"]:
        raise RuntimeError("OpenAPI 이벤트 응답에 알림 진행 상태가 없습니다.")
    if "/v1/analyze" in paths:
        raise RuntimeError("Core 서버에 잘못된 분석 라우트가 있습니다.")

    print(
        {
            "ok": True,
            "baseUrl": base_url,
            "eventId": first.json()["eventId"],
            "analysisId": analysis_id,
            "checks": ["health", "401", "create", "idempotency", *app_checks, "openapi"],
            "skipped": [] if app_key else ["app-key checks (APP_API_KEY not set)"],
        }
    )
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (requests.RequestException, RuntimeError) as exc:
        print(f"통합 점검 실패: {exc}", file=sys.stderr)
        raise SystemExit(1)
