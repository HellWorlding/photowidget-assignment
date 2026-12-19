# 검토: 서버 A 라운드·횟수·수정 (feat/server/rounds)

검토 범위: `git diff main...HEAD` (커밋 8798508, 22d10e9, 8b04e79, 695a660). 사양: `docs/api-contract.md`(2.13 포함), `docs/design.md` 3절.
참고: `git diff main..HEAD`(점 2개)에 보이는 `ios/` 삭제 20여 파일은 이 브랜치의 변경이 아니다. 브랜치를 딴 뒤 main 이 앞서 나간 부분이다(점 3개 diff 에는 없다). 병합할 때 rebase나 merge 를 하면 사라진다.

## 차단
없음.

## 중요
없음.

## 사소 (눈에 띈 것만)
- `round/RoundService.kt:40`, `round/EditService.kt:56`: "진행 중 409 → 횟수 → 삽입" 을 원자적으로 만드는 것은 JVM 안의 `synchronized(lock)` 뿐이다. DB 에는 이를 지키는 제약(세션당 활성 라운드 1개를 막는 유일 제약 등)이 없다. 서버가 한 프로세스인 MVP 에서는 문제없다. 직접 재현해 확인했다(아래 R1–R3). 다만 프로세스가 둘이 되면 상한 2 를 넘을 수 있다. 정확성은 읽는 순서에도 기대고 있다. `activeRoundId` 를 읽은 **다음에** `quotas.of` 를 읽고, 차감은 `finishRound` 와 한 트랜잭션에서 커밋된다. 이 순서를 뒤집으면 경쟁이 생긴다. 이 점을 주석으로 남기기를 제안한다.
- `job/JobExecutor.kt:38`: 시간 초과가 나도 작업 스레드를 끊지 않는다(계약 2.13 에 명시돼 있음). 실제 공급자에 HTTP 타임아웃이 없으면 가상 스레드가 계속 쌓인다. 실제 어댑터를 넣는 조각에서 HTTP 타임아웃이 있는지 확인이 필요하다.
- `round/StartupSweeper.kt:20`: `ApplicationRunner` 는 내장 서버가 요청을 받기 시작한 뒤에 돈다. 그래서 재시작 직후 아주 짧은 순간에는 남은 RUNNING 라운드 때문에 409 JOB_IN_PROGRESS 가 날 수 있다(추정, 영향 미미).
- `round/RoundRunner.kt:87`, `round/EditService.kt:107`: 시간 초과 뒤 늦게 온 성공 결과도 `files.putAsset` 으로 디스크에 먼저 쓴다. DB 에는 반영되지 않으므로 고아 자산 파일만 남는다. 응답·차감에는 영향이 없다.
- `round/EditService.kt:53`: 코멘트 분류(LLM 호출)가 횟수 검사보다 먼저 돈다. 횟수를 다 쓴 뒤에도 요청마다 분류 비용이 든다. 이 순서는 계약 2.13 과 같으므로 기록만 남긴다.
- 동시성 테스트가 자동 테스트에 없다. R1–R3 은 손으로만 확인했다.

## 직접 재현 (bootRun, 별도 data-dir, 포트 18089. 띄운 프로세스는 모두 종료함)
- R1: 같은 세션에서 키가 다른 라운드 시작 5개를 동시에 보냄(`--app.fake.image-delay-ms=2000`) → 202 1건, 409 JOB_IN_PROGRESS 4건(jobId 같음).
- R2: 같은 키(`same2`) 5개 동시 → 5건 모두 202, 같은 roundId. 이어서 라운드가 끝나는 순간을 가로지르도록 0.1초 간격으로 키가 다른 요청 70개를 보냄 → 70건 모두 409. 끝에 `rounds` 2개 SUCCEEDED, `roundsUsed: 2`, `roundsLeft: 0`. 상한을 넘지 않았다.
- R3: 캐릭터 선택 뒤 0.15초 간격으로 키가 다른 수정 120개 → 202 5건, 나머지 409. `editsUsed: 5`, 버전 [1..6], adoptedVersion 6.
- R4: 시간 초과와 정상 완료의 경쟁. `--app.fake.image-delay-ms=1000 --app.job.timeout-ms=2215`(가장 긴 후보 2200ms 와 같은 수준)로 세션 40개에서 라운드를 동시에 시작 → `18 FAILED 0`, `22 SUCCEEDED 1`. FAILED 인데 차감된 것, SUCCEEDED 인데 차감 0 인 것, RUNNING 에 멈춘 것은 없었다. 로그에 예외도 없었다. (timeout 2200 으로 돌린 판은 30건 모두 `FAILED 0`.)

