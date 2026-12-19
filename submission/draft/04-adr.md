# ADR — 주요 기술 결정

상태: `Accepted`(확정) · `Proposed`(제안, 검증 대기) · `Pending-User`(사용자 결정 필요)

## ADR-001 플랫폼: SwiftUI + WidgetKit — Accepted
- 문제: 실제 홈 화면 위젯을 보여줄 것인가.
- 대안: ① SwiftUI+WidgetKit ② React Native/Expo ③ 모바일 웹 미리보기
- 결정: ①. 실기기 홈 화면이 가장 강한 증거, 공고 스택(Swift/SwiftUI).
- 기각: ② 위젯은 결국 Swift 네이티브 익스텐션이 필요해 계층만 늘어남. ③ 실제 위젯 아님.
- 경과: Windows 환경 확인 시 ③으로 기울었으나, MacBook 사용 가능 확인 후 ①로 변경.
- 위험: 무료 개인 팀 서명 + App Group. 완화: 위젯이 서버 URL에서 직접 이미지 수신.

## ADR-002 백엔드: Kotlin + Spring Boot 단일 앱 — Accepted
- 대안: Spring Boot(Kotlin/Java), FastAPI, Supabase Edge Function
- 결정: Kotlin + Spring Boot. 공고 스택 일치 + 사용자 Spring 경험. FastAPI 초기 제안은 공고 확인 후 철회.
- 사용자 확정 (D-01 종결).

## ADR-003 이미지 모델 — Proposed (스파이크 후 확정, D-02)
| 후보 | 장점 | 우려 |
|---|---|---|
| OpenAI GPT Image 2.5 (Edits 엔드포인트) | 입력 이미지 최대 16장, 투명 배경 지원, 멀티턴 편집 | 단가 공식 확인 필요 |
| Google Nano Banana 2.1 | 캐릭터 일관성·멀티턴 편집 강점 | 투명 배경 언급 없음 → 배경 제거 후처리 필요, SynthID 워터마크 |
| FLUX.1 Kontext Pro | 편집 일관성 특화 | 제3자 호스팅, 투명 배경 별도 |
- 제안: GPT Image 2.5를 1순위(투명 스티커가 위젯 배치의 전제), Nano Banana 2.1을 대안.
- 스파이크: 파프리카·깻잎으로 각 3장 생성 + 편집 2회 → 일관성·알파·지연·비용 기록 후 결정.
- 대안 후처리: iOS Vision 전경 분리(온디바이스)로 배경 제거 가능성 검토.

## ADR-004 LLM은 Brief까지, 프롬프트는 코드 조립 — Accepted
- 근거: 재현성, 수정 시 부분 패치, 금지 요소 강제. 자유 문장 프롬프트는 디버깅 불가.

## ADR-005 후보 3장 × 총 2라운드 — Accepted (라운드 해석 최종 확인)
- 경과: "2장 후보" → "텍스트 후보 3개" 오해 → 사용자 정정: **이미지 후보 3장**, 다시 뽑기 2라운드(다른 사진 포함).
- 차감: 1장 이상 성공 시 1라운드.

## ADR-006 수정 = 이미지 편집 API, 5회 — Accepted
- 대안: 프롬프트 재생성(캐릭터 변형) / 이미지 편집(유지) / 비 AI 조정
- 결정: 편집 API + 레이아웃성 요청은 비 AI로 라우팅. 실패 미차감, 버전 전체 보관.

## ADR-007 캘린더는 Mock Provider — Accepted
- 근거: 실제 일정(면접 등) 노출 위험, OAuth 비용. `CalendarProvider` 인터페이스로 확장 지점 유지.

## ADR-008 포토위젯 자산 미사용, 구조만 차용 — Accepted
- 근거: 공개 정보만 사용, 복제 금지. 템플릿 슬롯 구조와 일반 스타일 프리셋만 사용. 통합 지점은 문서로 설명.

## ADR-009 안전 필터 MVP — Accepted
- 공급자 필터 + Haiku 분류 + 코드 강제 negative. 자체 모델 제외.

## ADR-010 저장소: 로컬 DB + 파일 — Proposed
- 단일 머신 데모. 확장 시 S3/Firebase Storage.
