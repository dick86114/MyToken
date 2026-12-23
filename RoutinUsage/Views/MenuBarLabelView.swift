import AppKit
import CoreText

/// 菜单栏图标统一使用的系统模板色：深色菜单栏为白，浅色菜单栏为黑。
func resolvedMenuBarForegroundColor(for appearance: NSAppearance) -> NSColor {
    appearance.bestMatch(from: [.darkAqua, .aqua]) == .darkAqua
        ? .white
        : .black
}

enum MenuBarBalanceFormatter {
    static func compactText(_ value: Decimal?) -> String {
        guard let value, !value.isNaN else {
            return "--"
        }

        let integerBehavior = NSDecimalNumberHandler(
            roundingMode: .down,
            scale: 0,
            raiseOnExactness: false,
            raiseOnOverflow: false,
            raiseOnUnderflow: false,
            raiseOnDivideByZero: false
        )
        let absoluteDecimal = abs(value)
        let absoluteValue = NSDecimalNumber(decimal: absoluteDecimal)
        let isNegative = value < 0

        let units: [(threshold: Decimal, divisor: Decimal, suffix: String)] = [
            (Decimal(1_000_000_000), Decimal(1_000_000_000), "B"),
            (Decimal(1_000_000), Decimal(1_000_000), "M"),
            (Decimal(1_000), Decimal(1_000), "k")
        ]

        for unit in units where absoluteDecimal >= unit.threshold {
            let shortened = absoluteValue
                .dividing(by: NSDecimalNumber(decimal: unit.divisor))
                .rounding(accordingToBehavior: integerBehavior)
            let signedShortened = isNegative ? -shortened.decimalValue : shortened.decimalValue
            let number = NSDecimalNumber(decimal: signedShortened).stringValue
            return number + unit.suffix
        }

        let integer = absoluteValue.rounding(accordingToBehavior: integerBehavior)
        let signedInteger = isNegative ? -integer.decimalValue : integer.decimalValue
        return NSDecimalNumber(decimal: signedInteger).stringValue
    }

    static func compactCurrencyText(
        _ value: Decimal?,
        currencyCode: String?
    ) -> String {
        guard let value, !value.isNaN else {
            return "--"
        }
        if UsageFormatter.usesUnknownCurrencyUnit(currencyCode) {
            return UsageFormatter.currencyTextWithUnit(value, currencyCode: currencyCode)
        }
        let symbol = UsageFormatter.currencySymbol(for: currencyCode)
        let text = compactText(value)
        return text.hasPrefix("-")
            ? "-" + symbol + String(text.dropFirst())
            : symbol + text
    }

    static func compactValueText(
        _ value: Decimal?,
        currencyCode: String?
    ) -> String {
        if UsageFormatter.usesUnknownCurrencyUnit(currencyCode) {
            guard let value, !value.isNaN else {
                return "--"
            }
            return UsageFormatter.currencyText(value, currencyCode: currencyCode)
        }
        return compactText(value)
    }
}

enum MenuBarIndicatorContent: Equatable, Sendable {
    case progress(Double)
    case balance(String)
    case status
    case none
}

struct MenuBarIndicatorModel: Equatable, Sendable {
    let shortCode: String
    let percent: Double?
    let healthState: UsageMetricHealthState
    let accessibilityLabel: String
    let content: MenuBarIndicatorContent
    let style: MenuBarIndicatorStyle
    let balanceCurrencyText: String?
    /// 隐藏货币符号、百分号等单位后，数值仍保留短码和 K/M/B 数量级。
    let hidesUnits: Bool

    init(
        shortCode: String,
        percent: Double?,
        healthState: UsageMetricHealthState,
        accessibilityLabel: String,
        balanceCurrencyText: String? = nil,
        content: MenuBarIndicatorContent? = nil,
        style: MenuBarIndicatorStyle = .progressBar,
        hidesUnits: Bool = false
    ) {
        self.shortCode = shortCode
        self.percent = percent
        self.healthState = healthState
        self.accessibilityLabel = accessibilityLabel
        self.content = content ?? percent.map { .progress($0) } ?? .none
        self.style = style
        self.balanceCurrencyText = balanceCurrencyText
        self.hidesUnits = hidesUnits
    }

