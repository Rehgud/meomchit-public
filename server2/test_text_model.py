from __future__ import annotations

import unittest

import csv
import os
import unicodedata
from pathlib import Path

from app.analysis.text_model import KcElectraTextModel, TextModelPrediction, normalize_message, undo_nfkc_jamo

_ROOT = Path(__file__).resolve().parents[1]


class TextModelContractTests(unittest.TestCase):
    def test_normalization_matches_release_contract(self) -> None:
        self.assertEqual("ABC 링크", normalize_message("ＡＢＣ\ufffd  링크\n"))

    def test_prediction_uses_api_field_names(self) -> None:
        result = TextModelPrediction("B0", 0.75, 0.5, 1).api_dict()
        self.assertEqual(
            {"model": "B0", "smishingScore": 0.75, "threshold": 0.5, "prediction": 1},
            result,
        )

    def test_undo_nfkc_jamo_restores_lone_compat_jamo_only(self) -> None:
        # 앱은 본문을 NFKC 로 보낸다(옛 앱·재검사). NFKC 는 'ㅋ'(U+314B)를 첫소리 자모(U+110F)로 바꾸는데,
        # CB 는 그 글자에 0.99 를 줬다('ㅋㅋㅋㅋ' — 원문이면 0.02).
        text = "ㅋㅋㅋㅋ ㅎㅎ ㅠㅠ 알겠어 ABC"
        nfkc = unicodedata.normalize("NFKC", text)
        self.assertNotEqual(text, nfkc)
        self.assertEqual(text, undo_nfkc_jamo(nfkc))
        self.assertEqual("카톡 123", undo_nfkc_jamo("카톡 123"))
        # NFD 로 풀린 음절은 음절로 돌아간다(낱자로 바뀌지 않는다).
        self.assertEqual("엄마 오늘 늦어", undo_nfkc_jamo(unicodedata.normalize("NFD", "엄마 오늘 늦어")))

    @unittest.skipUnless(os.getenv("KCELECTRA_MODEL_DIR") and (_ROOT / "ml/data/_build/eval.csv").is_file(),
                         "모델 가중치(KCELECTRA_MODEL_DIR)와 평가셋(ml/notebooks/build_trainset.py 산출물)이 있을 때만")
    def test_cb_reproduces_release_scores(self) -> None:
        # CB 를 학습 방식과 다르게 넣던 때(B0 방식) 평가셋 스미싱 88건 중 33건만 잡았다 — 릴리스는 66건.
        # 릴리스 점수가 0.9 넘는 스미싱·0.1 안 되는 정상 몇 건이 같은 쪽으로 판정되는지만 본다.
        model = KcElectraTextModel.from_env()
        if model._b0_contract:
            self.skipTest("CB 가 아닌 체크포인트")
        texts = list(csv.DictReader(open(_ROOT / "ml/data/_build/eval.csv", encoding="utf-8-sig")))
        saved = list(csv.DictReader(open(_ROOT / "ml/model/base-KcELECTRA/results/augmented_seed42_scores.csv", encoding="utf-8-sig")))
        sure = [(t["text"], float(s["score"]) >= 0.5) for t, s in zip(texts, saved) if float(s["score"]) >= 0.9 or float(s["score"]) <= 0.1]
        agree = sum(model.predict(text).prediction == want for text, want in sure[:60])
        self.assertGreaterEqual(agree, 58)

