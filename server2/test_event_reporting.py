from __future__ import annotations

import os
import unittest
from unittest.mock import Mock, patch

from app.event_reporter import report_risk_event
from app.main import analyze
from app.schemas import AnalyzeContext, AnalyzeRequest


class EventReporterTests(unittest.TestCase):
    def test_sends_contract_payload_and_server_key(self) -> None:
        response = Mock()
        response.status_code = 200
        response.json.return_value = {"ok": True, "notifiedGuardians": 0, "eventId": "event-1"}
        post = Mock(return_value=response)

        with patch.dict(os.environ, {
            "CORE_SERVER_BASE_URL": "http://192.168.0.10:8000/",
            "SERVER_TO_SERVER_API_KEY": "server-only-key",
        }, clear=False):
            delivered = report_risk_event(
                child_id="device-uuid-1234",
                url="https://example.test/final",
                sender="010-1234-5678",
                risk_level="DANGER",
                analysis_id="59c2298e-9228-44a6-922b-c72f6b3f6059",
                post=post,
            )

        self.assertTrue(delivered)
        self.assertEqual(post.call_args.args[0], "http://192.168.0.10:8000/v1/events")
        self.assertEqual(post.call_args.kwargs["headers"], {"X-Api-Key": "server-only-key"})
        self.assertEqual(post.call_args.kwargs["json"], {
            "childId": "device-uuid-1234",
            "url": "https://example.test/final",
            "sender": "010-1234-5678",
            "riskLevel": "DANGER",
            "analysisId": "59c2298e-9228-44a6-922b-c72f6b3f6059",
        })

    def test_omits_optional_sender(self) -> None:
        response = Mock()
        response.status_code = 200
        response.json.return_value = {"ok": True, "notifiedGuardians": 0, "eventId": "event-1"}
        post = Mock(return_value=response)
        with patch.dict(os.environ, {
            "CORE_SERVER_BASE_URL": "http://core.test:8000",
            "SERVER_TO_SERVER_API_KEY": "server-only-key",
        }, clear=False):
            self.assertTrue(report_risk_event(
                child_id="child", url="https://example.test", risk_level="WARNING",
                analysis_id="id", post=post,
            ))
        self.assertNotIn("sender", post.call_args.kwargs["json"])

    def test_delivery_failure_is_isolated(self) -> None:
        with patch.dict(os.environ, {
            "CORE_SERVER_BASE_URL": "http://core.test:8000",
            "SERVER_TO_SERVER_API_KEY": "server-only-key",
        }, clear=False):
            self.assertFalse(report_risk_event(
                child_id="child", url="https://example.test", risk_level="DANGER",
                analysis_id="id", post=Mock(side_effect=TimeoutError),
            ))

    def test_missing_configuration_skips_delivery(self) -> None:
        with patch.dict(os.environ, {
            "CORE_SERVER_BASE_URL": "",
            "SERVER_TO_SERVER_API_KEY": "",
        }, clear=False):
            self.assertFalse(report_risk_event(
                child_id="child", url="https://example.test", risk_level="DANGER", analysis_id="id",
            ))


class AnalyzeEventSchedulingTests(unittest.TestCase):
    def _result(self, risk_level: str) -> dict:
        return {
            "riskLevel": risk_level, "score": 0.8 if risk_level == "DANGER" else (0.4 if risk_level == "WARNING" else 0.0),
            "color": "RED" if risk_level == "DANGER" else ("YELLOW" if risk_level == "WARNING" else "GREEN"),
            "title": "위험 링크", "summaryMessage": "이 링크는 열지 않는 게 좋아요.",
            "detailReasons": ["테스트 근거예요"],
            "recommendedAction": "BLOCK" if risk_level == "DANGER" else ("CAUTION" if risk_level == "WARNING" else "ALLOW"),
            "redirectChain": ["https://input.test"],
            "finalUrl": "https://final.test", "analysisId": "analysis-uuid",
        }

    def test_danger_schedules_server_one_event_with_final_url(self) -> None:
        queue = Mock()
        request = AnalyzeRequest(
            url="https://input.test",
            childId="device-uuid-1234",
            context=AnalyzeContext(sender="010-1234-5678"),
        )
        with patch("app.main.engine.analyze", return_value=self._result("DANGER")):
            response = analyze(request, queue)

        queue.enqueue.assert_called_once()
        payload = queue.enqueue.call_args.args[0]
        self.assertEqual(payload["url"], "https://final.test")
        self.assertEqual(payload["sender"], "010-1234-5678")
        self.assertEqual(response.eventDelivery, "QUEUED")

    def test_safe_result_does_not_schedule_an_event(self) -> None:
        queue = Mock()
        with patch("app.main.engine.analyze", return_value=self._result("SAFE")):
            response = analyze(AnalyzeRequest(url="https://input.test", childId="child"), queue)
        queue.enqueue.assert_not_called()
        self.assertEqual(response.eventDelivery, "NOT_REQUIRED")

    def test_warning_schedules_an_event(self) -> None:
        queue = Mock()
        with patch("app.main.engine.analyze", return_value=self._result("WARNING")):
            response = analyze(AnalyzeRequest(url="https://input.test", childId="child"), queue)
        queue.enqueue.assert_called_once()
        self.assertEqual(response.eventDelivery, "QUEUED")

    def test_missing_child_id_does_not_schedule_an_event(self) -> None:
        queue = Mock()
        with patch("app.main.engine.analyze", return_value=self._result("DANGER")):
            response = analyze(AnalyzeRequest(url="https://input.test"), queue)
        queue.enqueue.assert_not_called()
        self.assertEqual(response.eventDelivery, "MISSING_CHILD_ID")
