# API 계약 — 나만의 캐릭터 위젯 (v0.1)

서버(`server/`)와 앱(`ios/`)이 함께 읽는 유일한 사양이다. 여기와 코드가 다르면 이 문서를 먼저 고치고 양쪽을 맞춘다.
표기: **[확정]** 사용자 결정 · **[제안]** 아직 측정·확인 전이라 바뀔 수 있는 값 · **[예약]** 자리만 있고 구현 여부는 범위 결정에 따름.

## 1. 공통

- 기본 주소: `http://<서버>:8080` [제안]. 앱은 주소를 빌드 설정에서 읽는다(소스에 쓰지 않는다).
- 본문은 JSON(UTF-8), 필드 이름은 camelCase. 시각은 ISO-8601 UTC(`2026-12-19T13:41:00Z`).
- id 는 서버가 만든 불투명 문자열이다. 앱은 모양을 해석하지 않는다.
- 데모 접근 코드: 요청 헤더 `X-Demo-Access-Code`. **설문 저장·사진 올리기·라운드 시작·수정 시작**에 필요하다(없거나 틀리면 `401`). 이 넷은 Claude·이미지 호출 비용이 드는 길이다. 나머지(세션 생성·조회·자산)는 코드 없이 된다. 서버에 코드가 설정돼 있지 않으면 네 기능은 모두 거부된다. 로그인·사용자 계정은 없다.
- 하루(서울 기준) 이미지 호출 상한이 있다(서버 설정, 기본 60). 라운드·수정은 남은 양이 모자라면 시작 때 `429 DAILY_LIMIT_REACHED` 로 거절한다.
- 하루(서울 기준) Claude 호출 상한도 있다(서버 설정 `app.limits.daily-llm-calls`, 기본 300. Brief·안전 검사·사진 분석, 재시도 포함). 사용자 요청이 바로 부르는 길(설문 저장·사진 올리기·수정 시작의 안전 검사, 사진 분석)에서 넘으면 같은 `429 DAILY_LIMIT_REACHED` 다. 라운드·수정 도중의 Brief·수정 지시 정제는 막혀도 실패로 끝내지 않고 기본 Brief·지시 원문으로 대체한다.
- API 키는 서버 환경변수에만 있다. 어떤 응답·오류 메시지에도 키, 이미지 바이트, 서버 파일 경로가 나오지 않는다.
- 이미지는 `assetUrl`(기본 주소 뒤에 붙이는 경로)로만 준다.

### 1.1 오류 형식
모든 4xx·5xx 는 같은 모양이다.
```json
{"error": {"code": "QUOTA_EXCEEDED", "message": "다시 뽑기 횟수를 모두 썼어요.", "detail": {"kind": "round"}}}
```
`message` 는 화면에 그대로 보여도 되는 한국어 문장이다. `detail` 은 없을 수 있다.

