# ------------------------------------------
# 1. Build & Test Image
# (프로젝트 루트 컨텍스트 기준: docker build -f data-pipeline/Dockerfile .)
# ------------------------------------------
FROM python:3.12-slim AS builder

WORKDIR /app

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

COPY data-pipeline/requirements.txt data-pipeline/requirements-dev.txt ./
RUN pip install --upgrade pip && \
    pip install -r requirements-dev.txt

COPY data-pipeline/pipeline ./pipeline
COPY data-pipeline/scripts ./scripts
COPY data-pipeline/tests ./tests

RUN python -m pytest tests -v --cov=pipeline --cov-report=term-missing --cov-report=xml:coverage.xml

# ------------------------------------------
# 2. Production Image
# ------------------------------------------
FROM python:3.12-slim

ARG APP_NAME=jeonnam-culturemap-server

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    TZ=Asia/Seoul \
    APP_NAME="${APP_NAME}"

WORKDIR /app

RUN apt-get update && \
    apt-get install -y --no-install-recommends ca-certificates tzdata curl && \
    rm -rf /var/lib/apt/lists/* && \
    groupadd -g 1000 appuser && \
    useradd -u 1000 -g appuser -m -s /bin/bash appuser && \
    mkdir -p /docker-entrypoint /data/cache /data/public /data/logs /data/history /data/uploads && \
    chown -R appuser:appuser /app /docker-entrypoint /data

COPY data-pipeline/requirements.txt ./
RUN pip install -r requirements.txt

COPY --chown=appuser:appuser data-pipeline/pipeline ./pipeline
COPY --chown=appuser:appuser data-pipeline/scripts ./scripts
COPY --chown=appuser:appuser --chmod=755 data-pipeline/docker-entrypoint.sh /docker-entrypoint/docker-entrypoint.sh

ARG APP_VERSION=unknown
ARG GIT_COMMIT_HASH=unknown
ARG GIT_TREE_STATE=clean
ARG BUILD_DATE=unknown
ARG BUILD_NUMBER=unknown

LABEL org.opencontainers.image.created="${BUILD_DATE}" \
    org.opencontainers.image.authors="DarkKaiser" \
    org.opencontainers.image.url="https://github.com/DarkKaiser/jeonnam-culturemap" \
    org.opencontainers.image.source="https://github.com/DarkKaiser/jeonnam-culturemap" \
    org.opencontainers.image.title="Jeonnam CultureMap Server" \
    org.opencontainers.image.description="전남청년 문화복지카드 사용처 관리·병합·지오코딩 및 정적 번들 서빙 서버" \
    org.opencontainers.image.version="${APP_VERSION}" \
    org.opencontainers.image.revision="${GIT_COMMIT_HASH}" \
    build.number="${BUILD_NUMBER}"

ENV APP_VERSION="${APP_VERSION}" \
    GIT_COMMIT_HASH="${GIT_COMMIT_HASH}" \
    GIT_TREE_STATE="${GIT_TREE_STATE}" \
    BUILD_DATE="${BUILD_DATE}" \
    BUILD_NUMBER="${BUILD_NUMBER}"

USER appuser

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD curl -fsS http://localhost:${SERVER_PORT:-18090}/health || exit 1

EXPOSE 18090 18091

ENTRYPOINT ["/docker-entrypoint/docker-entrypoint.sh"]
CMD ["python", "-m", "pipeline.server"]