    static func hoverSummary(for indicators: [MenuBarIndicatorModel]) -> String {
        indicators.map(\.accessibilityLabel).joined(separator: "\n")
    }

    static func stackedPercentText(
        _ percent: Double,
        hidesUnits: Bool = false
    ) -> String {
        let value = percent.isFinite ? min(max(percent, 0), 100) : 0
        let number = "\(Int(value.rounded()))"
        return hidesUnits ? number : number + "%"
    }

    static func make(
        state: KeyUsageState,
        descriptor: ProviderDescriptor,
        metric: NormalizedUsageMetric?,
        style: MenuBarIndicatorStyle = .progressBar,
        hidesUnits: Bool = false
    ) -> Self {
        if let metric, metric.semantic == .usedQuota || metric.semantic == .remainingQuota,
           let percent = metric.displayedPercent {
            return Self(
                shortCode: descriptor.shortCode,
                percent: percent,
                healthState: metric.healthState == .unknown
                    ? MenuBarUsageRisk.healthState(for: percent)
                    : metric.healthState,
                accessibilityLabel: "\(descriptor.displayName)，\(state.configuration.displayName)，\(metric.displaysRemainingPercent ? "剩余" : "已使用") \(Int(percent.rounded()))%",
                content: .progress(percent),
                style: style,
                hidesUnits: hidesUnits
            )
        }

        if let metric, metric.semantic == .balance {
            let isUnknownCurrency = UsageFormatter.usesUnknownCurrencyUnit(metric.currencyCode)
            let value = metric.value.map { value -> String in
                if isUnknownCurrency {
                    if hidesUnits {
                        return NSDecimalNumber(decimal: value).stringValue
                    }
                    return UsageFormatter.exactCurrencyText(
                        value,
                        currencyCode: metric.currencyCode
                    )
                }
                return NSDecimalNumber(decimal: value).stringValue
            } ?? "未知"
            return Self(
                shortCode: descriptor.shortCode,
                percent: nil,
                healthState: metric.healthState,
                accessibilityLabel: "\(descriptor.displayName)，\(state.configuration.displayName)，余额 \(value)",
                balanceCurrencyText: hidesUnits
                    ? nil
                    : MenuBarBalanceFormatter.compactCurrencyText(
                        metric.value,
                        currencyCode: metric.currencyCode
                    ),
                content: .balance(
                    MenuBarBalanceFormatter.compactValueText(
                        metric.value,
                        currencyCode: metric.currencyCode
                    )
                ),
                style: style,
                hidesUnits: hidesUnits
            )
        }

        if let metric, metric.semantic == .status {
            return Self(
                shortCode: descriptor.shortCode,
                percent: nil,
                healthState: metric.healthState,
                accessibilityLabel: "\(descriptor.displayName)，\(state.configuration.displayName)，账户状态",
                content: .status,
                style: style,
                hidesUnits: hidesUnits
            )
        }

        return Self(
            shortCode: descriptor.shortCode,
            percent: nil,
            healthState: state.error == nil ? .unknown : .unavailable,
            accessibilityLabel: "\(descriptor.displayName)，\(state.configuration.displayName)，暂无用量数据",
            style: style,
            hidesUnits: hidesUnits
        )
    }
}

enum MenuBarUsageRisk: Equatable {
    case normal
    case warning
    case critical

    static func level(for percent: Double) -> Self {
        level(for: percent, rules: .standard)
    }

    static func level(for percent: Double, rules: MenuBarColorRules) -> Self {
        let clampedPercent = percent.isFinite ? min(max(percent, 0), 100) : 0
        if clampedPercent >= Double(rules.criticalThreshold) {
            return .critical
        }
        if clampedPercent >= Double(rules.warningThreshold) {
            return .warning
        }
        return .normal
    }

