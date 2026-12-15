import SwiftUI

/// The Wearables tab's on-device fallback: 30-day values computed from Apple Health on this
/// phone, for when the phone is not connected to Promop.
struct OnDeviceMetricsView: View {
    @StateObject private var metrics = WearableMetrics()
    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    Text("Showing this phone's Health data only. Connect to Promop on the Sync tab to see your whole record, including Garmin and Oura.")
                        .font(.footnote).foregroundColor(.secondary)
                    if metrics.unavailable {
                        Text("Apple Health is not available on this device.")
                            .foregroundColor(.secondary)
                    } else if metrics.groups.isEmpty {
                        ProgressView("Reading Health data…").frame(maxWidth: .infinity).padding(.top, 60)
                    }
                    ForEach(metrics.groups) { group in
                        VStack(alignment: .leading, spacing: 8) {
                            Text("\(group.title) (30-day)")
                                .font(.headline)
                                .accessibilityAddTraits(.isHeader)
                            LazyVGrid(columns: columns, spacing: 10) {
                                ForEach(group.tiles) { TileView(tile: $0) }
                            }
                        }
                    }
                    if let updated = metrics.updated {
                        Text("Computed on this phone from Apple Health · \(updated.formatted(date: .omitted, time: .shortened))")
                            .font(.caption).foregroundColor(.secondary)
                    }
                }
                .padding()
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Wearables")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .principal) { PhrameTitle() } }
            .refreshable { await metrics.load() }
            .task { await metrics.load() }
        }
        .navigationViewStyle(.stack)
    }
}

struct TileView: View {
    let tile: MetricTile

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(tile.label)
                .font(.caption).foregroundColor(.secondary)
                .lineLimit(2, reservesSpace: true)
            if let v = tile.value {
                Text(v)
                    .font(.system(.title2, design: .rounded).weight(.semibold))
                    .minimumScaleFactor(0.6).lineLimit(1)
                Text(tile.unit.isEmpty ? " " : tile.unit)
                    .font(.caption2).foregroundColor(.secondary).lineLimit(1)
            } else {
                Text("\u{2014}").font(.system(.title2, design: .rounded)).foregroundColor(.secondary)
                Text(tile.note ?? "No data")
                    .font(.caption2).foregroundColor(.secondary).lineLimit(2, reservesSpace: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(12)
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .accessibilityElement(children: .combine)
    }
}

/// The Wearables tab: Promop's aggregates and charts when the phone is connected (so every
/// device on the record shows, Oura included), else what this phone's Health app holds.
struct WearablesView: View {
    @EnvironmentObject var model: SyncModel

    var body: some View {
        if model.connected { PromopMetricsView() } else { OnDeviceMetricsView() }
    }
}

/// "PHRAME" with "Wearable Analytics" under it, as the Wearables page's title.
struct PhrameTitle: View {
    var body: some View {
        VStack(spacing: 0) {
            Text("PHRAME").font(.headline)
            Text("Wearable Analytics").font(.caption).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}
