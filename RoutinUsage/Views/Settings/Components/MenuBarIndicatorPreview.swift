import AppKit
import SwiftUI

struct MenuBarIndicatorPreview: View, Equatable {
    let state: KeyUsageState
    let descriptor: ProviderDescriptor
    let metric: NormalizedUsageMetric?
    let style: MenuBarIndicatorStyle
    var hidesUnits: Bool = false

    static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.state == rhs.state
            && lhs.descriptor == rhs.descriptor
            && lhs.metric == rhs.metric
            && lhs.style == rhs.style
            && lhs.hidesUnits == rhs.hidesUnits
    }

    var body: some View {
        let indicator = MenuBarIndicatorModel.make(
            state: state,
            descriptor: descriptor,
            metric: metric,
            style: style,
            hidesUnits: hidesUnits
        )
        let image = MenuBarMultiUsageIcon.image(indicators: [indicator])

        Image(nsImage: image)
            .interpolation(.high)
            .scaledToFit()
            .frame(height: 26)
    }
}
