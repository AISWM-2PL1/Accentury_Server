# GitHub 설정

배포 워크플로가 쓰는 GitHub environment, deployment branch policy, 승인 게이트, environment 변수, Actions SHA 고정과 Dependabot을 다룬다.

관련 코드:
- [.github/workflows/deploy.yml](../../.github/workflows/deploy.yml) (Image Deploy)
- [.github/workflows/e2e-smoke.yml](../../.github/workflows/e2e-smoke.yml)
- [.github/workflows/branch-name.yml](../../.github/workflows/branch-name.yml)
- [.github/dependabot.yml](../../.github/dependabot.yml)
- [infra/modules/deploy](../../infra/modules/deploy) (OIDC 배포 역할과 신뢰 정책)
- `infra/envs/*/variables.tf`의 `github_server_repository`, `github_app_repository`
- Accentury_App 레포의 `.github/workflows/web-deploy.yml` (웹 배포)

## environment와 배포 역할 (KAN-127)

배포 워크플로(이 레포의 `deploy.yml`, `e2e-smoke.yml`과 Accentury_App 레포의 `web-deploy.yml`)는 GitHub environment를 지정해 실행되고, 그 environment의 변수에서 대상을 읽는다. 역할의 신뢰 정책이 `repo:AISWM-2PL1/<레포>:environment:<이름>`으로 묶여 있어 environment 이름은 Terraform 쪽 값과 같아야 한다. 환경 역할은 레포마다 하나다 (KAN-306, 2026-11-04). `accentury-{env}-github-deploy`는 Accentury_Server만 맡고 정책은 `image-deploy`(IMAGE_TAG, AI 호스트 Run Command, ECS 리비전과 서비스 갱신, 관리자 토큰 읽기, ECR 조회)뿐이다. `accentury-{env}-github-web-deploy`는 Accentury_App만 맡고 정책은 `web-deploy`(웹 버킷 ListBucket과 PutObject, CloudFront 무효화)뿐이다.

| environment | 레포 | 맡는 역할 | branch policy | 쓰는 곳 |
| --- | --- | --- | --- | --- |
| `prod` | 두 레포 | Server `accentury-prod-github-deploy`, App `accentury-prod-github-web-deploy` | Release | Server `deploy.yml`의 deploy job과 `e2e-smoke.yml`, App `web-deploy.yml`의 Release 배포 |
| `build` | Server | `accentury-prod-github-build` (정책 `image-build`, ECR 읽기와 push만, KAN-376) | Dev | Server `deploy.yml`의 build, verify, verify-arm64, mark-verified job |

environment는 Server에 `build`와 `prod`, App에 `prod`뿐이다. App의 Dev 병합은 웹을 테스트하고 빌드만 하므로 environment가 없다. staging environment는 App에서 2026-12-14(KAN-378), Server에서 KAN-379로 지웠다.

빌드 역할의 environment는 Terraform `envs/prod`의 `github_build_environment`(`build`)와 같아야 한다. prod environment에 묶지 않은 것은 required reviewers 때문에 Dev 푸시마다 승인을 기다리게 되기 때문이다. 레포 분리(KAN-221)부터 2026-11-04까지는 역할 하나에 두 정책이 붙어 두 레포가 함께 맡았는데, 그러면 App 레포의 environment 토큰만으로 AI 호스트 root 셸과 ECS 배포까지 되어 신뢰 경계가 두 레포 중 약한 쪽으로 내려간다. 저장소는 `envs/*/variables.tf`의 `github_server_repository`, `github_app_repository`이고, environment와 변수는 두 레포에 각각 있다.

각 역할의 신뢰 정책은 자기 레포의 이름만 있는 구형식과 숫자 ID가 붙는 불변 형식(`repo:AISWM-2PL1@295795156/Accentury_Server@1380964825:environment:{env}`) 둘을 허용한다. 두 레포는 불변 형식을 쓴다(2026-07-15 이후 생성 저장소 기본). 지금 ID는 Accentury_Server 1380964825, Accentury_App 1380964859다. 저장소를 옮기거나 다시 만들면 ID가 바뀌므로 `gh api repos/OWNER/REPO --jq '[.owner.id, .id]'`로 다시 받아 `envs/*/variables.tf`의 `github_server_repository`, `github_app_repository` 기본값을 맞춘다. 분리 전 레포 Accentury_Prototype(id 1308814203)은 아카이브라 어느 역할의 신뢰 정책에도 없다.