    static func healthState(for percent: Double) -> UsageMetricHealthState {
        switch level(for: percent) {
        case .normal: return .normal
        case .warning: return .warning
        case .critical: return .critical
        }
    }
}

enum MenuBarMultiUsageIcon {
    static let maximumCount = 5
    static let unitWidth: CGFloat = 24
    static let gap: CGFloat = 0
    static let outerPadding: CGFloat = 1.5
    static let size = NSSize(width: unitWidth, height: 26)
    static let progressTrackHeight: CGFloat = 18
    static let progressFillInset: CGFloat = 1
    static let codeVerticalOffset: CGFloat = 2
    static let twoLetterSlotHeight: CGFloat = 7.4
    static let twoLetterOpticalOffset: CGFloat = -1.5
    /// 上下样式每个条目左右各留出的固定内边距。
    /// 条目宽度只由内容决定，因此相邻条目之间可见的空白恒为它的两倍，
    /// 不随百分比、货币符号、短码字符数或 K/M/B 后缀变化。
    static let stackedHorizontalPadding: CGFloat = 3.5
    static let stackedTracking: CGFloat = 0.75
    static let stackedValueFontSize: CGFloat = 12
    static var stackedValueFont: NSFont {
        resolvedBoldMonospacedFont(ofSize: stackedValueFontSize)
    }

    static func imageWidth(for count: Int) -> CGFloat {
        let displayedCount = max(1, min(count, maximumCount))
        return outerPadding * 2
            + unitWidth * CGFloat(displayedCount)
            + gap * CGFloat(max(0, displayedCount - 1))
    }

    static func image(indicators: [MenuBarIndicatorModel]) -> NSImage {
        let displayedIndicators = Array(indicators.prefix(maximumCount))
        let imageSize = NSSize(
            width: imageWidth(for: displayedIndicators),
            height: size.height
        )
        // 交给 AppKit 在每块屏幕的菜单栏上下文中延迟绘制，
        // 同一个状态项才能在多屏明暗不同的时候分别反色。
        let image = NSImage(size: imageSize, flipped: false) { _ in
            let foregroundColor = resolvedMenuBarForegroundColor(
                for: NSAppearance.currentDrawing()
            )
            var cursor = outerPadding
            for (index, indicator) in displayedIndicators.enumerated() {
                let width = unitWidth(for: indicator)
                draw(
                    indicator: indicator,
                    foregroundColor: foregroundColor,
                    in: NSRect(
                        x: cursor,
                        y: 0,
                        width: width,
                        height: size.height
                    )
                )
                cursor += width
                if index < displayedIndicators.count - 1 {
                    cursor += gap
                }
            }
            return true
        }
        // 不交给模板染色：macOS 15 上延迟绘制更稳定，且同一状态项能按每块屏幕的
        // 菜单栏外观分别解析黑白前景。所有元素都只使用该前景色，保持单色。
        image.isTemplate = false
        return image
    }

    /// 校验字体是否具有可用于 CoreText 的有效字号与成员值。
    /// 冷启动字体服务尚未就绪时，系统构造出的 NSFont 可能处于无效状态。
    static func isUsableFont(_ font: NSFont?) -> Bool {
        guard let font else { return false }
        let size = font.pointSize
        guard size.isFinite, size > 0 else { return false }
        guard !font.fontName.isEmpty else { return false }
        let ascender = font.ascender
        let descender = font.descender
        let capHeight = font.capHeight
        let leading = font.leading
        return ascender.isFinite && ascender > 0
            && descender.isFinite
            && capHeight.isFinite && capHeight > 0
            && leading.isFinite
    }

    /// 返回经过校验的字体；首选字体无效时依次回退到传入字体与系统字体。
    static func validatedFont(_ font: NSFont?, fallback: NSFont? = nil) -> NSFont {
        if let font, isUsableFont(font) {
            return font
        }
        if let fallback, isUsableFont(fallback) {
            return fallback
        }
        let system = NSFont.systemFont(ofSize: 12)
        if isUsableFont(system) {
            return system
        }
        return NSFont.systemFont(ofSize: 13)
    }

