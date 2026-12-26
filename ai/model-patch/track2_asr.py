#!/usr/bin/env python3
"""소리 배열 하나를 텍스트 하나로 바꾼다 (KAN-383).

모델은 k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24(Apache-2.0)의 int8 ONNX다. 전사는 다른 말을 읽었는지 가리는
내용 게이트에만 쓰고, 정렬은 대본으로 한다 (serve.py). 그래서 사투리를 글자까지 맞게 받아 적는 정확도보다 작고 빠른
것이 중요하다. 워커 프로세스 안에서 바로 돈다.
"""
import os
from pathlib import Path

SR = 16000
NAME = "zipformer-ko"      # modelVersion에 실린다. backend의 model_version 열이 varchar(60)이라 짧게 둔다
DTYPE = "int8"
_SUFFIX = "-epoch-99-avg-1.int8.onnx"


def build(model_dir=None, threads=None):
    """(run, 모델 이름, 정밀도). 모델 적재는 한 번이다."""
    import sherpa_onnx

    d = Path(model_dir or os.environ["ACCENTURY_STT_DIR"])
    recognizer = sherpa_onnx.OfflineRecognizer.from_transducer(
        encoder=str(d / f"encoder{_SUFFIX}"),
        decoder=str(d / f"decoder{_SUFFIX}"),
        joiner=str(d / f"joiner{_SUFFIX}"),
        tokens=str(d / "tokens.txt"),
        num_threads=int(threads or os.environ.get("ACCENTURY_STT_THREADS", "2")),
    )

    def run(x) -> str:
        stream = recognizer.create_stream()
        stream.accept_waveform(SR, x.astype("float32", copy=False))
        recognizer.decode_stream(stream)
        return stream.result.text.strip()

    return run, NAME, DTYPE
