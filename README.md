# 멤버 및 그룹 조회 서비스

멤버 서비스가 자기 PostgreSQL에서 멤버를 읽고, 내부 그룹 서비스의 HTTP 응답에서 그룹명과 권한을 받아 조합합니다. 두 서비스는 별도 컨테이너와 별도 DB를 쓰고 HTTP로만 통신합니다. 호스트에는 멤버 서비스 포트만 엽니다.

| 구성 요소 | 역할 | 외부 노출 |
|---|---|---|
| `member-service` | 공개 API `GET /api/members`, `GET /api/member`. 멤버 DB를 읽고 그룹 서비스를 호출합니다. | `127.0.0.1:${MEMBER_PORT}` (기본 8080) |
| `group-service` | 내부 API `GET /api/groups/summary`, `GET /api/group`. 그룹 DB만 읽습니다. | 없음. Compose 안에서 `group-service:8080` |
| `member-db`, `group-db` | `postgres:17.12-bookworm` 두 인스턴스, UTF-8과 `C` 정렬 | 없음 |

## 실행

### 준비 사항

| 용도 | 필요한 것 |
|---|---|
| 서비스 실행 | Docker Engine과 Docker Compose v2. 최초 실행에는 이미지와 빌드 의존성을 내려받을 네트워크가 필요합니다. 빌드는 컨테이너 안에서 하므로 호스트 JDK와 DB는 필요하지 않습니다. |
| 호스트에서 빌드와 테스트 | Gradle Wrapper를 실행할 Java 17 이상과 Docker. 컴파일과 테스트에 쓰는 JDK 25는 Gradle 도구 체인이 Temurin 25를 자동으로 내려받습니다. |
| 검증 스크립트 | Python 3 (`scripts/smoke.py`, `scripts/ai_logs.py`, `scripts/sanitize_test_report.py`). 표준 라이브러리만 사용합니다. |

고정한 버전은 JDK 25, Kotlin 2.3.21, Spring Boot 4.1.3, Gradle Wrapper 9.3.0, PostgreSQL 17.12입니다.

### 시작과 종료

```bash
docker compose up --build --wait
```

두 DB가 준비되면 각 앱이 자기 Flyway 마이그레이션과 데모 시드를 적용하고 readiness가 올라옵니다. 기동 직후 각 앱은 존재하지 않는 ID로 자기 API를 한 번 호출해 첫 요청 지연을 줄입니다. 멤버의 이 호출은 그룹 서비스로 가지 않습니다.

8080을 다른 프로그램이 쓰고 있다면 멤버 포트만 바꿉니다. 이 변수는 아래 모든 예시에서 그대로 씁니다.

```bash
export MEMBER_PORT=18080
docker compose up --build --wait
```

`docker compose down`은 컨테이너를 내리고 DB 볼륨을 남깁니다. 데모 데이터까지 지우려면 `docker compose down -v`입니다.

## 결과 확인

인증이 없으므로 데모 멤버 ID로 조회합니다. 모두 가상 데이터입니다.

| 멤버 ID | 이름 | 그룹 | 과금 | 권한 |
|---|---|---|---|---|
| `m001` | Alex | Design (`g001`) | Premium | Editor |
| `m002` | Alex | Design (`g001`) | Premium | Viewer |
| `m003` | Jamie | Review (`g002`) | Advanced | Admin |
| `m004` | Morgan | Design (`g001`) | Premium | Viewer |
| `m005` | Riley | Sandbox (`g003`) | Free | Editor |

```bash
MEMBER_PORT="${MEMBER_PORT:-8080}"
curl --fail "http://127.0.0.1:${MEMBER_PORT}/api/members?page=0&size=2&sort=asc"
curl --fail "http://127.0.0.1:${MEMBER_PORT}/api/member?id=m001"
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/groups/summary?memberIds=m001&memberIds=m003'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/group?memberId=m001'
python3 scripts/smoke.py --member "http://127.0.0.1:${MEMBER_PORT}"
```

`scripts/smoke.py`는 네 API의 정상 응답과 400, 404 계약을 한 번에 확인하고 "All four API contracts verified"로 끝납니다. 더 많은 요청 예시는 [requests.http](requests.http)에 있습니다. 포트를 바꿨다면 그 파일 첫 줄의 `@memberHost`도 같이 바꿉니다.

| API | 동작 |
|---|---|
| `GET /api/members` | `page`(0부터), `size`(1에서 50, 기본 20), `sort`(`asc` 또는 `desc`). 이름으로 정렬하고 같은 이름은 ID 순입니다. DB에서 한 페이지를 정한 뒤 그 ID들만 그룹 서비스에 한 번 보냅니다. |
| `GET /api/member` | `id` 하나. 멤버 기본 정보와 그룹 상세를 조합합니다. `registeredDate`는 멤버 등록 시각, `group.registeredDate`는 그룹 가입 시각이며 서로 다른 사건입니다. |
| `GET /api/groups/summary` | 내부 API. `memberIds`를 반복해 최대 50개. `totalMemberCount`는 그룹 전체 인원이고 `members`에는 요청한 ID의 소속만 담습니다. |
| `GET /api/group` | 내부 API. `memberId` 하나. 그룹, 권한, 그룹 가입 시각을 반환합니다. |

