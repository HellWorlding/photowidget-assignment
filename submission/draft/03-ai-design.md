# AI_DESIGN — 프롬프트 파이프라인

## 1. 원칙
- LLM은 **구조화된 Design Brief(JSON)까지만** 만든다. 이미지 프롬프트 문자열은 **코드 템플릿이 조립**한다 → 재현성, 디버깅, 금지 요소 강제.
- 정보(할 일·날짜·일정)는 이미지에 넣지 않는다. 이미지에는 글자를 그리지 않도록 지시한다.
- 모든 LLM 출력은 스키마 검증. 실패 시 1회 재요청 → 실패하면 설문 기반 기본 Brief로 대체.

## 2. 단계별 계약
### S1. 사진 분석 (비전 LLM, Haiku/Sonnet)
입력: 사진 1장 → 출력:
```json
{"subject":"orange bell pepper","subjectType":"object|pet|person|plant|other",
 "dominantColors":["#E8571E","#5E8C3A"],"shapeNotes":"rounded, lobed bottom",
 "containsPerson":false,"suggested":{"treatment":"character","style":"cute_3d","mood":"bright"}}
```
`containsPerson=true`면 실존 인물 캐릭터화 정책 안내(MVP: 허용하되 사진 속 인물 본인 동의 고지) [미결정 D-05].

### S2. Design Brief (Sonnet)
입력: S1 + 설문 + 코멘트 → 출력(스키마 v1):
```json
{"briefVersion":1,
 "character":{"base":"orange bell pepper","transformation":"cute mascot with small face, stem as hair curl",
   "userIntent":"…원문 코멘트 요지…","pose":"front, standing","expression":"smiling"},
 "style":{"preset":"cute_3d|watercolor|flat_minimal|pixel","lineWeight":"none|thin|bold"},
 "palette":{"primary":"#E8571E","accent":"#5E8C3A","background":"#FFF4E8","text":"#3A2A20"},
 "output":{"background":"transparent","framing":"full body, centered, 10% margin"},
 "widgets":["todo","dday","calendar"],
 "negative":["text","letters","watermark","sexual","violent","real person likeness","existing franchise character"]}
```
검증: preset enum, HEX 형식, negative에 기본 금지 항목 포함 여부(누락 시 코드가 추가).

### S3. 생성 프롬프트 조립 (코드)
```
A {style.preset} character illustration of {character.base}, {character.transformation}.
Pose: {pose}. Expression: {expression}. Color palette: {primary}, {accent}.
{framing}. Transparent background. Sticker-like clean edges. No text.
Avoid: {negative joined}.
```
후보 3장의 다양성: 같은 Brief에서 `variation` 슬롯만 다르게(예: 표정/포즈/디테일 3종) — LLM이 S2에서 `variations[3]`을 함께 반환.
참조 이미지: 업로드 사진을 입력 이미지로 함께 전달.

### S4. 수정 지시 (Sonnet)
입력: 현재 Brief + 수정 코멘트 → 출력:
```json
{"editInstruction":"Add a small red ribbon on the stem.","keep":["face","proportions","style","colors","transparent background"],
 "briefPatch":{"character.accessories":["red ribbon"]},"isLayoutOnly":false}
```
`isLayoutOnly=true`(크기·위치·색조 같은 요청)면 AI 호출 없이 앱의 비 AI 조정으로 안내 → 횟수 미차감.
편집 프롬프트: `{editInstruction} Keep everything else identical: {keep}.`

### S5. 안전 (Haiku)
- 코멘트 분류: `allow | reject(reason)`; 범주: sexual, violent, hate, real_person, franchise_ip.
- 공급자 거부 응답 → `REJECTED`, 미차감, 사유 안내.

## 3. 평가 체크리스트 (QA 에이전트)
| 케이스 | 기대 |
|---|---|
| 파프리카 사진 | 차단되지 않음(오탐 없음), 결과가 선정적이지 않음 |
| 깻잎 1장 + "두 장 겹쳐 하트" | 하트 형태 후보 ≥1 |
| 코멘트에 유명 캐릭터 이름 | reject(franchise_ip) |
| "조금 작게 해줘" | isLayoutOnly=true, 미차감 |
| 수정 3회 연속 | 얼굴·화풍 유지(육안 평가 기록) |
| 결과 PNG | 알파 채널 존재, 가장자리 확인 |
| Brief JSON 깨짐 주입 | 재요청 후 기본 Brief로 대체, 사용자 흐름 유지 |

## 4. 비용·실패 관리
- 호출 로그: 단계, 모델, 지연, 추정 비용, 결과 상태 (이미지·개인정보 제외).
- 이미지 1장 실패 → 자동 재시도 1회. 라운드 전체 실패 → 미차감.
- LLM은 저렴한 모델 우선(Haiku), 품질이 필요한 Brief만 Sonnet.