## deployment branch policy

어느 브랜치가 어느 environment로 배포하는지는 deployment branch policy로 고정한다(prod = Release, build = Dev). 이것이 없으면 아무 브랜치의 워크플로가 environment를 지정해 역할을 맡을 수 있다. 빌드 역할도 ECR push와 verified 태그를 쥐고 있으므로 build를 Dev 하나로 묶는다.

```
setup_env() {   # <레포> <environment> <브랜치>
  gh api -X PUT "repos/AISWM-2PL1/$1/environments/$2" --input - <<'JSON'
{"deployment_branch_policy":{"protected_branches":false,"custom_branch_policies":true}}
JSON
  gh api -X POST "repos/AISWM-2PL1/$1/environments/$2/deployment-branch-policies" -f name="$3" -f type=branch
}
setup_env Accentury_Server prod  Release
setup_env Accentury_Server build Dev
setup_env Accentury_App    prod  Release
```

이미 있는 environment에 다시 돌렸다면 브랜치 정책(`gh api repos/AISWM-2PL1/<레포>/environments/<이름>/deployment-branch-policies`)과 prod의 required reviewers(아래 절)가 그대로인지 확인한다.

## prod 승인 게이트 (KAN-128)

prod의 승인 게이트는 GitHub environment `prod`의 **required reviewers**다. Settings > Environments > prod > Deployment protection rules > Required reviewers에 팀원을 넣으면 Release 병합이 만든 실행이 승인 전까지 `deploy` job에서 멈춘다. environment 설정이라 레포마다 둔다(`gh api -X PUT repos/AISWM-2PL1/<repo>/environments/prod --input -`에 `reviewers` 배열). 이 레포에서는 Image Deploy가, Accentury_App에서는 웹 배포가 각자 레포의 prod environment 승인을 기다린다. 코드가 아니라 저장소 설정이므로 레포에는 남지 않는다. 새 저장소에서는 다시 켠다.

## environment 변수

두 레포의 워크플로가 읽는 변수는 아래 6개이고 전부 환경 apply 출력에서 채운다(재구축으로 배포 ID나 역할 ARN이 바뀌면 다시 넣는다). 역할 ARN 변수는 역할마다 이름이 다르다 (KAN-306, KAN-376) - Server는 prod environment의 `AWS_DEPLOY_ROLE_ARN`에 이미지 배포 역할을, build environment의 `AWS_BUILD_ROLE_ARN`에 빌드 역할을 넣고, App은 `AWS_WEB_DEPLOY_ROLE_ARN`에 웹 배포 역할을 넣는다. 이름이 다르면 변수 이름을 혼동하는 실수는 막지만, 맞는 변수에 다른 출력(Server 변수에 `github_web_deploy_role_arn`)이나 다른 환경의 역할 ARN을 넣는 값 혼동은 막지 못한다. 그 경우 신뢰 정책이 레포와 environment에 묶여 있어 configure-aws-credentials가 "Not authorized to perform sts:AssumeRoleWithWebIdentity"로 실패하고, 철거 상태의 실패와 메시지가 같으므로(`DEPLOY_PAUSED` 문단) 그때는 변수 값의 역할 이름(`github-deploy`, `github-build`, `github-web-deploy` 중 무엇인지)과 environment 이름을 먼저 본다. 빈 값은 Server `deploy.yml`의 deploy job과 App `web-deploy.yml`에서는 "environment 변수 확인" 스텝이 이름을 찍고 실패하지만, Server `deploy.yml`의 build job, verify job과 `e2e-smoke.yml`에는 그 스텝이 없어 configure-aws-credentials의 자격 증명 오류로 실패한다.

