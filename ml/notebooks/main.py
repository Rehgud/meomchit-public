from __future__ import annotations

import argparse
from pathlib import Path

import pandas as pd

from preprocess import preprocess_text


# ==========================================================
# 데이터셋 처리
# ==========================================================

def process_dataset(df: pd.DataFrame) -> pd.DataFrame:
    """
    데이터셋 전체 전처리
    """

    results = []

    total = len(df)

    for index, row in df.iterrows():

        text = str(row["text"])

        result = preprocess_text(text)

        new_row = row.to_dict()

        new_row["processed_text"] = result["processed_text"]

        new_row["intent"] = result["intent"]

        new_row["attack_tags"] = ",".join(result["attack_tags"])

        new_row["reason"] = ",".join(result["reason"])

        results.append(new_row)

        if (index + 1) % 1000 == 0 or index + 1 == total:
            print(f"[{index + 1}/{total}] 완료")

    return pd.DataFrame(results)


# ==========================================================
# 메인
# ==========================================================

def main():

    parser = argparse.ArgumentParser()

    parser.add_argument(
        "--input",
        required=True,
        help="입력 CSV"
    )

    parser.add_argument(
        "--output",
        required=True,
        help="출력 CSV"
    )

    # args = parser.parse_args()

    BASE_DIR = Path(__file__).resolve().parent

    input_path = BASE_DIR / "data" / "smishing.csv"
    output_path = BASE_DIR / "data" / "smishing_processed.csv"
    
    if not input_path.exists():
        raise FileNotFoundError(input_path)

    print("=" * 60)
    print("CSV 읽는 중...")
    print("=" * 60)

    df = pd.read_csv(input_path)

    if "text" not in df.columns:
        raise ValueError("'text' 컬럼이 존재하지 않습니다.")

    print(f"데이터 개수 : {len(df):,}")

    print("=" * 60)
    print("전처리 시작")
    print("=" * 60)

    processed_df = process_dataset(df)

    output_path.parent.mkdir(
        parents=True,
        exist_ok=True
    )

    processed_df.to_csv(
        output_path,
        index=False,
        encoding="utf-8-sig"
    )

    print("=" * 60)
    print("완료")
    print("=" * 60)

    print(f"저장 위치 : {output_path}")


if __name__ == "__main__":
    main()