import Combine
import Foundation
import TraVerseAppCore
import XCTest
@testable import TraVerseAppUI

final class StudioGarageVoiceOverAccessibilityTests: XCTestCase {
    private func resolveRepoGarageBikesRoot() throws -> URL {
        if let root = StudioBikeBundleAssetSource.resolveRepoAssetsInDebugWorkingTree() {
            return root
        }
        throw XCTSkip("Unable to resolve repo assets/garage-bikes from \(FileManager.default.currentDirectoryPath)")
    }

    private func loadRepoManifest() async throws -> GarageBikeManifest {
        let root = try resolveRepoGarageBikesRoot()
        let loader = StudioBikeTurntableAssetLoader(
            assetSource: StudioBikeDirectoryAssetSource(rootDirectoryURL: root),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        let rawManifest = await loader.loadManifest()
        return try XCTUnwrap(rawManifest)
    }

    func testAllFourBikeProfilesExposeOnlyVisiblePinsInAccessibilityTreeAtHeroAndOppositeAngles() async throws {
        let manifest = try await loadRepoManifest()
        let rect = StudioBikeTurntableProjection.computeContentRect(stageWidthPt: 330.0, stageHeightPt: 220.0)
        let allWornInputs = GarageBikeAnchorKey.allCases.map { key in
            StudioBikeWearInput(
                anchorKey: key,
                labelRu: key.defaultLabelRu,
                wearRatio: 0.90,
                remainingDetailRu: "50 км",
                serviceActionLabelRu: key.preset.actionVerbRu
            )
        }
        let allHealthyInputs = GarageBikeAnchorKey.allCases.map { key in
            StudioBikeWearInput(
                anchorKey: key,
                labelRu: key.defaultLabelRu,
                wearRatio: 0.25,
                remainingDetailRu: "375 км",
                serviceActionLabelRu: key.preset.actionVerbRu
            )
        }

        let profiles: [(BikeValhallaProfile, String)] = [
            (.lightGravel, "Canyon Grail"),
            (.road, "Specialized Tarmac"),
            (.city, "VanMoof City"),
            (.mtb, "Santa Cruz Hightower"),
        ]

        for (profile, bikeName) in profiles {
            let heroPins = StudioBikeTurntableProjection.resolveWearPins(
                manifest: manifest,
                profile: profile,
                frameIndex: 44,
                wearInputs: allWornInputs,
                selectedAnchorKey: nil,
                contentRect: rect
            )
            let heroElements = StudioBikeTurntableAccessibility.elements(
                bikeName: bikeName,
                displayedFrameIndex: 44,
                frameCount: manifest.frameCount,
                visiblePins: heroPins,
                activeSelectedAnchor: nil,
                hasQuickServiceHandler: true
            )

            let stage = try XCTUnwrap(heroElements.first)
            XCTAssertEqual(stage.role, .adjustableStage, "\(profile)")
            XCTAssertEqual(stage.label, "Велосипед \(bikeName)", "\(profile)")
            XCTAssertEqual(stage.value, "330°", "\(profile)")
            XCTAssertEqual(stage.hint, StudioBikeTurntableAccessibility.stageHintRu, "\(profile)")
            XCTAssertTrue(stage.supportsAdjustable, "\(profile)")
            XCTAssertEqual(stage.customActionLabels, [StudioBikeTurntableAccessibility.resetAngleActionLabelRu], "\(profile)")

            let heroPinRoles = heroElements.compactMap { element -> GarageBikeAnchorKey? in
                if case .wearPin(let key) = element.role { return key }
                return nil
            }
            XCTAssertTrue(heroPinRoles.contains(.chain), "\(profile) hero frame must expose visible chain pin")
            XCTAssertFalse(heroPinRoles.contains(.brakePads), "\(profile) hero frame must omit occluded brakePads pin")
            for key in heroPinRoles {
                let anchor = try XCTUnwrap(manifest.anchor(for: profile, frameIndex: 44, anchorKey: key))
                XCTAssertTrue(anchor.visible, "\(profile) exposed pin \(key) must be visible in manifest")
            }

            // Strictly descending sortPriority order guarantees deterministic VoiceOver traversal.
            for idx in 1..<heroElements.count {
                XCTAssertGreaterThan(
                    heroElements[idx - 1].sortPriority,
                    heroElements[idx].sortPriority,
                    "\(profile) AX focus order must be strictly monotonic"
                )
            }

            // Opposite side (150°, frame 20): brakePads visible, chain and cassette occluded.
            let oppositePins = StudioBikeTurntableProjection.resolveWearPins(
                manifest: manifest,
                profile: profile,
                frameIndex: 20,
                wearInputs: allWornInputs,
                selectedAnchorKey: nil,
                contentRect: rect
            )
            let oppositeElements = StudioBikeTurntableAccessibility.elements(
                bikeName: bikeName,
                displayedFrameIndex: 20,
                frameCount: manifest.frameCount,
                visiblePins: oppositePins,
                activeSelectedAnchor: nil,
                hasQuickServiceHandler: true
            )
            XCTAssertEqual(oppositeElements.first?.value, "150°", "\(profile)")
            let oppositePinRoles = oppositeElements.compactMap { element -> GarageBikeAnchorKey? in
                if case .wearPin(let key) = element.role { return key }
                return nil
            }
            XCTAssertTrue(oppositePinRoles.contains(.brakePads), "\(profile) 150° frame must expose visible brakePads pin")
            XCTAssertFalse(oppositePinRoles.contains(.chain), "\(profile) 150° frame must omit occluded chain pin")
            XCTAssertFalse(oppositePinRoles.contains(.cassette), "\(profile) 150° frame must omit occluded cassette pin")

            // Healthy components never enter the AX tree even when geometrically visible.
            let healthyPins = StudioBikeTurntableProjection.resolveWearPins(
                manifest: manifest,
                profile: profile,
                frameIndex: 44,
                wearInputs: allHealthyInputs,
                selectedAnchorKey: nil,
                contentRect: rect
            )
            let healthyElements = StudioBikeTurntableAccessibility.elements(
                bikeName: bikeName,
                displayedFrameIndex: 44,
                frameCount: manifest.frameCount,
                visiblePins: healthyPins,
                activeSelectedAnchor: nil,
                hasQuickServiceHandler: true
            )
            XCTAssertEqual(healthyElements.map(\.role), [.adjustableStage, .rotateStep], "\(profile)")
        }
    }

    @MainActor
    func testSyntheticMtbAngleAdjustmentPinSelectionAndSingleShotServiceFlow() async throws {
        let root = try resolveRepoGarageBikesRoot()
        let loader = StudioBikeTurntableAssetLoader(
            assetSource: StudioBikeDirectoryAssetSource(rootDirectoryURL: root),
            decoder: ImageIOStudioBikeFrameDecoder()
        )
        let controller = StudioBikeTurntableController()
        defer {
            controller.detach()
            XCTAssertEqual(loader.activeConsumerCount(), 0)
            XCTAssertEqual(loader.cachedFrameCount(), 0)
        }

        let initialReady = expectation(description: "MTB hero frame 44 loaded")
        let initialToken = controller.$displayedFrame.compactMap { $0 }.first().sink { _ in initialReady.fulfill() }
        controller.attach(loader: loader, profile: .mtb)
        await fulfillment(of: [initialReady], timeout: 5)
        initialToken.cancel()

        XCTAssertEqual(controller.displayedFrameIndex, 44)
        let rect = StudioBikeTurntableProjection.computeContentRect(stageWidthPt: 330.0, stageHeightPt: 220.0)
        let bikeName = "Santa Cruz Hightower"
        let wearInputs: [StudioBikeWearInput] = [
            StudioBikeWearInput(
                anchorKey: .chain,
                scheduleId: "sched-chain",
                labelRu: "Цепь",
                wearRatio: 460.0 / 500.0,
                remainingPercent: 8,
                remainingDetailRu: "40 км",
                serviceActionLabelRu: MaintenanceComponentPreset.chain.actionVerbRu
            ),
            StudioBikeWearInput(
                anchorKey: .brakePads,
                scheduleId: "sched-pads",
                labelRu: "Колодки",
                wearRatio: 1_350.0 / 1_500.0,
                remainingPercent: 10,
                remainingDetailRu: "150 км",
                serviceActionLabelRu: MaintenanceComponentPreset.brakePads.actionVerbRu
            ),
            StudioBikeWearInput(
                anchorKey: .cassette,
                scheduleId: "sched-cassette",
                labelRu: "Кассета",
                wearRatio: 3_600.0 / 5_000.0,
                remainingPercent: 28,
                remainingDetailRu: "1 400 км",
                serviceActionLabelRu: MaintenanceComponentPreset.cassette.actionVerbRu
            ),
        ]

        // 1. Hero frame 44 (330°): chain & cassette visible, worn brakePads occluded, no quick service button before selection.
        var selectedAnchor: GarageBikeAnchorKey? = nil
        var serviceCalls: [GarageBikeAnchorKey] = []

        func currentAXElements(inputs: [StudioBikeWearInput] = wearInputs) -> [StudioBikeTurntableAccessibility.ElementDescriptor] {
            let pins = controller.displayedPins(
                profile: .mtb,
                wearInputs: inputs,
                selectedAnchorKey: selectedAnchor,
                contentRect: rect
            )
            return StudioBikeTurntableAccessibility.elements(
                bikeName: bikeName,
                displayedFrameIndex: controller.displayedFrame == nil ? nil : controller.displayedFrameIndex,
                frameCount: controller.frameCount,
                visiblePins: pins,
                activeSelectedAnchor: selectedAnchor,
                hasQuickServiceHandler: true
            )
        }

        let initialElements = currentAXElements()
        XCTAssertEqual(
            initialElements.map(\.role),
            [.adjustableStage, .wearPin(.chain), .wearPin(.cassette), .rotateStep]
        )
        XCTAssertEqual(initialElements[0].value, "330°")
        XCTAssertEqual(initialElements[1].label, "Цепь")
        XCTAssertEqual(initialElements[1].value, "40 км")
        XCTAssertEqual(initialElements[1].hint, "Показывает сведения о ТО")
        XCTAssertFalse(initialElements[1].isSelected)

        // 2. Adjustable angle increment (+45°): 330° -> 15° (frame 44 -> 2), then decrement (-45°): 15° -> 330° (frame 2 -> 44).
        let stepUpReady = expectation(description: "MTB frame 2 loaded")
        let stepUpToken = controller.$displayedFrame.dropFirst().compactMap { $0 }.first().sink { _ in stepUpReady.fulfill() }
        controller.adjustAccessibilityAngle(increment: true, reduceMotion: true)
        await fulfillment(of: [stepUpReady], timeout: 5)
        stepUpToken.cancel()

        XCTAssertEqual(controller.displayedFrameIndex, 2)
        let steppedUpElements = currentAXElements()
        XCTAssertEqual(steppedUpElements.first?.value, "15°")
        XCTAssertTrue(steppedUpElements.contains(where: { $0.role == .wearPin(.chain) }))
        XCTAssertFalse(steppedUpElements.contains(where: { $0.role == .wearPin(.brakePads) }))

        let stepDownReady = expectation(description: "MTB frame 44 reloaded")
        let stepDownToken = controller.$displayedFrame.dropFirst().compactMap { $0 }.first().sink { _ in stepDownReady.fulfill() }
        controller.adjustAccessibilityAngle(increment: false, reduceMotion: true)
        await fulfillment(of: [stepDownReady], timeout: 5)
        stepDownToken.cancel()

        XCTAssertEqual(controller.displayedFrameIndex, 44)
        XCTAssertEqual(currentAXElements().first?.value, "330°")

        // 3. Selecting chain pin focuses it without recording maintenance and exposes separate quick service button.
        selectedAnchor = .chain
        controller.resetQuickServiceGuard()
        XCTAssertTrue(serviceCalls.isEmpty, "Selecting a pin MUST NOT record maintenance")

        let selectedElements = currentAXElements()
        XCTAssertEqual(
            selectedElements.map(\.role),
            [.adjustableStage, .wearPin(.chain), .wearPin(.cassette), .quickService(.chain), .rotateStep]
        )
        XCTAssertTrue(selectedElements[1].isSelected)
        XCTAssertEqual(selectedElements[1].hint, "Скрывает сведения о ТО")
        XCTAssertEqual(selectedElements[3].label, "Смазал: Цепь")
        XCTAssertEqual(selectedElements[3].hint, StudioBikeTurntableAccessibility.quickServiceHintRu)
        XCTAssertEqual(selectedElements[3].sortPriority, StudioBikeTurntableAccessibility.SortPriority.quickService)

        // 4. Separate quick service action fires strictly once even if activated twice before SwiftUI re-renders.
        let visiblePins = controller.displayedPins(
            profile: .mtb,
            wearInputs: wearInputs,
            selectedAnchorKey: selectedAnchor,
            contentRect: rect
        )
        let expandedChainPin = try XCTUnwrap(visiblePins.first(where: { $0.anchorKey == .chain && $0.presentation.showExpandedPill }))

        let firstFire = controller.performQuickServiceIfArmed(
            for: expandedChainPin,
            activeSelectedAnchor: selectedAnchor
        ) { pin in
            serviceCalls.append(pin.anchorKey)
        }
        let duplicateFire = controller.performQuickServiceIfArmed(
            for: expandedChainPin,
            activeSelectedAnchor: selectedAnchor
        ) { pin in
            serviceCalls.append(pin.anchorKey)
        }

        XCTAssertTrue(firstFire)
        XCTAssertFalse(duplicateFire, "Duplicate quick-service activation before re-render MUST be ignored")
        XCTAssertEqual(serviceCalls, [.chain], "Quick service MUST record strictly one service event")

        // 5. Post-service state: selection cleared, chain wear reset to 0%, chain pin & service button removed from AX tree.
        selectedAnchor = nil
        controller.resetQuickServiceGuard()
        let postServiceInputs = wearInputs.map { input in
            input.anchorKey == .chain
                ? StudioBikeWearInput(
                    anchorKey: .chain,
                    scheduleId: input.scheduleId,
                    labelRu: input.labelRu,
                    wearRatio: 0.0,
                    remainingPercent: 100,
                    remainingDetailRu: "500 км",
                    serviceActionLabelRu: input.serviceActionLabelRu
                )
                : input
        }
        let postServiceElements = currentAXElements(inputs: postServiceInputs)
        XCTAssertEqual(
            postServiceElements.map(\.role),
            [.adjustableStage, .wearPin(.cassette), .rotateStep]
        )
    }

    @MainActor
    func testSyntheticMtbStoreIntegrationSelectionDoesNotServiceAndQuickServiceRecordsExactlyOnce() async throws {
        let manifest = try await loadRepoManifest()
        let rect = StudioBikeTurntableProjection.computeContentRect(stageWidthPt: 330.0, stageHeightPt: 220.0)
        let store = TraVerseUiStore(initialRoute: .garageBikeDetail, atlasMap: .liveEmpty, activeRide: .liveEmpty)
        let bikeId = TraVerseUuidV7Generator.generate()
        let chainSchedId = TraVerseUuidV7Generator.generate()
        let padsSchedId = TraVerseUuidV7Generator.generate()
        let nowMs = Int64(Date().timeIntervalSince1970 * 1_000.0)
        let bike = PersistedBike(
            id: bikeId,
            name: "Santa Cruz Hightower",
            valhallaProfile: .mtb,
            isDefault: true,
            createdAtMs: nowMs
        )
        store.applyGarageBikes([PersistedBikeWithMileage(bike: bike, totalDistanceMeters: 1_640_000, rideCount: 18)])

        let chainSched = PersistedMaintenanceSchedule(
            id: chainSchedId,
            bikeId: bikeId,
            componentName: "Цепь",
            intervalMeters: 500_000,
            lastServicedAtMs: nowMs - 86_400_000,
            lastServicedOdometerMeters: 1_180_000
        )
        let padsSched = PersistedMaintenanceSchedule(
            id: padsSchedId,
            bikeId: bikeId,
            componentName: "Колодки",
            intervalMeters: 1_500_000,
            lastServicedAtMs: nowMs - 86_400_000,
            lastServicedOdometerMeters: 1_320_000
        )
        store.bikeGarage.componentStatuses = [
            SmartGarage22Evaluator.evaluateComponent(
                schedule: chainSched,
                meta: PersistedMaintenanceScheduleMeta(scheduleId: chainSchedId, presetKind: MaintenanceComponentPreset.chain.rawValue),
                backupEligibleBikeOdometerMeters: 1_640_000,
                nowEpochMs: nowMs
            ),
            SmartGarage22Evaluator.evaluateComponent(
                schedule: padsSched,
                meta: PersistedMaintenanceScheduleMeta(scheduleId: padsSchedId, presetKind: MaintenanceComponentPreset.brakePads.rawValue),
                backupEligibleBikeOdometerMeters: 1_640_000,
                nowEpochMs: nowMs
            ),
        ]

        // Selecting chain focuses component without recording any maintenance entry.
        store.focusGarageMaintenanceComponent(.chain)
        XCTAssertEqual(store.bikeGarage.focusedMaintenanceComponent, .chain)
        XCTAssertTrue(store.bikeGarage.maintenanceHistory.isEmpty)

        let wearInputs = StudioBikeWearInput.build(
            from: store.bikeGarage.componentStatuses,
            fallbackChainWearFraction: store.bikeGarage.chainWearFraction,
            fallbackPadsWearFraction: store.bikeGarage.padsWearFraction
        )
        let activeAnchor = store.bikeGarage.focusedMaintenanceComponent?.anchorKey
        let visiblePins = StudioBikeTurntableProjection.resolveWearPins(
            manifest: manifest,
            profile: .mtb,
            frameIndex: 44,
            wearInputs: wearInputs,
            selectedAnchorKey: activeAnchor,
            contentRect: rect
        )
        let axElements = StudioBikeTurntableAccessibility.elements(
            bikeName: store.bikeGarage.bikeName,
            displayedFrameIndex: 44,
            frameCount: manifest.frameCount,
            visiblePins: visiblePins,
            activeSelectedAnchor: activeAnchor,
            hasQuickServiceHandler: true
        )

        let chainElement = try XCTUnwrap(axElements.first(where: { $0.role == .wearPin(.chain) }))
        XCTAssertEqual(chainElement.label, "Цепь")
        XCTAssertEqual(chainElement.value, "40 км")
        XCTAssertTrue(chainElement.isSelected)

        let serviceElement = try XCTUnwrap(axElements.first(where: { $0.role == .quickService(.chain) }))
        XCTAssertEqual(serviceElement.label, "Смазал: Цепь")
        XCTAssertEqual(serviceElement.sortPriority, StudioBikeTurntableAccessibility.SortPriority.quickService)

        // Trigger separate quick service twice before view refresh -> strictly 1 history entry recorded.
        let controller = StudioBikeTurntableController()
        let expandedPin = try XCTUnwrap(visiblePins.first(where: { $0.anchorKey == .chain && $0.presentation.showExpandedPill }))
        let scheduleId = try XCTUnwrap(expandedPin.scheduleId)

        let firstTriggered = controller.performQuickServiceIfArmed(
            for: expandedPin,
            activeSelectedAnchor: activeAnchor
        ) { _ in
            store.recordComponentServiced(scheduleId: scheduleId)
        }
        let secondTriggered = controller.performQuickServiceIfArmed(
            for: expandedPin,
            activeSelectedAnchor: activeAnchor
        ) { _ in
            store.recordComponentServiced(scheduleId: scheduleId)
        }

        XCTAssertTrue(firstTriggered)
        XCTAssertFalse(secondTriggered)
        XCTAssertEqual(store.bikeGarage.maintenanceHistory.count, 1)
        XCTAssertEqual(store.bikeGarage.maintenanceHistory.first?.componentName, "Цепь")
        XCTAssertEqual(store.bikeGarage.maintenanceHistory.first?.actionLabel, "Смазал")
        XCTAssertEqual(store.bikeGarage.componentStatuses.first(where: { $0.preset == .chain })?.remainingPercent, 100)
    }

    func testUnavailableFrameAndFractionalAngleFormatting() {
        XCTAssertEqual(
            StudioBikeTurntableAccessibility.angleValue(displayedFrameIndex: nil, frameCount: 48),
            "Ракурс недоступен"
        )
        XCTAssertEqual(
            StudioBikeTurntableAccessibility.angleValue(displayedFrameIndex: 1, frameCount: 48),
            "7,5°"
        )
        XCTAssertEqual(
            StudioBikeTurntableAccessibility.angleValue(displayedFrameIndex: 44, frameCount: 48),
            "330°"
        )

        let elements = StudioBikeTurntableAccessibility.elements(
            bikeName: "Santa Cruz Hightower",
            displayedFrameIndex: nil,
            frameCount: 48,
            visiblePins: [],
            activeSelectedAnchor: nil,
            hasQuickServiceHandler: true
        )
        XCTAssertEqual(elements.map(\.role), [.adjustableStage, .rotateStep])
        XCTAssertEqual(elements.first?.value, "Ракурс недоступен")
    }

    func testStudioBike3DTurntableViewRemainsWithinStackSafetyLimit() {
        XCTAssertLessThanOrEqual(MemoryLayout<StudioBike3DTurntableView>.size, 256)
    }
}