| 변수 | 출처 | 쓰는 곳 |
| --- | --- | --- |
| `AWS_DEPLOY_ROLE_ARN` | `terraform output -raw github_deploy_role_arn` | `deploy.yml`의 deploy job, `e2e-smoke.yml` (prod 배포 역할) |
| `AWS_BUILD_ROLE_ARN` | `terraform output -raw github_build_role_arn` | `deploy.yml`의 build, verify, verify-arm64, mark-verified job (빌드 역할, environment `build`, KAN-376) |
| `AWS_WEB_DEPLOY_ROLE_ARN` | `terraform output -raw github_web_deploy_role_arn` | App `web-deploy.yml` (웹 배포 역할, KAN-306) |
| `WEB_BUCKET` | `terraform output -raw web_bucket` | App `web-deploy.yml` |
| `CLOUDFRONT_DISTRIBUTION_ID` | `terraform output -raw cloudfront_distribution_id` | App `web-deploy.yml` |
| `APP_DOMAIN` | `terraform output -raw domain` | E2E 스모크 대상(KAN-128). `deploy.yml`, `e2e-smoke.yml` |

변수는 읽는 레포에 넣는다. `AWS_DEPLOY_ROLE_ARN`, `AWS_BUILD_ROLE_ARN`, `APP_DOMAIN`은 Server에, `AWS_WEB_DEPLOY_ROLE_ARN`, `WEB_BUCKET`, `CLOUDFRONT_DISTRIBUTION_ID`는 App에 넣는다. 변수 이름을 나누기 전(KAN-306 이전) App에 넣어 두었던 `AWS_DEPLOY_ROLE_ARN`(값은 웹 배포 역할)과 `APP_DOMAIN`은 App prod environment에 더 없다(2026-12-20 확인).

아래 블록은 Server 클론의 `infra/envs/<env>`에서 돌리므로 `-R`을 빼면 gh가 현재 클론(Accentury_Server)에만 넣는다. 그래서 줄마다 `-R`을 명시한다.

```
cd infra/envs/prod
env=$(basename "$PWD")   # envs/<env> 디렉터리 이름
gh variable set AWS_DEPLOY_ROLE_ARN        -e "$env"  -R AISWM-2PL1/Accentury_Server --body "$(terraform output -raw github_deploy_role_arn)"
gh variable set AWS_BUILD_ROLE_ARN         -e build   -R AISWM-2PL1/Accentury_Server --body "$(terraform output -raw github_build_role_arn)"
gh variable set AWS_WEB_DEPLOY_ROLE_ARN    -e "$env"  -R AISWM-2PL1/Accentury_App    --body "$(terraform output -raw github_web_deploy_role_arn)"
gh variable set WEB_BUCKET                 -e "$env"  -R AISWM-2PL1/Accentury_App    --body "$(terraform output -raw web_bucket)"
gh variable set CLOUDFRONT_DISTRIBUTION_ID -e "$env"  -R AISWM-2PL1/Accentury_App    --body "$(terraform output -raw cloudfront_distribution_id)"
gh variable set APP_DOMAIN                 -e "$env"  -R AISWM-2PL1/Accentury_Server --body "$(terraform output -raw domain)"
```

`DEPLOY_PAUSED`는 environment 변수다. 환경을 철거해 둔 동안 그 environment에 `DEPLOY_PAUSED=true`를 넣으면 이 레포의 deploy job과 App의 웹 배포가 반영을 건너뛰고, 재구축 뒤 지우면 다시 반영한다(teardown 절차). 빌드와 러너 검증(build environment)은 환경과 무관해 이 변수를 보지 않는다.

## Dev 룰셋의 required check

Dev 룰셋(ruleset `Dev`)은 PR 병합 전에 `check-branch-name`, `backend-test`, `ai-test`, `compose-smoke`(KAN-376)를 요구한다. `edge-test`와 `terraform`(KAN-380)은 아직 required가 아니다(안정화 뒤 별도 결정). 이 job들은 모두 경로 필터를 워크플로 레벨 `paths`가 아니라 job 레벨 `if`로 걸어(`check-branch-name`은 필터 없이 늘 돈다), 관련 없는 PR에서는 skipped로 끝나고 skipped는 통과로 친다(`test.yml` 머리말). 새 job을 required로 올릴 때는 그 job이 든 워크플로가 Dev에 먼저 병합된 뒤에 룰셋을 고친다. 순서가 반대면 그 job이 없는 PR이 Expected 상태로 막힌다.