| HTTP | code | 뜻 | 횟수 차감 |
|---|---|---|---|
| 400 | `INVALID_REQUEST` | 필드 누락·형식 오류. `detail.field`(깨진 JSON 처럼 필드를 짚을 수 없으면 `detail` 없음) | 없음 |
| 401 | `UNAUTHORIZED` | 접근 코드 헤더가 없거나 틀림(설문 저장·사진 올리기·라운드 시작·수정 시작) | 없음 |
| 403 | `FORBIDDEN` | 인증은 됐으나 그 기능의 권한이 없음. 지금은 코드 하나가 모든 권한을 주므로 보통 나지 않는다 | 없음 |
| 404 | `NOT_FOUND` | 세션·작업·자산이 없음 | 없음 |
| 409 | `QUOTA_EXCEEDED` | 라운드 또는 수정 횟수 초과. `detail.kind` = `round` \| `edit` | 없음 |
| 409 | `JOB_IN_PROGRESS` | 같은 세션에 같은 종류 작업이 진행 중. `detail.jobId` | 없음 |
| 409 | `INVALID_STATE` | 순서가 맞지 않음(예: 설문 전 라운드, 선택 전 수정) | 없음 |
| 413 | `FILE_TOO_LARGE` | 사진이 15MB 초과(멀티파트 단계에서 거절) | 없음 |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | JPG·PNG·HEIC 가 아님 | 없음 |
| 422 | `SAFETY_REJECTED` | 안전 필터 거부. `detail.reason` = `sexual` \| `violent` \| `hate` \| `real_person` \| `franchise_ip` \| `provider` | 없음 |
| 422 | `IMAGE_TOO_LARGE` | 사진의 가로나 세로가 8000픽셀 초과(헤더로 판정). `detail.maxPixels` | 없음 |
| 422 | `PERSON_NOT_SUPPORTED` | 사람이 찍힌 사진은 받지 않는다 [확정]. 서버가 사진 분석을 할 때(Claude 키가 있을 때)만 난다. 사진은 저장하지 않는다 | 없음 |
| 429 | `RATE_LIMITED` | 공급자 속도 제한 | 없음 |
| 429 | `DAILY_LIMIT_REACHED` | 하루 이미지 호출 상한(라운드는 남은 양이 6 미만, 수정은 0 일 때 시작에서 거절) 또는 하루 Claude 호출 상한(설문 저장·사진 올리기·수정 시작). 내일(서울 자정 이후) 다시 | 없음 |
| 502 | `UPSTREAM_FAILED` | 공급자 호출 실패. 안전 검사(분류기) 호출이 실패·시간 초과·거부되면 안전하게 거부하는 뜻으로 이것을 주고 저장·시작하지 않는다(메시지 "잠시 후 다시 시도해 주세요.") | 없음 |
| 405 | `METHOD_NOT_ALLOWED` | 그 주소가 받지 않는 메서드 | 없음 |
| 500 | `INTERNAL_ERROR` | 서버가 처리하지 못한 오류. 앱은 `message` 를 보여 주고 다시 시도를 안내한다 | 없음 |

```json
{"error": {"code": "UNAUTHORIZED", "message": "접근 코드가 필요해요."}}
```
```json
{"error": {"code": "FORBIDDEN", "message": "이 기능을 쓸 권한이 없어요."}}
```
```json
{"error": {"code": "DAILY_LIMIT_REACHED", "message": "오늘 만들 수 있는 양을 모두 썼어요. 내일 다시 시도해 주세요."}}
```

### 1.2 횟수(quota) — 세션·작업 응답에 항상 들어간다
```json
{"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}
```
- 라운드 = 후보 3장을 한 번 뽑는 것. **세션 전체에서 총 5회(첫 생성 포함), 다른 사진으로 다시 뽑기도 같은 횟수에 포함** [확정, 2026-12-20 2회→5회로 변경]. 수정은 5회 [확정].
- 차감은 서버만 한다. 라운드는 3장 중 1장 이상 성공했을 때 1회, 수정은 성공했을 때 1회. 실패·거부·시간 초과는 차감하지 않는다.
- 앱은 횟수를 계산하지 않고 이 값을 그대로 보여 준다.

### 1.3 작업(job) 상태
라운드와 수정은 바로 끝나지 않는다. 시작 요청은 `202` 로 작업 id 를 주고, 앱은 조회 주소를 2초 간격으로 다시 부른다.

`PENDING → RUNNING → SUCCEEDED | FAILED | REJECTED | CANCELLED`

| status | 뜻 | 앱 동작 |
|---|---|---|
| `PENDING`, `RUNNING` | 진행 중 | 계속 조회 |
| `SUCCEEDED` | 끝남(라운드는 1장 이상 성공) | 결과 표시 |
| `FAILED` | 공급자 실패 또는 시간 초과(170초 [제안] — 이미지 응답 80초 × 재시도 포함) | `error` 표시, 다시 시도 가능(차감 없음) |
| `REJECTED` | 안전 거부 | `error` 표시(차감 없음) |
| `CANCELLED` | 취소됨 [예약] | — |

