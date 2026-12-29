import Foundation
import Observation

@MainActor
@Observable
final class CredentialAlertSettingsModel {
    let credentialID: UUID
    let metrics: [NormalizedUsageMetric]
    private let save: (CredentialUsagePreferences) -> Void
    private let clearAcknowledgement: (String) -> Void
    private let timeZone: TimeZone
    private(set) var acknowledgements: [AlertAcknowledgement]
    var preferences: CredentialUsagePreferences {
        didSet { persist() }
    }

    init(
        credentialID: UUID,
        preferences: CredentialUsagePreferences,
        metrics: [NormalizedUsageMetric],
        capabilities: [UsageMetricCapability],
        acknowledgements: [AlertAcknowledgement] = [],
        timeZone: TimeZone = .autoupdatingCurrent,
        clearAcknowledgement: @escaping (String) -> Void = { _ in },
        save: @escaping (CredentialUsagePreferences) -> Void = { _ in }
    ) {
        self.credentialID = credentialID
        self.metrics = metrics
        self.save = save
        self.clearAcknowledgement = clearAcknowledgement
        self.timeZone = timeZone
        self.acknowledgements = acknowledgements
        self.preferences = MetricAlertRuleResolver.reconcile(
            existing: preferences,
            metrics: metrics,
            capabilities: capabilities,
            legacyThresholds: .init()
        )
    }

    var notificationsEnabled: Bool {
        get { preferences.notificationsEnabled }
        set { preferences.notificationsEnabled = newValue }
    }

    var rules: [MetricAlertRule] {
        preferences.alertRules.filter { rule in
            metrics.contains { $0.id == rule.metricID }
        }
    }

    func metric(for rule: MetricAlertRule) -> NormalizedUsageMetric? {
        metrics.first { $0.id == rule.metricID }
    }

    func updateRule(_ updatedRule: MetricAlertRule) {
        guard let index = preferences.alertRules.firstIndex(where: { $0.id == updatedRule.id }) else {
            return
        }
        preferences.alertRules[index] = updatedRule
    }

    func acknowledgement(for metricID: String) -> AlertAcknowledgement? {
        acknowledgements.first { $0.metricID == metricID }
    }

    func acknowledgement(for rule: MetricAlertRule) -> AlertAcknowledgement? {
        acknowledgement(for: rule.metricID)
    }

    func acknowledgementSummary(for rule: MetricAlertRule) -> String? {
        guard let acknowledgement = acknowledgement(for: rule) else {
            return nil
        }
        return AlertAcknowledgementPresentation.summary(
            for: acknowledgement,
            rule: rule,
            timeZone: timeZone
        )
    }

    /// 恢复提醒：清除该指标在本窗口 / episode 的确认；恢复后仅后续新阈值或新窗口提醒。
    func resumeAlerts(for rule: MetricAlertRule) {
        resumeAlerts(forMetricID: rule.metricID)
    }

    func resumeAlerts(forMetricID metricID: String) {
        clearAcknowledgement(metricID)
        acknowledgements.removeAll { $0.metricID == metricID }
    }

    private func persist() {
        save(preferences)
    }
}
