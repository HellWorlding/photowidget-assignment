# 설계 — 나만의 캐릭터 위젯 (MVP v0.1)

이 문서는 "무엇을 어떤 경계로 나눠 만들고, 누가 어느 폴더를 맡는가" 를 정한다. 주고받는 데이터의 모양은 `docs/api-contract.md` 가 정한다.
표기: **[확정]** 사용자 결정 · **[설계]** 이 문서에서 정한 것(구현 중 바꿀 수 있음, 바꾸면 여기를 먼저 고친다) · **[미확인]** 아직 해 보지 않은 것.

## 1. 원칙
1. **MVP 다.** 영상에 담길 한 줄기(사진 → 후보 3장 → 선택 → 홈 화면 위젯)가 실제로 도는 것이 목표다. 서비스 출시 품질은 목표가 아니다.
2. **끝에서 끝까지 먼저, 진짜는 나중에.** 가짜 이미지 공급자로 전체 흐름을 먼저 잇고, 그다음 진짜 모델로 바꿔 끼운다. 사용자가 화면을 일찍 본다.
3. **경계를 먼저 정하고 병렬로 만든다.** 조각끼리 만나는 곳은 인터페이스(포트)와 계약 문서뿐이다. 조각마다 자기 폴더만 고친다.
4. **정보는 글자로, 캐릭터만 그림으로.** 위젯의 할 일·날짜는 SwiftUI 가 그린다.
5. **키와 횟수는 서버에만.**

## 2. 전체 구성
```
iPhone ─────────────────────────────┐          클라우드 서버 (Spring Boot 1대) ──────────────┐
│ 앱 (SwiftUI)                      │  HTTPS   │ web        컨트롤러·오류 형식               │
│   화면 흐름 · API 클라이언트      │ ───────▶ │ session    세션·사진·설문                   │
│   공유 저장소 쓰기                │          │ quota      횟수 판정 (순수 로직)            │
│        │ App Group                │          │ job        작업 실행·상태·시간 초과         │
│ 위젯 익스텐션 (WidgetKit)         │          │ round      라운드·후보·선택·캐릭터 버전     │
│   공유 저장소 읽기 → 템플릿 렌더  │          │ brief      설문 → Brief → 프롬프트 (Claude) │
└───────────────────────────────────┘          │ image      이미지 생성·편집 (GPT Image 2.5) │
                                               │ storage    파일 · DB(H2 파일)               │
                                               └─────────────────────────────────────────────┘
```
- 서버는 클라우드에 올린다 [확정]. 어디에 올릴지와 공개 주소 보호 방법은 아직 결정 전이다(8절).
- 이미지 모델은 GPT Image 2.5 Edits [확정]. 투명 배경·지연·비용은 [미확인] — 첫 실제 호출에서 잰다.
- 위젯은 서버를 부르지 않는다. 앱이 받은 PNG 와 데이터를 공유 저장소에 쓰고 위젯은 읽기만 한다.

## 3. 서버

### 3.1 포트(인터페이스) — 조각이 만나는 곳 [설계]
| 포트 | 하는 일 | 진짜 구현 | 가짜 구현(테스트·초기 흐름용) |
|---|---|---|---|
| `BriefGenerator` | 설문 + 코멘트(+사진) → Brief | Claude Sonnet 호출 + 스키마 검증 + 1회 재요청 | 설문에서 바로 만든 기본 Brief |
| `ImageProvider.generate` | 프롬프트 + 참조 사진 → 투명 PNG 1장 | GPT Image 2.5 | 색만 다른 고정 PNG, 지연·실패를 설정으로 흉내 |
| `ImageProvider.edit` | 기준 PNG + 지시 → PNG 1장 | 같은 모델의 편집 | 고정 PNG |
| `CommentClassifier` [예약] | 코멘트 → allow / reject(사유) | Claude Haiku | 항상 allow |
| `java.time.Clock` | 지금 시각 | 시스템 시계(UTC) | 테스트가 고정한 시계 |

