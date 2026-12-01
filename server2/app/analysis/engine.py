"""분석 엔진 — 신호들을 종합해 최종 위험도·근거를 산출.

점수 종합은 noisy-OR: 어느 한 신호(키워드 또는 URL패턴)만 강해도 위험이 올라가고,
약한 신호끼리는 서로 희석하지 않음. (가중평균의 '상한 포화' 문제 회피 — 리뷰 참고)
"""
from __future__ import annotations

import logging
import time
from typing import Callable
from uuid import uuid4

from .gsb import GsbConfigurationError
from .keyword_filter import REASONS as KEYWORD_REASONS, keyword_score
from .brand_rules import find_page_brand_impersonation
from .safe_http import is_safe_url
from .sandbox import fetch_isolated_signals
from .url_pattern import url_pattern_score
from .url_utils import extract_urls, normalize_url
from .text_model import KcElectraTextModel, TextModelPrediction

_PASSWORD_FORM_RISK = 0.15
_INSECURE_PASSWORD_FORM_RISK = 0.25
_EXTERNAL_FORM_POST_RISK = 0.40
_AUTO_REDIRECT_RISK = 0.10
_BRAND_IMPERSONATION_RISK = 0.40
_ANALYSIS_UNAVAILABLE_RISK = 0.40
_TEXT_MODEL_POSITIVE_RISK_FLOOR = 0.40
# 링크 없는 문자를 모델 없이 키워드로만 볼 때의 상한 — _verdict 의 🔴 문턱(0.7) 바로 아래.
_MESSAGE_KEYWORD_ONLY_CAP = 0.69
DEFAULT_ANALYSIS_BUDGET_SECONDS = 4.0
_TEXT_MODEL_REASON = "위험한 문자와 비슷한 내용이에요."
logger = logging.getLogger(__name__)
_text_model: KcElectraTextModel | None = None
# /health 의 checks.textModel 값: "loaded" | "disabled" | "error"
text_model_status = "disabled"
_gsb_missing_logged = False


def configure_text_model_from_env() -> None:
    """Load the optional local model once during application start-up.

    적재에 실패해도 서버는 모델 없이 뜬다. 규칙 기반 판정은 그대로 돌고, 실패는
    로그와 /health 의 textModel="error" 로 드러난다(예전에는 서버가 아예 뜨지 않았다).
    """
    global _text_model, text_model_status
    try:
        _text_model = KcElectraTextModel.from_env()
    except Exception as exc:
        _text_model = None
        text_model_status = "error"
        logger.error("KcELECTRA text model failed to load; running without it (%s: %s)",
                     type(exc).__name__, exc)
        return
    text_model_status = "loaded" if _text_model is not None else "disabled"


def _gsb_lookup(checker: Callable[..., bool], url: str, timeout: float) -> bool:
    """GSB 장애는 판정을 막지 않지만 조용히 삼키지도 않는다.

    키 없음은 프로세스당 한 번만, 조회 실패는 매번 남긴다. 예외 원문에는 요청 URL과
    키가 들어 있을 수 있어서 예외 종류 이름만 남긴다.
    """
    global _gsb_missing_logged
    try:
        return bool(checker(url, timeout=timeout))
    except GsbConfigurationError:
        if not _gsb_missing_logged:
            _gsb_missing_logged = True
            logger.warning("GSB key not configured; URL reputation lookup skipped")
        return False
    except Exception as exc:
        logger.warning("GSB lookup failed (%s); continuing without it",
                       type(exc.__cause__ or exc).__name__)
        return False


def _analysis_id() -> str:
    """Issue an event idempotency key for one analysis request."""
    return str(uuid4())


