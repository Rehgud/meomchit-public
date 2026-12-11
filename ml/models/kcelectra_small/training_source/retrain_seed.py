"""Re-run the locked B0 recipe with one deterministic random seed.

This wrapper expects the original experiment layout because training messages and
teacher targets are intentionally not committed to Git.
"""

import argparse
import json
import os
import sys
from pathlib import Path

os.environ.setdefault("CUBLAS_WORKSPACE_CONFIG", ":4096:8")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--experiment-root", type=Path, required=True)
    parser.add_argument("--teacher-targets", type=Path, required=True)
    parser.add_argument("--seed", type=int, choices=(7, 42, 123), required=True)
    parser.add_argument("--tag", required=True, help="Output folder name, e.g. seed42_a")
    args = parser.parse_args()

    if os.environ.get("PYTHONHASHSEED") != str(args.seed):
        raise RuntimeError(
            f"Set PYTHONHASHSEED={args.seed} before starting Python; "
            "changing it inside a running process does not make hash iteration deterministic"
        )

    root = args.experiment_root.resolve()
    src = root / "src"
    protocol_path = root / "reports" / "protocol.json"
    training_path = root / "data" / "training.json"
    teacher_path = args.teacher_targets.resolve()
    for required in (src, protocol_path, training_path, teacher_path):
        if not required.exists():
            raise FileNotFoundError(required)

    sys.path.insert(0, str(src))
    import torch
    from transformers import AutoTokenizer
    from common import BASE, ROOT, dump, encode, get_data, seed_all, sha, views
    from student import student_run

    if Path(ROOT).resolve() != root:
        raise RuntimeError(f"Imported experiment ROOT {ROOT!s} does not match {root!s}")
    if not torch.cuda.is_available() or not torch.cuda.is_bf16_supported():
        raise RuntimeError("A CUDA GPU with BF16 support is required")

    torch.set_num_threads(6)
    seed_all(args.seed)
    protocol = json.loads(protocol_path.read_text(encoding="utf-8"))
    protocol["student"]["seed"] = args.seed
    protocol["determinism"] = {
        "CUBLAS_WORKSPACE_CONFIG": os.environ["CUBLAS_WORKSPACE_CONFIG"],
        "use_deterministic_algorithms": True,
        "cudnn_benchmark": False,
        "cudnn_deterministic": True,
        "allow_tf32": False,
        "pythonhashseed": os.environ.get("PYTHONHASHSEED"),
    }
    protocol_path.write_text(json.dumps(protocol, ensure_ascii=False, indent=2), encoding="utf-8")

    data = get_data()
    rows = data["B7"]
    tokenizer = AutoTokenizer.from_pretrained(BASE, local_files_only=True)
    cache = {row["uid"]: [encode(tokenizer, view) for view in views(row["text"])] for row in rows}
    final = {"epoch": 2, "variant": "raw", "operating_point": {"threshold": 0.5}}
    history = student_run(rows, [], 0.35, args.tag, cache, teacher_path, final=final)
    model_path = root / "models" / args.tag / "model.safetensors"
    result = {
        "tag": args.tag,
        "seed": args.seed,
        "deterministic": True,
        "model_sha256": sha(model_path),
        "training_sha256": sha(training_path),
        "teacher_targets_sha256": sha(teacher_path),
        "history": history,
        "torch": torch.__version__,
        "cuda": torch.version.cuda,
        "gpu": torch.cuda.get_device_name(0),
    }
    dump(root / "reports" / f"{args.tag}_run.json", result)
    print(json.dumps({"complete": args.tag, "model_sha256": result["model_sha256"]}, ensure_ascii=False))


if __name__ == "__main__":
    main()
