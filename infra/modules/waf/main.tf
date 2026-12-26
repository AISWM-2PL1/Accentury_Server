# CloudFront 앞단 WAF 웹 ACL (KAN-149, 2026-08-19 멘토링 지시).
#
# 이 모듈은 반드시 us-east-1 프로바이더로 호출한다 (envs가 `providers = { aws = aws.us_east_1 }`로
# 넘긴다). CLOUDFRONT 스코프 웹 ACL은 us-east-1에만 만들 수 있고, 서울 리전에 만들면 CloudFront
# 배포의 WAF 선택 목록에 나타나지도 않고 오류도 없다 (ACM 인증서와 같은 함정). 로그 그룹도 같은
# 리전이어야 WAF가 쓸 수 있다.
#
# 규칙은 일곱이다. 우선순위 숫자가 작을수록 먼저 평가된다.
#   10  rate-limit-costly-posts   IP당 5분 창 요청 수 제한. 세션 생성, 음성 업로드(레벨테스트와 억양 학습), 후기, 번역만 센다.
#   15  rate-limit-auth           IP당 5분 창 로그인과 refresh 수 제한 (KAN-244).
#   16  rate-limit-admin          IP당 5분 창 관리자 경로 요청 수 제한 (KAN-244).
#   20  aws-common                AWSManagedRulesCommonRuleSet. 본문 규칙 5개만 Count로 바꿔 라벨만 남긴다 (KAN-299).
#   21  aws-common-body           20번이 남긴 본문 규칙 라벨이 붙었고 음성 업로드 경로가 아니면 차단한다 (KAN-299).
#   30  aws-known-bad-inputs      AWSManagedRulesKnownBadInputsRuleSet (Log4j, Java 역직렬화 등).
#   40  aws-ip-reputation         AWSManagedRulesAmazonIpReputationList (KAN-244).
#
# 전부 var.enforce 하나로 Count(기록만) / Block(차단)을 오간다. 티켓 요구사항대로 Count로 시작해
# 로그를 며칠 관찰한 뒤 tfvars의 waf_enforce만 true로 바꿔 apply한다. 코드 변경 없이 전환된다.
# IP 평판 규칙만 var.ip_reputation_enforce가 한 번 더 걸린다 - 다른 규칙이 이미 Block인 뒤에 들어와
# 혼자 Count 관찰을 거쳐야 해서다 (KAN-244). 둘 다 true여야 차단한다.