    static func validatedColor(
        _ color: NSColor?,
        fallback: NSColor = .white
    ) -> NSColor {
        if let color, color.usingColorSpace(.sRGB) != nil {
            return color
        }
        if let resolvedFallback = fallback.usingColorSpace(.sRGB) {
            return resolvedFallback
        }
        return NSColor(srgbRed: 1, green: 1, blue: 1, alpha: 1)
    }

    /// 构造文本绘制属性：字体与颜色都经过校验并带兜底值，
    /// 避免冷启动时把无效对象交给 CoreText 测量或绘制。
    static func textAttributes(
        font: NSFont?,
        color: NSColor?,
        tracking: CGFloat? = nil,
        fallbackFont: NSFont? = nil
    ) -> [NSAttributedString.Key: Any] {
        var attributes: [NSAttributedString.Key: Any] = [
            .font: validatedFont(font, fallback: fallbackFont),
            .foregroundColor: validatedColor(color)
        ]
        if let tracking, tracking.isFinite {
            attributes[.kern] = tracking
        }
        return attributes
    }

    static func shortCodeTextAttributes(
        font: NSFont?,
        foregroundColor: NSColor?,
        characterCount: Int
    ) -> [NSAttributedString.Key: Any] {
        textAttributes(
            font: font,
            color: foregroundColor,
            fallbackFont: codeFont(for: characterCount)
        )
    }

    static func resolvedBoldMonospacedFont(
        ofSize size: CGFloat,
        preferredProvider: (CGFloat, NSFont.Weight) -> NSFont? = { size, weight in
            NSFont.monospacedSystemFont(ofSize: size, weight: weight)
        },
        fallbackProvider: (CGFloat, NSFont.Weight) -> NSFont? = { size, weight in
            NSFont.systemFont(ofSize: size, weight: weight)
        }
    ) -> NSFont {
        if let preferred = preferredProvider(size, .bold), isUsableFont(preferred) {
            return preferred
        }
        if let fallback = fallbackProvider(size, .bold), isUsableFont(fallback) {
            return fallback
        }
        return validatedFont(nil, fallback: NSFont.systemFont(ofSize: size))
    }

    static func codeFontSize(for characterCount: Int) -> CGFloat {
        switch characterCount {
        case ..<2:
            return 9.5
        case 2:
            return 8.4
        default:
            return 7
        }
    }

    static func codeFont(
        for characterCount: Int,
        preferredProvider: (CGFloat) -> NSFont? = { size in
            NSFont.monospacedSystemFont(ofSize: size, weight: .bold)
        },
        fallbackProvider: (CGFloat) -> NSFont? = { size in
            NSFont.systemFont(ofSize: size, weight: .bold)
        }
    ) -> NSFont {
        let size = codeFontSize(for: characterCount)
        if let preferred = preferredProvider(size), isUsableFont(preferred) {
            return preferred
        }
        if let fallback = fallbackProvider(size), isUsableFont(fallback) {
            return fallback
        }
        return validatedFont(nil, fallback: NSFont.systemFont(ofSize: size))
    }

    static func codeSlotHeight(for characterCount: Int) -> CGFloat {
        guard characterCount > 1 else { return 0 }
        if characterCount == 2 {
            return twoLetterSlotHeight
        }
        let font = codeFont(for: characterCount)
        return (progressTrackHeight - font.capHeight)
            / CGFloat(characterCount - 1)
    }

