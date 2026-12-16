import CoreGraphics
import Foundation

enum UsageCardDensity: String, Codable, Equatable, Sendable, CaseIterable {
    // 声明顺序即分段控件从左到右的展示顺序：极简、简洁、完整；
    // rawValue 保持 minimal/compact/full，旧持久化与备份解码不受影响。
    case minimal
    case compact
    case full

    static let displayOrder: [UsageCardDensity] = [.minimal, .compact, .full]

    static func displayIndex(of density: UsageCardDensity) -> Int {
        displayOrder.firstIndex(of: density) ?? 0
    }

    static func density(atDisplayIndex index: Int) -> UsageCardDensity {
        displayOrder[min(max(index, 0), displayOrder.count - 1)]
    }

    /// 键盘左右方向键与辅助功能增减：按展示顺序步进并在两端夹取。
    func stepped(by step: Int) -> UsageCardDensity {
        UsageCardDensity.density(
            atDisplayIndex: UsageCardDensity.displayIndex(of: self) + step
        )
    }

    /// 空格键循环切换：到最右后回到极简。
    func cycled() -> UsageCardDensity {
        let next = (UsageCardDensity.displayIndex(of: self) + 1)
            % UsageCardDensity.displayOrder.count
        return UsageCardDensity.density(atDisplayIndex: next)
    }

    /// 拖拽过程中的高亮/指示器索引：按 segmentWidth 线性插值并四舍五入夹取。
    static func displayedIndex(
        selectedIndex: Int,
        translation: CGFloat,
        segmentWidth: CGFloat
    ) -> Int {
        guard segmentWidth > 0 else { return selectedIndex }
        let position = CGFloat(selectedIndex) + translation / segmentWidth
        let index = Int((position + 0.5).rounded(.down))
        return min(max(index, 0), displayOrder.count - 1)
    }

    /// 拖拽结束落点索引：按预测终点位移取整并在轨道内夹取。
    static func dragTargetIndex(
        selectedIndex: Int,
        projectedTranslation: CGFloat,
        segmentWidth: CGFloat
    ) -> Int {
        guard segmentWidth > 0 else { return selectedIndex }
        let projectedPosition = CGFloat(selectedIndex)
            + projectedTranslation / segmentWidth
        return min(max(Int(projectedPosition.rounded()), 0), displayOrder.count - 1)
    }

    var title: String {
        switch self {
        case .compact: return "简洁"
        case .full: return "完整"
        case .minimal: return "极简"
        }
    }
}