locals {
  name = "accentury-${var.env}"

  # 세션 생성, 음성 업로드, 이용 후기, 번역 경로. 앱의 UploadClient.kt(PATH_VOICE_ITEMS)와 SessionClient.kt,
  # IntonationUploadClient.kt(PATH_INTONATION_CARDS, iOS는 IntonationUploadClient.swift), 그리고 웹의
  # 후기 바텀시트가 만드는 경로다. 경로를 바꾸면 그 상수와 아래 정규식을 같이 고친다 (waf-regex.test.mjs가 잡는다).
  #   POST /v0/sessions                                             (KAN-9, 재응시 KAN-107)
  #   POST /v0/sessions/{sessionId}/voice-items/{itemId}/recording  (KAN-10, multipart 음성)
  #   POST /v0/learning/intonation-cards/{cardId}/recordings        (KAN-267, multipart 음성, 계정 필수)
  #   POST /v0/sessions/{sessionId}/feedback                        (KAN-211, 결과 화면 이용 후기)
  #   POST /v0/translations                                         (KAN-266, 사투리 번역, 계정 필수)
  # rate 집계는 POST만 센다. GET, HEAD, OPTIONS는 backend가 405로 싸게 끝내는데 집계에 들어가면
  # 같은 공유 IP의 정상 세션 생성과 업로드까지 밀어낸다 (Codex 2차 P2, 2026-08-28). CommonRuleSet
  # 예외는 메서드를 보지 않는다 - 업로드 경로로 오는 요청은 메서드와 무관하게 본문 규칙에 걸릴
  # 이유가 없고, 조건을 좁힐수록 예외가 빠지는 경우만 는다.
  #
  # 경로는 backend의 MVC 라우팅과 같은 정규화로 비교해야 한다. backend의 UploadRateLimitFilter가
  # 같은 이유로 raw URI 정규식을 버리고 파싱된 경로로 매칭한다 (%72ecording, ;x=1 변형이
  # 컨트롤러에는 닿으면서 제한만 비껴간다). WAF에는 파싱된 경로가 없으므로 세 가지로 맞춘다.
  #   - URL_DECODE: %73essions -> sessions (Tomcat이 세그먼트를 디코드해 라우팅한다)
  #   - NORMALIZE_PATH: /v0/./sessions -> /v0/sessions
  #   - 정규식의 (;[^/]*)?: Spring PathPatternParser가 세그먼트별 matrix 파라미터(;x=1)를 떼고
  #     매칭하므로 각 세그먼트 뒤에 그것을 허용한다
  # (Codex 1차 P1, 3차 P2, 2026-08-28)
  # recording_path_regex는 음성 업로드 두 경로(레벨테스트 …/recording, 억양 학습 …/recordings)를 앞뒤 앵커로
  # 고정한다. 끝 세그먼트만 보면 끝이 경로 변수인 GET 경로에 값 recordings를 넣는 것만으로 CommonRuleSet 예외를
  # 받는다 (PR #55 리뷰). 경로 변수 자리의 [^/]+는 세그먼트 안의 matrix 파라미터까지 포함한다.
  # 둘을 한 정규식에 두는 이유와 10번 규칙에 같이 세는 이유는 docs/ops/waf-edge.md "음성 업로드 경로 예외".
  session_create_path_regex = "^/v0(;[^/]*)?/sessions(;[^/]*)?$"
  recording_path_regex      = "^/v0(;[^/]*)?/(sessions(;[^/]*)?/[^/]+/voice-items(;[^/]*)?/[^/]+/recording|learning(;[^/]*)?/intonation-cards(;[^/]*)?/[^/]+/recordings)(;[^/]*)?$"
  feedback_path_regex       = "^/v0(;[^/]*)?/sessions(;[^/]*)?/[^/]+(;[^/]*)?/feedback(;[^/]*)?$"
  translation_path_regex    = "^/v0(;[^/]*)?/translations(;[^/]*)?$"

  # 로그인과 refresh (KAN-223, AuthController의 /v0/auth/login, /v0/auth/refresh). 같은 정규화를 쓴다.
  auth_path_regex = "^/v0(;[^/]*)?/auth(;[^/]*)?/(login|refresh)(;[^/]*)?$"
  # 관리자 API 전체 (명세서 §6, /admin/v0/...). 접두 세그먼트만 본다 - 하위 경로가 늘어도 빠지지 않는다.
  admin_path_regex = "^/admin(;[^/]*)?/"

  # CommonRuleSet의 본문 검사 5개. 20번 규칙이 이 규칙들만 Count로 바꿔 라벨을 남기고, 21번 규칙이 그 라벨을
  # 보고 음성 업로드 경로가 아닐 때만 차단한다 (KAN-299). 이름(키)은 rule_action_override가 쓰는 규칙 이름이고
  # 값은 그 규칙이 붙이는 라벨 이름이다 - 대소문자가 다르다 (describe-managed-rule-group AvailableLabels 2026-10-30).
  common_body_rule_labels = {
    SizeRestrictions_BODY   = "awswaf:managed:aws:core-rule-set:SizeRestrictions_Body"
    CrossSiteScripting_BODY = "awswaf:managed:aws:core-rule-set:CrossSiteScripting_Body"
    GenericLFI_BODY         = "awswaf:managed:aws:core-rule-set:GenericLFI_Body"
    GenericRFI_BODY         = "awswaf:managed:aws:core-rule-set:GenericRFI_Body"
    EC2MetaDataSSRF_BODY    = "awswaf:managed:aws:core-rule-set:EC2MetaDataSSRF_Body"
  }

  # 차단 응답 본문. backend GlobalExceptionHandler가 내는 429 봉투(ErrorCode.RATE_LIMITED)와 같은
  # 모양이라 앱(UploadClient.toResult, SessionClient.toResult)과 웹(errorEnvelope.ts)이 backend
  # 429와 똑같이 "잠시 후 재시도"로 처리한다. 봉투 없는 403이 나가면 앱은 retryable=false로
  # 판정해 재시도 버튼을 지운다 (UploadStatusBar.kt) - 그래서 기본 403 응답을 쓰지 않는다.
  # 대기 시간은 평가 창(300초)과 같게 둔다. 한 번 넘긴 IP는 그 요청들이 5분 창에서 빠질 때까지
  # 차단이 이어지므로, 60초라고 알리면 앱이 60초 뒤 재시도해 다시 429를 받는다 (Codex 1차 P2).
  rate_limited_retry_after_seconds = local.rate_limit_window_seconds
  rate_limit_window_seconds        = 300
  rate_limited_body = jsonencode({
    code         = "RATE_LIMITED"
    message      = "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."
    retryable    = true
    retryAfterMs = local.rate_limited_retry_after_seconds * 1000
  })
}

