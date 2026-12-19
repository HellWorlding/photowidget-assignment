# 검토: 업로드 방어 (feat/server/upload-guards)

- 범위: `git diff feat/server/survey-custom...HEAD` (2eb1048 계약 문서, 08f5706 구현)
- 사양: `docs/api-contract.md` 1.1 표(413 15MB, 422 `IMAGE_TOO_LARGE`), 2.2 업로드 방어 문단
- 구현자 보고서는 읽지 않았다(지시에 따라 diff·사양·실행 결과만으로 판단).

## 차단
없음.

## 중요

### I-1. JPEG: SOF 를 처음 것만 봐서, 앞에 작은 가짜 SOF 를 넣으면 8000 상한을 통과한다
- 위치: `server/src/main/kotlin/com/photowidget/server/storage/ImageDimensions.kt:43-46` (첫 SOFn 에서 바로 `return`)
- 문제: SOS 앞에 SOF0(100x100) 세그먼트를 하나 더 넣으면 서버는 100x100 으로 판정해 `201` 로 저장한다. 같은 파일을 Apple ImageIO(`sips`)와 Pillow 는 **9000x9000** 으로 읽는다(둘 다 마지막 SOF 를 쓰는 것으로 보임). libjpeg(`djpeg`)는 "two SOF markers" 로 거절한다. 디코더마다 어느 SOF 를 쓰는지 달라서, 서버 판정과 실제로 디코딩되는 크기가 어긋난다.
- 재현(직접): `sips -z 9000 9000` 으로 만든 JPEG(3.5MB) 그대로 올리면 `422 IMAGE_TOO_LARGE`. SOI 바로 뒤에 SOF0(100x100) 17바이트를 넣은 파일은 `201` 로 저장됐다. `sips -g pixelWidth` 는 9000x9000, Pillow `Image.open().size` 는 (9000, 9000).
- 영향: 이 서버는 업로드 사진을 디코딩하지 않는다. 바이트를 그대로 Brief·이미지 공급자에게 넘긴다(`RoundRunner.kt` `photo.bytes`). 그래서 피해는 공급자 쪽의 큰 디코딩, 또는 그 호출의 실패로 끝난다. 사용자가 일부러 만든 파일이어야 하므로 차단으로 보지는 않았다. 다만 사양 "가로·세로 8000 초과 거절"을 손쉽게 우회한다.
- 제안: SOS(0xDA)가 나올 때까지 계속 읽어, SOF 가 둘 이상이면 `null`(415)로 처리한다(libjpeg 와 같은 정책). 아니면 모든 SOF 의 최댓값으로 판정한다. 테스트에 "작은 SOF + 큰 SOF" 사례를 추가한다.

### I-2. HEIC: 큰 `ispe` 를 지우거나 줄이면 통과한다 (확인 필요 — 디코더별 결과)
- 위치: `ImageDimensions.kt:72-90` (`ipco` 안 모든 `ispe` 의 최댓값만 본다. `ipma`·`pitm`·`grid` 와는 대조하지 않는다)
- 재현(직접): `sips` 로 만든 8001x8001 HEIC(그리드, 타일 `ispe` 896x1024 + 그리드 `ispe` 8001x8001)를 고쳐 봤다. (a) 그리드 `ispe` 의 타입 바이트를 바꿔 없애거나 (b) 그 값을 100x100 으로 줄였다. 두 경우 모두 서버는 `201` 로 저장했다(판정은 타일 크기 896x1024 또는 100x100).
- 결과: Apple ImageIO(`sips`)는 고친 파일 둘 다 열지 못했다(크기 `<nil>`, 변환 실패). 이 경로로는 큰 디코딩이 일어나지 않았다. libheif 등 다른 디코더가 `grid` 의 output_width/height 나 HEVC SPS 크기를 믿고 디코딩하는지는 이 Mac 에 도구가 없어 **확인하지 못했다**. 헤더만 보는 방식에서는 `ispe` 와 SPS 의 불일치를 막을 수 없다는 점은 설계상 한계다.
- 제안: MVP 에서는 문서(2.2)에 "HEIC 는 `ispe` 신뢰. 비정상 파일은 하류 디코더가 거절" 같은 한계를 한 줄 적는 정도로 충분하다. 강화하려면 `pitm` 의 주 항목에 `ipma` 로 연결된 `ispe` 가 없으면 415 를 내고, `grid` 항목이면 `idat` 의 output 크기도 함께 검사한다.

## 사소
- 거절 때 저장하지 않는 동작은 코드 순서(`SessionService.kt:50-52` 가 `savePhoto` 보다 앞)로만 보장된다. 이를 확인하는 테스트는 없다. 이번 실행에서는 저장된 파일 수가 201 응답 수와 같았다(직접 확인).
- 15MB 를 넘는 정상 사진(예: 7999x8000 PNG 24MB)은 413 이다. 사양대로지만, iOS 에서 업로드 전에 압축하는지는 iOS 쪽 확인 대상이다.

