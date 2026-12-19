# 나만의 캐릭터 위젯

사진 한 장으로 AI 캐릭터를 만들고, 그 캐릭터가 들어간 **할 일·디데이·캘린더 위젯**을 iPhone 홈 화면에 올리는 앱입니다.
PhotoWidget 채용연계형 인턴 사전 과제로 만들었습니다.

**흐름:** 사진 고르기(위치·확대 조정) → 원하는 스타일·분위기 고르기 → AI 후보 3장 → 1장 선택(다시 뽑기 최대 5회, 요청 글 입력) → 말로 수정(5회) → 위젯 세트

## 구성
| 폴더 | 내용 |
|---|---|
| `ios/` | SwiftUI 앱 + WidgetKit 위젯 (iOS 17+) |
| `server/` | Kotlin + Spring Boot 서버. Claude(Brief·안전 분류·사진 분석), OpenAI 이미지(투명 PNG) |
| `deploy/` | AWS Lightsail 배포 스크립트 |
| `docs/` | API 계약, 설계 |
| `submission/` | 제출 문서 묶음: 결정·기술 스택 보고서, 1페이지 글, 초안 PRD·아키텍처·AI 설계·ADR·인계 문서, 검토 보고서 |
| `logs/redacted/` | AI 대화 기록(키·접근 코드·개인 정보는 가림) |

처음 보시는 분은 [`submission/README.md`](submission/README.md) → [`submission/report.md`](submission/report.md) 순서로 읽으시면 됩니다.
실행 방법은 [`server/`](server), [`ios/README.md`](ios/README.md), [`deploy/README.md`](deploy/README.md)에 있습니다.