def analyze(url: str | None = None, text: str | None = None,
            do_network: bool = True, gsb_hit: bool = False,
            gsb_checker: Callable[..., bool] | None = None,
            time_budget: float = DEFAULT_ANALYSIS_BUDGET_SECONDS) -> dict:
    """분석 결과를 API_CONTRACT 의 /v1/analyze 응답 형태(dict)로 반환."""
    text_prediction: TextModelPrediction | None = None
    if text and _text_model is not None:
        text_prediction = _text_model.predict(text)

    if not url and text:
        found = extract_urls(text)
        url = found[0] if found else None
    if not url:
        # A URL-less SMS can still be a smishing attempt.  Do not run any
        # network steps in this branch; only message-local signals are used.
        #
        # 링크 없는 문자는 문자 모델이 판정한다. 키워드는 모델이 양성일 때만 보탠다 — 혼자서는 쿠팡 인증번호의
        # "즉시 비밀번호를 변경", 카드 승인 알림, 통신사 "스미싱 주의" 안내 같은 정상 문자를 걸었다. 2026-10-15 측정
        # (링크 없는 문자, 고친 CB): 팀 실수집 정상 2,579건 🟡 이상 162건·🔴 53건 → 6건·0건, 같은 셋 스미싱 28 → 27/30,
        # 평가셋 스미싱 24/35 그대로·정상 오탐 2 → 0/139. 링크 없는 스미싱에 키워드 🔴 은 한 건도 없었다.
        kw_score, kw_hits = keyword_score(text or "")
        if text_prediction is None:
            # ponytail: 모델이 꺼져 있으면 키워드뿐이라 🟡 까지만 — 🔴 이면 서버1이 보호자에게 푸시한다.
            risk = min(kw_score / 100, _MESSAGE_KEYWORD_ONLY_CAP)
            reasons = [KEYWORD_REASONS[cat] for cat, _ in kw_hits]
        elif text_prediction.prediction == 1:
            risk = max(kw_score / 100, _TEXT_MODEL_POSITIVE_RISK_FLOOR)
            reasons = [KEYWORD_REASONS[cat] for cat, _ in kw_hits] + [_TEXT_MODEL_REASON]
        else:
            risk, reasons = 0.0, []
        return _verdict("", risk, reasons, [], None, text_prediction, is_message=True)
    url = normalize_url(url)

    kw_score, kw_hits = keyword_score(text or "")
    pat_score, pat_reasons = url_pattern_score(url)

    chain: list[str] = [url]
    final_url = url
    net_reasons: list[str] = []
    signals: dict = {}
    if do_network:
        deadline = time.monotonic() + max(0.1, time_budget)

        # Query the submitted URL before opening it in the sandbox. The final
        # URL is queried again after isolated redirects have been resolved.
        if not gsb_hit and gsb_checker is not None and is_safe_url(url):
            remaining = deadline - time.monotonic()
            if remaining > 0:
                gsb_hit = _gsb_lookup(gsb_checker, url, remaining)

        if not gsb_hit:
            remaining = deadline - time.monotonic()
            signals = (
                fetch_isolated_signals(url, timeout=remaining)
                if remaining > 0
                else None
            ) or {"analysis_unavailable": True}
            rendered_final_url = signals.get("final_url")
            rendered_chain = signals.get("redirect_chain")
            if isinstance(rendered_final_url, str) and isinstance(rendered_chain, list):
                final_url = rendered_final_url
                chain = rendered_chain
                # Only bounded DOM text crosses the isolation boundary. Brand
                # policy remains in server2 so the hardened image does not
                # duplicate application policy.
                signals["brand_impersonation"] = find_page_brand_impersonation(
                    final_url,
                    str(signals.get("page_text") or ""),
                    has_credential_form=(
                        bool(signals.get("has_password_input"))
                        or bool(signals.get("form_posts_external"))
                    ),
                )
                if (
                    final_url != url
                    and gsb_checker is not None
                    and is_safe_url(final_url)
                ):
                    remaining = deadline - time.monotonic()
                    if remaining > 0:
                        gsb_hit = _gsb_lookup(gsb_checker, final_url, remaining)
        if signals.get("has_password_input"):
            net_reasons.append("비밀번호를 입력하게 하는 화면이 있어요.")
        if signals.get("has_password_input") and signals.get("final_scheme") == "http":
            net_reasons.append("로그인 정보를 암호화하지 않은 채 보낼 수 있어요.")
        if signals.get("form_posts_external"):
            net_reasons.append("입력한 정보가 다른 사이트로 전송돼요.")
        if signals.get("auto_redirect"):
            net_reasons.append("페이지가 자동으로 다른 주소로 이동해요.")
        if brand := signals.get("brand_impersonation"):
            net_reasons.append(f"{brand} 공식 주소를 흉내 낸 화면일 수 있어요.")

    # noisy-OR 종합
    kw01 = kw_score / 100
    pat01 = pat_score / 100
    risk = 1 - (1 - kw01) * (1 - pat01)
    if signals.get("has_password_input"):
        risk = min(1.0, risk + _PASSWORD_FORM_RISK)
    if signals.get("has_password_input") and signals.get("final_scheme") == "http":
        risk = min(1.0, risk + _INSECURE_PASSWORD_FORM_RISK)
    if signals.get("form_posts_external"):
        risk = min(1.0, risk + _EXTERNAL_FORM_POST_RISK)
    if signals.get("auto_redirect"):
        risk = min(1.0, risk + _AUTO_REDIRECT_RISK)
    if signals.get("brand_impersonation"):
        risk = min(1.0, risk + _BRAND_IMPERSONATION_RISK)
    if signals.get("analysis_unavailable"):
        # An absent containment boundary is uncertainty, never evidence that
        # an uninspected link is safe.
        risk = max(risk, _ANALYSIS_UNAVAILABLE_RISK)
    # A model score is not a calibrated probability, so it must not be added
    # directly to the heuristic score.  A positive Base/Small classification
    # is instead a separate signal: it makes the result at least WARNING;
    # URL/GSB evidence is still required to reach a stronger verdict.
    if text_prediction is not None and text_prediction.prediction == 1:
        risk = max(risk, _TEXT_MODEL_POSITIVE_RISK_FLOOR)
    if gsb_hit:
        risk = 1.0

    reasons: list[str] = []
    if gsb_hit:
        # 앱이 gsb-check 로 직접 판정할 때 쓰는 문장과 같다(gsbDangerReason).
        reasons.append("이미 위험하다고 신고된 주소예요.")
    if signals.get("analysis_unavailable"):
        # 모르는 것을 아는 척하지 않는다(APP_WRITING ⑥). "아직" — 앱이 나중에 다시 물어본다.
        reasons.append(_PENDING_REASON)
    reasons += pat_reasons + net_reasons
    reasons += [KEYWORD_REASONS[cat] for cat, _ in kw_hits]
    if text_prediction is not None and text_prediction.prediction == 1:
        reasons.append(_TEXT_MODEL_REASON)

    return _verdict(url, risk, reasons, chain, final_url, text_prediction,
                    pending=bool(signals.get("analysis_unavailable")))


