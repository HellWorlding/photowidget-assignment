# 검토: 진짜 Claude 연결 (main 402d35a, 사후)

범위: `git diff b449aeb..402d35a -- server docs` (커밋 56e1499, 00e1d3a, 5f70a73, ff5f29e, 672b30f, 402d35a). 사양: docs/api-contract.md 1절·1.1·2.2·2.3·2.7·2.13·2.14, PRD-photowidget-ai-design.md(S1~S5), PRD-photowidget.md I-7.
실제 API 호출 없음(.env 열지 않음, 서버 띄우지 않음).

## 차단
없음.

## 중요

### M1. 수정 이미지 프롬프트에 기본 금지 항목(BASE_NEGATIVES)이 없음 — I-7
- 위치: server/src/main/kotlin/com/photowidget/server/brief/BriefSchema.kt:107 (validateEdit), server/src/main/kotlin/com/photowidget/server/port/Fakes.kt:42 (대체 경로 planEdit)
- 문제: 생성 프롬프트(BriefSchema.kt:77, Fakes.kt:34)에는 `Avoid: …` 가 항상 붙지만, 수정 경로의 `images.edit(plan.prompt, …)` (round/EditService.kt:97)에 가는 문자열은 `{editInstruction} Keep everything else identical: {keep}.` 뿐이다. editInstruction 은 LLM 이 쓴 값이거나(진짜 경로) 사용자 원문(대체 경로)이다. I-7 은 "조립된 이미지 프롬프트에는 … Brief 내용과 무관하게 항상"이라고 한다. 대체 경로 쪽은 이 diff 전부터 있던 문제지만 이번에 진짜 경로가 생기면서 같은 빈칸이 생겼다.
- 재현: 수정 지시(분류기 통과) → planEdit → 프롬프트에 "Avoid:" 가 없다. 테스트(BriefClassifierAnalysisTest `수정 지시는 구조화 출력을…`)도 이것을 확인하지 않는다.
- 확인 필요: AI 설계 S4 의 편집 템플릿에는 negative 가 없다. I-7 이 편집에도 적용되는지는 사양이 모호하다. 그래도 고치는 비용이 작다.
- 제안: validateEdit 와 FakeBriefGenerator.planEdit 양쪽 끝에 ` Avoid: ${BASE_NEGATIVES.joinToString(", ")}.` 를 붙이고 테스트로 단언한다.

### M2. 거부(refusal)를 안전 신호로 쓰지 않고 그대로 진행하는 경로가 둘 있음(fail-open)
- (a) planEdit: server/src/main/kotlin/com/photowidget/server/brief/ClaudeBriefGenerator.kt:106-110 — `Refused` 도 `as? Ok` 가 null 이 되어 `fallback.planEdit` 으로 가고, **사용자 지시 원문**이 그대로 이미지 편집 프롬프트가 된다. Sonnet 이 거부한 요청을 원문으로 이미지 모델에 보내는 셈이다(분류기는 통과한 글이지만 두 번째 모델이 거부한 경우).
- (b) 사진 분석: server/src/main/kotlin/com/photowidget/server/analysis/ClaudePhotoAnalyzer.kt:59 — `Refused`·`Failed`·검증 실패(subject 빈 값, containsPerson 누락) 모두 null → SessionService.kt:63 의 사람 검사를 건너뛰고 저장된다. "사람이 찍힌 사진은 받지 않는다 [확정]" 이 분석 실패 때마다 열린다. 비전 모델이 사진을 거부했다는 것은 오히려 거절해야 할 사진(인물·노출)일 가능성이 높은 신호다. 계약 2.2 에 "분석 호출 실패·시간 초과 … 업로드는 성공한다"로 적혀 있으니 의도된 선택이지만 refusal 까지 같은 쪽으로 묶은 것은 계약에도 명시가 없다.
- 보탬: HEIC 는 분석하지 않아(VisionImage.kt prepare → null) 사람 검사가 항상 통과한다. iOS 앱은 JPEG 로 변환해 보내므로(ios/App/Flow/FlowModel.swift:114) 앱 경로는 영향 없고, 접근 코드를 가진 직접 API 호출만 해당. 이미지 공급자가 HEIC 를 못 받으면 라운드에서 실패로 끝나므로 실영향은 작다 — 사소로 본다.
- 제안: planEdit 에서 Refused 면 수정 작업을 `REJECTED`/`SAFETY_REJECTED`(reason provider)로 끝낸다. 분석 Refused 는 `422 SAFETY_REJECTED`(provider) 또는 `502` 로 저장하지 않는다(Failed·시간 초과는 지금처럼 통과시켜도 계약과 맞는다). 계약 2.2·2.14 에 refusal 처리를 한 줄 적는다.