시각은 모두 UTC `yyyy-MM-dd HH:mm`입니다. 오류는 `application/problem+json`이고 `code`로 구분합니다. 전체 목록은 [설계 문서의 오류 모델](docs/DESIGN.md#오류-모델)에 있습니다.

### 명세 확인

공개 명세는 멤버 포트의 `/openapi.json`이고, 명세의 `servers`는 문서를 받은 주소 기준의 상대 경로라 포트를 바꿔도 그대로 맞습니다. 그룹 명세는 Compose 안에서만 받습니다.

```bash
curl --fail "http://127.0.0.1:${MEMBER_PORT}/openapi.json"
docker compose exec -T member-service curl --fail 'http://group-service:8080/openapi.json'
```

통합 테스트가 실제 응답을 이 두 문서의 응답 스키마와 대조합니다.

### 장애 확인

```bash
docker compose stop group-service
python3 scripts/smoke.py --group-down --member "http://127.0.0.1:${MEMBER_PORT}"
docker compose up --wait group-service
python3 scripts/smoke.py --member "http://127.0.0.1:${MEMBER_PORT}"
```

그룹 서비스가 내려가면 그룹이 필요한 요청은 503 `GROUP_UNAVAILABLE`로 실패합니다. 컨테이너를 멈춘 직후 네트워크가 정리되는 짧은 순간에는 연결 시간 초과인 504 `GROUP_TIMEOUT`이 먼저 나올 수 있고, 스크립트는 두 코드를 모두 장애 응답으로 받습니다. 없는 멤버의 404와 빈 페이지의 200은 유지되고 멤버 readiness는 그룹과 연쇄되지 않습니다. 그룹 DB만 멈춘 경우와 같은 볼륨으로 재기동한 결과는 [검증 기록](docs/VERIFICATION.md)에 있습니다.

### 빌드와 테스트

```bash
./gradlew clean build --no-daemon
```

통합 테스트는 실행과 같은 `postgres:17.12-bookworm` 이미지의 Testcontainers를 쓰므로 Docker가 필요합니다. H2 같은 대체 DB는 없습니다. 테스트는 Flyway 스키마의 제약과 인덱스, 이름 정렬과 페이지 경계, 그룹 전체 인원과 요청 소속의 구분, 그룹 호출 1회와 순서 복원, 연결 거부와 지연과 끊긴 본문, 계약 밖 응답(상태, Content-Type, 날짜, 본문 크기), OpenAPI 응답 스키마 대조를 다룹니다.

| 설정 | 기본값 | 의미 |
|---|---|---|
| `MEMBER_PORT` | `8080` | 호스트 루프백에 게시하는 멤버 포트 |
| `GROUP_BASE_URL` | `http://group-service:8080` | 멤버가 호출하는 그룹 서비스 주소 |
| `SPRING_DATASOURCE_URL` 등 | compose.yaml 참조 | 각 서비스의 자기 DB 접속. 로컬 데모용 가상 값입니다. |
| `SPRING_FLYWAY_LOCATIONS` | `classpath:db/migration,classpath:db/demo` (Compose) | 데모 시드는 Compose에서만 추가합니다. |

## 핵심 설계 결정

- 멤버 DB에서 이름과 ID로 한 페이지를 정한 뒤 그 ID만 그룹 서비스에 한 번 보내고, 멤버 페이지 순서로 조합합니다. 그룹 응답을 기다리는 동안 멤버 DB 연결을 잡지 않습니다.
- 멤버는 있는데 그룹 소속이 없으면 502 `GROUP_DATA_INCONSISTENT`로 끝냅니다. 목록도 일부만 돌려주지 않습니다. `totalMemberCount`는 요청 크기와 무관한 그룹 전체 인원입니다.
- 그룹 응답은 상태, Content-Type, JSON 구조, 열거값, 날짜, 본문 크기까지 계약에 맞을 때만 받아들이고 그 외는 502, 연결 불가는 503, 시간 초과는 504입니다. 재시도와 캐시는 없습니다.
- 두 PostgreSQL 인스턴스와 Compose 한 명령 기동, 서비스별 Flyway, 실행과 같은 이미지의 통합 테스트를 택했습니다. 조회 모델만 구현했고 쓰기 책임이 생길 때의 자리는 설계 문서에 적었습니다.

결정의 이유와 대안의 비용, 하지 않은 것은 [설계 문서](docs/DESIGN.md), 데이터 구조는 [ERD](docs/ERD.md)에 있습니다. 성능은 10,005명 데이터에서 실행 계획과 k6 부하를 측정했고 이 규모에서는 커서와 사전 집계를 보류했습니다. 측정값과 판단은 [부하 검증](docs/LOAD_TEST.md), 다시 검토할 조건은 [성능 개선 조건](docs/PERFORMANCE_ROADMAP.md)에 있습니다.

## AI 사용과 기록

설계 세션과 독립 검토는 Codex, 구현과 결함 수정은 Claude Code를 사용했습니다. 두 도구 모두 세션을 JSONL로 자동 저장하고, Claude Code용 [훅 설정](.claude/settings.json)은 프로젝트 안에서 연 세션의 원본을 로컬에 복제합니다. 원본은 저장소 밖에 보존하고, 지원자가 확정한 민감 문자열만 `***`로 가린 사본을 [ai-logs/](ai-logs/)에 둡니다. 가린 것은 개인 식별 정보, 개인 작업 폴더 이름, 과제와 무관하게 자동 첨부된 개인 메모의 회사 이름이며, 실패와 방향 전환과 도구 결과는 그대로 있습니다.

README의 실행 명령과 API 설명은 Claude Code의 개인 검증 스킬 `verify-doc`으로 현재 코드, 테스트 결과, 실행 기록에 대조했습니다. 그 검토가 찾은 것과 그 뒤 수정한 범위, 사람과 AI가 맡은 일은 [AI 사용 기록](AI_USAGE.md)에 있습니다.