    static func codeBaselineY(
        characterCount: Int,
        index: Int,
        font: NSFont
    ) -> CGFloat {
        if characterCount == 2 {
            let glyphSpan = codeSlotHeight(for: characterCount) + font.capHeight
            let lowerBaseline = size.height / 2
                - glyphSpan / 2
                + twoLetterOpticalOffset
            // 与三位短码保持一致：首字母在上、次字母在下，否则 “OC/DS” 会被读成 “CO/SD”。
            return lowerBaseline
                + CGFloat(characterCount - 1 - index) * codeSlotHeight(for: characterCount)
        }
        guard characterCount > 1 else {
            return size.height / 2 + font.capHeight / 2 - codeVerticalOffset
        }
        let slotHeight = codeSlotHeight(for: characterCount)
        let trackTop = (size.height - progressTrackHeight) / 2
        let topBaseline = trackTop + progressTrackHeight
            - font.capHeight
            - codeVerticalOffset
        return topBaseline - slotHeight * CGFloat(index)
    }

    /// 上下样式条目第二行实际绘制的文本（含百分号或货币符号）。
    static func stackedValueText(for indicator: MenuBarIndicatorModel) -> String {
        switch indicator.content {
        case let .progress(percent):
            return MenuBarIndicatorModel.stackedPercentText(
                percent,
                hidesUnits: indicator.hidesUnits
            )
        case let .balance(text):
            return indicator.balanceCurrencyText ?? text
        case .status, .none:
            return ""
        }
    }

    /// 上下样式条目的内容宽度：短码与数值两行中较宽的一行。
    /// 直接使用与绘制相同的 Core Text 度量，避免测量与实际字形宽度不一致而裁切。
    static func stackedContentWidth(for indicator: MenuBarIndicatorModel) -> CGFloat {
        let code = String(indicator.shortCode.prefix(3))
        let codeWidth = lineWidth(
            text: code,
            font: codeFont(for: code.count),
            tracking: stackedTracking
        )
        let value = stackedValueText(for: indicator)
        let valueWidth = lineWidth(
            text: value,
            font: stackedValueFont,
            tracking: stackedTracking
        )
        return max(codeWidth, valueWidth)
    }

    /// 上下样式条目的槽宽：内容宽度加左右固定内边距。
    /// 不再为百分比条目保留固定的 38pt 空槽，也不给余额条目设置不同的最小宽度，
    /// 这样所有条目之间的可见间距一致，整体也更紧凑。
    static func stackedUnitWidth(for indicator: MenuBarIndicatorModel) -> CGFloat {
        stackedContentWidth(for: indicator) + stackedHorizontalPadding * 2
    }

    private static func lineWidth(
        text: String,
        font: NSFont,
        tracking: CGFloat
    ) -> CGFloat {
        guard !text.isEmpty else { return 0 }
        let attributes = textAttributes(
            font: font,
            color: nil,
            tracking: tracking
        )
        let line = CTLineCreateWithAttributedString(
            NSAttributedString(
                string: text,
                attributes: attributes
            )
        )
        return CGFloat(CTLineGetTypographicBounds(line, nil, nil, nil))
    }

    private static func draw(
        indicator: MenuBarIndicatorModel,
        foregroundColor: NSColor,
        in rect: NSRect
    ) {
        if indicator.style == .stacked {
            switch indicator.content {
            case let .progress(percent):
                drawStackedValue(
                    indicator: indicator,
                    valueText: MenuBarIndicatorModel.stackedPercentText(
                        percent,
                        hidesUnits: indicator.hidesUnits
                    ),
                    foregroundColor: foregroundColor,
                    in: rect
                )
                return
            case let .balance(text):
                drawStackedValue(
                    indicator: indicator,
                    valueText: indicator.balanceCurrencyText ?? text,
                    foregroundColor: foregroundColor,
                    in: rect
                )
                return
            case .status, .none:
                break
            }
        }

        drawVerticalShortCode(
            indicator: indicator,
            foregroundColor: foregroundColor,
            in: rect
        )

        switch indicator.content {
        case let .progress(percent):
            drawProgress(
                percent: percent,
                foregroundColor: foregroundColor,
                in: rect
            )
        case let .balance(text):
            drawBalance(
                text: text,
                foregroundColor: foregroundColor,
                in: rect
            )
        case .status, .none:
            break
        }
    }

