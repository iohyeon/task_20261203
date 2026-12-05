# 멤버 및 그룹 조회 서비스

멤버 서비스는 자기 PostgreSQL에서 멤버를 읽고, 그룹 서비스의 내부 HTTP 응답을 받아 그룹명과 권한을 조합합니다. 두 서비스는 별도 JVM과 컨테이너로 실행되며 각자 독립된 PostgreSQL 인스턴스와 데이터 볼륨을 사용합니다. 서비스 사이에는 소스, 클래스, 저장소 공유가 없고 HTTP만 있습니다.

| 구성 요소 | 역할 | 외부 노출 |
|---|---|---|
| `member-service` | 공개 API `GET /api/members`, `GET /api/member`. 멤버 DB를 읽고 그룹 서비스를 호출합니다. | `127.0.0.1:8080` |
| `group-service` | 내부 API `GET /api/groups/summary`, `GET /api/group`. 그룹 DB만 읽습니다. | 없음 (Compose 내부 `group-service:8080`) |
| `member-db`, `group-db` | `postgres:17.12-bookworm` 두 인스턴스. UTF-8, `C` 정렬. | 없음 |

## 요구 사항

- Docker Engine과 Docker Compose v2가 실행 중이어야 합니다. 최초 실행에는 이미지와 빌드 의존성을 내려받을 네트워크 접속이 필요합니다.
- 컨테이너 안에서 Gradle Wrapper로 빌드하므로 호스트에 JDK나 DB를 설치할 필요가 없습니다.
- 호스트에서 테스트까지 실행하려면 Docker가 필요하고, JDK는 Gradle 도구 체인이 Temurin 25를 내려받습니다. 검증한 환경은 [검증 기록](docs/VERIFICATION.md)에 있습니다.

버전은 JDK 25, Kotlin 2.3.21, Spring Boot 4.1.3, Gradle Wrapper 9.3.0, PostgreSQL 17.12로 고정했습니다.

## 실행

```bash
docker compose up --build --wait
```

두 DB가 준비되면 각 앱이 자기 Flyway 마이그레이션(`db/migration/V1__*.sql`)과 데모 시드(`db/demo/R__*.sql`)를 적용하고 readiness가 올라옵니다. 각 앱은 기동 직후 존재하지 않는 ID로 자기 API를 한 번 호출해 첫 요청 지연을 줄입니다. 멤버의 워밍업은 그룹을 호출하지 않습니다. 기본 포트 8080을 다른 작업이 쓰고 있다면 멤버 포트만 바꿉니다.

```bash
MEMBER_PORT=18080 docker compose up --build --wait
```

종료는 `docker compose down`이며 DB 볼륨은 보존됩니다. 데이터까지 지우려면 `docker compose down -v`입니다.

## 결과 확인

데모 멤버는 모두 가상 데이터이며 인증이 없으므로 로그인 대신 멤버 ID로 확인합니다.

| 멤버 ID | 이름 | 그룹 | 과금 | 권한 |
|---|---|---|---|---|
| `m001` | Alex | Design (`g001`) | Premium | Editor |
| `m002` | Alex | Design (`g001`) | Premium | Viewer |
| `m003` | Jamie | Review (`g002`) | Advanced | Admin |
| `m004` | Morgan | Design (`g001`) | Premium | Viewer |
| `m005` | Riley | Sandbox (`g003`) | Free | Editor |

```bash
curl --fail 'http://127.0.0.1:8080/api/members?page=0&size=2&sort=asc'
curl --fail 'http://127.0.0.1:8080/api/member?id=m001'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/groups/summary?memberIds=m001&memberIds=m003'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/group?memberId=m001'
python3 scripts/smoke.py
```

`scripts/smoke.py`는 네 API의 정상 응답과 400, 404 계약을 한 번에 확인합니다. 포트를 바꿨다면 `python3 scripts/smoke.py --member http://127.0.0.1:18080`처럼 전달합니다. 요청 예시 모음은 [requests.http](requests.http)에 있습니다.

| API | 동작 |
|---|---|
| `GET /api/members?page=0&size=20&sort=asc` | 이름 정렬과 0부터 시작하는 페이지. `size`는 1에서 50, `sort`는 `asc` 또는 `desc`만 받습니다. 같은 이름은 ID로 순서를 정합니다. DB에서 한 페이지를 정한 뒤 그 ID들만 그룹 서비스에 한 번 보냅니다. |
| `GET /api/member?id=m001` | 멤버 기본 정보와 그룹 상세를 조합합니다. `registeredDate`는 멤버 등록 시각, `group.registeredDate`는 그룹 가입 시각이며 서로 다른 사건입니다. |
| `GET /api/groups/summary?memberIds=m001&memberIds=m003` | 내부 API. `totalMemberCount`는 그룹 전체 인원이고 `members`에는 요청한 ID의 소속만 담습니다. |
| `GET /api/group?memberId=m001` | 내부 API. 그룹과 해당 멤버의 권한, 그룹 가입 시각을 반환합니다. |

시각은 모두 UTC `yyyy-MM-dd HH:mm`입니다. 오류는 `application/problem+json`이며 `code` 필드로 구분합니다.

