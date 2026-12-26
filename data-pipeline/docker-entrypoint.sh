#!/usr/bin/env bash
set -euo pipefail

log_info() {
    echo "[$(date +'%Y-%m-%d %H:%M:%S')] [INFO] $*"
}

log_warn() {
    echo "[$(date +'%Y-%m-%d %H:%M:%S')] [WARN] $*"
}

APP_NAME="${APP_NAME:-jeonnam-culturemap-server}"
BASE_DATA_DIR="${DATA_DIR:-/data}"
CONFIG_FILE="${BASE_DATA_DIR}/${APP_NAME}.env"

mkdir -p "${BASE_DATA_DIR}"

if [ -f "${CONFIG_FILE}" ]; then
    log_info "설정 파일 로드 중: ${CONFIG_FILE}"
    while IFS= read -r line || [ -n "${line}" ]; do
        line="${line%$'\r'}"
        trimmed="${line#"${line%%[![:space:]]*}"}"
        if [ -z "${trimmed}" ] || [[ "${trimmed}" == \#* ]] || [[ "${trimmed}" != *=* ]]; then
            continue
        fi
        key="${trimmed%%=*}"
        val="${trimmed#*=}"
        key="${key%"${key##*[![:space:]]}"}"
        if [[ ! "${key}" =~ ^[A-Za-z_][A-Za-z0-9_]*$ ]]; then
            log_warn "유효하지 않은 환경변수 키를 건너뜁니다: ${key}"
            continue
        fi
        val="${val#"${val%%[![:space:]]*}"}"
        val="${val%"${val##*[![:space:]]}"}"
        if [[ "${val}" =~ ^\"(.*)\"$ ]]; then
            val="${BASH_REMATCH[1]}"
        elif [[ "${val}" =~ ^\'(.*)\'$ ]]; then
            val="${BASH_REMATCH[1]}"
        fi
        if [ -z "${!key+x}" ] || [ -z "${!key}" ]; then
            export "${key}=${val}"
        fi
    done < "${CONFIG_FILE}"
else
    log_warn "${CONFIG_FILE} 파일이 없습니다. 컨테이너 환경변수로 실행합니다."
fi

export DATA_DIR="${DATA_DIR:-${BASE_DATA_DIR}}"
mkdir -p "${DATA_DIR}/cache" "${DATA_DIR}/public" "${DATA_DIR}/logs" "${DATA_DIR}/history" "${DATA_DIR}/uploads"

log_info "애플리케이션 시작: $*"
exec "$@"