코드는 `server/…/port/Ports.kt`(인터페이스)와 `Fakes.kt`(가짜 구현)에 있다. `BriefGenerator` 는 프롬프트 3개와 팔레트까지 돌려주고(`GeneratedBrief`), 수정 지시를 편집 프롬프트로 바꾸는 `planEdit` 도 갖는다. `ImageProvider` 는 예외 대신 성공·거부·실패 결과를 돌려주며 한 번에 한 장만 만든다 — 재시도와 동시 실행은 작업 실행기의 일이다.

어떤 구현을 쓸지는 포트마다 설정값으로 고른다(`app.providers.brief|image|classifier=fake|real`, 기본 fake). 키가 없어도 서버는 가짜로 뜬다. 가짜 이미지 공급자는 지연(`app.fake.image-delay-ms`)과 실패(`app.fake.image-failure=none|all|first|reject`)를 흉내 낸다. 진짜 구현은 자기 폴더에서 `@ConditionalOnProperty(…, havingValue = "real")` 로 등록한다.

### 3.2 라운드 한 번의 흐름
```
POST /rounds ─▶ quota.canStartRound?  ─ 아니오 ▶ 409 QUOTA_EXCEEDED
               └ 멱등 키 본 적 있음?   ─ 예     ▶ 처음 응답 그대로
               └ 진행 중 작업 있음?    ─ 예     ▶ 409 JOB_IN_PROGRESS
               └ Round(PENDING) 저장 → 202 → 작업 실행기에 넘김
작업 실행기:   RUNNING → Brief 1번 만들기(실패하면 기본 Brief)
               → 변형 3개를 동시에 ImageProvider.generate (장당 실패 시 1회 재시도)
               → 각 PNG 알파 검사 → 자산 저장 → Candidate 갱신
               → 1장 이상 성공: SUCCEEDED + roundsUsed += 1  /  전부 실패: FAILED  /  전부 안전 거부: REJECTED
               → 90초를 넘기면 FAILED (차감 없음)
```
- 차감은 작업이 끝나는 한 곳에서만, 상태 변경과 같은 DB 트랜잭션으로 한다 [설계].
- 작업 실행기는 프로세스 안의 스레드 풀이다(큐 서버 없음). 서버가 꺼지면 진행 중 작업은 사라진다 — 다시 뜰 때 `PENDING`·`RUNNING` 으로 남은 것을 `FAILED` 로 바꾼다(차감 없음) [설계].
- 수정도 같은 실행기를 쓴다: 지시 정제 → `ImageProvider.edit` → 새 버전 저장 → `editsUsed += 1`.

### 3.3 데이터 [설계]
```
session(id, created_at, rounds_used, edits_used)
photo(id, session_id, file_id, created_at)
survey(session_id, widgets, style, mood, comment)
round(id, session_id, photo_id, status, idempotency_key, error_code, created_at, finished_at)
candidate(id, round_id, status, asset_id)
character(id, session_id, candidate_id, adopted_version, palette_json)
character_version(character_id, version, asset_id, base_version, instruction, created_at)
edit(id, character_id, status, base_version, result_version, idempotency_key, error_code, created_at, finished_at)
asset(id, file_id, width, height, has_alpha)
```
Brief JSON 은 round 에 붙여 저장한다(디버깅·수정 때 다시 쓴다). 파일은 `data/photos/`, `data/assets/` 에 서버가 만든 id 로 저장한다.

### 3.4 폴더와 주인 — 병렬 작업의 규칙
`server/src/main/kotlin/com/photowidget/server/` 아래. 한 조각은 자기 폴더와 자기 테스트 파일만 고친다.

