# GitHub API 개인 사용량 설정 조회

저장소 조회에 요청자 개인의 GitHub API 사용량을 사용할지 설정한 값과 GitHub 계정 연동 여부를 조회합니다. [개인 사용량 사용 설정](user-github-preference-update.md)으로 저장한 회원 전역 설정이며, 모든 그룹에 동일하게 적용됩니다. 설정한 적이 없으면 `usePersonalGithubUsage`는 `false`를 반환합니다.

## 운영 그룹인 경우

(해당 없음)

## API 경로

```
GET /users/@me/preference
```

## 권한

USER

## 조건

(해당 없음)

## 부수 효과

(해당 없음)

SIGHT에 저장된 회원 설정과 연동 상태를 읽기 전용으로 조회합니다. GitHub API를 호출하지 않습니다.

## 쿼리스트링

(해당 없음)

## 요청 바디

(해당 없음)

## 성공 응답

```
200 OK
```

| 이름 | 타입 | 설명 |
| :-- | :--: | :-- |
| `usePersonalGithubUsage` | 불리언 | 요청자의 개인 GitHub API 사용량 사용 여부. 설정한 적이 없으면 `false` |
| `githubConnected` | 불리언 | SIGHT에 유효한 [GitHub 계정 연동](user-github-integration-connect.md)이 등록되어 있으면 `true`. 연동이 없거나 [해제](user-github-integration-disconnect.md)를 접수했으면 `false` |

활성 연동이 없는 회원의 개인 사용량 설정은 `false`로 반환합니다.

```json
{
  "usePersonalGithubUsage": false,
  "githubConnected": false
}
```

계정이 연동되어 있어도 개인 사용량 설정은 꺼져 있을 수 있습니다. 프런트엔드는 회원이 개인 사용량을 켤 때 `githubConnected`가 `false`이면 계정 연동을 안내합니다.

## 실패 응답

| 상황 | 응답 코드 |
| :-- | :--: |
| 인증되지 않음 | 401 |

## 테스트 케이스

1. 회원은 본인의 개인 GitHub 사용량 설정과 계정 연동 여부를 조회할 수 있다
   - 200 응답과 함께 `usePersonalGithubUsage`와 `githubConnected`를 불리언으로 반환한다
   - 다른 회원의 설정과 연동 상태는 반환하지 않는다
   - 개인 사용량을 끈 연동 회원은 `usePersonalGithubUsage: false`, `githubConnected: true`를 반환한다
   - 연동 해제를 접수한 회원은 GitHub 권한 회수가 진행 중에도 `githubConnected: false`를 반환한다
2. 설정한 적이 없으면 기본값을 반환한다
   - 설정과 연동이 모두 없으면 200 응답과 `usePersonalGithubUsage: false`, `githubConnected: false`를 반환한다
3. 변경한 설정을 조회할 수 있다
   - 설정 변경이 성공한 뒤 조회하면 마지막으로 저장된 값을 반환한다
4. 그룹과 관계없는 회원 전역 설정이다
   - 그룹 아이디를 받지 않으며 그룹장·그룹원 여부나 그룹의 중단·종료 상태와 관계없이 조회할 수 있다
5. 설정 조회에 GitHub 호출은 필요하지 않다
   - GitHub API 장애나 호출 한도 소진과 관계없이 SIGHT에 저장된 설정과 연동 상태를 반환한다
   - GitHub 토큰이나 실제 호출량·잔여량은 응답에 포함하지 않는다
6. 조회는 설정을 바꾸지 않는다
   - 설정이 없어도 새로 저장하지 않으며, 비활성화 후 7일 대기 기준과 경험치·알림·로그·그룹 상태를 바꾸지 않는다
7. 인증된 회원만 조회할 수 있다
   - 인증되지 않으면 401 에러를 반환한다