## 사소 (눈에 띈 것만)
- LlmClient.kt:123/errorSummary: 4xx 오류 본문의 message 를 300자까지 로그에 남긴다. Anthropic 오류 메시지가 요청 내용(사용자 글)을 메아리할지는 확인 필요 — 지금까지 형식 오류는 필드 경로 위주라 위험은 낮다. 걱정되면 type 만 남기고 message 는 400 에서만, 100자로.
- ClaudeCommentClassifier.kt:47: 분류기 호출에 timeoutSec 없음 → 기본 60초. 설문 저장은 최대 3회 직렬(comment·styleText·moodText) → 최악 180초로 앱의 요청 시간 초과(URLSession 기본 60초)를 넘는다. 분류기 전용 짧은 시간 초과(예: 15초)를 권장.
- VisionImage.kt:32 통과 경로는 원본 바이트를 그대로 보내므로 EXIF(위치 정보 포함 가능)가 Anthropic 에 간다. 앱이 JPEG 재인코딩으로 EXIF 를 지우는지 확인 필요.
- Brief 의 LLM 문자열(base·transformation·pose·expression·variations)은 clean() 으로 공백·줄바꿈을 접고 200자로 자르며 금지 항목이 항상 뒤에 붙으므로 줄바꿈으로 지시를 끼우는 경로는 막혀 있다. 다만 LLM 출력 자체는 분류기를 다시 거치지 않아, 사진 속 글자 같은 간접 주입이 transformation 에 실릴 여지는 남는다(공급자 필터가 마지막 방어선).
- Brief 최악 지연: 40초 × 2(검증 실패 재요청) = 80초 + 이미지 80초 → 170초 작업 시간 초과에 근접. 실측 뒤 조정.

## 점검표
| 항목 | 위치 | 테스트 | 판정 |
|---|---|---|---|
| 사용자 글을 시스템 지시와 분리(JSON 데이터 필드) + 구조화 출력 강제 — 분류기 | ClaudeCommentClassifier.kt:44-52 | 있음(`사용자 글은 시스템 지시와 분리된…`) | 통과 |
| 같은 것 — Brief·planEdit | ClaudeBriefGenerator.kt:62-73, 99-105 | 있음(Brief), planEdit 은 간접 | 통과 |
| 분류기 fail-closed(실패·시간 초과·refusal·이상 출력·reason 누락) | ClaudeCommentClassifier.kt:49-62 | 있음 | 통과 |
| 분류기 상한 → 429 | 같음 | 있음 | 통과 |
| BASE_NEGATIVES 항상(생성) — I-7 | BriefSchema.kt:77, Fakes.kt:34 | 있음 | 통과 |
| BASE_NEGATIVES (수정) | BriefSchema.kt:107, Fakes.kt:42 | 없음 | M1 |
| LLM 값의 줄바꿈 주입 차단 | BriefSchema.kt clean() | 없음(직접 단언 없음) | 통과(코드 확인) |
| 사용자 선택 스타일이 LLM preset 보다 우선, [기타] 글은 따옴표 감싸기 | BriefSchema.kt:59,71; Models.kt quoteUserText | 있음 | 통과 |
| 모든 Claude 호출이 하루 상한 경유(재시도 포함) | LlmClient.kt:75-80 (유일한 호출 지점) | 있음 | 통과 |
| 업로드·설문·라운드·수정에 접근 코드 | SessionController.kt @PreAuthorize | AccessGuardTest | 통과 |
| 사람 사진 422 시 파일·행 없음 | SessionService.kt:61-67 | 있음 | 통과 |
| 분석 상한 → 429, 파일·행 없음 | ClaudePhotoAnalyzer.kt:58, SessionService.kt | 있음 | 통과 |
| 분석 refusal/실패 시 사람 검사 | ClaudePhotoAnalyzer.kt:59 | 있음(null 기대) | M2 |
| planEdit refusal | ClaudeBriefGenerator.kt:106-110 | 없음 | M2 |
| 요청 모양: x-api-key, anthropic-version 2026-10-21, output_config.format json_schema, claude-sonnet-5-5 / claude-haiku-5-5 | LlmClient.kt:19-26, 82-94 | LlmClientTest | 통과 |
| refusal(stop_reason) 처리 | LlmClient.kt:125 | 있음 | 통과 |
| 로그에 키·base64·요청/응답 본문 없음 | LlmClient.kt:117, 각 클래스 warn | 업로드 로그 캡처 테스트 | 통과(오류 본문 message 는 사소) |
| 비전 축소 메모리 | VisionImage.kt (8000px 상한 뒤 서브샘플링, 최악 step=1 은 약 3135px 전체 디코딩 수십 MB) | 있음(`큰 사진은 줄여서 보낸다`) | 통과 |
| 키 없음 + auto → 가짜, 시작 로그에 real/fake | ProviderSelection.kt | 있음 | 통과 |

## 테스트 결과
`cd server && ./gradlew test --rerun-tasks` → BUILD SUCCESSFUL, 150개 중 실패 0, 오류 0, 건너뜀 0 (2026-12-20 로컬 실행, 실제 API 호출 없음).

차단 0건