| 폴더 | 내용 | 맡는 조각 |
|---|---|---|
| `web/`, `session/`, `storage/`, `config/` | 골격(있음) | 서버 골격 → 이후 팀장만 |
| `port/` | 3.1 의 인터페이스와 가짜 구현, 공통 값 객체(Brief 등) | 팀장(병렬 시작 전에 먼저 넣는다) |
| `quota/`, `job/`, `round/` | 횟수·상태·실행기·라운드·선택·캐릭터·수정 엔드포인트 | 서버 A |
| `brief/` | Brief 스키마·검증·프롬프트 조립·Claude 호출 | 서버 B |
| `image/` | GPT Image 2.5 생성·편집, 알파 검사 | 서버 C |

부딪히기 쉬운 공유 파일은 미리 나눠 둔다 [설계]:
- DB 스키마: `schema.sql` 한 파일 대신 `resources/schema/NN-<이름>.sql` 여러 파일을 읽게 바꾼다. 조각마다 자기 파일만 더한다.
- 설정: 조각마다 자기 설정 클래스(`@ConfigurationProperties`)를 갖고 기본값은 코드에 둔다. `application.properties` 와 `build.gradle.kts` 는 팀장만 고친다(의존성이 필요하면 보고서에 적는다).
- 오류: 조각은 `ApiException(code, …)` 을 던지기만 한다. 오류 처리기는 고치지 않는다.

## 4. iOS

### 4.1 프로젝트 [설계]
- 타깃 둘: 앱 `CharacterWidget`, 위젯 익스텐션 `CharacterWidgetExtension`. iOS 17+.
- Xcode 프로젝트 파일은 선언 파일(`ios/project.yml`)에서 생성하고 git 에 넣지 않는다(xcodegen). 이유: 여러 조각이 동시에 파일을 더해도 프로젝트 파일이 충돌하지 않는다. Xcode 27 에서 되는지는 [미확인] — 첫 iOS 조각에서 확인하고, 안 되면 Xcode 에서 직접 만든 프로젝트를 커밋하는 길로 바꾼다.
- 서명 팀과 서버 주소는 `ios/Local.xcconfig`(git 제외)에서 읽는다. 소스에 쓰지 않는다.

### 4.2 폴더와 주인
| 폴더 | 내용 | 타깃 | 맡는 조각 |
|---|---|---|---|
| `ios/Shared/` | 공유 저장소 읽기·쓰기, 위젯 데이터 모델, 색 대비 함수 | 둘 다 | iOS 뼈대(먼저) |
| `ios/Widget/` | 위젯 템플릿(할 일·디데이·캘린더), 캐릭터 슬롯, Mock 캘린더 | 위젯 | iOS A |
| `ios/App/Api/` | API 클라이언트, 계약 모양의 타입, 가짜 클라이언트 | 앱 | iOS B |
| `ios/App/Flow/` | 진입·고지·업로드·설문·생성 대기·후보·선택 | 앱 | iOS B |
| `ios/App/Home/` | 위젯 세트 미리보기, 할 일·디데이 편집, 저장 → 위젯 갱신 | 앱 | iOS C |
| `ios/App/Edit/` | 수정 화면(코멘트·칩·버전 비교·되돌리기) | 앱 | 나중(자를 후보) |

### 4.3 화면 흐름
```
진입 ─▶ 고지·동의 ─▶ 사진 고르기 ─▶ 설문 ─▶ 생성 대기 ─▶ 후보 3장 ─▶ (다시 뽑기 | 선택) ─▶ 위젯 세트 미리보기 ─▶ "홈 화면에 추가" 안내
                                              ▲                │                                   │
                                              └── 다시 뽑기 ───┘                         할 일·디데이 편집 · [수정]
```
- **생성 대기 화면** [확정]: 스피너와 함께, 올린 사진을 흐리게(블러) 깐 카드 3장을 보여 준다 — 무엇이 나올지는 모르지만 윤곽이 잡혀 가는 느낌. 후보가 한 장씩 끝날 때마다 그 카드가 선명한 결과로 바뀐다(계약의 후보별 `status` 를 쓴다). 사용자가 기다리다 떠나지 않게 하는 것이 목적이다.
- 앱을 떠났다 돌아오면 세션 조회 한 번으로 제자리를 찾는다(세션 id 만 기기에 저장).
- 실패·거부·횟수 초과는 서버의 `error.message` 를 그대로 보여 준다. 버튼을 끄는 기준은 `quota.*Left`.