### 1.4 멱등 키
`POST …/rounds` 와 `POST …/edits` 는 `Idempotency-Key` 헤더(앱이 만든 UUID)를 받는다. 같은 키로 다시 오면 새 작업을 만들지 않고 처음 응답을 그대로 준다. 헤더가 없으면 `400 INVALID_REQUEST`. (범위를 줄이게 되면 "진행 중 중복 거부" 만 남긴다 — `JOB_IN_PROGRESS`.)

## 2. 엔드포인트

### 2.1 세션 만들기 — `POST /api/sessions`
요청 본문 없음. → `201`
```json
{"sessionId": "ses_01", "createdAt": "2026-12-19T13:41:00Z", "quota": {"roundsUsed": 0, "roundsMax": 5, "roundsLeft": 5, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```

### 2.2 사진 올리기 — `POST /api/sessions/{sessionId}/photos`
`multipart/form-data`: `file`(JPG·PNG·HEIC, 15MB 이하, 가로·세로 각각 8000픽셀 이하), `consent`=`true`(업로드 전 고지에 동의했다는 표시. 없거나 false 면 `400`). 한 세션에 여러 장 올릴 수 있다(다른 사진으로 다시 뽑기). → `201`
```json
{"photoId": "pho_01", "analysis": null}
```
`analysis` 는 서버가 사진을 분석했을 때(Claude 키가 있고 JPG·PNG 일 때) 채워지고, 그 밖에는 `null` 이다(분석 호출 실패·시간 초과, HEIC — 분석을 못 해도 업로드는 성공한다). `null` 이면 앱은 설문 기본값을 고정값으로 쓴다.
```json
{"photoId": "pho_01", "analysis": {"subject": "주황 파프리카", "subjectType": "object", "dominantColors": ["#E8571E", "#5E8C3A"], "suggested": {"style": "cute_3d", "mood": "bright"}, "containsPerson": false}}
```
- `subjectType` = `object` \| `pet` \| `plant` \| `other` (`person` 은 아래 거절이라 응답에 나오지 않는다). `dominantColors` 는 `#RRGGBB` 최대 4개(비어 있을 수 있다).
- `suggested.style` 은 `cute_3d` \| `watercolor` \| `flat_minimal` \| `pixel`, `suggested.mood` 는 `bright` \| `calm` \| `lively` \| `cozy` 중 하나로 서버가 강제한다(`custom` 은 제안하지 않는다).
- `containsPerson` 이 참이면 사진을 저장하지 않고 `422 PERSON_NOT_SUPPORTED` 를 준다(사용자 결정: 사람이 찍힌 사진은 받지 않는다). 따라서 응답의 값은 항상 `false`.
- 분석 모델이 사진을 거부(refusal)하면 사진을 저장하지 않고 `422 SAFETY_REJECTED`(`detail.reason` = `provider`, "이 사진으로는 만들 수 없어요. 다른 사진을 올려 주세요.")를 준다. 실패·시간 초과는 위처럼 `analysis: null` 로 통과한다.
오류: `400`(consent), `401`, `404`, `413`, `415`, `422 IMAGE_TOO_LARGE`, `422 PERSON_NOT_SUPPORTED`, `422 SAFETY_REJECTED`(provider), `429 DAILY_LIMIT_REACHED`(분석 호출이 하루 상한에 걸림, 사진은 저장하지 않는다).
```json
{"error": {"code": "PERSON_NOT_SUPPORTED", "message": "사람이 찍힌 사진은 아직 캐릭터로 만들 수 없어요. 사물·식물·반려동물 사진을 올려 주세요."}}
```

원본 사진은 올린 뒤 24시간이 지나면 서버에서 지워진다(설정 `app.retention.photo-hours`). 생성된 캐릭터 이미지는 지우지 않는다.