## 코드로 확인한 경쟁 경로
- 두 후보가 동시에 끝날 때: 후보는 각자 `finishCandidate`(조건 `status='RUNNING'`)만 하고, 라운드 종료와 차감은 `join` 뒤 `finish` 한 곳에서만 일어난다. 이중 차감 경로가 없다.
- 시간 초과와 완료의 경쟁: `finishRound`(`status='RUNNING'`)와 `failRound`(`status IN (PENDING,RUNNING)`)가 같은 행을 놓고 다투는 조건부 UPDATE다. 차감은 `finishRound` 가 1행을 바꿨을 때만, 같은 트랜잭션에서 한다. 늦게 온 후보와 수정 결과는 조건부 UPDATE 가 0행이 되어 버려진다(R4 와 일치).
- 세션 경계: 라운드 시작은 `photoIds(sessionId)` 로, 선택은 `round.sessionId != sessionId` 일 때 404 로, 수정은 `versionAsset(characterId, base)` 로 막는다. 사진·자산 파일 이름은 서버가 만든 id 와 `validId` 를 거친 값뿐이라 경로 탈출 입력이 없다.
- 응답 모양: 2.4–2.11 과 대조했고, 2.13 규칙(멱등 재요청 PENDING, FAILED/REJECTED 이면 candidates 빈 배열, 선택은 SUCCEEDED 라운드만 가능)과도 맞는다.

## 불변식 대조표
| 불변식 | 코드 위치 | 테스트 | 판정 |
|---|---|---|---|
| I-1 성공 2회 뒤 409 QUOTA_EXCEEDED, roundsUsed 2 유지(다른 사진 포함) | RoundService.kt:44-46, Quota.kt:13 | RoundsTest:220, 손 재현 R2 | 통과 |
| I-2 1장 이상 성공해야 1회 차감, 전부 실패·거부면 0 | RoundRunner.kt:105-115 | RoundsTest:231,242,255 | 통과 |
| I-3 성공 수정 5회 뒤 거부, editsUsed 5 유지. 실패·거부는 0 | EditService.kt:58-59, 128-136 | RoundsTest:424,434, R3 | 통과 |
| I-4 같은 키면 같은 id, 공급자 호출 늘지 않음. 진행 중 새 요청은 409 | RoundService.kt:41-45, EditService.kt:44,56-58, uq_round_key/uq_edit_key | RoundsTest:286,301,468, R1·R2 | 통과 (동시 요청은 손 재현만) |
| I-6 시간 초과면 FAILED, 차감 0 | JobExecutor.kt:38, RoundRepository.failRound/failEdit | RoundsTest:333, R4 | 통과 (수정 시간 초과 테스트 없음, 코드상 같은 구조) |
| I-9 후보 PNG 알파 채널 | Alpha.kt, RoundRunner.kt:84, EditService.kt:106 | RoundsTest:276 | 통과 |
| I-11 layoutOnly 는 이미지 호출 없이, 차감 0 | EditService.kt:101, 131 | RoundsTest:448 | 통과 |
| I-12 응답·로그에 키·이미지 바이트·서버 경로 없음 | 로그는 예외 클래스 이름만, 응답은 assetUrl 뿐, briefJson 비노출 | 직접 테스트 없음 | 통과 (코드 확인) |
| 차감은 끝나는 한 곳에서, 상태 변경과 같은 트랜잭션 | RoundRunner.finish, EditService.finish | 간접(I-2, I-3) | 통과 |

## 테스트 결과
`cd server && ./gradlew test --rerun-tasks` → `BUILD SUCCESSFUL in 11s`

차단 0건