### 4.4 앱 ↔ 위젯 공유 저장소 [설계]
App Group 컨테이너에 파일 두 개.
```
character.png        채택한 캐릭터(투명 PNG)
widget-data.json     {"schemaVersion":1,
                      "palette":{"background":"#FFF4E8","text":"#3A2A20","accent":"#5E8C3A"},
                      "todos":[{"id":"1","title":"물 마시기","done":false}],
                      "dday":{"title":"면접","date":"2026-12-24"},
                      "characterLayout":{"scale":1.0,"offsetX":0,"offsetY":0}}
```
- `characterLayout.offsetX`·`offsetY` 는 캐릭터 슬롯 너비·높이에 대한 비율이다(0 = 가운데, 0.1 = 슬롯 너비의 10% 오른쪽). `scale` 은 슬롯에 맞춘 크기에 곱한다.
- 템플릿 뷰(`TemplateViews.swift`)와 D-day 계산(`WidgetLogic.swift`)은 `ios/Shared/` 에 있다. 위젯과 앱의 위젯 세트 미리보기가 같은 뷰를 쓴다.
- 앱이 쓰고 `WidgetCenter.reloadAllTimelines()` 를 부른다. 위젯은 파일이 없으면 "앱에서 캐릭터를 만들어 주세요" 자리 표시를 그린다.
- 캘린더 일정은 저장소에 넣지 않는다. 위젯 안의 `MockCalendarProvider` 가 가짜 일정을 준다 [확정].
- 무료 서명에서 App Group 이 실기기에서 되는지는 [미확인]. 안 되면 위젯이 서버의 자산 주소에서 PNG 를 직접 받는다(계약 3절의 대안).

### 4.5 위젯 템플릿 [설계]
템플릿 = 레이아웃 + 데이터 슬롯 + 캐릭터 슬롯. 직접 만든다(포토위젯의 템플릿·장식을 베끼지 않는다 [확정]).
| 템플릿 | 크기 | 캐릭터 슬롯 | 데이터 슬롯 |
|---|---|---|---|
| 할 일 | medium | 왼쪽 1/3, 아래 정렬 | 오른쪽에 할 일 최대 4줄 + 남은 개수 |
| 디데이 | small | 위쪽 2/3, 가운데 | 아래에 제목 한 줄 + `D-5` |
| 캘린더 | medium | 오른쪽 1/3 | 왼쪽에 오늘 날짜 + 가짜 일정 2~3줄 |

배경색·글자색은 `palette` 에서 시작하고, 글자와 배경의 대비가 4.5:1 미만이면 글자색을 바꾼다(`Shared` 의 순수 함수).

## 5. 병렬 계획

워크트리는 `~/worktrees/photowidget_assignment/<브랜치>`. 줄기 하나 = 워크트리 하나 = 브랜치 하나 = 구현자 하나. 500줄은 기준이지 필수가 아니다 [확정].

```
0. 지금          서버 골격 재검토 → main  ·  이 설계 문서 확인
1. 팀장(짧게)    서버: port/ + 스키마 여러 파일 설정      iOS: project.yml 뼈대 + Shared/ + 빈 타깃 두 개가 시뮬레이터에서 뜨는 것
                 ── 여기서부터 동시에 ──
2. 병렬 5줄기    서버 A  quota·job·round (가짜 공급자로 계약 2.4~2.11 전부 동작)
                 서버 B  brief (Claude 호출, 키 없으면 가짜)
                 서버 C  image (GPT Image 2.5, 첫 실제 호출에서 투명 배경·지연·비용 측정)   ← 키·금액 상한 필요
                 iOS A   Widget/ 템플릿 3종 (고정 PNG 로)
                 iOS B   App/Api + App/Flow (가짜 클라이언트로)
3. 잇기          서버 A+B+C 합치기 → 클라우드 배포   ·   iOS C(Home) → 앱을 진짜 서버에 붙이기
4. 여유          수정 화면 · 사진 분석 · 코멘트 분류   (자르는 순서의 역순으로 되살림)
5. 마감 전       리허설 표 → 영상 → 1페이지 글
```

