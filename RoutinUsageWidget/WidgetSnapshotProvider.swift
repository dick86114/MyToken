import WidgetKit

struct CredentialWidgetEntry: TimelineEntry {
    let date: Date
    let credential: WidgetSnapshotCredential?
    let style: WidgetDisplayStyleIntentEnum
    let primaryMetricID: String?
    let deepLinkURL: URL?
    let missingCredential: Bool

    static let placeholder = CredentialWidgetEntry(
        date: Date(),
        credential: WidgetSnapshotCredential(
            id: UUID(uuidString: "AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA")!,
            providerID: "routin",
            providerName: "Routin",
            name: "主力账号",
            planName: "Team Max",
            isEnabled: true,
            sortOrder: 0,
            fetchedAt: Date(),
            lastSuccessAt: Date(),
            isStale: false,
            subscriptionEndAt: nil,
            metrics: [
                WidgetSnapshotMetric(
                    id: "five-hour",
                    label: "五小时窗口",
                    used: 61,
                    limit: 100,
                    remaining: 39,
                    unit: .token,
                    presentation: .progress,
                    semantic: .usedQuota,
                    healthState: .warning
                ),
                WidgetSnapshotMetric(
                    id: "weekly",
                    label: "本周用量",
                    used: 24,
                    limit: 100,
                    remaining: 76,
                    unit: .token,
                    presentation: .progress,
                    semantic: .usedQuota,
                    healthState: .normal
                )
            ]
        ),
        style: .automatic,
        primaryMetricID: nil,
        deepLinkURL: URL(string: "mytoken://credential/AAAAAAAA-AAAA-AAAA-AAAA-AAAAAAAAAAAA?refresh=1"),
        missingCredential: false
    )
}

struct OverviewWidgetEntry: TimelineEntry {
    let date: Date
    let credentials: [WidgetSnapshotCredential]
    let style: WidgetDisplayStyleIntentEnum

    static let placeholder = OverviewWidgetEntry(
        date: Date(),
        credentials: [CredentialWidgetEntry.placeholder.credential].compactMap { $0 },
        style: .automatic
    )
}

struct CredentialWidgetIntentProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> CredentialWidgetEntry {
        .placeholder
    }

    func snapshot(
        for configuration: CredentialWidgetConfigurationIntent,
        in context: Context
    ) async -> CredentialWidgetEntry {
        makeEntry(
            configuration: configuration,
            bundle: try? WidgetSharedSnapshotLoader.load()
        )
    }

    func timeline(
        for configuration: CredentialWidgetConfigurationIntent,
        in context: Context
    ) async -> Timeline<CredentialWidgetEntry> {
        let bundle = try? WidgetSharedSnapshotLoader.load()
        let entry = makeEntry(configuration: configuration, bundle: bundle)
        return makeCredentialTimeline(entry: entry, bundle: bundle)
    }

    private func makeEntry(
        configuration: CredentialWidgetConfigurationIntent,
        bundle: WidgetSnapshotBundle?
    ) -> CredentialWidgetEntry {
        let credentials = bundle?.credentials ?? []
        let configuredID = configuration.credential.flatMap {
            UUID(uuidString: $0.id)
        }
        let configuredCredential = configuredID.flatMap { id in
            credentials.first { $0.id == id }
        }
        let missingCredential = configuredID != nil && configuredCredential == nil
        let credential = configuredCredential
            ?? credentials.first(where: \.isEnabled)
            ?? credentials.first

        return CredentialWidgetEntry(
            date: bundle?.generatedAt ?? Date(),
            credential: credential,
            style: configuration.style,
            primaryMetricID: configuration.primaryMetric?.id,
            deepLinkURL: credential.map {
                URL(string: "mytoken://credential/\($0.id.uuidString)?refresh=1")
            } ?? nil,
            missingCredential: missingCredential
        )
    }

    private func makeCredentialTimeline(
        entry: CredentialWidgetEntry,
        bundle: WidgetSnapshotBundle?
    ) -> Timeline<CredentialWidgetEntry> {
        makeWidgetTimeline(snapshot: bundle, now: entry.date) { moment in
            CredentialWidgetEntry(
                date: moment.date,
                credential: entry.credential,
                style: entry.style,
                primaryMetricID: entry.primaryMetricID,
                deepLinkURL: entry.deepLinkURL,
                missingCredential: entry.missingCredential
            )
        }
    }
}

/// 两个 Widget provider 共享的时线构造：同一份已加载快照同时生成 entry 与时间点，避免重复读取文件与解码。
private func makeWidgetTimeline<Entry: TimelineEntry>(
    snapshot: WidgetSnapshotBundle?,
    now: Date,
    makeEntry: (WidgetTimelineEntry) -> Entry
) -> Timeline<Entry> {
    let entries = WidgetTimelineEntryFactory.makeEntries(snapshot: snapshot, now: now).map(makeEntry)
    return Timeline(
        entries: entries,
        policy: .after(Date().addingTimeInterval(WidgetTimelineEntryFactory.staleInterval))
    )
}

struct OverviewWidgetIntentProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> OverviewWidgetEntry {
        .placeholder
    }

    func snapshot(
        for configuration: OverviewWidgetConfigurationIntent,
        in context: Context
    ) async -> OverviewWidgetEntry {
        makeEntry(
            configuration: configuration,
            bundle: try? WidgetSharedSnapshotLoader.load()
        )
    }

    func timeline(
        for configuration: OverviewWidgetConfigurationIntent,
        in context: Context
    ) async -> Timeline<OverviewWidgetEntry> {
        let bundle = try? WidgetSharedSnapshotLoader.load()
        let entry = makeEntry(configuration: configuration, bundle: bundle)
        return makeWidgetTimeline(snapshot: bundle, now: entry.date) { moment in
            OverviewWidgetEntry(date: moment.date, credentials: entry.credentials, style: entry.style)
        }
    }

    private func makeEntry(
        configuration: OverviewWidgetConfigurationIntent,
        bundle: WidgetSnapshotBundle?
    ) -> OverviewWidgetEntry {
        let allCredentials = bundle?.credentials.filter(\.isEnabled) ?? []
        let selectedIDs = Set(configuration.manualCredentialIDs)
        let credentials = configuration.source == .manual
            ? allCredentials.filter { selectedIDs.contains($0.id.uuidString) }
            : allCredentials
        return OverviewWidgetEntry(
            date: bundle?.generatedAt ?? Date(),
            credentials: credentials,
            style: configuration.style
        )
    }
}

extension WidgetSizeKind {
    init(family: WidgetFamily) {
        switch family {
        case .systemLarge:
            self = .expanded
        case .systemMedium:
            self = .standard
        default:
            self = .compact
        }
    }
}