업로드 방어(2026-12-20 사용자 결정): ① 15MB 를 넘으면 본문을 다 받기 전에 멀티파트 단계에서 `413` ② 형식 판정 뒤 **전체 디코딩 없이 헤더만 읽어** 가로·세로를 구하고, 어느 한쪽이라도 8000픽셀을 넘으면 `422 IMAGE_TOO_LARGE`(`detail.maxPixels` = 8000). 헤더에서 크기를 읽지 못하면(잘렸거나 깨진 파일) `415 UNSUPPORTED_MEDIA_TYPE`.
```json
{"error": {"code": "FILE_TOO_LARGE", "message": "사진은 15MB 까지 올릴 수 있어요.", "detail": {"maxBytes": 15728640}}}
```
```json
{"error": {"code": "IMAGE_TOO_LARGE", "message": "사진의 가로·세로는 8000픽셀까지 올릴 수 있어요.", "detail": {"maxPixels": 8000}}}
```

### 2.3 설문 저장 — `PUT /api/sessions/{sessionId}/survey`
다시 보내면 덮어쓴다.
```json
{"widgets": ["todo", "dday", "calendar"], "style": "cute_3d", "mood": "bright", "comment": "두 장을 겹쳐 하트 모양 캐릭터로"}
```
| 필드 | 값 |
|---|---|
| `widgets` | `todo` \| `dday` \| `calendar` 중 1개 이상 |
| `style` | `cute_3d` \| `watercolor` \| `flat_minimal` \| `pixel` \| `custom` |
| `styleText` | `style` 이 `custom` 일 때만 필수: 사용자가 [기타] 에 적은 스타일, 1~30자, 줄바꿈 없음. 아니면 `null` 또는 생략 |
| `mood` | `bright` \| `calm` \| `lively` \| `cozy` \| `custom`. 자유 문자열은 `custom` + `moodText` 로만 받는다(안전 검사를 거치게) |
| `moodText` | `mood` 가 `custom` 일 때만 필수: [기타] 에 적은 분위기, 1~30자, 줄바꿈 없음. 아니면 `null` 또는 생략 |
| `comment` | 자유 코멘트, 300자 이하 [제안], 비어도 됨 |

[기타] 글의 규칙: 서버는 NFKC 정규화 + 앞뒤 공백 제거 뒤 검사한다. 길이 30 은 유니코드 코드 포인트 수다. 줄바꿈·줄/문단 구분자·제어 문자·서식 문자(방향 뒤집기, 폭 없는 공백 등)가 있으면 400. 프롬프트에 넣을 때는 따옴표류를 지우고 큰따옴표로 감싼다.

[기타] 입력(2026-12-20 사용자 결정): 앱의 스타일·분위기 칩 끝에 [기타] 가 있고, 누르면 작은 입력 칸이 열린다. 적은 내용이 그 항목의 값을 대체해 고정 칩과 똑같이 Brief 에 들어간다. `custom` 이 아닌데 `styleText`·`moodText` 가 오면 무시한다(저장하지 않는다).

안전 검사: `comment`·`styleText`·`moodText` 는 모두 사용자가 직접 적은 글이라 **같은 경로**(코멘트 분류기)를 거친다. 하나라도 거부되면 저장하지 않고 `422 SAFETY_REJECTED`, `detail.reason` 과 함께 `detail.field`(`comment` | `styleText` | `moodText`)를 준다. 분류기가 꺼져 있으면(Claude 키 없음, 가짜 구현) 모두 통과한다. 분류 호출이 실패하거나 시간 초과·거부되면 `502 UPSTREAM_FAILED`("잠시 후 다시 시도해 주세요.")로 저장하지 않고, 하루 Claude 호출 상한이면 `429 DAILY_LIMIT_REACHED` 다. 빈 글은 검사하지 않는다.

→ `200` 저장된 설문 그대로(`styleText`·`moodText` 포함). 오류: `400`(`detail.field`), `401`, `404`, `422 SAFETY_REJECTED`, `429 DAILY_LIMIT_REACHED`, `502 UPSTREAM_FAILED`.
```json
{"error": {"code": "INVALID_REQUEST", "message": "스타일 값을 확인해 주세요.", "detail": {"field": "style"}}}
```
```json
{"widgets": ["todo"], "style": "custom", "styleText": "크레파스 낙서", "mood": "custom", "moodText": "비 오는 오후", "comment": ""}
```
```json
{"error": {"code": "SAFETY_REJECTED", "message": "이 내용으로는 만들 수 없어요.", "detail": {"reason": "franchise_ip", "field": "styleText"}}}
```