_PENDING_REASON = "링크를 열면 나오는 화면을 아직 확인하지 못했어요."


def _verdict(url: str, score: float, reasons: list[str],
             chain: list[str], final_url: str | None,
             text_prediction: TextModelPrediction | None = None,
             *, is_message: bool = False, pending: bool = False) -> dict:
    # 제목=판정, 요약=행동(APP_WRITING 5절). 🔴는 지시형, 🟡는 권유형이다.
    if score >= 0.7:
        level, color, action = "DANGER", "RED", "BLOCK"
        title, summary = (("위험한 문자예요", "이 문자가 시키는 대로 하지 마세요.") if is_message
                          else ("위험한 링크예요", "이 링크를 열지 마세요."))
    elif score >= 0.4:
        level, color, action = "WARNING", "YELLOW", "CAUTION"
        title, summary = (("확인이 필요한 문자예요", "답하기 전에 한 번 더 확인해 주세요.") if is_message
                          else ("확인이 필요한 링크예요", "열기 전에 한 번 더 확인해 주세요."))
    else:
        level, color, action = "SAFE", "GREEN", "ALLOW"
        title, summary = (("안전한 문자예요" if is_message else "안전한 링크예요"),
                          "특별한 문제를 찾지 못했어요.")
    # 근거가 없으면 빈 목록이다. "위험 신호가 없어요" 같은 줄은 요약을 되풀이할 뿐이다(③).
    # SAFE 에는 근거를 싣지 않는다 — 문턱에 못 미친 약한 신호가 "특별한 문제를 찾지 못했어요" 아래에
    # "겁을 주는 문자예요"처럼 붙으면 앱 이력 시트에서 판정과 근거가 서로 부딪힌다.
    if level == "SAFE":
        reasons = []
    elif level == "DANGER":
        # 다른 근거로 확정된 🔴은 앱이 다시 묻지 않는다. "아직"은 지키지 않을 약속이 된다(APP_WRITING ⑥).
        reasons = [r for r in reasons if r != _PENDING_REASON]
    result = {
        "riskLevel": level,
        "score": round(score, 2),
        "color": color,
        "title": title,
        "summaryMessage": summary,
        "detailReasons": reasons[:6],
        "recommendedAction": action,
        "redirectChain": chain,
        "finalUrl": final_url,
        "analysisId": _analysis_id(),
        # 격리 분석을 못 해서 올린 WARNING 만 보류다. DANGER 는 다른 근거만으로 확정된 것이다.
        "analysisPending": pending and level == "WARNING",
    }
    if text_prediction is not None:
        result["textModel"] = text_prediction.api_dict()
    return result
