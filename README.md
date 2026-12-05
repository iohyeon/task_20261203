# 멤버 및 그룹 조회 서비스

> 인수인계용 README 템플릿입니다. 구현 세션에서 깨끗한 복제본으로 이 순서를 검증한 뒤 이 문장을 제거합니다.

멤버 서비스는 자기 저장소에서 멤버를 읽고 그룹 서비스의 내부 HTTP 응답을 조합합니다. 두 서비스는 별도 JVM이며 각자 독립 PostgreSQL과 데이터 볼륨을 사용합니다.

## 실행

Docker Engine과 Docker Compose가 실행 중이어야 합니다. 최초 실행에는 이미지와 빌드 의존성을 내려받을 네트워크 접속이 필요합니다. 호스트 JDK나 별도 DB 계정은 필요하지 않습니다.

```bash
docker compose up --build --wait
```

두 DB가 준비되면 각 앱이 마이그레이션과 데모 시드를 적용합니다. 멤버는 호스트의 `127.0.0.1:8080`에만 게시됩니다. 그룹과 두 DB는 호스트 포트를 게시하지 않습니다. 기본 포트를 다른 작업이 쓰고 있다면 `MEMBER_PORT=18080 docker compose up --build --wait`로 변경할 수 있습니다. 서비스 사이의 주소는 바뀌지 않습니다.

## 결과 확인

테스트 멤버는 `m001` 및 `m002`(Alex, Design), `m003`(Jamie, Review), `m004`(Morgan, Design), `m005`(Riley, Sandbox)입니다. 모두 가상 데이터이며 로그인 없이 ID를 사용합니다.

```bash
curl --fail 'http://127.0.0.1:8080/api/members?page=0&size=2&sort=asc'
curl --fail 'http://127.0.0.1:8080/api/member?id=m001'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/groups/summary?memberIds=m001&memberIds=m003'
docker compose exec -T member-service curl --fail 'http://group-service:8080/api/group?memberId=m001'
python3 scripts/smoke.py
```

| API | 결과 |
|---|---|
| `GET /api/members` | 이름 정렬과 0부터 시작하는 페이지. 기본 크기 20, 최대 50. 같은 이름은 ID로 순서를 정합니다. |
| `GET /api/member` | 멤버 기본 정보와 그룹 상세를 조합합니다. 멤버의 등록 시각과 그룹 가입 시각은 다를 수 있습니다. |
| `GET /api/groups/summary` | 내부 API. 전체 그룹 인원과 요청한 ID의 소속만 반환합니다. |
| `GET /api/group` | 내부 API. 그룹과 해당 멤버의 역할 및 소속 시점을 반환합니다. |

외부 명세는 `http://127.0.0.1:8080/openapi.json`입니다. 그룹 명세는 Compose 내부의 `http://group-service:8080/openapi.json`입니다. 시각은 UTC의 `yyyy-MM-dd HH:mm`로 응답합니다. 미소속은 공개 멤버 API에서 502입니다.

## 장애 및 개발 검증

```bash
docker compose stop group-service
python3 scripts/smoke.py --group-down
docker compose up --wait group-service
python3 scripts/smoke.py
```

그룹이 중지되면 그룹이 필요한 요청은 503으로 실패하지만 빈 페이지는 200, 없는 멤버는 404를 유지합니다. 그룹 DB만 중지하는 경우와 재시작 후 복구는 [검증 문서](docs/VERIFICATION.md)의 절차로 확인합니다. `docker compose down`은 컨테이너를 내리고 DB 볼륨은 보존합니다.

호스트에서 코드 및 통합 테스트만 실행할 때는 JDK 25와 Docker가 필요합니다. `./gradlew clean build --no-daemon`으로 전체를 확인합니다. 통합 테스트도 실행 환경과 같은 PostgreSQL 이미지 태그를 사용합니다. [API 예시](requests.http), [설계](docs/DESIGN.md), [ERD](docs/ERD.md), [부하 검증](docs/LOAD_TEST.md)에는 확인과 재현에 필요한 근거를 담습니다.

## AI 사용과 기록

실제로 사용한 하네스, 자동 기록 설정과 검토된 원본 위치는 [AI 사용 기록](AI_USAGE.md)에 안내합니다. 제출 전 원본과 제출 사본을 대조합니다.
