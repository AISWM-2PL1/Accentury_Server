# syntax=docker/dockerfile:1
# 모델 전달본 f77011c 위에 MFA 상주화와 OpenVINO int8 Whisper를 얹은 이미지다. 빌드와 push는 build.sh로 한다.
#
# Whisper는 박재영이 LoRA로 파인튜닝하고 QAT(W8A8)로 양자화한 small이다 (KAN-370). IR은 모델 레포 648cfc1의 실험 이미지
# ai-model:whisper-small-qat-20261107-v1 안 main/openvino/의 int8 encoder, decoder와 전처리, 토크나이저, 생성 설정 파일만
# 가져온다. 그 이미지의 나머지(GPU용 PyTorch, base 가중치, best.pt, fp32 IR)는 담지 않는다.
# 모델 이름(ACCENTURY_WHISPER_OV_MODEL)은 modelVersion에 붙고, backend의 model_version 열이 varchar(60)이라 짧게 둔다.
# 지금 modelVersion은 57자다. 어느 IR인지는 모델 태그 해시(IR_TAG가 Dockerfile 해시에 들어간다)로 가린다.
#
# OpenVINO 패키지는 transformers 5.5가 필요해 모델 파이썬(transformers 4.57)에 섞지 않고 /opt/venv-ov에 둔다.
# 기존 Whisper 가중치와 기본 파이썬 torch는 지운다. 지운 파일 시스템을 한 층으로 다시 담아야 이미지가 실제로
# 줄어서, 베이스의 ENV, WORKDIR, ENTRYPOINT, CMD를 아래에 다시 적는다.
ARG MODEL_REGISTRY=325771561913.dkr.ecr.ap-northeast-2.amazonaws.com
ARG BASE_TAG=f77011c
ARG IR_TAG=whisper-small-qat-20261107-v1
FROM ${MODEL_REGISTRY}/accentury/ai-model:${IR_TAG} AS qat
FROM scratch AS ir
ARG IR_SRC=/opt/accentury/model/main/openvino
COPY --from=qat ${IR_SRC}/int8/encoder.xml ${IR_SRC}/int8/encoder.bin ${IR_SRC}/int8/decoder.xml ${IR_SRC}/int8/decoder.bin \
     ${IR_SRC}/added_tokens.json ${IR_SRC}/generation_config.json ${IR_SRC}/merges.txt ${IR_SRC}/normalizer.json \
     ${IR_SRC}/preprocessor_config.json ${IR_SRC}/special_tokens_map.json ${IR_SRC}/tokenizer_config.json \
     ${IR_SRC}/tokenizer.json ${IR_SRC}/vocab.json /opt/whisper-small-int8/

FROM ${MODEL_REGISTRY}/accentury/ai-model:${BASE_TAG} AS src
COPY ov.lock /tmp/ov/
RUN python -m pip install --no-cache-dir uv \
 && uv venv /opt/venv-ov --python /usr/local/bin/python3 \
 && uv pip install --no-cache --python /opt/venv-ov/bin/python --require-hashes --no-deps -r /tmp/ov/ov.lock \
      --extra-index-url https://download.pytorch.org/whl/cpu --index-strategy unsafe-best-match \
 && python -m pip uninstall -y uv torch \
 && rm -rf /tmp/ov /opt/hf/hub/models--openai--whisper-large-v3
COPY --from=ir /opt/whisper-small-int8 /opt/whisper-small-int8
COPY serve.py mfa_one.py /app/src/scoring/
COPY track2_asr.py ov_asr.py /app/src/stt/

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
    ACCENTURY_WHISPER_OV_DIR=/opt/whisper-small-int8 \
    ACCENTURY_WHISPER_OV_MODEL=whisper-small-qat \
    ACCENTURY_WHISPER_OV_THREADS=2
WORKDIR /app
ENTRYPOINT ["python"]
CMD ["src/scoring/serve.py", "--help"]