```
gh api repos/AISWM-2PL1/Accentury_Server/rulesets --jq '.[] | [.id, .name] | @tsv'
gh api repos/AISWM-2PL1/Accentury_Server/rulesets/<id> --jq '.rules[] | select(.type == "required_status_checks") | .parameters.required_status_checks'
```

웹 배포 전용 변수(`ADSENSE_*`, `GA4_*`, `STORE_LISTING_READY`)는 Accentury_App에만 있다. 아래 두 항목은 그 레포에 넣는 값이다.

### GA4 계측 변수 (KAN-33)

`GA4_MEASUREMENT_ID`는 apply 출력이 아니라 Firebase 콘솔의 웹 데이터 스트림에서 나온다(`G-`로 시작). 웹을 배포하는 environment는 prod 하나라 값도 prod에만 넣는다. 배포 environment를 더 만들면 그쪽에는 **다른 스트림**을 둔다. 같은 ID를 쓰면 확인 트래픽이 prod 집계에 섞인다. 비워 두면 번들은 계측 없이 빌드되고 배포는 그대로 된다.

```
gh variable set GA4_MEASUREMENT_ID -R AISWM-2PL1/Accentury_App -e prod --body G-XXXXXXXXXX
```

### AdSense 광고 변수 (KAN-197)

`ADSENSE_CLIENT_ID`와 `ADSENSE_SLOT_ID`는 AdSense 콘솔에서 나온다. 앞쪽이 게시자 ID(`ca-pub-` + 숫자. 지금 발급되는 값은 16자리인데 App `web-deploy.yml`의 ads.txt 스텝은 자릿수를 고정하지 않고 `^ca-pub-[0-9]+$`로 숫자 여부만 본다, 리뷰 P1-4)이고, 뒤쪽이 광고 단위를 만들면 생기는 슬롯 ID다.

**prod에만 둔다.** AdSense는 심사를 통과한 사이트에만 광고를 내려주고 승인 대상은 prod 도메인 하나라, 다른 도메인에 값을 넣어도 빈 슬롯만 선다. 등록 시점도 그래서 늦다. 사이트 승인이 나고 광고 단위를 만든 **뒤에** 둘을 함께 넣는다. 하나만 넣은 환경은 아예 안 넣은 환경과 똑같이 광고 없는 번들이 된다(App 레포 `web/src/ads/adsense.ts`의 `adSenseIdsFromEnv`).

```
gh variable set ADSENSE_CLIENT_ID -R AISWM-2PL1/Accentury_App -e prod --body ca-pub-XXXXXXXXXXXXXXXX
gh variable set ADSENSE_SLOT_ID   -R AISWM-2PL1/Accentury_App -e prod --body XXXXXXXXXX
```

`ads.txt`는 손으로 올리지 않는다. App `web-deploy.yml`이 배포할 때마다 `ADSENSE_CLIENT_ID`에서 `ca-`를 떼어 `dist/ads.txt`에 한 줄로 적고 버킷 루트에 올린다. 값이 없으면 파일을 만들지 않고, 모양이 `^ca-pub-[0-9]+$`가 아니면 그 단계에서 실패한다. 게시 확인은 `curl https://accentury.app/ads.txt`이고 절차 전체는 App 레포 `docs/wiki/ads-web-adsense.md` §6, §10에 있다.

## Actions SHA 고정, 베이스 이미지 digest 고정, Dependabot (KAN-246)

워크플로의 `uses:`는 전부 `<40자 commit SHA> # v버전` 형식이고, Dockerfile의 베이스 이미지는 `태그@sha256:<digest>` 형식이다. 태그는 주인이 다른 커밋으로 옮길 수 있어서, 태그로 두면 남의 저장소가 뚫렸을 때 바뀐 코드가 우리 배포 역할(`id-token: write`)을 쥔 채 돈다(2025년 tj-actions 사례). SHA와 digest는 옮길 수 없다.

