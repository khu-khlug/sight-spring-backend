# Sight Spring Backend

쿠러그 사이트의 코틀린 / 스프링 기반 백엔드 레포지토리입니다.

## 요구사항

- Java 17
- Docker

## 기술 스택

- Kotlin 1.9.25
- Spring Boot 3.3.5
- Gradle (Kotlin DSL)
- JUnit 5, Spring Boot Test, Testcontainers
- ktlint

## 설치 방법

```bash
git clone https://github.com/khu-khlug/sight-spring-backend.git
cd sight-spring-backend
./gradlew build
```

## 실행 방법

```bash
# 로컬 실행 시
./gradlew bootRun

# 도커 활용 시
docker compose up
```

애플리케이션은 `http://localhost:8080`에서 실행됩니다.

## 빌드 방법

```bash
# JAR 빌드 (`build/libs/` 하위에 생성됩니다.)
./gradlew build

# 도커 이미지 빌드
docker build -f Dockerfile.Build -t sight-spring-backend .
```

## 테스트 실행 방법

```bash
# 전체 테스트 실행
./gradlew test

# 특정 테스트 클래스 실행
./gradlew test --tests "com.sight.controllers.http.PingControllerTest"

# 이름 패턴으로 테스트 실행
./gradlew test --tests "*ping*"
```

## Lint 실행 방법

```bash
# Lint 검사
./gradlew ktlintCheck

# Lint 자동 수정
./gradlew ktlintFormat

# 테스트와 lint를 포함한 전체 검사
./gradlew check
```

## Task 기반 작업 진행

Task 문서와 관련 정책 및 lint 도구는 [`sight-workspace`](https://github.com/khu-khlug/sight-workspace)에서 통합 관리합니다. Task 문서를 기반으로 이 저장소의 작업을 진행하려면 `sight-workspace`를 먼저 clone하고 그 아래에 이 저장소를 clone한 뒤, 워크스페이스의 `tasks/open/`에 Task를 설정해 주세요. 작성과 검증에는 워크스페이스의 `tasks/STANDARD.md`와 Task lint를 따릅니다.

## 애플리케이션 설정

- 기본 프로파일은 `local`이며, 운영 프로파일은 `prod`입니다.
- 로컬 프로파일에서는 `com.sight` 패키지의 DEBUG 로그를 출력합니다.
- Actuator는 `health`, `info`, `metrics` 엔드포인트를 노출합니다.

## 프로젝트 구조

### 디렉토리 구조 규칙
`com.sight` 하위에는 다음 6개 디렉토리만 유지합니다:

- **config**: 애플리케이션 설정과 관련된 내용 (로직 포함 금지)
- **controllers**: 외부에서 들어오는 모든 요청(HTTP, 디스코드 이벤트 등)을 최초로 받는 곳
- **core**: 횡단 관심사와 관련된 모든 코드 (데이터베이스 연결, 인증/인가, 디스코드 클라이언트 등)
- **domain**: 도메인 모델과 도메인 서비스 (순수 함수, side-effect 없음)
- **repository**: 데이터 접근을 위한 리포지토리 인터페이스
- **service**: side-effect가 발생할 수 있는 로직 및 애플리케이션 처리 흐름 제어

### 의존성 방향
- 일반적인 로직 처리 흐름: `controllers` → `service` → `domain`
- 역방향 의존성은 금지
- `config`, `core`는 다른 계층에서 접근 가능하지만 역방향은 불가

```mermaid
graph TD
    Controllers[controllers] --> Service[service]
    Service --> Domain[domain]
    
    Controllers --> Config[config]
    Controllers --> Core[core]
    Controllers --> Repository[repository]
    
    Service --> Config
    Service --> Core
    Service --> Repository
    
    Domain --> Config
    Domain --> Core
    Domain --> Repository

    Repository --> Domain
    
    style Controllers fill:#e1f5fe
    style Service fill:#f3e5f5
    style Domain fill:#e8f5e8
    style Config fill:#fff3e0
    style Core fill:#fce4ec
    style Repository fill:#f1f8e9
```

## 기능 활성화 여부 설정

### GitHub 저장소 조회와 계정 연동

공용 저장소 조회에는 `GITHUB_API_TOKEN`을 설정합니다. 개인 사용량을 제공하려면 GitHub의 **Settings → Developer settings → OAuth Apps**에서 OAuth App을 등록하고, 백엔드의 `/users/@me/github-integration/callback` 주소를 **Authorization callback URL**로 입력합니다. 발급된 Client ID와 Client secret을 `GITHUB_OAUTH_CLIENT_ID`, `GITHUB_OAUTH_CLIENT_SECRET`에 설정합니다. `.env.example`의 `GITHUB_OAUTH_*` 설정을 컨테이너 실행 환경에 전달합니다. `APP_URL`은 콜백 결과를 받을 프런트엔드 주소입니다.

운영 데이터베이스에는 배포 전에 [GitHub 저장소 API 테이블 스크립트](.mysql/github-repository-api.sql)와 [GitHub 계정 연동 테이블 스크립트](.mysql/github-account-integration.sql)를 적용합니다.

### 디스코드 관련 기능

디스코드 관련 기능을 위해서는 디스코드 개발자 포탈에서 토큰을 발급 받아 넣어두어야 합니다. 하지만 모두가 디스코드 기능을 개발하는 게 아니기 때문에 디스코드 관련 기능을 끌 수 있게 합니다.

```sh
# `docker-compose.yaml` 혹은 `.env` 파일에서 아래 환경변수를 세팅합니다.
DISCORD_ENABLED=false
```

개발 환경에서는 기본적으로 꺼져있으며, 디스코드 관련 기능을 개발할 때는 해당 환경 변수의 값을 `true`로 설정해주세요.