resource "aws_wafv2_web_acl" "this" {
  name = "${local.name}-cloudfront"
  # WAF description은 괄호를 허용하지 않는다 (허용 문자: 영숫자, 공백, +=:#@/-,. - Codex 4차 P1).
  description = "accentury ${var.env} CloudFront web ACL, KAN-149"
  scope       = "CLOUDFRONT"

  default_action {
    allow {}
  }

  custom_response_body {
    key          = "rate-limited"
    content      = local.rate_limited_body
    content_type = "APPLICATION_JSON"
  }

  # ---- 10. rate-based rule ----
  #
  # 세는 대상을 POST 네 경로(세션 생성, 업로드 둘, 후기)로 좁힌 이유: 웹이 분석 대기 화면에서 /complete를
  # pollAfterMs(800ms)마다 POST로 폴링한다 (useAnalysisPolling.ts). POST /v0/* 전체를 세면 정상
  # 사용자 1명이 5분에 POST 375건을 내 임계값 산정이 불가능하다. 반면 세션 생성과 업로드는
  # 실모델이 붙는 순간 요청 1건이 GPU 비용이 되는 유일한 경로다.
  #
  # 후기 제출(KAN-211)도 센다. GPU 비용이 걸린 경로는 아니지만, 사용자가 쓴 자유 서술을 DB에
  # 쓰는 유일한 인증 POST다 - 한 IP가 세션을 계속 새로 만들어 가며 두드리면 본문 500자짜리 행이
  # 그만큼 쌓이고, 그 테이블은 보존 기간이 1년이라(session_feedback) 24시간 뒤 정리되는 세션과
  # 달리 흔적이 오래 남는다. backend의 세션당 분당 10건 제한은 세션마다 새 카운터라 이 모양을
  # 막지 못하므로 IP 홍수는 엣지에서 끊는다. 정상 사용은 세션당 1건이라 임계값 근처에도 가지 않는다.
  #
  # 번역(KAN-322)도 센다. 요청 1건이 프로젝트 몫 Gemini 무료 한도를 쓰는 경로인데, backend의 제한은 계정 단위라
  # 계정을 바꿔 가며 두드리는 IP 홍수를 막지 못한다. 정상 사용은 계정당 하루 5건이라 임계값은 그대로 둔다.
  #
  # 임계값(var.rate_limit)은 backend의 IP당 제한(세션 생성과 업로드는 각각 분당 30, 억양 학습 업로드는
  # 분당 60, application.yml)보다 위에 둔다. 보통의 초과는 backend가 먼저 잡아 정식 429 봉투를 내고,
  # WAF는 backend가 multipart를 받느라 지치기 전에 홍수만 엣지에서 자른다. 공유 Wi-Fi(학교,
  # 시연장)는 IP가 하나로 잡히므로 "동시 사용자 x (레벨테스트 업로드 + 학습 업로드)"가 임계값 안에
  # 들어야 한다. 산정은 docs/ops/waf-edge.md "rate limit 임계값의 근거".
  rule {
    name     = "rate-limit-costly-posts"
    priority = 10

    action {
      dynamic "block" {
        for_each = var.enforce ? [1] : []
        content {
          custom_response {
            response_code            = 429
            custom_response_body_key = "rate-limited"

            response_header {
              name  = "Retry-After"
              value = tostring(local.rate_limited_retry_after_seconds)
            }
          }
        }
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      rate_based_statement {
        limit                 = var.rate_limit
        evaluation_window_sec = local.rate_limit_window_seconds
        aggregate_key_type    = "IP"

        scope_down_statement {
          and_statement {
            statement {
              byte_match_statement {
                search_string         = "POST"
                positional_constraint = "EXACTLY"

                field_to_match {
                  method {}
                }

                text_transformation {
                  priority = 0
                  type     = "NONE"
                }
              }
            }

            statement {
              or_statement {
                statement {
                  regex_match_statement {
                    regex_string = local.session_create_path_regex

                    field_to_match {
                      uri_path {}
                    }

                    text_transformation {
                      priority = 0
                      type     = "URL_DECODE"
                    }

                    text_transformation {
                      priority = 1
                      type     = "NORMALIZE_PATH"
                    }
                  }
                }

                statement {
                  regex_match_statement {
                    regex_string = local.recording_path_regex

                    field_to_match {
                      uri_path {}
                    }

                    text_transformation {
                      priority = 0
                      type     = "URL_DECODE"
                    }

                    text_transformation {
                      priority = 1
                      type     = "NORMALIZE_PATH"
                    }
                  }
                }

                statement {
                  regex_match_statement {
                    regex_string = local.feedback_path_regex

                    field_to_match {
                      uri_path {}
                    }

                    text_transformation {
                      priority = 0
                      type     = "URL_DECODE"
                    }

                    text_transformation {
                      priority = 1
                      type     = "NORMALIZE_PATH"
                    }
                  }
                }

                statement {
                  regex_match_statement {
                    regex_string = local.translation_path_regex

                    field_to_match {
                      uri_path {}
                    }

                    text_transformation {
                      priority = 0
                      type     = "URL_DECODE"
                    }

                    text_transformation {
                      priority = 1
                      type     = "NORMALIZE_PATH"
                    }
                  }
                }
              }
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-rate-limit"
      sampled_requests_enabled   = false
    }
  }

  # ---- 15. 로그인과 refresh rate-based rule (KAN-244) ----
  #
  # 로그인은 요청마다 외부 IdP를 부른다 (카카오 2회, 네이버 1회). backend의 AUTH 제한(IP당 분당
  # 30)은 태스크별 인메모리라 태스크 수만큼 풀리고(KAN-167), IP를 바꿔 가며 무효 토큰을 보내면 우리
  # 앱의 IdP 호출 쿼터가 소진돼 모든 사용자의 소셜 로그인이 502가 된다. 엣지에서 IP당으로 끊는다.
  #
  # 임계값(var.auth_rate_limit, 100)은 10번 규칙과 달리 backend 태스크 하나의 한도(5분 150)보다
  # 낮다 - backend보다 먼저 자르는 것이 이 규칙의 목적이다 (IdP 쿼터 보호, 2026-10-02 확정). 정상
  # 사용자는 5분에 로그인 1회 + refresh 몇 회라 공유 Wi-Fi 수십 명도 안에 들어온다.
  # POST만 센다. 두 경로 모두 POST이고, 다른 메서드는 backend가 IdP를 부르지 않고 405로 끝낸다.
  rule {
    name     = "rate-limit-auth"
    priority = 15

    action {
      dynamic "block" {
        for_each = var.enforce ? [1] : []
        content {
          custom_response {
            response_code            = 429
            custom_response_body_key = "rate-limited"

            response_header {
              name  = "Retry-After"
              value = tostring(local.rate_limited_retry_after_seconds)
            }
          }
        }
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      rate_based_statement {
        limit                 = var.auth_rate_limit
        evaluation_window_sec = local.rate_limit_window_seconds
        aggregate_key_type    = "IP"

        scope_down_statement {
          and_statement {
            statement {
              byte_match_statement {
                search_string         = "POST"
                positional_constraint = "EXACTLY"

                field_to_match {
                  method {}
                }

                text_transformation {
                  priority = 0
                  type     = "NONE"
                }
              }
            }

            statement {
              regex_match_statement {
                regex_string = local.auth_path_regex

                field_to_match {
                  uri_path {}
                }

                text_transformation {
                  priority = 0
                  type     = "URL_DECODE"
                }

                text_transformation {
                  priority = 1
                  type     = "NORMALIZE_PATH"
                }
              }
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-rate-limit-auth"
      sampled_requests_enabled   = false
    }
  }

  # ---- 16. 관리자 경로 rate-based rule (KAN-244) ----
  #
  # 관리자 API는 공개 CloudFront로 라우팅되고 48자 공유 토큰 한 겹뿐이다. IP 허용 목록은 쓰지
  # 않는다 - GitHub 호스티드 러너의 E2E 스모크가 관리자 API를 부르는데 러너 IP가 고정되지 않는다.
  # 대신 추측 속도를 엣지에서 묶고, 실패는 backend가 호출 IP와 함께 WARN으로 남긴다 (AdminAuth).
  # 스모크의 관리자 호출은 실행당 2건이라 임계값(var.admin_rate_limit, 50)에 닿지 않는다.
  # 메서드는 가리지 않는다 - 관리자 API는 GET과 PUT이 섞여 있고 어느 쪽이든 토큰을 검사한다.
  rule {
    name     = "rate-limit-admin"
    priority = 16

    action {
      dynamic "block" {
        for_each = var.enforce ? [1] : []
        content {
          custom_response {
            response_code            = 429
            custom_response_body_key = "rate-limited"

            response_header {
              name  = "Retry-After"
              value = tostring(local.rate_limited_retry_after_seconds)
            }
          }
        }
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      rate_based_statement {
        limit                 = var.admin_rate_limit
        evaluation_window_sec = local.rate_limit_window_seconds
        aggregate_key_type    = "IP"

        scope_down_statement {
          regex_match_statement {
            regex_string = local.admin_path_regex

            field_to_match {
              uri_path {}
            }

            text_transformation {
              priority = 0
              type     = "URL_DECODE"
            }

            text_transformation {
              priority = 1
              type     = "NORMALIZE_PATH"
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-rate-limit-admin"
      sampled_requests_enabled   = false
    }
  }

  # ---- 20. AWSManagedRulesCommonRuleSet ----
  #
  # 이 그룹의 SizeRestrictions_BODY는 본문 8KB 초과를 차단한다. 음성 업로드는 multipart 수백 KB
  # 에서 수 MB라 전부 걸린다. 같은 이유로 CrossSiteScripting_BODY, GenericLFI_BODY, GenericRFI_BODY,
  # EC2MetaDataSSRF_BODY도 바이너리 오디오를 오탐할 수 있다. 화면은 멀쩡한데 녹음만 실패하는
  # 형태라 원인을 찾기 어렵다 (티켓 본문). SQLi 규칙은 이 그룹에 없다 - 별도 그룹
  # AWSManagedRulesSQLiRuleSet이고 이 웹 ACL은 그것을 넣지 않았다 (2026-08-28 AWS 문서 확인).
  #
  # 대응은 라벨 매칭이다 (KAN-299, PR #55 리뷰로 바꿈): 본문 규칙 5개만 rule_action_override로 Count로
  # 돌려 라벨만 남기고, 바로 뒤 21번 규칙이 그 라벨이 붙은 요청 중 음성 업로드 경로가 아닌 것만 차단한다.
  # 그래서 업로드 경로도 이 그룹의 나머지 검사(UA 없음, 나쁜 봇 UA, 쿼리와 URI의 XSS/LFI/RFI, 경로 조작,
  # 쿠키 크기)는 그대로 받고 본문 검사만 빠진다. 전의 방식(업로드 경로를 scope_down으로 그룹 전체에서 제외)은
  # 경로가 늘 때마다 그 경로의 비본문 검사까지 함께 꺼졌다.
  rule {
    name     = "aws-common"
    priority = 20

    override_action {
      dynamic "none" {
        for_each = var.enforce ? [1] : []
        content {}
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesCommonRuleSet"
        vendor_name = "AWS"

        dynamic "rule_action_override" {
          for_each = local.common_body_rule_labels
          content {
            name = rule_action_override.key

            action_to_use {
              count {}
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-aws-common"
      sampled_requests_enabled   = false
    }
  }

  # ---- 21. CommonRuleSet 본문 규칙의 차단 (KAN-299) ----
  #
  # 20번이 Count로 돌린 본문 규칙 5개의 라벨 중 하나라도 붙었고, 경로가 음성 업로드 두 경로가 아니면
  # 차단한다. 업로드 경로는 본문이 음성이라 이 라벨이 늘 붙지만 여기서 빠진다 - 업로드 본문의 안전은
  # rate 규칙과 backend 검증(멱등 키, meta 필수, 크기 상한 2MB, WAV 헤더 검사)이 받친다.
  # 응답은 관리형 규칙의 차단과 같은 기본 403(본문 없음)이다. 라벨은 같은 웹 ACL 안에서 앞 규칙이 붙인 것을
  # 뒤 규칙이 읽는 구조라 우선순위가 20번 바로 뒤여야 한다.
  rule {
    name     = "aws-common-body"
    priority = 21

    action {
      dynamic "block" {
        for_each = var.enforce ? [1] : []
        content {}
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      and_statement {
        statement {
          or_statement {
            dynamic "statement" {
              for_each = local.common_body_rule_labels
              content {
                label_match_statement {
                  scope = "LABEL"
                  key   = statement.value
                }
              }
            }
          }
        }

        statement {
          not_statement {
            statement {
              regex_match_statement {
                regex_string = local.recording_path_regex

                field_to_match {
                  uri_path {}
                }

                text_transformation {
                  priority = 0
                  type     = "URL_DECODE"
                }

                text_transformation {
                  priority = 1
                  type     = "NORMALIZE_PATH"
                }
              }
            }
          }
        }
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-aws-common-body"
      sampled_requests_enabled   = false
    }
  }

  # ---- 30. AWSManagedRulesKnownBadInputsRuleSet ----
  # Log4j JNDI, Java 역직렬화 페이로드, 잘못된 Host 헤더 같은 알려진 악성 입력. backend가 Java라
  # 이 그룹은 실제로 유효하다. 본문 크기 규칙이 없어 업로드 경로 예외가 필요 없다. 로깅의 "매치된 요청만
  # 남긴다" 필터에는 20번의 Count 매치도 들어가므로, 음성 업로드는 건마다 COUNT 한 줄이 남는다 (아래 로깅).
  rule {
    name     = "aws-known-bad-inputs"
    priority = 30

    override_action {
      dynamic "none" {
        for_each = var.enforce ? [1] : []
        content {}
      }

      dynamic "count" {
        for_each = var.enforce ? [] : [1]
        content {}
      }
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesKnownBadInputsRuleSet"
        vendor_name = "AWS"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-aws-known-bad-inputs"
      sampled_requests_enabled   = false
    }
  }

  # ---- 40. AWSManagedRulesAmazonIpReputationList (KAN-244) ----
  # 아마존 위협 인텔리전스가 봇, 정찰, DDoS 출처로 분류한 IP. 이미 Block인 다른 규칙과 달리 새로
  # 들어오는 규칙이라 var.ip_reputation_enforce로 따로 Count 관찰을 거친다 - Count로 두고
  # 앱 출시 뒤 prod의 Count 로그를 보고 Block으로 바꾼다 (2026-10-29 결정, docs/ops/waf-edge.md).
  # 오탐은 주로 공용 VPN과 클라우드 대역에서 나므로 관찰 로그의 IP를 그 관점으로 본다.
  rule {
    name     = "aws-ip-reputation"
    priority = 40

    override_action {
      dynamic "none" {
        for_each = var.enforce && var.ip_reputation_enforce ? [1] : []
        content {}
      }

      dynamic "count" {
        for_each = var.enforce && var.ip_reputation_enforce ? [] : [1]
        content {}
      }
    }

    statement {
      managed_rule_group_statement {
        name        = "AWSManagedRulesAmazonIpReputationList"
        vendor_name = "AWS"
      }
    }

    visibility_config {
      cloudwatch_metrics_enabled = true
      metric_name                = "${local.name}-aws-ip-reputation"
      sampled_requests_enabled   = false
    }
  }

  # 샘플 요청 저장은 끈다. 샘플에는 요청 헤더가 그대로 담기는데, 아래 로깅의 redacted_fields가
  # 샘플까지 가린다는 보장을 AWS 문서에서 확인하지 못했다. 세션 Bearer 토큰이 콘솔에 노출될
  # 여지를 남기지 않는다. 오탐 판정은 로그로 충분하다.
  visibility_config {
    cloudwatch_metrics_enabled = true
    metric_name                = "${local.name}-cloudfront"
    sampled_requests_enabled   = false
  }
}

# ---- 로깅 ----
#
# 차단(또는 Count 매치)된 요청을 볼 수 없으면 오탐 판정이 불가능하다 (티켓 요구사항). CloudWatch
# Logs 로그 그룹 이름은 aws-waf-logs- 접두사가 필수다. WAF가 계정 공용 리소스 정책(AWSWAF-LOGS)을
# 스스로 만들어 쓴다 - 웹 ACL이 환경당 1개라 정책 크기 상한과는 거리가 멀다.

resource "aws_cloudwatch_log_group" "waf" {
  name              = "aws-waf-logs-${local.name}"
  retention_in_days = var.log_retention_days
}

resource "aws_wafv2_web_acl_logging_configuration" "this" {
  resource_arn            = aws_wafv2_web_acl.this.arn
  log_destination_configs = [aws_cloudwatch_log_group.waf.arn]

  # WAF 로그는 요청 헤더를 통째로 남긴다. 세션 토큰(Authorization: Bearer)이 평문으로 쌓이지
  # 않게 가린다. X-Admin-Token(관리자 API, 명세서 §6)도 같은 이유로 가린다.
  redacted_fields {
    single_header {
      name = "authorization"
    }
  }

  redacted_fields {
    single_header {
      name = "x-admin-token"
    }
  }

  # 기본 Allow까지 전부 남기면 정적 자산 요청이 대부분이라 비용만 든다. 규칙에 매치된 요청
  # (Count 관찰 단계의 COUNT, 전환 뒤의 BLOCK)만 남긴다.
  logging_filter {
    default_behavior = "DROP"

    filter {
      behavior    = "KEEP"
      requirement = "MEETS_ANY"

      condition {
        action_condition {
          action = "COUNT"
        }
      }

      condition {
        action_condition {
          action = "BLOCK"
        }
      }
    }
  }
}
