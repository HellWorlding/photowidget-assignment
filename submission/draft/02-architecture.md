# ARCHITECTURE — 나만의 캐릭터 위젯

> 초안 v0.1 · 구현: Claude Code · 공고 기술 환경(Swift/SwiftUI, Kotlin/Spring Boot)에 맞춤

## 1. 시스템 구성
```
┌──────────── iPhone ────────────┐        ┌──────── Backend (Spring Boot) ────────┐
│ App (SwiftUI)                  │ HTTPS  │ API Controller                        │
│  업로드·설문·후보·수정·미리보기 │──────▶│ SessionService / QuotaService         │
│  WidgetDataStore (App Group)   │        │ BriefService ── LLM API (Claude)      │
│        │ 공유                  │        │ ImageService ── Image API (생성·편집) │
│ Widget Extension (WidgetKit)   │        │ SafetyService                         │
│  템플릿 렌더 + 캐릭터 PNG       │        │ Job Runner (비동기)                   │
└────────────────────────────────┘        │ Storage: DB(H2/SQLite) + 로컬 파일    │
                                          └───────────────────────────────────────┘
```
각 역할을 별도 서버로 나누지 않는다. 백엔드는 단일 Spring Boot 애플리케이션.

## 2. 컴포넌트 책임
| 컴포넌트 | 책임 | 하지 않는 것 |
|---|---|---|
| App | 화면 흐름, 업로드, 폴링, 비 AI 조정, 위젯 데이터 저장 | API 키 보관, 횟수 판정 |
| Widget Extension | 템플릿 + 캐릭터 + 실제 데이터 렌더링 | 네트워크 생성 요청 |
| SessionService | 세션·사진·설문·후보·버전 상태 | AI 호출 세부 |
| QuotaService | 라운드(2)·수정(5) 카운트, 성공 시 차감, 멱등성 | |
| BriefService | 사진 분석, 설문 → Design Brief(JSON), 수정 지시 정제 | 이미지 생성 |
| ImageService | Brief → 프롬프트 조립(코드 템플릿), 생성·편집 호출, 투명 PNG 확보 | |
| SafetyService | 입력 코멘트 분류, 금지 요소 삽입, 공급자 거부 처리 | 자체 분류 모델 |
| CalendarProvider | 일정 데이터 공급 (Mock) | 실제 계정 연동 |

## 3. 데이터 흐름
```
사진 업로드 → [분석: LLM 비전] → 설문 기본값
설문+코멘트 → [Brief: LLM] → 스키마 검증 → [프롬프트 조립: 코드]
  → [이미지 API × 3 병렬] → 투명 PNG 3장 → 선택 → CharacterVersion v1
수정 코멘트 → [Safety] → [편집 지시: LLM] → [이미지 편집 API(기준 버전)] → v(n+1)
채택 버전 → App 다운로드 → App Group 저장 → WidgetCenter.reloadAllTimelines()
```

## 4. API 설계 (초안)
| 메서드 | 경로 | 설명 |
|---|---|---|
| POST | /api/sessions | 세션 생성 → sessionId |
| POST | /api/sessions/{id}/photos | multipart 업로드 → photoId, 분석 결과(설문 기본값) |
| PUT | /api/sessions/{id}/survey | 설문·코멘트 저장 |
| POST | /api/sessions/{id}/rounds | `{photoId}` + `Idempotency-Key` → 202 `{roundId}` |
| GET | /api/rounds/{roundId} | 상태, 후보 3장 URL |
| POST | /api/sessions/{id}/selection | `{candidateId}` → characterId, v1 |
| POST | /api/characters/{cid}/edits | `{instruction, baseVersion}` + `Idempotency-Key` → 202 `{editId}` |
| GET | /api/edits/{editId} | 상태, 결과 버전 |
| GET | /api/sessions/{id} | 전체 상태 + 남은 횟수 |
| GET | /api/assets/{assetId}.png | 이미지 |

