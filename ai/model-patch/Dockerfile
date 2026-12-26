# syntax=docker/dockerfile:1
# 모델 이미지 7860a53에서 Whisper를 빼고 작은 한국어 인식 모델 Zipformer를 넣은 이미지다 (KAN-383). 빌드와 push는
# build.sh로 한다. MFA, 참조 분포, 문장 목록, 발음 사전은 7860a53 것을 그대로 쓴다.
#
# 모델 파일은 Hugging Face k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24(Apache-2.0)의 고정 revision에서 받고 sha256이
# 다르면 빌드가 실패한다.
#
# 지운 파일이 이미지 크기에서 실제로 빠지도록 파일 시스템을 한 층으로 다시 담는다. 그래서 베이스의 ENV, WORKDIR,
# ENTRYPOINT, CMD를 아래에 다시 적는다.
ARG MODEL_REGISTRY=668774618333.dkr.ecr.ap-northeast-2.amazonaws.com
ARG BASE_TAG=7860a53
FROM scratch AS stt
ARG HF=https://huggingface.co/k2-fsa/sherpa-onnx-zipformer-korean-2024-06-24/resolve/4eecf29bd7799383116985ee57ec79239dbab8b4
ADD --checksum=sha256:8b196d723421a0513c98ec25da2c43420c029e817f5e4a90b29ff80291c0af2b ${HF}/encoder-epoch-99-avg-1.int8.onnx /opt/zipformer-ko/
ADD --checksum=sha256:2cc8c04ea080a657c18ebc59702e6b049cef08163eba5d68ac5bf707925cb0fb ${HF}/decoder-epoch-99-avg-1.int8.onnx /opt/zipformer-ko/
ADD --checksum=sha256:eb654db1ea2cc9d63474855f65958b6059084692a9f2eb4f3812aceb1e416a20 ${HF}/joiner-epoch-99-avg-1.int8.onnx /opt/zipformer-ko/
ADD --checksum=sha256:016bdf0965029263b7ad01b742366ee542ef0bef38261510e8176ff6f2e9e668 ${HF}/tokens.txt /opt/zipformer-ko/

FROM ${MODEL_REGISTRY}/accentury/ai-model:${BASE_TAG} AS src
COPY stt.lock /tmp/
RUN python -m pip install --no-cache-dir --no-deps --require-hashes -r /tmp/stt.lock \
 && rm -rf /tmp/stt.lock /opt/venv-ov /opt/whisper-small-int8 /app/src/stt/ov_asr.py /app/src/scoring/bench_server.py
COPY --from=stt /opt/zipformer-ko /opt/zipformer-ko
# ADD로 받은 파일은 0600이라 서비스 계정(ai/Dockerfile의 uid 10001)이 읽지 못한다
RUN chmod 755 /opt/zipformer-ko && chmod 644 /opt/zipformer-ko/*
COPY serve.py mfa_one.py /app/src/scoring/
COPY track2_asr.py /app/src/stt/

FROM scratch
COPY --from=src / /
ARG CODE_HASH
ENV PATH=/usr/local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin \
    LANG=C.UTF-8 \
    GPG_KEY=7169605F62C751356D054A26A821E680E5FA6305 \
    PYTHON_VERSION=3.12.14 \
    PYTHON_SHA256=5c8462af5790baf43a321a1559dbe0db06d1be4300fb85fb53c40060668e548a \
    DEBIAN_FRONTEND=noninteractive \
    PIP_NO_CACHE_DIR=1 \
    MAMBA_ROOT_PREFIX=/opt/conda \
    ACCENTURY_MFA_BIN=/opt/conda/envs/mfa/bin \
    ACCENTURY_MFA_DICT=/app/dict_aug_track1.txt \
    ACCENTURY_DATA=/data \
    HF_HOME=/opt/hf \
    HF_HUB_OFFLINE=1 \
    MFA_ROOT_DIR=/opt/mfa \
    ACCENTURY_CODE_HASH=${CODE_HASH} \
    ACCENTURY_STT_DIR=/opt/zipformer-ko \
    ACCENTURY_STT_THREADS=2
WORKDIR /app
ENTRYPOINT ["python"]
CMD ["src/scoring/serve.py", "--help"]