| 대상 | 고정 방식 | 갱신 |
| --- | --- | --- |
| `.github/workflows/*.yml`의 `uses:` 10종 | commit SHA, 뒤 주석에 버전 | Dependabot `github-actions` |
| `backend/Dockerfile`(`eclipse-temurin:25-jdk`, `25-jre`), `ai/Dockerfile.fake`(`python:3.12-slim`) | 멀티 아키텍처 인덱스 digest. 로컬(arm64)과 CI(amd64)가 같은 줄로 빌드한다. | Dependabot `docker`(`/backend`, `/ai`). `python`은 digest 갱신만 받고 minor/major 상승은 `ignore`로 막는다(아래). |
| `ai/Dockerfile`의 베이스(`accentury/ai-model`) | ECR 불변 태그(모델 해시) | 대상 아님. [deploy.md "모델 교체"](deploy.md#모델-교체-kan-22) |
| `ai/requirements.txt` | 버전 범위 | Dependabot `pip`(`/ai`, `increase-if-necessary`). 범위가 새 버전을 막게 됐을 때만 PR을 올린다. |
| `ai/requirements.lock` | 버전과 해시 | Dependabot이 알아보는 이름이 아니다. 사람이 다시 만든다(`ai/README.md` "의존성 잠금"). |
| `backend/build.gradle`의 라이브러리 | 버전(Spring Boot BOM 포함) | Dependabot `gradle`(`/backend`, KAN-323). 병합 여부는 그 PR의 `backend-test`와 `compose-smoke`를 보고 정한다. |

고정한 값은 저절로 움직이지 않으므로 Dependabot(`.github/dependabot.yml`)이 **월 1회, 생태계마다 PR 하나**로 갱신을 올린다(생태계 4종: `github-actions`, `docker`, `pip`, `gradle`(KAN-323)). 그 PR의 브랜치명은 `dependabot/...`으로 고정이라, 브랜치 네이밍 검사(`branch-name.yml`)는 PR을 연 계정이 `dependabot[bot]`일 때만 그 접두사를 통과시킨다. 병합하면 여느 Dev 병합처럼 빌드와 러너 검증이 돈다.

`python` 이미지는 Dependabot이 minor/major로 올리지 않고 digest 갱신만 받는다(`dependabot.yml`의 `ignore`, `directories` 항목은 디렉터리별 ignore가 없어서 `/backend`와 `/ai`의 모든 `python` 이미지에 걸린다). 파이썬 버전이 `ai/requirements.lock`과 모델 전달본에 묶여 있기 때문이며, 이유와 올릴 때 함께 바꿀 곳(`test.yml`의 `ai-test` 포함)은 [`ai/README.md` "의존성 잠금"](../../ai/README.md#의존성-잠금)이 정본이다. 영구 고정이 아니라 Python 3.12 보안 지원이 끝나는 2028-10 전에 푼다. `ai-test`가 `ai/Dockerfile.fake`를 빌드하므로 베이스와 잠금 파일이 어긋나는 PR은 `ignore`와 무관하게 CI에서 잡힌다.

워크플로의 `GITHUB_TOKEN` 권한은 저장소 기본값에 맡기지 않고 선언한다 (KAN-323). `test.yml`은 워크플로 레벨에
`contents: read`, `pull-requests: read`(paths-filter가 PR 변경 파일을 API로 읽는다)만 두고 모든 job이 그대로 쓴다.
job 레벨 선언은 워크플로 값을 합치지 않고 덮어쓰므로, 권한이 더 필요한 job을 만들면 그 job에 전부 다시 적는다.
`branch-name.yml`은 토큰을 쓰지 않아 `permissions: {}`이고, `deploy.yml`은 `contents: read`와 OIDC용 `id-token: write`,
`e2e-smoke.yml`은 job 레벨에 같은 두 권한이다. 저장소 Settings > Actions > General > Workflow permissions는
"Read repository contents and packages permissions"여야 하고 지금 그렇다(`gh api repos/AISWM-2PL1/Accentury_Server/actions/permissions/workflow`의 `default_workflow_permissions`가 `read`).

워크플로에 새 action을 더하거나 손으로 올릴 때는 태그가 가리키는 commit SHA를 받아 적는다.

```
gh api repos/actions/checkout/commits/v4 --jq .sha            # uses: actions/checkout@<SHA> # v4.x.y
docker buildx imagetools inspect python:3.12-slim --format '{{json .Manifest.Digest}}'   # FROM python:3.12-slim@<digest>
```