오류: `409 QUOTA_EXCEEDED`, `422 SAFETY_REJECTED`(사유 코드), `502 UPSTREAM_FAILED`, `429 RATE_LIMITED`.

## 5. 상태 관리
Job(라운드/편집) 상태: `PENDING → RUNNING → SUCCEEDED | FAILED | REJECTED | CANCELLED`
- 차감 규칙: 라운드는 3장 중 **1장 이상 성공 시** 1회 차감. 편집은 SUCCEEDED 시 차감. FAILED/REJECTED는 미차감.
- 이미지 1장 실패 시 자동 재시도 1회.
- 타임아웃 90초 → FAILED.
- App은 2초 간격 폴링, 화면 이탈 후 복귀 시 세션 조회로 복원.

## 6. 데이터 모델
```
Session(id, createdAt, roundsUsed, editsUsed, status)
Photo(id, sessionId, path, analysisJson, expiresAt)
Survey(sessionId, purpose, widgets[], style, mood, comment)
Brief(id, sessionId, version, json, parentBriefId)
Round(id, sessionId, photoId, status, idempotencyKey)
Candidate(id, roundId, assetId, briefId, prompt, model, costEstimate, status)
Character(id, sessionId, selectedCandidateId, adoptedVersion)
CharacterVersion(id, characterId, version, assetId, baseVersion, instruction, status)
Asset(id, path, mime, width, height, hasAlpha)
```

## 7. 위젯 렌더링
- 템플릿 = 레이아웃 + 데이터 슬롯 + **캐릭터 슬롯**(위치·크기·안전 영역). 직접 제작 3종:
  - 할 일 (medium): 캐릭터 좌측/우하단, 목록 우측
  - 디데이 (small): 캐릭터 상단, 숫자 하단
  - 캘린더 (medium): 캐릭터 우측, 오늘 일정 2~3개 (MockCalendarProvider)
- 색: Brief 팔레트(또는 캐릭터 대표색)에서 배경/글자색 결정, 대비 4.5:1 미만이면 글자색 자동 반전.
- 날짜·할 일·일정은 SwiftUI Text로 그린다. 이미지에 굽지 않는다.
- App ↔ Widget 공유: App Group 컨테이너(PNG + JSON). **위험**: 무료 개인 팀 서명에서 App Group 동작은 실기기에서 확인 필요 → 실패 시 대안: 위젯이 백엔드 URL에서 PNG를 받아 타임라인 생성.
- 할 일 체크: iOS 17 인터랙티브 위젯(App Intents)은 Could.

## 8. 보안
- 키: 서버 환경변수. `.env` 커밋 금지, 앱 번들 검사(AC9).
- 사진: 업로드 시 고지·동의, 24시간 후 삭제 배치, 로그에 이미지·개인정보 미기록.
- 공급자 호출 시 사용자 식별자는 해시값만 전달.
- 데모 네트워크: 같은 Wi-Fi에서 Mac LAN IP 또는 터널. 디버그 빌드에 한해 ATS 예외.

## 9. 비용
- 세션 상한: 이미지 11회(후보 6 + 수정 5) + LLM 소량. 단가는 모델 확정 후 기입.
- 중복 과금 방지: Idempotency-Key, 진행 중 동일 요청 거부.
- 비 AI 조정은 서버 호출 없음.

## 10. 기술 스택
| 영역 | 선택 | 근거 |
|---|---|---|
| iOS | SwiftUI + WidgetKit, iOS 17+ | 실제 홈 화면 위젯, 공고 스택 |
| Backend | Spring Boot (**Kotlin 제안**, Java 대체 가능 — 사용자 결정 D-01) | 공고 스택, 사용자 주력 |
| DB | H2(file) 또는 SQLite | 단일 머신 데모, 설치 최소 |
| LLM | Claude (Brief: Sonnet, 분류: Haiku) | 구조화 출력, 사용자 생태계 |
| Image | ADR-003 참조 (스파이크 후 확정) | |
