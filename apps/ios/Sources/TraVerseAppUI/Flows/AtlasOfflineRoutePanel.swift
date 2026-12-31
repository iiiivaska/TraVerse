import SwiftUI
import TraVerseAppCore
import TraVerseDesignSystem

struct AtlasPlannerDraft: Equatable, CustomStringConvertible {
    var loop = true
    var start = "" { didSet { startPoint = nil } }
    var finish = "" { didSet { finishPoint = nil } }
    var startPoint: RedactedGeoPoint?
    var finishPoint: RedactedGeoPoint?
    var km = "15"
    var gain = 0
    var bike: BikeValhallaProfile?
    var description: String { "AtlasPlannerDraft(<redacted>)" }

    mutating func pick(_ point: RedactedGeoPoint, start isStart: Bool) {
        let display = String(format: "%.6f %.6f", locale: Locale(identifier: "en_US_POSIX"), point.latDeg, point.lonDeg)
        if isStart {
            start = display
            startPoint = point
        } else {
            finish = display
            finishPoint = point
        }
    }

    func input(bike defaultBike: BikeValhallaProfile, road: TraVerseRoadPreference) -> AtlasRouteInput? {
        func point(_ text: String) -> RedactedGeoPoint? {
            let parts = text.replacingOccurrences(of: ",", with: ".").split(whereSeparator: { $0.isWhitespace })
            guard parts.count == 2, let lat = Double(parts[0]), let lon = Double(parts[1]),
                  (-90...90).contains(lat), (-180...180).contains(lon) else { return nil }
            return RedactedGeoPoint(latDeg: lat, lonDeg: lon)
        }
        let end = loop ? nil : (finishPoint ?? point(finish))
        guard let a = startPoint ?? point(start), loop || (end != nil && end != a),
              let distance = Double(km.replacingOccurrences(of: ",", with: ".")),
              (0.001...500).contains(distance) else { return nil }
        return AtlasRouteInput(start: a, finish: end, meters: distance * 1000, bike: bike ?? defaultBike, road: road, gain: gain)
    }
}

struct AtlasOfflineRoutePanel: View {
    @Environment(\.tvTheme) private var theme
    @ObservedObject var store: TraVerseUiStore
    @Binding var draft: AtlasPlannerDraft
    @State private var job: Task<Void, Never>?
    @State private var options: [AtlasPreviewOption] = []
    @State private var selected = 0
    @State private var notice: String?
    @State private var maneuvers = false
    @State private var availability: String?
    @State private var canRoute = false

