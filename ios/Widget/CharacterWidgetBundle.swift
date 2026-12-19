import SwiftUI
import WidgetKit

@main
struct CharacterWidgetBundle: WidgetBundle {
    var body: some Widget {
        TodoWidget()
        DDayWidget()
        CalendarWidget()
    }
}
