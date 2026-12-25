# GitHub 계정 연동

GitHub OAuth App에 대한 회원의 승인을 받아 SIGHT 회원 계정과 GitHub 계정을 연결합니다. 연동 상태는 [개인 사용량 설정 조회](user-github-preference-get.md)에서 확인합니다.

## API 경로

SIGHT의 Discord 연동과 동일하게 인증 주소를 발급하는 요청과 외부 승인 결과를 처리하는 콜백을 사용합니다.

| 메서드와 경로 | 호출 주체 | 응답 |
| :-- | :-- | :-- |
| `POST /users/@me/github-integration/issue-url` | SIGHT 프런트엔드 | `200 OK`, GitHub 승인 주소 `url` |
| `GET /users/@me/github-integration/callback` | GitHub 승인 화면에서 돌아오는 회원의 브라우저 | `302 Found`, SIGHT 개인 설정 화면 |

## 권한

USER

## 조건

### 승인 주소 발급 및 연동 완료

- 요청자에게 활성 연동이나 GitHub 권한 회수 중인 연동이 없어야 함

### 콜백

- 콜백의 SIGHT 인증 회원이 승인 주소를 발급받은 회원과 일치해야 함
- 콜백의 `state`는 발급된 값이어야 하며 유효기간 안에 있고 사용되거나 폐기되지 않았어야 함
- 연결할 GitHub 계정이 다른 SIGHT 회원과 연동되어 있거나 GitHub 권한 회수 중이면 안 됨

## 요청과 처리 흐름

1. 프런트엔드에서 미연동 회원이 **개인 GitHub 사용량 사용**을 켜면 계정 연동 여부를 묻습니다. 회원이 **GitHub 연결하고 켜기**를 선택하면 승인 주소를 발급받아 브라우저를 이동시킵니다. 이미 연동된 회원의 설정 변경은 [개인 사용량 사용 설정](user-github-preference-update.md)으로 처리합니다.
2. 백엔드는 인증된 회원에 연결된 일회용 `state`와 PKCE 검증값을 짧은 유효기간과 함께 저장합니다. GitHub 승인 주소에 `state`, `S256` PKCE 챌린지, GitHub OAuth App에 등록한 백엔드 콜백 주소와 `repo offline_access` 범위를 포함합니다. `repo`는 비공개 저장소 조회에, `offline_access`는 만료되는 접근 토큰과 갱신 토큰 발급에 필요합니다. 시작 요청에는 바디가 없습니다.
3. GitHub는 콜백 쿼리로 `state`와 승인 코드 `code`를 전달합니다. 승인을 거부하면 `error`를 전달합니다. 백엔드는 `state`의 회원·만료·사용 여부를 확인하고 한 번만 소비합니다. 해제 처리에서 폐기된 연동 시도도 거부합니다.
4. 승인된 경우 백엔드는 `code`를 GitHub 사용자 토큰으로 교환합니다. 회원은 승인 화면에서 요청 범위를 줄일 수 있으므로, 교환 응답의 `scope`에 `repo`가 없으면 연결하지 않고 실패로 처리합니다. 이어서 해당 토큰으로 `GET /user`를 호출해 GitHub의 숫자 사용자 ID를 확인합니다. SIGHT 회원 ID, GitHub 사용자 ID, 접근 토큰·갱신 토큰과 만료 정보를 저장합니다. 토큰은 서버에 암호화해 보관합니다.
5. 백엔드는 성공·취소·실패 결과를 고정된 SIGHT 개인 설정 화면으로 전달합니다. 화면에서 [설정 조회](user-github-preference-get.md)로 `githubConnected`를 확인합니다. 회원이 **GitHub 연결하고 켜기**를 선택한 경우, 연동 성공 뒤 기존 PATCH를 호출해 개인 사용량을 켭니다. 취소·실패 시 사용 설정과 7일 대기 기준을 유지합니다.

GitHub 승인 완료는 계정 연결을 확정합니다. 개인 사용량으로 브랜치 목록·커밋 목록·파일 트리를 조회할 때는 같은 공통 fetcher의 스케줄러를 거쳐 회원의 GitHub 토큰으로 전송합니다. `repo` 범위의 토큰으로 회원이 접근할 수 있는 비공개 저장소를 저장소별 설치나 등록 없이 조회합니다. OAuth 앱 접근 제한을 켠 단체의 비공개 저장소는 단체가 해당 GitHub OAuth App을 승인해야 조회할 수 있습니다. [저장소 API 공통 사항](../repo/global.md#공통-github-fetcher와-스케줄러) · [OAuth App 승인 흐름](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/authorizing-oauth-apps) · [OAuth 범위](https://docs.github.com/en/apps/oauth-apps/building-oauth-apps/scopes-for-oauth-apps) · [단체의 OAuth 앱 접근 제한](https://docs.github.com/en/organizations/managing-oauth-access-to-your-organizations-data/about-oauth-app-access-restrictions)

## 실패 응답

| 상황 | 처리 |
| :-- | :-- |
| 인증되지 않은 요청 | `401 Unauthorized` |
| 활성 연동 또는 권한 회수 중인 연동에서 새 승인 주소 요청 | `409 Conflict` |
| 유효하지 않거나 만료·사용된 `state`, 또는 콜백 회원 불일치 | `400 Bad Request` |
| 회원이 GitHub에서 승인을 취소함 | 설정 화면으로 `302` 이동 후 취소 안내 |
| GitHub 토큰 교환·사용자 조회 실패, 승인된 범위에 `repo` 없음, 또는 이미 연결된 GitHub 계정 | 설정 화면으로 `302` 이동 후 실패 안내 |

## 테스트 케이스

1. 미연동 회원은 승인 주소를 받아 GitHub 계정을 연동할 수 있고, 설정 조회에서 `githubConnected: true`를 확인할 수 있다.
2. 승인을 취소하면 연결 상태와 개인 사용량 설정을 유지한다.
3. 다른 회원·만료·재사용·폐기된 `state`의 콜백은 연결을 만들 수 없다.
4. 다른 SIGHT 회원의 GitHub 계정 또는 권한 회수 중인 계정으로 중복 연동할 수 없다.
5. 콜백 응답과 프런트엔드에 전달되는 데이터에는 GitHub 토큰이 포함되지 않는다.
6. 회원이 `repo` 범위를 제외하고 승인하면 연결을 만들지 않고 실패 안내로 이동한다.