    private var input: AtlasRouteInput? {
        draft.input(bike: store.bikeGarage.valhallaProfile, road: store.atlasMap.routingPreferences.roadPreference)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingMd) {
            if options.indices.contains(selected) {
                preview(options[selected])
            } else {
                fields
            }
        }
        .foregroundStyle(theme.colors.inkPrimary)
        .onChange(of: input) { _ in reset() }
        .onChange(of: store.privacyZone) { _ in reset() }
        .onChange(of: store.regionPackManager.activePackId) { _ in reset() }
        .onChange(of: store.atlasMap.unlockedHexCount) { _ in reset() }
        .onAppear { store.showAtlasPreview(nil) }
        .task(id: store.regionPackManager.activePackId) {
            let directory = (store.mapViewportProvider as? LiveMapLibreViewportProvider)?.basemap?.deletingLastPathComponent()
            let status = await Task.detached {
                guard let directory else { return (false, "Нет установленной карты.") }
                guard FileManager.default.fileExists(atPath: directory.appendingPathComponent("routing.tar").path) else {
                    return (false, "Карта есть, но велограф недоступен.")
                }
                let dem = directory.appendingPathComponent(RegionPackDemProvider.hexIndexFilename)
                return (true, FileManager.default.fileExists(atPath: dem.path) ? "" : "Нет данных высоты.")
            }.value
            guard !Task.isCancelled else { return }
            canRoute = status.0
            availability = status.1.isEmpty ? nil : status.1
        }
        .onDisappear {
            job?.cancel()
            store.restoreAtlasRoute()
        }
    }

    private var fields: some View {
        Group {
            Picker("Форма маршрута", selection: $draft.loop) {
                Text("Петля").tag(true)
                Text("Из A в B").tag(false)
            }
            .pickerStyle(.segmented)
            .frame(minHeight: theme.metrics.touchMin)
            pointField("Старт", text: $draft.start, allowGPS: true)
            if !draft.loop { pointField("Финиш", text: $draft.finish, allowGPS: false) }
            HStack {
                Text("Дистанция, км · ±18%")
                TextField("Км", text: $draft.km)
                    .textFieldStyle(.roundedBorder)
                    .frame(minHeight: theme.metrics.touchMin)
                    .accessibilityLabel("Целевая дистанция в километрах")
            }
            Picker("Велосипед", selection: Binding(
                get: { draft.bike ?? store.bikeGarage.valhallaProfile },
                set: { draft.bike = $0 }
            )) {
                ForEach(BikeValhallaProfile.allCases) { bike in Text(bike.displayName).tag(bike) }
            }
            .pickerStyle(.menu)
            .frame(minHeight: theme.metrics.touchMin)
            Picker("Набор высоты", selection: $draft.gain) {
                Text("Любой набор").tag(0)
                Text("До 100 м").tag(1)
                Text("От 300 м").tag(2)
            }
            .pickerStyle(.menu)
            .frame(minHeight: theme.metrics.touchMin)
            if let availability { Text(availability).tvTextStyle(theme.typography.bodySecondary) }
            if let notice { Text(notice).tvTextStyle(theme.typography.bodySecondary) }
            if job != nil {
                HStack {
                    ProgressView()
                    Text("Строим маршрут…")
                    Spacer()
                    Button("Отмена") { reset() }.frame(minHeight: theme.metrics.touchMin)
                }
            } else {
                TvPrimaryButton(title: "Построить", state: input == nil || !canRoute ? .disabled : .default) { build() }
            }
        }
    }

    private func pointField(_ label: String, text: Binding<String>, allowGPS: Bool) -> some View {
        VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
            Text(label).tvTextStyle(theme.typography.bodySecondary).foregroundStyle(theme.colors.inkSecondary)
            TextField("Широта и долгота через пробел", text: text)
                .textFieldStyle(.roundedBorder)
                .frame(minHeight: theme.metrics.touchMin)
                .accessibilityLabel("\(label), широта и долгота через пробел")
            HStack {
                if let map = store.mapViewportProvider as? LiveMapLibreViewportProvider {
                    Button("\(label) в центре карты") {
                        let point = map.plannerCenter ?? map.center
                        draft.pick(point, start: allowGPS)
                    }
                    .frame(minHeight: theme.metrics.touchMin)
                }
                if allowGPS, let location = store.latestUserLocation,
                   store.atlasMap.locationAuthorization == .authorizedAlways ||
                   store.atlasMap.locationAuthorization == .authorizedWhenInUse {
                    Button("Моя позиция") { draft.pick(location, start: true) }
                        .frame(minHeight: theme.metrics.touchMin)
                }
            }
        }
    }

    @ViewBuilder private func preview(_ option: AtlasPreviewOption) -> some View {
        Text(option.gaps.isEmpty ? "Вариант \(selected + 1) · маршрут для навигации" : "Неполный маршрут")
            .tvTextStyle(theme.typography.sectionTitle)
        Text(summary(option)).tvTextStyle(theme.typography.bodyPrimary).monospacedDigit()
        if option.gaps.contains("ACCESS") { Text("Проезд по всему маршруту не подтверждён.") }
        if option.gaps.contains("COVERAGE") { Text("Есть разрыв покрытия карты.") }
        if option.gaps.contains("DEM") { Text("Нет данных высоты.") }
        if option.gaps.contains("DISCOVERIES") { Text("Неполные данные об открытых гексах.") }
        if option.gaps.isEmpty, let input {
            TvPrimaryButton(title: "Начать поездку по маршруту", state: job == nil ? .default : .loading, trailingIcon: .play) {
                guard job == nil else { return }
                let index = selected
                job = Task { @MainActor in
                    let proof = Task.detached(priority: .userInitiated) { option.revalidate() }
                    let valid = await withTaskCancellationHandler(operation: { await proof.value }, onCancel: { proof.cancel() })
                    guard !Task.isCancelled else { return }
                    job = nil
                    guard index == selected, input == self.input else { return }
                    guard valid else {
                        reset()
                        notice = "Данные изменились. Постройте маршрут заново."
                        return
                    }
                    guard store.atlasMap.locationAuthorization == .authorizedWhenInUse ||
                          store.atlasMap.locationAuthorization == .authorizedAlways else {
                        store.requestLocationAuthorizationAndStartForegroundTrackingIfNeeded()
                        return
                    }
                    if !store.startAtlasRoute(option, input: input) {
                        reset()
                        notice = "Данные изменились. Постройте маршрут заново."
                    }
                }
            }
            .frame(minHeight: theme.metrics.touchMin)
        } else {
            TvPrimaryButton(title: "Изменить параметры") { reset() }
        }
        if let input {
            Text("Отклонение от цели \(Int(abs(option.route.distanceMeters - input.meters).rounded())) м")
        }
        Text((draft.loop ? "A — старт и финиш" : "A — старт · B — финиш") +
             (option.forecastMarkers.isEmpty ? "" : " · ○ новые гексы"))
            .tvTextStyle(theme.typography.bodySecondary)
            .foregroundStyle(theme.colors.inkSecondary)
        ForEach(options.indices, id: \.self) { i in
            let item = options[i]
            Button {
                guard item.stillCurrent() else {
                    reset()
                    notice = "Данные изменились. Постройте маршрут заново."
                    return
                }
                selected = i
                maneuvers = false
                store.showAtlasPreview(item)
            } label: {
                VStack(alignment: .leading, spacing: theme.metrics.spacingXs) {
                    Text("\(i == selected ? "✓ " : "")Вариант \(i + 1) · манёвров \(item.route.maneuvers.count)")
                        .tvTextStyle(theme.typography.bodyPrimary).fontWeight(.semibold)
                    Text(item.direction).foregroundStyle(theme.colors.inkSecondary)
                    Text(summary(item)).monospacedDigit()
                }
                .tvTextStyle(theme.typography.bodySecondary)
                .frame(maxWidth: .infinity, minHeight: theme.metrics.touchMin, alignment: .leading)
                .padding(theme.metrics.spacingMd)
                .background(i == selected ? theme.colors.accentPrimarySoft : theme.colors.surfaceElevated,
                            in: RoundedRectangle(cornerRadius: theme.metrics.radiusMd))
            }
            .buttonStyle(.plain)
            .disabled(job != nil)
            .accessibilityAddTraits(i == selected ? .isSelected : [])
        }
        if let peak = option.profile.max() {
            TraVerseElevationProfileChart(peakLabel: "До \(Int(peak.rounded())) м", elevationSamples: option.profile)
                .accessibilityLabel("Профиль высоты, до \(Int(peak.rounded())) метров")
        }
        DisclosureGroup("Манёвры · \(option.route.maneuvers.count)", isExpanded: $maneuvers) {
            LazyVStack(alignment: .leading) {
                ForEach(option.route.maneuvers.indices, id: \.self) { i in
                    let turn = option.route.maneuvers[i]
                    Text("\(i + 1). \(turn.instruction ?? turn.streetName ?? "Участок") · \(Int(turn.lengthMeters.rounded())) м")
                }
            }
        }
        .frame(minHeight: theme.metrics.touchMin)
        if option.gaps.isEmpty {
            Button("Изменить параметры") { reset() }.frame(minHeight: theme.metrics.touchMin)
        }
    }

    private func summary(_ item: AtlasPreviewOption) -> String {
        var parts = ["\(Int(item.route.distanceMeters.rounded())) м"]
        if let gain = item.gain { parts.append("↑ \(Int(gain.rounded())) м") }
        if let count = item.newCount { parts.append("Прогноз +\(count) гексов") }
        return parts.joined(separator: " · ")
    }

    private func build() {
        guard let request = input else { return }
        reset()
        job = Task { @MainActor in
            let result = await store.previewAtlasRoute(request)
            guard !Task.isCancelled, request == input else { return }
            job = nil
            switch result {
            case .unavailable(let reason): notice = reason
            case .preview(let candidates):
                guard candidates.first?.stillCurrent() == true else {
                    reset()
                    notice = "Данные изменились. Постройте маршрут заново."
                    return
                }
                options = candidates
                store.showAtlasPreview(candidates.first)
            }
        }
    }

    private func reset() {
        job?.cancel()
        job = nil
        notice = nil
        options = []
        selected = 0
        maneuvers = false
        store.showAtlasPreview(nil)
    }
}
