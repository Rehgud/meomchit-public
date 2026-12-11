"""Create a single-checkpoint B0 Release ZIP and print integrity hashes."""

import argparse
import hashlib
import json
import zipfile
from pathlib import Path


FILES = (
    "config.json",
    "inference_config.json",
    "model.safetensors",
    "special_tokens_map.json",
    "tokenizer_config.json",
    "tokenizer.json",
    "training_config.json",
    "vocab.txt",
)


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def add_bytes(archive, name, data):
    info = zipfile.ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_DEFLATED
    info.create_system = 0
    archive.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=1)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--model-dir", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--force", action="store_true")
    args = parser.parse_args()

    model_dir = args.model_dir.resolve()
    output = args.output.resolve()
    missing = [name for name in FILES if not (model_dir / name).is_file()]
    if missing:
        raise FileNotFoundError(f"Missing checkpoint files: {missing}")
    weights = list(model_dir.glob("*.safetensors")) + list(model_dir.glob("*.bin"))
    if [path.name for path in weights] != ["model.safetensors"]:
        raise RuntimeError(f"Expected exactly one model.safetensors, found: {weights}")
    if output.exists() and not args.force:
        raise FileExistsError(f"Refusing to overwrite {output}; pass --force explicitly")

    model_hash = sha256_file(model_dir / "model.safetensors")
    checkpoint_note = (
        "# B0 deterministic deployment checkpoint\n\n"
        "- recipe: original + allowed augmentation\n"
        "- seed: 42\n"
        "- threshold: 0.5\n"
        f"- model SHA-256: `{model_hash}`\n"
        "- only one checkpoint is included in this archive\n"
    ).encode("utf-8")

    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w") as archive:
        add_bytes(archive, "CHECKPOINT.md", checkpoint_note)
        for name in FILES:
            add_bytes(archive, name, (model_dir / name).read_bytes())

    expected = {"CHECKPOINT.md", *FILES}
    with zipfile.ZipFile(output) as archive:
        if archive.testzip() is not None:
            raise RuntimeError("ZIP CRC verification failed")
        names = archive.namelist()
        if set(names) != expected or names.count("model.safetensors") != 1:
            raise RuntimeError(f"Unexpected ZIP members: {names}")

    print(json.dumps({
        "archive": str(output),
        "archive_sha256": sha256_file(output),
        "model_sha256": model_hash,
        "files": len(expected),
    }, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