    private static func drawVerticalShortCode(
        indicator: MenuBarIndicatorModel,
        foregroundColor: NSColor?,
        in rect: NSRect
    ) {
        let characters = Array(indicator.shortCode.prefix(3))
        guard !characters.isEmpty else { return }
        let font = codeFont(for: characters.count)
        let attributes = shortCodeTextAttributes(
            font: font,
            foregroundColor: foregroundColor,
            characterCount: characters.count
        )
        let textCenter = rect.minX + 4.5

        characters.enumerated().forEach { index, character in
            let character = String(character)
            let characterSize = NSString(string: character).size(withAttributes: attributes)
            let baselineY = codeBaselineY(
                characterCount: characters.count,
                index: index,
                font: font
            )
            let origin = NSPoint(
                x: textCenter - characterSize.width / 2,
                y: baselineY
            )
            NSString(string: character).draw(at: origin, withAttributes: attributes)
        }
    }

    private static func drawStackedValue(
        indicator: MenuBarIndicatorModel,
        valueText: String,
        foregroundColor: NSColor,
        in rect: NSRect
    ) {
        let text = String(indicator.shortCode.prefix(3))
        let codeFont = codeFont(for: text.count)
        let valueFont = stackedValueFont
        let totalHeight = codeFont.capHeight
            + 4
            + valueFont.capHeight
        let valueBaseline = (rect.height - totalHeight) / 2
        let codeBaseline = valueBaseline
            + valueFont.capHeight
            + 4

        drawCenteredLine(
            text: text,
            font: codeFont,
            tracking: stackedTracking,
            color: foregroundColor,
            baselineY: codeBaseline,
            in: rect
        )
        drawCenteredLine(
            text: valueText,
            font: valueFont,
            tracking: stackedTracking,
            color: foregroundColor,
            baselineY: valueBaseline,
            in: rect
        )
    }

    private static func drawCenteredLine(
        text: String,
        font: NSFont,
        tracking: CGFloat,
        color: NSColor?,
        baselineY: CGFloat,
        in rect: NSRect
    ) {
        guard !text.isEmpty else { return }
        guard let context = NSGraphicsContext.current?.cgContext else {
            return
        }
        let attributes = textAttributes(
            font: font,
            color: color,
            tracking: tracking
        )
        let line = CTLineCreateWithAttributedString(
            NSAttributedString(string: text, attributes: attributes)
        )
        let width = CGFloat(
            CTLineGetTypographicBounds(
                line,
                nil,
                nil,
                nil
            )
        )
        context.saveGState()
        context.textPosition = CGPoint(
            x: rect.midX - width / 2,
            y: baselineY
        )
        CTLineDraw(line, context)
        context.restoreGState()
    }
}

enum MenuBarMonoBrandLogo {
    static let size = NSSize(width: 18, height: 18)

    static func image() -> NSImage {
        let image = NSImage(size: size, flipped: false) { _ in
            let foregroundColor = resolvedMenuBarForegroundColor(
                for: NSAppearance.currentDrawing()
            )
            let rect = NSRect(origin: .zero, size: size)
            guard let source = NSImage(named: "MenuBarMonoBrandLogo") else {
                return false
            }

            foregroundColor.setFill()
            NSBezierPath(rect: rect).fill()
            source.draw(
                in: rect,
                from: .zero,
                operation: .destinationIn,
                fraction: 1
            )
            return true
        }
        image.isTemplate = false
        return image
    }
}

extension MenuBarMultiUsageIcon {
    static let indicatorStrokeWidth: CGFloat = 1
    static let balanceUnitWidth: CGFloat = 30
    static let balanceDiameter: CGFloat = 18
    static var balanceTextMaximumWidth: CGFloat {
        balanceDiameter - indicatorStrokeWidth - 4
    }

