# 전남청년 문화복지맵 데이터 서버 (`jeonnam-culturemap-server`)

전남 22개 시·군청 공지 엑셀(.xlsx/.xls/.csv)을 관리자 웹 대시보드(`:18091`, 내부 LAN 전용)에서 업로드·중복 병합·지오코딩·편집하고, 공개 HTTP 서버(`:18090`, NPM HTTPS 연결 대상)를 통해 안드로이드 앱용 정적 번들(`manifest.json` + `stores.json.gz`)을 원자적으로 서빙하는 라즈베리파이 단일 Docker 컨테이너 서버입니다.

---

## 디렉토리 구조

```text
data-pipeline/
├── Dockerfile                              # 2스테이지(builder pytest + production python:3.12-slim)
├── docker-entrypoint.sh                    # 호스트 .env 안전 로드 및 비루트 기동
├── jeonnam-culturemap-server.env.example   # 환경변수 템플릿
├── requirements.txt                        # requests, openpyxl, xlrd
├── requirements-dev.txt                    # pytest, pytest-cov
├── pipeline/
│   ├── categories.py                       # 8개 대표 업종 카테고리, 전남 22개 시·군, 카드사 구분
│   ├── normalizer.py                       # 전라남도 주소 정규화, 사업자번호 정규화, 안정 해시 ID
│   ├── excel_importer.py                   # .xlsx/.xls/.csv 자동 헤더 탐지 및 컬럼 매핑 파서
│   ├── merger.py                           # Dry-Run 미리보기, 카드사 중복 병합, 선택 범위 동기화
│   ├── geocoder.py                         # 카카오 로컬 API 다단계 폴백 지오코더 & SQLite 캐시
│   ├── store_db.py                         # SQLite WAL 마스터 DB, CRUD, 정책설정, CSV/Excel 내보내기
│   ├── builder.py                          # stores.json.gz -> manifest.json 원자적 번들 빌더
│   ├── admin_auth.py                       # PBKDF2-SHA256, 세션 쿠키, CSRF, 브루트포스 잠금
│   ├── admin_routes.py                     # 관리자 API 도메인별 라우트 핸들러 믹스인 및 로그 스트리밍
│   ├── admin_server.py                     # 내부 LAN 관리자 HTTP 서버 (:18091)
│   ├── server.py                           # 공개 정적 번들 HTTP 서버 (:18090) 및 메인 엔트리포인트
│   ├── logging_config.py                   # KST 자정 일자·용량 하이브리드 로테이션 로거
│   ├── notifier.py                         # notify-server REST API 클라이언트
│   └── admin_ui/                           # 5개 탭 다크/라이트 관리자 웹 대시보드
├── scripts/
│   └── generate_seed.py                    # 안드로이드 내장용 seed_stores.json 생성 CLI
└── tests/                                  # pytest 단위·통합 테스트
```

---

## 라즈베리파이 배포 가이드 (`jeonnam-edumap`과 포트 비충돌)

기존 `jeonnam-edumap-server`(`:18080` / `:18081`)와 같은 라즈베리파이에서 충돌 없이 공존하도록 **`:18090` / `:18091`** 포트를 사용합니다.

### 1. 호스트 영속 디렉토리 생성 (비루트 1000:1000)

```bash
sudo mkdir -p /usr/local/docker/jeonnam-culturemap/cache \
              /usr/local/docker/jeonnam-culturemap/public \
              /usr/local/docker/jeonnam-culturemap/logs \
              /usr/local/docker/jeonnam-culturemap/history \
              /usr/local/docker/jeonnam-culturemap/uploads
sudo chown -R 1000:1000 /usr/local/docker/jeonnam-culturemap
```

### 2. 운영 `.env` 및 `docker-compose.yml` 배치

민감 설정과 운영 Compose 파일은 Private 서브모듈(`secrets/`, `DarkKaiser/jeonnam-culturemap-secrets`)로 관리되며, **Docker 이미지에는 포함되지 않고** 호스트 볼륨(`/data`)에서 런타임으로 로드됩니다.

1. `secrets/jeonnam-culturemap-server.운영.env`(템플릿: `jeonnam-culturemap-server.env.example`)에 아래 필수 값을 입력해 `secrets` 저장소에 보관하고, 라즈베리파이의 `/usr/local/docker/jeonnam-culturemap/jeonnam-culturemap-server.env`에 배치합니다.
   - `KAKAO_REST_API_KEY`: 카카오 로컬 API REST 키
   - `ADMIN_PASSWORD_HASH`: PBKDF2-SHA256 해시 (`data-pipeline/`에서 `python -m pipeline.admin_auth --hash-password` 또는 컨테이너 내 `docker exec -it jeonnam-culturemap-server python -m pipeline.admin_auth --hash-password` 실행)
   - `NOTIFY_API_URL`, `NOTIFY_APP_KEY`: `notify-server` 연동 시 입력 (`NOTIFY_API_URL`은 베이스 주소가 아닌 전체 엔드포인트 경로 `http(s)://<호스트>/api/v1/notifications` 형식으로 지정)
2. 권한 설정:
   ```bash
   sudo chown 1000:1000 /usr/local/docker/jeonnam-culturemap/jeonnam-culturemap-server.env
   sudo chmod 600 /usr/local/docker/jeonnam-culturemap/jeonnam-culturemap-server.env
   ```
3. `secrets/docker-compose.yml`을 라즈베리파이의 `/usr/local/docker/jeonnam-culturemap/docker-compose.yml`에 배치합니다.
   ```yaml
   services:
     jeonnam-culturemap-server:
       image: ghcr.io/darkkaiser/jeonnam-culturemap-server:latest
       container_name: jeonnam-culturemap-server
       restart: always
       stop_grace_period: 25s
       logging:
         driver: json-file
         options:
           max-size: "10m"
           max-file: "3"
       environment:
         - TZ=Asia/Seoul
       volumes:
         - /usr/local/docker/jeonnam-culturemap:/data
       ports:
         - "18090:18090"
         - "18091:18091"
       # 내부 notify-server 도메인 연결이 필요한 경우 호스트 IP 매핑 추가
       # extra_hosts:
       #   - "api.darkkaiser.com:<라즈베리파이_내부_IP>"
       labels:
         - "com.centurylinklabs.watchtower.enable=false"
   ```

### 3. Nginx Proxy Manager (NPM) 연결

- **`:18090` 포트만** 외부 HTTPS 도메인(예: `culturemap.darkkaiser.com`)에 연결하고, **`:18091` 관리자 웹은 내부 LAN 전용**으로 유지합니다.
- 확인:
  ```bash
  curl https://culturemap.darkkaiser.com/health
  curl https://culturemap.darkkaiser.com/manifest.json
  ```

### 4. `notify-server` 애플리케이션 등록

```json
{
  "id": "jeonnam-culturemap-server",
  "title": "전남청년 문화복지맵 서버",
  "description": "전남청년 문화복지카드 사용처 관리·배포 데이터 서버",
  "default_notifier_id": "my-telegram",
  "app_key": "<시크릿_앱_키>"
}
```

### 5. 안드로이드 내장 시드(`seed_stores.json`) 재생성

SQLite 마스터 DB(`culturemap.db`)의 최신 사용처로 안드로이드 앱 내장 시드를 갱신할 때는 `data-pipeline/` 디렉토리에서 모듈 형식으로 실행합니다.

```powershell
.\.venv\Scripts\python.exe -m scripts.generate_seed --db .\data\history\culturemap.db --output ..\app\src\main\assets\seed_stores.json
```
