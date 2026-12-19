import XCTest

final class AdjustTests: XCTestCase {
    func testLayoutValuesAreClamped() {
        var d = WidgetData.sample
        AdjustLogic.setScale(5, in: &d); XCTAssertEqual(d.characterLayout.scale, 1.4)
        AdjustLogic.setScale(0.1, in: &d); XCTAssertEqual(d.characterLayout.scale, 0.6)
        AdjustLogic.setOffset(x: 1, y: -1, in: &d)
        XCTAssertEqual(d.characterLayout.offsetX, 0.3); XCTAssertEqual(d.characterLayout.offsetY, -0.3)
        AdjustLogic.setScale(1.2, in: &d); AdjustLogic.setOffset(x: 0.1, in: &d)
        XCTAssertEqual(d.characterLayout, .init(scale: 1.2, offsetX: 0.1, offsetY: -0.3))
    }

    func testBackgroundLevel() {
        XCTAssertEqual(AdjustLogic.background(base: "#CFE6FA", level: 0.5), "#CFE6FA")
        XCTAssertEqual(AdjustLogic.background(base: "#CFE6FA", level: 0), "#000000")
        XCTAssertEqual(AdjustLogic.background(base: "#CFE6FA", level: 1), "#FFFFFF")
        XCTAssertEqual(AdjustLogic.background(base: "엉터리", level: 0.2), "엉터리")
    }

    func testDarkBackgroundKeepsTextReadable() {
        var d = WidgetData.sample
        AdjustLogic.setBackground(base: "#CFE6FA", level: 0.1, in: &d)
        let t = ColorContrast.readableText(text: d.palette.text, background: d.palette.background)
        XCTAssertGreaterThanOrEqual(ColorContrast.ratio(t, d.palette.background)!, 4.5)
    }

    func testResetRestoresLayoutAndBackground() {
        var d = WidgetData.sample
        AdjustLogic.setScale(1.3, in: &d); AdjustLogic.setOffset(x: 0.2, y: 0.2, in: &d)
        AdjustLogic.setBackground(base: "#CFE6FA", level: 0.3, in: &d)
        AdjustLogic.reset(&d, background: "#FFF4E8")
        XCTAssertEqual(d, WidgetData.sample)
    }

    @MainActor func testModelSavesOnlyWhenAsked() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("adj-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let store = SharedStore(directory: dir)
        try store.writeData(.sample); try store.writeCharacter(Data([1]))
        AdjustLogic.writeOriginalBackground("#FFF4E8", in: store)
        var reloads = 0
        let m = HomeModel(store: store, reload: { reloads += 1 })
        m.adjust(save: false) { AdjustLogic.setScale(1.3, in: &$0) }
        XCTAssertEqual(m.data?.characterLayout.scale, 1.3)
        XCTAssertEqual(store.readData()?.characterLayout.scale, 1.0)   // 아직 저장 전
        XCTAssertEqual(reloads, 0)
        m.flush()
        XCTAssertEqual(store.readData()?.characterLayout.scale, 1.3)
        XCTAssertEqual(reloads, 1)
        m.adjust(save: true) { AdjustLogic.setBackground(base: "#CFE6FA", level: 0.5, in: &$0) }
        XCTAssertEqual(store.readData()?.palette.background, "#CFE6FA")
        XCTAssertEqual(m.originalBackground, "#FFF4E8")
    }
}

final class DateLabelTests: XCTestCase {
    func testKoreanDateLabel() {
        var cal = Calendar(identifier: .gregorian); cal.timeZone = TimeZone(identifier: "Asia/Seoul")!
        let sat = cal.date(from: DateComponents(year: 2026, month: 12, day: 19, hour: 9))!
        XCTAssertEqual(WidgetLogic.dateLabel(sat, calendar: cal), "12월 19일 (토)")
        let sun = cal.date(from: DateComponents(year: 2026, month: 1, day: 4, hour: 9))!
        XCTAssertEqual(WidgetLogic.dateLabel(sun, calendar: cal), "1월 4일 (일)")
    }
}