| 상황 | 응답 |
|---|---|
| 문서화되지 않은 쿼리 이름, 중복 값, 범위 밖 값, 잘못된 ID 형식 | 400 `INVALID_REQUEST` |
| 멤버 DB에 없는 멤버 | 404 `MEMBER_NOT_FOUND` (그룹을 호출하지 않습니다) |
| 멤버는 있는데 그룹 소속이 없음 | 502 `GROUP_DATA_INCONSISTENT` |
| 그룹 응답이 계약과 다름 (예상 밖 상태, 깨진 JSON, 모르는 권한값) | 502 `GROUP_BAD_RESPONSE` |
| 그룹 서비스 연결 불가, 그룹 DB 장애 | 503 `GROUP_UNAVAILABLE` |
| 그룹 응답 시간 초과 (연결 250ms, 응답 800ms) | 504 `GROUP_TIMEOUT` |
| 자체 DB 연결 불가 | 503 `DATA_STORE_UNAVAILABLE` |

공개 명세는 `http://127.0.0.1:8080/openapi.json`, 내부 명세는 Compose 안의 `http://group-service:8080/openapi.json`입니다.

## 장애 확인

```bash
docker compose stop group-service
python3 scripts/smoke.py --group-down
docker compose up --wait group-service
python3 scripts/smoke.py
```

그룹 서비스가 내려가면 그룹이 필요한 요청은 503 `GROUP_UNAVAILABLE`로 실패하지만 없는 멤버의 404와 빈 페이지의 200은 그대로 유지됩니다. 컨테이너를 멈춘 직후 네트워크가 정리되는 짧은 순간에는 연결 시간 초과인 504 `GROUP_TIMEOUT`이 먼저 나올 수 있고, `scripts/smoke.py --group-down`은 두 코드를 모두 장애 응답으로 받습니다. 멤버 readiness는 그룹과 연쇄되지 않습니다. 그룹 DB만 중지하는 경우, 재시작 뒤 볼륨 보존, 실제 실행 결과는 [검증 기록](docs/VERIFICATION.md)에 있습니다.

## 개발과 테스트

```bash
./gradlew clean build --no-daemon
```

통합 테스트는 실행과 같은 `postgres:17.12-bookworm` 이미지의 Testcontainers를 사용하므로 Docker가 필요합니다. H2 같은 대체 DB는 두지 않았습니다. 테스트는 실제 Flyway 스키마의 제약과 인덱스, 이름 정렬과 페이지 경계, 그룹 전체 인원과 요청 소속의 구분, 그룹 호출 1회와 순서 복원, 연결 거부와 헤더 및 본문 지연, 계약 밖 응답을 다룹니다.

| 설정 | 기본값 | 의미 |
|---|---|---|
| `MEMBER_PORT` | `8080` | 호스트 루프백에 게시하는 멤버 포트 |
| `GROUP_BASE_URL` | `http://group-service:8080` | 멤버가 호출하는 그룹 서비스 주소 |
| `SPRING_DATASOURCE_URL` 등 | compose.yaml 참조 | 각 서비스의 자기 DB 접속. 값은 로컬 데모용 가상 값입니다. |
| `SPRING_FLYWAY_LOCATIONS` | `classpath:db/migration,classpath:db/demo` (Compose) | 데모 시드는 Compose에서만 추가합니다. |

설계와 결정은 [설계 문서](docs/DESIGN.md), 데이터 구조는 [ERD](docs/ERD.md), 실행 계획과 장애 재현은 [검증 기록](docs/VERIFICATION.md), 부하 측정은 [부하 검증](docs/LOAD_TEST.md)에 있습니다. 커서와 사전 집계를 도입할 조건은 [성능 개선 계획](docs/PERFORMANCE_ROADMAP.md)에 정리했습니다.

## AI 사용과 기록

- Codex는 [설계와 구현본 재현](ai-logs/design-and-verification.jsonl), [별도 코드·증거 검토](ai-logs/independent-review.jsonl)에 사용했습니다. 내장 기록 기능이 도구 호출과 결과를 JSONL로 자동 저장합니다. 설계 재현 세션에는 GitHub에서 복제한 구현본의 빌드와 Compose 장애·복구 결과도 들어 있습니다.
- Claude Code는 구현에 사용했습니다. 도구가 세션을 JSONL로 자동 저장하고, [훅 설정](.claude/settings.json)의 `Stop`과 `SessionEnd`는 프로젝트 안에서 연 세션의 원본을 로컬에 복제합니다. 프로젝트 밖에서 진행한 이 세션은 [보관 스크립트](scripts/ai_logs.py)의 `snapshot`으로 복제했습니다. [구현 세션](ai-logs/claude-code-impl-99d694f2.jsonl)과 [별도 도구 출력](ai-logs/claude-code-impl-99d694f2-sidecar/tool-results)을 포함합니다.

자동 저장 원본은 로컬에 별도로 보관했습니다. 민감한 식별 정보와 과제와 무관하게 자동 첨부된 개인·업무 문맥은 `***`로 가렸습니다. 세션을 가져올 때 완료되지 않은 파일 끝을 빼고 전체 이벤트를 복제했고, 마스킹 외에 이벤트를 고르거나 순서를 바꾸지 않았습니다. [AI 사용 기록](AI_USAGE.md)에 제 판단과 에이전트가 수행한 일을 구분했습니다.