**사용자가 직접 보는 지점(빠른 피드백)**
| 지점 | 무엇을 보나 | 어디서 | 필요한 것 |
|---|---|---|---|
| F1 | 빈 앱과 위젯이 뜬다 | 시뮬레이터 | 1단계 |
| F2 | 위젯 3종에 고정 캐릭터 + 실제 할 일 글자 | 시뮬레이터 홈 화면 | iOS A |
| F3 | 사진 → 설문 → 생성 대기(블러) → 후보 → 선택, 전부 가짜 데이터 | 시뮬레이터 | iOS B |
| F4 | 같은 흐름이 로컬 서버(가짜 이미지)와 붙어서 돈다 | 시뮬레이터 + Mac | 서버 A, iOS B |
| F5 | 진짜 캐릭터 3장 | curl 또는 앱 | 서버 B·C, 키 |
| F6 | 실기기 홈 화면 위젯 + 클라우드 서버 | iPhone | 배포, 서명 |

각 줄기는 끝나면 "무엇을 어떻게 보면 되는지" 한 줄(명령 또는 화면)을 남긴다. F2·F3 은 서버 없이 먼저 볼 수 있다.

**검토 수준(MVP)**: 검토자는 차단·중요만 본다. 사소는 적어만 두고 고치지 않는다. 줄기당 검토 1회 + 수정 1회를 목표로 하고, 같은 줄기에서 왕복이 2회를 넘으면 그 줄기만 더 큰 모델로 올린다 [확정].

## 6. 테스트 [설계]
- 서버: 횟수·상태·멱등·시간 초과는 가짜 공급자와 가짜 시계로 자동 테스트한다(결과가 매번 같다). 진짜 공급자 호출은 자동 테스트에 넣지 않고 손으로 한 번 돌려 결과를 기록한다("실호출" 이라고 적는다).
- iOS: 색 대비·공유 저장소 읽기쓰기·응답 해석은 단위 테스트. 화면은 시뮬레이터에서 사용자가 본다. 실기기에서 본 것만 "실기기 확인" 이라고 적는다.

## 7. 하지 않는 것(이 설계 범위)
로그인·결제·동기화, 실제 캘린더 연동, Android, 큐 서버·여러 대 서버, CI, 24시간 자동 삭제 배치, 크기·위치 조정 화면, 시계·배터리 위젯. 수정 5회 화면·사진 분석·코멘트 분류는 4단계(여유)로 미룬다.

## 8. 아직 열려 있는 것
| 항목 | 왜 필요한가 | 누가 |
|---|---|---|
| 서버를 어느 클라우드에 올릴지 | 파일과 DB 가 남아 있어야 해서 "디스크가 유지되는 1대" 가 조건이다. 계정·비용이 든다 | 사용자 결정 |
| 공개 주소 보호 | 주소를 아는 누구나 유료 이미지 호출을 일으킬 수 있다 | 사용자 결정 |
| API 키와 금액 상한 | 서버 B·C 의 실제 호출 | 사용자 |
| 서명 팀(무료·유료), iPhone iOS 버전 | F6, App Group | 사용자 |
| 투명 배경이 모델에서 바로 나오는지, 장당 지연·비용, 실패 시 과금 | 90초·2분 기준과 호출 총수 상한 | 서버 C 의 첫 실제 호출 |
| xcodegen 이 Xcode 27 에서 되는지 | 4.1 | 1단계 |
| 업로드한 사진을 클라우드에 얼마나 두는지 | 고지 문구에 들어간다. 자동 삭제는 만들지 않으므로 "데모 뒤 직접 지움" 이 된다 | 1페이지 글에 적는다 |