    static func balanceFontSize(for text: String) -> CGFloat {
        let preferredSize: CGFloat
        switch text.count {
        case 1:
            preferredSize = 10
        case 2:
            preferredSize = 9
        case 3:
            preferredSize = 7.5
        default:
            preferredSize = 6.5
        }

        var fontSize = preferredSize
        while fontSize > 5 {
            let font = resolvedBoldMonospacedFont(ofSize: fontSize)
            let attributes = textAttributes(font: font, color: nil)
            let width = NSString(string: text).size(withAttributes: attributes).width
            if width <= balanceTextMaximumWidth {
                break
            }
            fontSize -= 0.5
        }
        return fontSize
    }

    static func balanceFont(for text: String) -> NSFont {
        resolvedBoldMonospacedFont(ofSize: balanceFontSize(for: text))
    }

    static func imageWidth(for indicators: [MenuBarIndicatorModel]) -> CGFloat {
        let displayed = indicators.prefix(maximumCount)
        guard !displayed.isEmpty else {
            return imageWidth(for: 0)
        }

        let widths = displayed.map(unitWidth(for:))
        return outerPadding * 2
            + widths.reduce(0, +)
            + gap * CGFloat(max(0, widths.count - 1))
    }

    static func unitWidth(for indicator: MenuBarIndicatorModel) -> CGFloat {
        if indicator.style == .stacked {
            switch indicator.content {
            case .progress, .balance:
                return stackedUnitWidth(for: indicator)
            case .status, .none:
                break
            }
        }
        if case .balance = indicator.content {
            return balanceUnitWidth
        }
        return unitWidth
    }

    private static func drawProgress(
        percent: Double,
        foregroundColor: NSColor,
        in rect: NSRect
    ) {
        let trackRect = NSRect(
            x: rect.minX + 9.5,
            y: (rect.height - progressTrackHeight) / 2,
            width: 7.5,
            height: progressTrackHeight
        )
        let track = NSBezierPath(roundedRect: trackRect, xRadius: 2.5, yRadius: 2.5)
        track.lineWidth = Self.indicatorStrokeWidth
        foregroundColor.setStroke()
        foregroundColor.withAlphaComponent(0.22).setFill()
        track.fill()

        let innerRect = trackRect.insetBy(
            dx: track.lineWidth / 2 + progressFillInset,
            dy: track.lineWidth / 2 + progressFillInset
        )
        let fillHeight = innerRect.height
            * CGFloat(min(max(percent, 0), 100)) / 100
        if fillHeight > 0 {
            foregroundColor.setFill()
            let fillRect = NSRect(
                x: innerRect.minX,
                y: innerRect.minY,
                width: innerRect.width,
                height: fillHeight
            )
            let fillRadius = min(2, min(fillRect.width, fillRect.height) / 2)
            NSBezierPath(
                roundedRect: fillRect,
                xRadius: fillRadius,
                yRadius: fillRadius
            ).fill()
        }
        track.stroke()
    }

    private static func drawBalance(
        text: String,
        foregroundColor: NSColor,
        in rect: NSRect
    ) {
        let circleRect = NSRect(
            x: rect.maxX - balanceDiameter - 1.5,
            y: (rect.height - balanceDiameter) / 2,
            width: balanceDiameter,
            height: balanceDiameter
        )
        let circle = NSBezierPath(ovalIn: circleRect)
        circle.lineWidth = Self.indicatorStrokeWidth
        foregroundColor.setStroke()
        circle.stroke()

        let font = balanceFont(for: text)
        let attributes = balanceTextAttributes(font: font, color: foregroundColor)
        let textSize = NSString(string: text).size(withAttributes: attributes)
        let origin = NSPoint(
            x: circleRect.midX - textSize.width / 2,
            y: circleRect.midY - textSize.height / 2
        )
        NSString(string: text).draw(
            at: origin,
            withAttributes: attributes
        )
    }

    static func balanceTextAttributes(
        font: NSFont?,
        color: NSColor?
    ) -> [NSAttributedString.Key: Any] {
        let validatedFont = validatedFont(font)
        let color = validatedColor(color)
        return [
            .font: validatedFont,
            .foregroundColor: color
        ]
    }

}