## 실파일 결과 (bootRun :18111 + curl 직접 확인, 이 Mac 의 sips/cjpeg 로 생성)

| 파일 | 실제 크기(px) / 바이트 | 서버 판정 | 응답 |
|---|---|---|---|
| p.heic (paprika → sips heic, 그리드 + 512 타일 + irot) | 1932x2576 / 248KB | 통과 | 201 |
| q.heic (perilla → heic) | 496x403 / 24KB | 통과 | 201 |
| sq8000.heic (그리드, 타일 896x1024) | 8000x8000 / 1.0MB | 통과 | 201 |
| sq8001.heic (그리드) | 8001x8001 / 982KB | 거절 | 422 IMAGE_TOO_LARGE (JSON 확인) |
| wide8100.heic / tall8100.heic | 8100x100 / 100x8100 | 거절 | 422 / 422 |
| sq8000.jpg | 8000x8000 / 3.4MB | 통과 | 201 |
| wide8100.jpg / tall8100.jpg | 8100x100 / 100x8100 | 거절 | 422 / 422 |
| prog.jpg (cjpeg -progressive, SOF2) | 1932x2576 | 통과 | 201 |
| progwide.jpg (프로그레시브) | 8100x100 | 거절 | 422 |
| paprika.jpg / perilla.jpeg 원본 | 1932x2576 / 496x403 | 통과 | 201 / 201 |
| e8000.png | 8000x10 | 통과 | 201 |
| wide8100.png | 8100x100 | 거절 | 422 |
| ok.png | 7999x8000 / 24MB | 크기 초과 | 413 |
| big9000.jpg | 9000x9000 / 3.5MB | 거절 | 422 |
| **fakesof.jpg** (big9000 + 앞에 가짜 SOF 100x100) | ImageIO·Pillow 9000x9000 | **통과(우회)** | **201** — I-1 |
| **noispe.heic** (sq8001 의 그리드 ispe 제거) | 그리드 8001x8001 | 통과(타일 896x1024 로 판정) | 201 — I-2, sips 는 열지 못함 |
| **smallispe.heic** (그리드 ispe 를 100x100 으로) | 그리드 8001x8001 | 통과 | 201 — I-2, sips 는 열지 못함 |
| neg.heic (ispe 0x80000000x100) | 조작 | 거절(부호 넘침 없음, Long) | 422 |
| ffff.heic (ispe 0xFFFFFFFF²) | 조작 | 거절 | 422 |
| neg.png (IHDR 0x80000000x1) | 조작 | 거절 | 422 |
| outside.heic (ispe 가 meta 밖 최상위) | 조작 | 크기 못 읽음 | 415 |
| bomb.heic (ipco 안 8바이트 박스 190만 개, 15.2MB) | 조작 | 통과(ispe 100) | 201, 0.19s |
| jbomb.jpg (빈 APP0 350만 개, 14MB) | 조작 | 통과(SOF 100) | 201, 0.13s |
| exact15.jpg (15,728,640 B) | 1932x2576 | 통과 | 201 |
| over15.jpg (15,728,641 B) | — | 멀티파트 거절 | 413 FILE_TOO_LARGE, detail.maxBytes 15728640 (JSON 확인) |
| 16m.jpg (16 MiB) | — | 멀티파트 거절 | 413 FILE_TOO_LARGE (JSON 확인) |

- 아이폰식 HEIC(`hvcC` + 그리드 + `irot` + `pixi`/`colr`)는 그리드 `ispe` 를 맞게 읽었다. 경계 8000 은 통과, 8001 은 거절.
- 파서 견고성(코드 검토와 위 실행 결과): 모든 읽기를 `IndexOutOfBounds` 로 잡는다. 박스·세그먼트는 매번 8/2바이트 이상 전진한다. 64비트 크기가 음수가 되면 `size < header` 로 멈춘다. `u32` 는 `Long` 이라 부호 넘침이 없다. 중첩은 4단 고정이라 바이트당 방문이 최대 4회다. 무한 루프나 시간 폭탄은 재현되지 않았다.
- 거절 때 저장 안 함: 실행 뒤 `data/photos` 의 파일 수가 201 응답 수와 같았다(직접 확인).

## 테스트
- `cd server && ./gradlew test --rerun-tasks` → 종료 0, 75개 통과(건너뜀 0, 실패 0, 오류 0). 결과 XML 을 집계했다.
- 공백: SOF 여러 개(I-1), ispe 없는 그리드나 ispe 조작(I-2), 거절 때 파일 미저장, 15MB 정확히 경계(HTTP).

차단 0건