### 2.4 라운드 시작 — `POST /api/sessions/{sessionId}/rounds`
헤더 `Idempotency-Key`. 본문:
```json
{"photoId": "pho_01", "request": "귀를 더 크게, 웃는 표정으로"}
```
- `request`: **다시 뽑기 요청 글**(2026-12-20 사용자 결정). 첫 생성에는 없다(생략 또는 `null`). 다시 뽑기는 같은 조건으로 다시 만드는 것이 아니라, 사용자가 적은 요청을 반영해 다시 만든다 — 앱은 다시 뽑기를 누르면 입력창을 띄우고, 글이 있어야 보낸다. 1~300자, 앞뒤 공백 제거.
- 요청 글은 코멘트·[기타] 글과 **같은 안전 분류기**를 거친다. 거부면 라운드를 만들지 않고 `422 SAFETY_REJECTED`(`detail.field` = `request`), 분류 실패면 `502 UPSTREAM_FAILED`. 둘 다 차감 없음.
- 반영: Brief 를 만들 때 설문·코멘트와 함께 요청 글을 넣는다(앞선 라운드 결과에 대한 사용자 피드백). 프롬프트에 들어가는 사용자 글은 따옴표류를 지우고 감싼다(2.3 [기타] 규칙과 같음). 기본 금지 항목은 항상 붙는다.
→ `202`
```json
{"roundId": "rnd_01", "status": "PENDING", "quota": {"roundsUsed": 0, "roundsMax": 5, "roundsLeft": 5, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
오류: `400`(`request` 가 300자 초과·줄바꿈 아닌 제어 문자 — `detail.field` = `request`), `401`, `404`, `422 SAFETY_REJECTED`(`detail.field` = `request`), `502 UPSTREAM_FAILED`(요청 글 분류 실패), `409 INVALID_STATE`(설문 없음, 또는 사진이 만료돼 지워짐 — "사진이 만료됐어요. 다시 올려 주세요."), `409 JOB_IN_PROGRESS`, `409 QUOTA_EXCEEDED`, `429 DAILY_LIMIT_REACHED`.
```json
{"error": {"code": "QUOTA_EXCEEDED", "message": "다시 뽑기 횟수를 모두 썼어요.", "detail": {"kind": "round"}}}
```

### 2.5 라운드 조회 — `GET /api/rounds/{roundId}`
→ `200`. 진행 중:
```json
{"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "RUNNING",
 "candidates": [{"candidateId": "can_01", "status": "SUCCEEDED", "assetUrl": "/api/assets/ast_01.png"},
                {"candidateId": "can_02", "status": "RUNNING", "assetUrl": null},
                {"candidateId": "can_03", "status": "RUNNING", "assetUrl": null}],
 "error": null,
 "quota": {"roundsUsed": 0, "roundsMax": 5, "roundsLeft": 5, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
끝남(2장 성공, 1장 실패 → 차감 1):
```json
{"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "SUCCEEDED",
 "candidates": [{"candidateId": "can_01", "status": "SUCCEEDED", "assetUrl": "/api/assets/ast_01.png"},
                {"candidateId": "can_02", "status": "SUCCEEDED", "assetUrl": "/api/assets/ast_02.png"},
                {"candidateId": "can_03", "status": "FAILED", "assetUrl": null}],
 "error": null,
 "quota": {"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
전부 실패(차감 없음):
```json
{"roundId": "rnd_01", "sessionId": "ses_01", "photoId": "pho_01", "status": "FAILED", "candidates": [],
 "error": {"code": "UPSTREAM_FAILED", "message": "캐릭터를 만들지 못했어요. 횟수는 줄지 않았어요."},
 "quota": {"roundsUsed": 0, "roundsMax": 5, "roundsLeft": 5, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
후보 `status` 는 `RUNNING` \| `SUCCEEDED` \| `FAILED` \| `REJECTED`. 성공한 후보의 PNG 는 알파 채널이 있다. 오류: `404`.

### 2.6 후보 선택 — `POST /api/sessions/{sessionId}/selection`
```json
{"candidateId": "can_02"}
```
→ `201` 캐릭터(2.9 와 같은 모양), `adoptedVersion` = 1. 다시 선택하면 새 캐릭터로 바뀌고 수정 횟수는 되돌아오지 않는다 [제안].
오류: `404`, `409 INVALID_STATE`(성공하지 않은 후보).
```json
{"error": {"code": "INVALID_STATE", "message": "아직 고를 수 없는 후보예요."}}
```

### 2.7 수정 시작 — `POST /api/characters/{characterId}/edits`
헤더 `Idempotency-Key`. 본문:
```json
{"instruction": "꼭지에 빨간 리본을 달아 줘", "baseVersion": 1}
```
`instruction` 300자 이하 [제안]. → `202`
```json
{"editId": "edt_01", "status": "PENDING", "quota": {"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
오류: `400`, `401`, `404`(캐릭터·기준 버전), `409 JOB_IN_PROGRESS`, `409 QUOTA_EXCEEDED`(`detail.kind` = `edit`), `422 SAFETY_REJECTED`, `429 DAILY_LIMIT_REACHED`, `502 UPSTREAM_FAILED`(안전 검사 호출 실패).
```json
{"error": {"code": "SAFETY_REJECTED", "message": "이 요청으로는 만들 수 없어요. 횟수는 줄지 않았어요.", "detail": {"reason": "franchise_ip"}}}
```
수정 지시를 정제하던 Sonnet 이 거부(refusal)하면 수정 작업은 `status: REJECTED`, `error.code: SAFETY_REJECTED`(차감 없음)로 끝난다(2.8 로 조회). 실패(시간 초과·5xx·깨진 출력)는 지시 원문으로 대체한다.

### 2.8 수정 조회 — `GET /api/edits/{editId}`
→ `200`
```json
{"editId": "edt_01", "characterId": "chr_01", "status": "SUCCEEDED", "baseVersion": 1, "resultVersion": 2,
 "layoutOnly": false, "error": null,
 "quota": {"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 1, "editsMax": 5, "editsLeft": 4}}
```
`resultVersion` 은 `SUCCEEDED` 일 때만 값이 있다. 새 버전은 자동으로 채택된다 [제안].
`layoutOnly` = `true` 는 "조금 작게" 같은 배치 요청이라 이미지를 만들지 않았다는 뜻이다 [예약]: `status` 는 `SUCCEEDED`, `resultVersion` 은 `null`, 차감 없음 — 앱은 크기·위치 조정 화면으로 안내한다.
실패:
```json
{"editId": "edt_01", "characterId": "chr_01", "status": "FAILED", "baseVersion": 1, "resultVersion": null, "layoutOnly": false,
 "error": {"code": "UPSTREAM_FAILED", "message": "수정하지 못했어요. 횟수는 줄지 않았어요."},
 "quota": {"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 0, "editsMax": 5, "editsLeft": 5}}
```
오류: `404`.

### 2.9 캐릭터 조회 — `GET /api/characters/{characterId}`
→ `200`
```json
{"characterId": "chr_01", "sessionId": "ses_01", "adoptedVersion": 2,
 "versions": [{"version": 1, "assetUrl": "/api/assets/ast_02.png", "baseVersion": null, "instruction": null, "createdAt": "2026-12-19T13:45:00Z"},
              {"version": 2, "assetUrl": "/api/assets/ast_07.png", "baseVersion": 1, "instruction": "꼭지에 빨간 리본을 달아 줘", "createdAt": "2026-12-19T13:47:10Z"}],
 "palette": {"primary": "#E8571E", "accent": "#5E8C3A", "background": "#FFF4E8", "text": "#3A2A20"}}
```
버전은 지워지지 않는다. `palette` 는 위젯 배경·글자색의 출발값이다(앱이 대비를 다시 검사한다). 오류: `404`.

### 2.10 채택 버전 바꾸기(되돌리기) — `PUT /api/characters/{characterId}/adopted-version`
```json
{"version": 1}
```
→ `200` 캐릭터(2.9 모양). 이미지 호출도 차감도 없다. 오류: `404`(없는 버전).
```json
{"error": {"code": "NOT_FOUND", "message": "그 버전을 찾을 수 없어요."}}
```

### 2.11 세션 조회(복원용) — `GET /api/sessions/{sessionId}`
화면을 떠났다 돌아오면 이것 하나로 어디까지 왔는지 복원한다. → `200`
```json
{"sessionId": "ses_01", "createdAt": "2026-12-19T13:41:00Z",
 "photos": [{"photoId": "pho_01"}],
 "survey": {"widgets": ["todo", "dday", "calendar"], "style": "cute_3d", "styleText": null, "mood": "bright", "moodText": null, "comment": ""},
 "rounds": [{"roundId": "rnd_01", "status": "SUCCEEDED"}],
 "activeJob": null,
 "characterId": "chr_01",
 "quota": {"roundsUsed": 1, "roundsMax": 5, "roundsLeft": 4, "editsUsed": 1, "editsMax": 5, "editsLeft": 4}}
```
`survey`·`characterId` 는 없으면 `null`. `activeJob` 은 진행 중 작업이 있을 때 `{"kind": "round" | "edit", "id": "rnd_02"}`. 오류: `404`.
```json
{"error": {"code": "NOT_FOUND", "message": "세션을 찾을 수 없어요."}}
```

### 2.12 이미지 받기 — `GET /api/assets/{assetId}.png`
→ `200 image/png`(알파 채널 있는 PNG). 업로드한 원본 사진은 이 주소로 내려주지 않는다. 오류: `404`(JSON 오류 형식).

### 2.13 구현에서 정한 규칙 (서버 A, 2026-12-20)
- **멱등 재요청**: 같은 `Idempotency-Key` 로 다시 오면 처음의 `roundId`/`editId` 와 `status: "PENDING"` 을 그대로 주고, `quota` 만 현재 값이다. 진행 상태는 조회 주소로 본다. 키는 라운드는 세션 안에서, 수정은 캐릭터 안에서 유일하고 100자 이하.
- **라운드가 `FAILED`·`REJECTED` 로 끝나면** `candidates` 는 `[]` 다(시간 초과로 닫힌 경우 먼저 끝난 후보가 있어도).
- **후보 선택**은 라운드가 끝난(`SUCCEEDED`) 뒤에만 된다. 진행 중 라운드의 먼저 끝난 후보를 고르면 `409 INVALID_STATE`.
- **`JOB_IN_PROGRESS`** 는 세션 단위로 같은 종류끼리만: 라운드끼리, 수정끼리. 라운드와 수정은 서로 막지 않는다. 둘 다 돌면 세션 조회의 `activeJob` 은 라운드.
- **수정 시작 검사 순서**: 캐릭터 404 → 키 400 → 같은 키 재요청 → 본문 400 → 기준 버전 404 → 안전 422 → 진행 중 409 → 횟수 409 → 하루 상한 429. 라운드 시작도 맨 끝이 하루 상한 429 다. 접근 코드(401)는 이 모든 검사보다 먼저다(단, 본문 JSON 이 깨졌으면 그 400 이 먼저 난다 — 요청 해석이 메서드 보안보다 앞서기 때문). 헤더 값에 비ASCII 같은 거부 문자가 있으면 400 `INVALID_REQUEST`, 접근 코드 헤더에 있으면 코드가 없는 것으로 보고 401.
- **하루 상한**: 공급자 호출(생성·편집, 재시도·실패 포함)을 서울 날짜별로 세어 DB 에 둔다. 작업 도중 상한에 닿으면 그 호출은 공급자에 나가지 않고 실패로 처리한다(라운드는 성공 장수로 판정).
- **재시도**는 라운드의 장당 1회뿐이다. 수정은 재시도하지 않는다.
- **시간 초과**는 작업을 `FAILED` 로 닫지만 이미 나간 공급자 호출을 끊지는 않는다. 늦게 온 결과는 버린다.

### 2.14 상태 확인 — `GET /api/health`
인증 없음·비용 없음. → `200 {"ok": true}`. 버전·키·경로 등 다른 정보는 넣지 않는다.

## 3. 앱이 지켜야 하는 것
- 횟수·차감을 스스로 판정하지 않는다. 버튼을 끄는 기준도 `quota.*Left` 다.
- 조회 간격 2초. `FAILED`·`REJECTED` 면 멈추고 `error.message` 를 보여 준다.
- 위젯은 이 API 를 부르지 않는다(앱이 받은 PNG 와 데이터를 넘긴다). 실기기에서 그 길이 막히면 2.12 주소를 위젯이 직접 읽는 대안을 쓴다 — 그때 이 문서를 고친다.

## 4. 이 문서에서 아직 [제안]·[예약] 인 것
| 항목 | 상태 | 언제 정해지나 |
|---|---|---|
| 작업 시간 초과 170초(이미지 응답 80초 × 2), "후보 3장 2분 안" | [제안] | 첫 실호출(GPT Image) 측정 뒤 |
| 세션당 이미지 호출 총수(재시도·실패 포함) 상한 | 없음 | 스파이크에서 실패 과금 여부 확인 뒤 |
| `analysis`, `PERSON_NOT_SUPPORTED` | 구현됨(Claude 키가 있을 때만 켜진다. HEIC 는 분석하지 않는다) | — |
| 설문·수정 코멘트의 `SAFETY_REJECTED`(분류기) | 구현됨(Claude 키가 있을 때만 켜진다). 공급자 거부(`reason: provider`)는 처음부터 있다 | — |
| `layoutOnly` | [예약] | 크기·위치 조정 화면을 구현할 때 |
| 포트 8080, 글자 수 제한(40·300), 재선택 시 수정 횟수 유지, 새 버전 자동 채택 | [제안] | 구현 중 문제가 생기면 이 문서를 먼저 고친다 |

### 2.14 Claude 연결 (서버 B, 2026-12-20)
- 공급자 선택: `app.providers.brief|classifier|analysis` = `auto`(기본) \| `real` \| `fake`. `auto` 는 `ANTHROPIC_API_KEY` 가 있으면 진짜, 없으면 가짜(Brief 는 설문 기반 기본 Brief, 분류기는 항상 허용, 분석은 `analysis: null`). 시작 로그에 포트마다 `real`/`fake` 한 줄이 나간다.
- Brief(Sonnet): 설문·코멘트·사진을 구조화 출력으로 Brief 로 만들고, 이미지 프롬프트는 코드 템플릿이 조립한다. 검증(preset·HEX·variations 3개)에 실패하면 1회 재요청, 그래도 안 되거나 호출이 막히면(시간 초과·거부·하루 상한) 기본 Brief 로 대체한다. 라운드에 저장되는 Brief JSON 의 `source` 는 `llm` 또는 `default`.
- 사진은 비전 입력으로 항상 JPEG 로 다시 인코딩해(EXIF 등 메타데이터 제거) 보내고, 긴 변은 최대 1568px 로 줄인다. HEIC 는 비전 입력이 안 돼 사진 없이 Brief 를 만든다.
- 수정 지시(Sonnet): `{editInstruction, keep, isLayoutOnly}` 구조로 정제한다. 거부(refusal)면 수정을 `SAFETY_REJECTED` 로 끝내고, 실패면 지시 원문으로 대체한다. 편집 프롬프트 끝에도 생성 때와 같은 `Avoid: …` 금지 항목을 항상 붙인다.
- 분류기 호출은 전용 시간 초과(`app.llm.classifier-timeout-sec`, 기본 15초)를 쓴다. 넘으면 fail-closed(502).