final class AnalysisTests: XCTestCase {
    private let base = Survey(widgets: WidgetKind.allCases, style: .cute_3d, mood: "bright", comment: "")

    func testDecodesUploadWithAndWithoutAnalysis() throws {
        let none = try JSONDecoder().decode(PhotoUploaded.self, from: Data(#"{"photoId":"pho_01","analysis":null}"#.utf8))
        XCTAssertNil(none.analysis)
        let json = ##"{"photoId":"pho_01","analysis":{"subject":"orange bell pepper","subjectType":"object","dominantColors":["#E8571E"],"suggested":{"style":"watercolor","mood":"cozy"},"containsPerson":false}}"##
        let a = try JSONDecoder().decode(PhotoUploaded.self, from: Data(json.utf8)).analysis
        XCTAssertEqual(a?.subject, "orange bell pepper"); XCTAssertEqual(a?.suggested.mood, "cozy")
        XCTAssertNil(try JSONDecoder().decode(PhotoUploaded.self, from: Data(#"{"photoId":"p"}"#.utf8)).analysis)
    }

    private func analysis(style: String, mood: String) -> PhotoAnalysis {
        .init(subject: "주황 파프리카", subjectType: "object", dominantColors: [], suggested: .init(style: style, mood: mood), containsPerson: false)
    }

    func testAppliesSuggestion() {
        let r = SurveyHint.apply(analysis(style: "watercolor", mood: "cozy"), to: base)
        XCTAssertEqual(r?.survey.style, .watercolor); XCTAssertEqual(r?.survey.mood, "cozy")
        XCTAssertEqual(r?.note, "사진을 보고 골라 봤어요: 주황 파프리카")
    }
    func testNilAnalysisKeepsDefaults() { XCTAssertNil(SurveyHint.apply(nil, to: base)) }
    func testValuesOutsideEnumAreIgnored() {
        let r = SurveyHint.apply(analysis(style: "oil_painting", mood: "cozy"), to: base)
        XCTAssertEqual(r?.survey.style, .cute_3d); XCTAssertEqual(r?.survey.mood, "cozy")
        XCTAssertNil(SurveyHint.apply(analysis(style: "custom", mood: "custom"), to: base))
        XCTAssertNil(SurveyHint.apply(analysis(style: "x", mood: "y"), to: base))
    }
    func testCustomChoiceIsKept() {
        var s = base; s.style = .custom; s.styleText = "크레파스"
        let r = SurveyHint.apply(analysis(style: "pixel", mood: "calm"), to: s)
        XCTAssertEqual(r?.survey.style, .custom); XCTAssertEqual(r?.survey.mood, "calm")
    }

    func testPersonRejectionMapping() async throws {
        let api = FakeApi()
        await api.setPerson(true)
        let sid = try await api.createSession().sessionId
        do {
            _ = try await api.uploadPhoto(sessionId: sid, data: Data([1]), filename: "a.jpg", mimeType: "image/jpeg")
            XCTFail("거절돼야 한다")
        } catch {
            XCTAssertEqual((error as? ApiError)?.status, 422)
            XCTAssertEqual((error as? ApiError)?.code, "PERSON_NOT_SUPPORTED")
            XCTAssertTrue(PhotoRejection.notice(for: error)?.contains("사람이 찍힌") == true)
        }
        let body = Data(#"{"error":{"code":"PERSON_NOT_SUPPORTED","message":"사람 사진은 안 돼요"}}"#.utf8)
        XCTAssertEqual(PhotoRejection.notice(for: ApiError.from(status: 422, body: body)), "사람 사진은 안 돼요")
        XCTAssertNotNil(PhotoRejection.notice(for: ApiError(status: 422, code: "SAFETY_REJECTED", message: "x", detail: nil)))
        XCTAssertNil(PhotoRejection.notice(for: ApiError(status: 413, code: "FILE_TOO_LARGE", message: "x", detail: nil)))
    }
}
