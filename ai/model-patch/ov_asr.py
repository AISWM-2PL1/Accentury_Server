#!/usr/bin/env python3
"""OpenVINO int8 Whisper 상주 프로세스 (파인튜닝 Whisper small, KAN-370).

모델 이미지의 파이썬은 transformers 4.57이고 OpenVINO 조합은 transformers 5.5다. 한 파이썬에 섞으면 둘 중 하나가
바뀌므로, 이 파일은 별도 venv(/opt/venv-ov)에서 돌고 track2_asr.py가 파이프로 음성을 넘긴다.

IR은 박재영이 LoRA로 파인튜닝하고 QAT(W8A8)로 양자화한 Whisper small이다(Accentury_Model 648cfc1,
ECR ai-model:whisper-small-qat-20261107-v1). 폴더에 encoder.xml과 decoder.xml이 따로 있고, decoder는 KV cache가
없다(input_ids와 encoder_hidden_states를 받아 logits를 낸다). 그래서 optimum의 OVModelForSpeechSeq2Seq로는 읽지 못하고,
모델 레포 src/whisper_qat/evaluate.py의 Recognizer와 같은 greedy 루프로 돈다. 매 단계 전체 토큰을 다시 넣는다.
OpenVINO 설정은 운영 기본값(PERFORMANCE_HINT LATENCY, INFERENCE_NUM_THREADS 2)이고 평가 코드의 f32, ACCURACY는 쓰지
않는다. KAN-364에서 이 설정으로 staging 실발화 110건을 쟀다.

입력 (stdin): 8바이트 리틀 엔디언 샘플 수 + float32 16kHz 음성
출력 (stdout): 기동 뒤 {"ready": true} 한 줄, 그 뒤 요청마다 {"text": ...} 또는 {"error": ...} 한 줄
"""
import ctypes
import json
import os
import signal
import struct
import sys
from pathlib import Path

SR = 16000
MAX_NEW_TOKENS = 200


def read_exact(stream, n: int) -> bytes:
    buf = bytearray()
    while len(buf) < n:
        chunk = stream.read(n - len(buf))
        if not chunk:
            raise EOFError
        buf += chunk
    return bytes(buf)


def build(ir_dir: str, threads: int):
    """(features, transcribe). 모델 레포 Recognizer와 다른 점은 OpenVINO 설정(운영 기본값)뿐이다."""
    import numpy as np
    import openvino as ov
    from transformers import WhisperProcessor

    d = Path(ir_dir)
    prop = {"PERFORMANCE_HINT": "LATENCY", "INFERENCE_NUM_THREADS": threads}
    core = ov.Core()
    encoder = core.compile_model(d / "encoder.xml", "CPU", prop)
    decoder = core.compile_model(d / "decoder.xml", "CPU", prop)
    proc = WhisperProcessor.from_pretrained(ir_dir)
    generation = json.loads((d / "generation_config.json").read_text(encoding="utf-8"))
    prompt = proc.get_decoder_prompt_ids(language="korean", task="transcribe")
    prefix = [generation["decoder_start_token_id"]] + [t for _, t in prompt]
    eos = generation["eos_token_id"]
    suppressed = generation.get("suppress_tokens") or []
    begin = generation.get("begin_suppress_tokens") or []

    def features(x):
        return proc(x, sampling_rate=SR, return_tensors="np").input_features

    def transcribe(feats) -> str:
        enc = next(iter(encoder({"input_features": feats}).values()))
        ids = list(prefix)
        for step in range(MAX_NEW_TOKENS):
            logits = next(iter(decoder({"input_ids": np.array([ids], dtype=np.int64),
                                        "encoder_hidden_states": enc}).values()))[0, -1].copy()
            logits[suppressed] = -np.inf
            if step == 0:
                logits[begin] = -np.inf
            token = int(logits.argmax())
            ids.append(token)
            if token == eos:
                break
        return proc.tokenizer.decode(ids, skip_special_tokens=True).strip()

    return features, transcribe


def main() -> int:
    # 부모(추론 워커)가 죽으면 같이 죽는다
    ctypes.CDLL("libc.so.6", use_errno=True).prctl(1, signal.SIGKILL)
    # 라이브러리가 stdout에 찍는 줄이 응답과 섞이지 않게 응답용 fd를 따로 잡고 1번은 stderr로 돌린다
    out = os.fdopen(os.dup(1), "w", encoding="utf-8", buffering=1)
    os.dup2(2, 1)

    import numpy as np
    import transformers

    transformers.logging.set_verbosity_error()
    features, transcribe = build(sys.argv[1], int(os.environ.get("ACCENTURY_WHISPER_OV_THREADS", "2")))
    out.write(json.dumps({"ready": True}) + "\n")

    stdin = sys.stdin.buffer
    while True:
        try:
            (n,) = struct.unpack("<Q", read_exact(stdin, 8))
            x = np.frombuffer(read_exact(stdin, n * 4), dtype=np.float32)
        except EOFError:
            return 0
        try:
            out.write(json.dumps({"text": transcribe(features(x))}, ensure_ascii=False) + "\n")
        except Exception as e:  # noqa: BLE001
            out.write(json.dumps({"error": f"{type(e).__name__}: {e}"}, ensure_ascii=False) + "\n")


if __name__ == "__main__":
    raise SystemExit(main())
