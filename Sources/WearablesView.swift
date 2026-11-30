import SwiftUI

/// The Wearables tab's 30-day metrics, laid out for a phone: grouped cards of two-up tiles.
struct WearablesView: View {
    @StateObject private var metrics = WearableMetrics()
    private let columns = [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)]

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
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
            .refreshable { await metrics.load() }
            .task { await metrics.load() }
        }
        .navigationViewStyle(.stack)
    }
}

private struct TileView: View {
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
