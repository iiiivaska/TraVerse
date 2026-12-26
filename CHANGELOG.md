# История изменений (CHANGELOG)

Все значимые изменения продукта **TraVerse** фиксируются в этом файле (формат [Keep a Changelog](https://keepachangelog.com/ru/1.1.0/), версионирование — [Semantic Versioning 2.0.0](https://semver.org/lang/ru/)).

Подробные правила веток, релизов и версионирования — в [`docs/agents/branching-and-versioning.md`](docs/agents/branching-and-versioning.md). Изменения макетов Figma ведутся отдельно в [`docs/design/CHANGELOG.md`](docs/design/CHANGELOG.md).

## [1.1.0](https://github.com/iiiivaska/TraVerse/compare/v1.0.0...v1.1.0) (2026-12-26)


### Добавлено

* **android/design:** TraVerse Design v1.1 PR-1 — токены C1+C2, frontier-only шейдер и Android UI ([#186](https://github.com/iiiivaska/TraVerse/issues/186)) ([#187](https://github.com/iiiivaska/TraVerse/issues/187)) ([c90a3a9](https://github.com/iiiivaska/TraVerse/commit/c90a3a9930af4f7856c6bd632b5c3f9ea188ae9c))
* **android:** PR-20-5a — Rich lock-screen ride notification & Android 14/15 PAUSED FGS survival ([#236](https://github.com/iiiivaska/TraVerse/issues/236)) ([74d1487](https://github.com/iiiivaska/TraVerse/commit/74d14871715890ac838bfa7910a70b0c3ef13ca4))
* **android:** PR-20-6a — TraVerse 2.0 Map, 3-theme Cube/Horizon/Vice, exact pins, Valhalla prefs & 0.4s HUD ([#242](https://github.com/iiiivaska/TraVerse/issues/242)) ([963e7b5](https://github.com/iiiivaska/TraVerse/commit/963e7b5d2885e91042a30e39a554fa1b747fc5f9))
* **android:** PR-20-7a — TraVerse 2.0 Logbook, Time-Lapse v1.3-K, 220dp 3D Garage & Settings ([#247](https://github.com/iiiivaska/TraVerse/issues/247)) ([b763ca1](https://github.com/iiiivaska/TraVerse/commit/b763ca1ca8dce363fe46a4bc33ea6a6070665120))
* **android:** PR-21-5a — Android v2.1.0 Field Navigator & Explorer Companion ([#270](https://github.com/iiiivaska/TraVerse/issues/270)) ([#272](https://github.com/iiiivaska/TraVerse/issues/272)) ([dde3ef7](https://github.com/iiiivaska/TraVerse/commit/dde3ef76b7344bf2a5cd74d8f515abee350ec5d2))
* **android:** PR-C35-3b — Cartography 3.5 OpenGL MapLibre, JNI облака/DEM v2 и 3D-макет рельефа ([#293](https://github.com/iiiivaska/TraVerse/issues/293)) ([#296](https://github.com/iiiivaska/TraVerse/issues/296)) ([c4cb2f8](https://github.com/iiiivaska/TraVerse/commit/c4cb2f867862c3856c72f9f016e3d1df8bd0d2ad))
* **android:** PR-C35P-2b — взаимно простые объёмные облака 704/448 и токенная прозрачность тумана ([#301](https://github.com/iiiivaska/TraVerse/issues/301)) ([#303](https://github.com/iiiivaska/TraVerse/issues/303)) ([44e340f](https://github.com/iiiivaska/TraVerse/commit/44e340fb98377c506949942787889dc12d68dae6))
* **android:** PR-M2b — Cartography 2.0 MapLibre style, offline Cyrillic labels, Chaikin fog & Cube/Horizon/Vice parity ([#257](https://github.com/iiiivaska/TraVerse/issues/257)) ([f4c25d3](https://github.com/iiiivaska/TraVerse/commit/f4c25d38f59a4ae21b443d5bb8863323dc440834))
* **android:** TraVerse 3.0 — редизайн UI, острые H3-гексагоны и Cartography 3.0 ([#285](https://github.com/iiiivaska/TraVerse/issues/285)) ([#287](https://github.com/iiiivaska/TraVerse/issues/287)) ([59469c5](https://github.com/iiiivaska/TraVerse/commit/59469c58535851e30efd1cffcb64dcbb47ad3def))
* **android:** v1.0.0 Release APK/AAB — живые Cloudflare URLs, Sentry EU DSN, signingConfig и ic_launcher ([#152](https://github.com/iiiivaska/TraVerse/issues/152)) ([c81ead3](https://github.com/iiiivaska/TraVerse/commit/c81ead36e2066a005a13c6dcd702ef6b3fbfe8e1))
* **android:** v1.2-D PR-W2-6a — Ride History ledger & Ride Detail screen ([#218](https://github.com/iiiivaska/TraVerse/issues/218)) ([21cd492](https://github.com/iiiivaska/TraVerse/commit/21cd492610521343772c19d9b66b897b4a66673c))
* **android:** живая карта Москвы, GPU-туман и FD-импорт ([#112](https://github.com/iiiivaska/TraVerse/issues/112)) ([#114](https://github.com/iiiivaska/TraVerse/issues/114)) ([129e8af](https://github.com/iiiivaska/TraVerse/commit/129e8af321e41016f9afe2d2c1975c3e1eea8132))
* **android:** живые квесты Valhalla/DEM, SQLite CRUD Гаража, Privacy Zone, сводка Бэкапа и зеркало riderId ([#178](https://github.com/iiiivaska/TraVerse/issues/178)) ([#180](https://github.com/iiiivaska/TraVerse/issues/180)) ([6b8f7d3](https://github.com/iiiivaska/TraVerse/commit/6b8f7d39ee1d74129b5c21cc6675e5141003c11d))
* **android:** паритет PR-3 — Sunlight HUD, 9:16 открытка, JNI Valhalla costing и ru-mow-moscow ([#182](https://github.com/iiiivaska/TraVerse/issues/182)) ([#185](https://github.com/iiiivaska/TraVerse/issues/185)) ([404346f](https://github.com/iiiivaska/TraVerse/commit/404346f1d51c727ec65420d2107a811c0176cda3))
* **android:** статический Android Valhalla 3.9.3 SDK и TV_ROUTE_WITH_VALHALLA=ON ([#125](https://github.com/iiiivaska/TraVerse/issues/125)) ([#129](https://github.com/iiiivaska/TraVerse/issues/129)) ([9b8da2f](https://github.com/iiiivaska/TraVerse/commit/9b8da2ff9a32dfe2a06eda276a53186a7c0758d1))
* **android:** тонкий Jetpack Compose UI — 5 флоу / 19 экранов по Figma [READY FOR DEV] ([#102](https://github.com/iiiivaska/TraVerse/issues/102)) ([#105](https://github.com/iiiivaska/TraVerse/issues/105)) ([1edc0e0](https://github.com/iiiivaska/TraVerse/commit/1edc0e0913ccde0629b75068e18a9d0a893c716b))
* **anti-cheat:** DEM hex_index.bin.zst для античита (iOS/Android), USER_OVERRIDDEN_DESCENT и [P2] фиксы [#119](https://github.com/iiiivaska/TraVerse/issues/119)/[#120](https://github.com/iiiivaska/TraVerse/issues/120) ([#130](https://github.com/iiiivaska/TraVerse/issues/130)) ([e4d3054](https://github.com/iiiivaska/TraVerse/commit/e4d3054c654c085f05cdd5fd8a0b66951dcb8bf8))
* **apps:** v1.1-A PR-3 — глобальная подложка z0–z6 и менеджер офлайн-паков (iOS & Android) ([#200](https://github.com/iiiivaska/TraVerse/issues/200)) ([#201](https://github.com/iiiivaska/TraVerse/issues/201)) ([13cab12](https://github.com/iiiivaska/TraVerse/commit/13cab12aa79b56ae1b7f50f13d399cf80983d820))
* **apps:** v1.1-B PR-5 — ручной конструктор маршрута 1–5 гексов и экспорт GPX 1.1 на Android и iOS ([#202](https://github.com/iiiivaska/TraVerse/issues/202)) ([#203](https://github.com/iiiivaska/TraVerse/issues/203)) ([9aa1e7b](https://github.com/iiiivaska/TraVerse/commit/9aa1e7b63ac4d6a89aef1c5a075d9a39ed6b03e1))
* **apps:** v1.1-C PR-6 — SQLite maintenance_schedules в Гараже, Остров территории и открытка вехи 9:16 (Android & iOS) ([#204](https://github.com/iiiivaska/TraVerse/issues/204)) ([#205](https://github.com/iiiivaska/TraVerse/issues/205)) ([be58d7e](https://github.com/iiiivaska/TraVerse/commit/be58d7e394cfb019c46c049e4f0162eee6aef4ee))
* **apps:** v1.2-E PR-W2-3 — Interactive 360° 3D Bike in Garage with live wear colors (Android & iOS) ([#214](https://github.com/iiiivaska/TraVerse/issues/214)) ([4e55dff](https://github.com/iiiivaska/TraVerse/commit/4e55dff711269d0d4e3b8a41c0171a332594670b))
* **apps:** v1.2-F PR-W2-4 — Offline TTS voice guidance & transient audio ducking in Active Ride HUD (Android & iOS) ([#213](https://github.com/iiiivaska/TraVerse/issues/213)) ([5ff9b2c](https://github.com/iiiivaska/TraVerse/commit/5ff9b2c9242b32e210939e6c29879b76451c89ec))
* **apps:** не-UI сборка, DI Composition Root и Gate 3 APK CI для apps/android и apps/ios ([#78](https://github.com/iiiivaska/TraVerse/issues/78)) ([#80](https://github.com/iiiivaska/TraVerse/issues/80)) ([1730653](https://github.com/iiiivaska/TraVerse/commit/1730653dbf1e86899030608fb3dc463c93defcbf))
* **billing:** интеграция RevenueCat SDK, Keychain-квоты, Day-11 trial и E2E 14d offline grace ([#134](https://github.com/iiiivaska/TraVerse/issues/134)) ([#140](https://github.com/iiiivaska/TraVerse/issues/140)) ([978fab8](https://github.com/iiiivaska/TraVerse/commit/978fab83b7899d24c1c671a69b101ab8e8ec1dfc))
* **ci:** Gate 8 — Published Consumer Contract CI для 4 публичных SDK v0.1.0 + R8 ([#76](https://github.com/iiiivaska/TraVerse/issues/76)) ([#79](https://github.com/iiiivaska/TraVerse/issues/79)) ([cdafcf2](https://github.com/iiiivaska/TraVerse/commit/cdafcf2422eda1686a433281c01773c2d3a53286))
* **ci:** TestFlight 1-Click CI/CD (3 группы, авто What to Test и визард секретов, [#151](https://github.com/iiiivaska/TraVerse/issues/151)) ([#155](https://github.com/iiiivaska/TraVerse/issues/155)) ([b2c9c0e](https://github.com/iiiivaska/TraVerse/commit/b2c9c0e42afd81e8528f64746ae2db419bc36a38))
* **design-system:** 23 доменно-нейтральных Tv* компонента SwiftUI + Compose ([#96](https://github.com/iiiivaska/TraVerse/issues/96)) ([#97](https://github.com/iiiivaska/TraVerse/issues/97)) ([7290a3c](https://github.com/iiiivaska/TraVerse/commit/7290a3cd52a59abff9291fc8af75200042685901))
* **design-system:** Cartography 3.5 L0 токены — тонкие грани H3, облачный туман, 3D-свет и тактильный атлас ([#290](https://github.com/iiiivaska/TraVerse/issues/290)) ([#291](https://github.com/iiiivaska/TraVerse/issues/291)) ([7244783](https://github.com/iiiivaska/TraVerse/commit/724478390d6d14af53c7a2efb2edb94920b771e4))
* **design-system:** PR-20-3 — TraVerse 2.0 3-theme engine (Cube/Horizon/Vice), 36 native icons & anti-slop primitives ([#231](https://github.com/iiiivaska/TraVerse/issues/231)) ([0784a1e](https://github.com/iiiivaska/TraVerse/commit/0784a1eda2b748876c486bcbbaf5669986fe650c))
* **design-system:** PR-C35P-1b — Cartography 3.5+ токены воздушной вуали Рэлея и объёмных облаков ([#298](https://github.com/iiiivaska/TraVerse/issues/298)) ([#299](https://github.com/iiiivaska/TraVerse/issues/299)) ([10e51ce](https://github.com/iiiivaska/TraVerse/commit/10e51ce1b8f8e269521de335eac218f5fc709162))
* **design-system:** PR-M1b — полировка ночных картографических токенов Vice (туман 41%, дороги, подписи воды) ([#260](https://github.com/iiiivaska/TraVerse/issues/260)) ([a3f8629](https://github.com/iiiivaska/TraVerse/commit/a3f8629b730f4765a343d9446222decaa3e57aec))
* **design-system:** TraVerse 3.0 Design Tokens (4 режима) и Cartography 3.0 MapLibre Styles ([#284](https://github.com/iiiivaska/TraVerse/issues/284)) ([c128b61](https://github.com/iiiivaska/TraVerse/commit/c128b61dd042cf4d3786494a4d96945e58466853))
* **design-system:** Фаза 1 Token SSOT (147 переменных Figma 01), кодоген, AST Gate 6 и catalog-app ([#46](https://github.com/iiiivaska/TraVerse/issues/46)) ([#48](https://github.com/iiiivaska/TraVerse/issues/48)) ([63cc28e](https://github.com/iiiivaska/TraVerse/commit/63cc28ef118b5f808f27fe24fd3b60c19e6fa29e))
* **domain-core:** PR-21-2 — Odin maneuvers, off-route auto-reroute, auto-pause, GPX route importer, offline gazetteer & elevation scrubber ([#266](https://github.com/iiiivaska/TraVerse/issues/266)) ([0b54f13](https://github.com/iiiivaska/TraVerse/commit/0b54f13a8b62367f2ffdf82d35a241484ac7fcfa))
* **domain-core:** PR-22-2 — Smart Garage 2.2, WebMercator Time-Lapse Planner и Fog Zoom-LOD ([#277](https://github.com/iiiivaska/TraVerse/issues/277)) ([#278](https://github.com/iiiivaska/TraVerse/issues/278)) ([6680af9](https://github.com/iiiivaska/TraVerse/commit/6680af92e04d623a6b1cad5c75758ab335119777))
* **domain-storage:** реализовать Walking Skeleton L1 domain-core и L2 storage ([#49](https://github.com/iiiivaska/TraVerse/issues/49)) ([#54](https://github.com/iiiivaska/TraVerse/issues/54)) ([6f012b4](https://github.com/iiiivaska/TraVerse/commit/6f012b40c10989eabf2c4ba3342fe0e9fdc54ec7))
* **domain:** v1.2 PR-W2-1 — RideVoiceCueEngine, ProceduralBike3DModel and MultiSourceDeduplicator self-bundle fix ([#209](https://github.com/iiiivaska/TraVerse/issues/209)) ([6235350](https://github.com/iiiivaska/TraVerse/commit/6235350dcf35c7bec47aaf31cd2b2911ce03469e))
* **domain:** v1.3 PR-W3-1 — SmartFogLoopGenerator, LiveTelemetry, MapCameraTracking & AtlasTimeLapse engines ([#227](https://github.com/iiiivaska/TraVerse/issues/227)) ([822577b](https://github.com/iiiivaska/TraVerse/commit/822577bad920db667d4054519bd04c47400abc46))
* **gps-wal:** живой CoreLocation, SimulatorHost liveGraph, Android runtime permissions и 1Hz WAL crash-recovery E2E ([#133](https://github.com/iiiivaska/TraVerse/issues/133)) ([#138](https://github.com/iiiivaska/TraVerse/issues/138)) ([674c17c](https://github.com/iiiivaska/TraVerse/commit/674c17cac64d4c627b7ba0f7b0a0a07a533ed406))
* **harness:** add dual-model Architecture Advisory Council (Claude Opus + ChatGPT Astra) ([6f9b98f](https://github.com/iiiivaska/TraVerse/commit/6f9b98f58c34227f2dc90799fec54e065704fa1f))
* **harness:** add orchestrator context monitor, owner-approved handoff, and Decisions auto-connect ([acc624a](https://github.com/iiiivaska/TraVerse/commit/acc624ac6d7b12f74179564f62d1d28e5699ce4d))
* **harness:** add pre-PR README sync guard and fully sync root README.md ([6d2ee6f](https://github.com/iiiivaska/TraVerse/commit/6d2ee6fd2463d5438197d4f2984c12a89d63988c))
* **harness:** add safe origin/main sync script and cross-agent SessionStart freshness hooks ([0280f49](https://github.com/iiiivaska/TraVerse/commit/0280f49c07a49954e735888fe13d09fa7b307c29))
* **harness:** дедупликация merge-gate, протокол ≤2 раундов ревью и живой E2E-5 L0→Gate 9 ([#89](https://github.com/iiiivaska/TraVerse/issues/89)) ([#90](https://github.com/iiiivaska/TraVerse/issues/90)) ([a7912ac](https://github.com/iiiivaska/TraVerse/commit/a7912acbcc9c4de5d6bd65b77c28176c8171736b))
* **infra:** каркас модульного монорепо (ADR-001/005), 3 Layer-0 SDK, CI Gates 1-3/5/7 и Split-Push dry-run ([#45](https://github.com/iiiivaska/TraVerse/issues/45)) ([#47](https://github.com/iiiivaska/TraVerse/issues/47)) ([209be16](https://github.com/iiiivaska/TraVerse/commit/209be167030221e76068ed27bc9642ce493d0d1d))
* **integration:** Gate 4 и сквозной не-UI E2E контур L0→L1→L2→L3 ([#77](https://github.com/iiiivaska/TraVerse/issues/77)) ([#81](https://github.com/iiiivaska/TraVerse/issues/81)) ([051d5ea](https://github.com/iiiivaska/TraVerse/commit/051d5ea860079f85fb19be1e93a47285141e40f2))
* **ios:** Cartography 3.5 — облачный туман, 3D-макет рельефа, тонкие грани H3 и тактильный атлас ([#294](https://github.com/iiiivaska/TraVerse/issues/294)) ([#295](https://github.com/iiiivaska/TraVerse/issues/295)) ([bfe2d29](https://github.com/iiiivaska/TraVerse/commit/bfe2d29374e7ade337f81774b0c12304b3a7f331))
* **ios:** Cartography 3.5+ — взаимно простые 704/448 объёмные кучевые облака и токенная прозрачность ([#302](https://github.com/iiiivaska/TraVerse/issues/302)) ([#304](https://github.com/iiiivaska/TraVerse/issues/304)) ([e5b6644](https://github.com/iiiivaska/TraVerse/commit/e5b6644f9e2a31d61d1e80a08dfc77c019ebe916))
* **ios:** PR-20-5b — Ride Live Activity & Dynamic Island WidgetExtension ([#239](https://github.com/iiiivaska/TraVerse/issues/239)) ([07eb4e8](https://github.com/iiiivaska/TraVerse/commit/07eb4e869d45fc9de5664bbc32f5c191c4a61c9a))
* **ios:** PR-20-6b — TraVerse 2.0 Map, 3-theme Cube/Horizon/Vice, exact pins, Valhalla prefs & 0.4s HUD ([#245](https://github.com/iiiivaska/TraVerse/issues/245)) ([c0fca65](https://github.com/iiiivaska/TraVerse/commit/c0fca652475ab45458dd0efc4494e7748eed73be))
* **ios:** PR-20-7b — TraVerse 2.0 Logbook, Time-Lapse v1.3-K, 220pt 3D Garage & Settings ([#249](https://github.com/iiiivaska/TraVerse/issues/249)) ([ad35fd2](https://github.com/iiiivaska/TraVerse/commit/ad35fd25bf6cd9eaa51d9d4974432a4f811a9908))
* **ios:** PR-21-5b — iOS v2.1.0 Field Navigator & Explorer Companion ([#271](https://github.com/iiiivaska/TraVerse/issues/271)) ([#273](https://github.com/iiiivaska/TraVerse/issues/273)) ([b78b5d4](https://github.com/iiiivaska/TraVerse/commit/b78b5d45f223eebd63367a36c3a11b7214846d73))
* **ios:** PR-M2a — Cartography 2.0 MapLibre style, offline Cyrillic labels & Cube/Horizon/Vice parity ([#258](https://github.com/iiiivaska/TraVerse/issues/258)) ([26dfa7b](https://github.com/iiiivaska/TraVerse/commit/26dfa7bc9eab15ee1c9a656fbdb16145531b0559))
* **ios:** TraVerse 3.0 — полный редизайн iOS UI, чёткие H3-гексы и живые скриншоты ([#286](https://github.com/iiiivaska/TraVerse/issues/286)) ([#288](https://github.com/iiiivaska/TraVerse/issues/288)) ([42b621e](https://github.com/iiiivaska/TraVerse/commit/42b621e25e91006c2c17b03f393f75b306131658))
* **ios:** TraVerse Design v1.1 PR-2 — карта C1, frontier Metal fog, 4-вкладочная навигация, чистый Гараж и HUD ([#192](https://github.com/iiiivaska/TraVerse/issues/192)) ([#195](https://github.com/iiiivaska/TraVerse/issues/195)) ([1688c3c](https://github.com/iiiivaska/TraVerse/commit/1688c3c32f6b94523685dbddc72587b0f61b3e0c))
* **ios:** TraVerseApp v1.0.0 production iPhone target и скрипт TestFlight ([#150](https://github.com/iiiivaska/TraVerse/issues/150)) ([#153](https://github.com/iiiivaska/TraVerse/issues/153)) ([adb302c](https://github.com/iiiivaska/TraVerse/commit/adb302ccf054a04bade8105510e0f386392890f7))
* **ios:** v1.2-D PR-W2-6b — Ride History ledger & Ride Detail screen ([#224](https://github.com/iiiivaska/TraVerse/issues/224)) ([aa8cf82](https://github.com/iiiivaska/TraVerse/commit/aa8cf823e411404c0f1cc671da5aca51c23b13ac))
* **ios:** v1.2-G PR-W2-5 — Opt-in Apple HealthKit write-back for NATIVE_GPS rides ([#217](https://github.com/iiiivaska/TraVerse/issues/217)) ([2a6f2bf](https://github.com/iiiivaska/TraVerse/commit/2a6f2bf955c83d089c950d4406fb71213d2db106))
* **ios:** живая карта Москвы, Metal-туман и пять нативных портов ([#116](https://github.com/iiiivaska/TraVerse/issues/116)) ([d2eed5f](https://github.com/iiiivaska/TraVerse/commit/d2eed5f4df57a2be2ff034f129662a3bfeed3bdd))
* **ios:** подключить .liveEmpty, реальный Гараж в SQLite и живые метрики квестов Valhalla/DEM ([#168](https://github.com/iiiivaska/TraVerse/issues/168)) ([#171](https://github.com/iiiivaska/TraVerse/issues/171)) ([6bcd836](https://github.com/iiiivaska/TraVerse/commit/6bcd836c223f3c0926d92ac08a0bbf616ab13c64))
* **ios:** тонкий SwiftUI UI — 5 флоу / 19 экранов по Figma [READY FOR DEV] ([#101](https://github.com/iiiivaska/TraVerse/issues/101)) ([#104](https://github.com/iiiivaska/TraVerse/issues/104)) ([c72a48b](https://github.com/iiiivaska/TraVerse/commit/c72a48bbbf87f4e244791c4731eda43a252919ca))
* **kmp/storage:** миграция SQLDelight 1-&gt;2, бэкап v2 (N-1) и H3 BFS Остров Territory ([#194](https://github.com/iiiivaska/TraVerse/issues/194)) ([#196](https://github.com/iiiivaska/TraVerse/issues/196)) ([9aa57b9](https://github.com/iiiivaska/TraVerse/commit/9aa57b9232bdd43212c0880a13c3502994892e8f))
* **kmp:** PR-20-2 — ExactWaypointRoutePlanner, RoutingPreferences & Apple 5.1.3 Time-Lapse storage ([#233](https://github.com/iiiivaska/TraVerse/issues/233)) ([127c47b](https://github.com/iiiivaska/TraVerse/commit/127c47b49c46a8ea2988c1abfc2cba8d4c8bf57c))
* **kmp:** PR-20-4 — AtlasMapViewModel exact pins/smart loops, AtlasTimeLapseViewModel & TVHX snapshot ([#238](https://github.com/iiiivaska/TraVerse/issues/238)) ([1daff90](https://github.com/iiiivaska/TraVerse/commit/1daff908bf5aa0123fb79ac4f00ca6b766c2b26b))
* **kmp:** PR-21-4 — связка platform-adapters и presentation-core (Odin v3, Gazetteer JNI, B1 Минск, Auto-Reroute, Auto-Pause, Saved Routes, Scrubber, Time-Lapse, Post-Ride) ([#269](https://github.com/iiiivaska/TraVerse/issues/269)) ([41eb63a](https://github.com/iiiivaska/TraVerse/commit/41eb63adc72eb667de2353043a8c0db15319207a))
* **kmp:** v1.2-D PR-W2-2 — RideSummary, запросы истории SQLDelight и RideHistory/DetailViewModels ([#208](https://github.com/iiiivaska/TraVerse/issues/208)) ([#210](https://github.com/iiiivaska/TraVerse/issues/210)) ([416ffe0](https://github.com/iiiivaska/TraVerse/commit/416ffe00e37bca068efb28fbed564a1d470ded97))
* **kmp:** ручной конструктор маршрута ManualHexRoutePlanner, GPX 1.1 и AtlasMapViewModel ([#198](https://github.com/iiiivaska/TraVerse/issues/198)) ([#199](https://github.com/iiiivaska/TraVerse/issues/199)) ([c86bfda](https://github.com/iiiivaska/TraVerse/commit/c86bfda2f3b2d290838baf2e00b13304aa489b6b))
* **map-fog-engine:** B1-split Walking Skeleton — worker fog-prep (40K/500K), iOS Metal R8 и Android GLESv3 ([#52](https://github.com/iiiivaska/TraVerse/issues/52)) ([#55](https://github.com/iiiivaska/TraVerse/issues/55)) ([9444675](https://github.com/iiiivaska/TraVerse/commit/944467599c470c2c77055c6a72a3552db1706bed))
* **map-fog-engine:** C++20 volumetric cumulus cloud synthesis & coprime 704/448 JNI validator ([#297](https://github.com/iiiivaska/TraVerse/issues/297)) ([#300](https://github.com/iiiivaska/TraVerse/issues/300)) ([1541581](https://github.com/iiiivaska/TraVerse/commit/15415819f502f44a2d4808bd8cc2f11b68b8dd1b))
* **map:** PR-M1 — Offline Noto Sans Cyrillic PBF glyphs & Cartography 2.0 map.* tokens ([#254](https://github.com/iiiivaska/TraVerse/issues/254)) ([e5e73ec](https://github.com/iiiivaska/TraVerse/commit/e5e73ec3b4d31ce42fce2cbccb82be2756a1ab3e))
* **native:** PR-22-1 — C++20 3-tier Chaikin fog union, DEM relief/contours, and batch H3 resolver ([#275](https://github.com/iiiivaska/TraVerse/issues/275)) ([#280](https://github.com/iiiivaska/TraVerse/issues/280)) ([ed65c17](https://github.com/iiiivaska/TraVerse/commit/ed65c17de3cec830c31d77d744e794a96cad8a9c))
* **native:** PR-C35-1 — C++20 3D-макет рельефа, периодические облачные тайлы и острый H3-гекс ([#289](https://github.com/iiiivaska/TraVerse/issues/289)) ([#292](https://github.com/iiiivaska/TraVerse/issues/292)) ([71e3c83](https://github.com/iiiivaska/TraVerse/commit/71e3c83936ae1add5b8111fd02a012dd9010602c))
* **observability:** ADR-006 Фаза 2 — 1–2 MiB circular mmap WARN+ black box ([#91](https://github.com/iiiivaska/TraVerse/issues/91)) ([#94](https://github.com/iiiivaska/TraVerse/issues/94)) ([6d16255](https://github.com/iiiivaska/TraVerse/commit/6d16255139652dd4a2cd7aab1c5d4f505e35ebbf))
* **observability:** L0 C11 typed log sinks и Vyukov MPSC Flight Recorder ([#85](https://github.com/iiiivaska/TraVerse/issues/85)) ([#87](https://github.com/iiiivaska/TraVerse/issues/87)) ([90492c3](https://github.com/iiiivaska/TraVerse/commit/90492c3c011eeeb55317b5142a1fb3591690b545))
* **observability:** L2/L4 ObservabilityHub, Allowlist Firewall, inspect-logs.py и Gate 9 CI ([#86](https://github.com/iiiivaska/TraVerse/issues/86)) ([#88](https://github.com/iiiivaska/TraVerse/issues/88)) ([2775719](https://github.com/iiiivaska/TraVerse/commit/2775719eb1bd479746a4912253fc236db761d8b5))
* **offline-routing-core:** Valhalla Odin манёвры (C11 ABI v3) и PMTiles v3 MVT Gazetteer ([#267](https://github.com/iiiivaska/TraVerse/issues/267)) ([074c71a](https://github.com/iiiivaska/TraVerse/commit/074c71ab3b01925610ce143b111d0e1b2770a63e))
* **offline-routing-core:** Walking Skeleton [#35](https://github.com/iiiivaska/TraVerse/issues/35) multi-pack tar assembler и 16 MB pthread Router Actor ([#51](https://github.com/iiiivaska/TraVerse/issues/51)) ([#53](https://github.com/iiiivaska/TraVerse/issues/53)) ([5b8090b](https://github.com/iiiivaska/TraVerse/commit/5b8090b60721c2595c006d0fe8d3fd2b920177c1))
* **pipeline:** add Full Minsk Region Pack (by-hm-minsk) config & workflow ([#221](https://github.com/iiiivaska/TraVerse/issues/221)) ([173af44](https://github.com/iiiivaska/TraVerse/commit/173af4498094d114f0aa91fe86a3f4cb3f1af834))
* **pipeline:** живой тестовый Region Pack центра Москвы ([#110](https://github.com/iiiivaska/TraVerse/issues/110)) ([3773861](https://github.com/iiiivaska/TraVerse/commit/377386195107b8a14e622a4c20fc5d63bec47a89))
* **platform-adapters:** слой L2 — Redactor, C11/JNI мосты, RevenueCat, Location и HealthKit ([#58](https://github.com/iiiivaska/TraVerse/issues/58)) ([#66](https://github.com/iiiivaska/TraVerse/issues/66)) ([44ed048](https://github.com/iiiivaska/TraVerse/commit/44ed048325a0020bf74c4b39a7c02a8c93917722))
* **presentation-core:** апгрейд SKIE 0.10.16 под Kotlin 2.1.20 и 7 KMP ViewModels (L3, [#59](https://github.com/iiiivaska/TraVerse/issues/59)) ([#65](https://github.com/iiiivaska/TraVerse/issues/65)) ([e26a126](https://github.com/iiiivaska/TraVerse/commit/e26a126760ae3977d3c743b746a112466262697d))
* **recording:** подключить Uber H3 и импорт треков по FD ([#107](https://github.com/iiiivaska/TraVerse/issues/107)) ([#109](https://github.com/iiiivaska/TraVerse/issues/109)) ([c13d13a](https://github.com/iiiivaska/TraVerse/commit/c13d13a3791b6769d40edeb7b83842ab9b4987c3))
* **region-pack-builder:** воспроизводимый сборщик Region Pack ([#60](https://github.com/iiiivaska/TraVerse/issues/60)) ([#64](https://github.com/iiiivaska/TraVerse/issues/64)) ([bf23fe0](https://github.com/iiiivaska/TraVerse/commit/bf23fe04923c412b342eddc89d4f3c577f543aae))
* **region-pack:** v1.1-A PR-1 — глобальная подложка z0–z6 PMTiles, конфиг СПб (КАД) и мульти-тайловый SRTM DEM ([#193](https://github.com/iiiivaska/TraVerse/issues/193)) ([#197](https://github.com/iiiivaska/TraVerse/issues/197)) ([51051f6](https://github.com/iiiivaska/TraVerse/commit/51051f658b62c21556f9ca6ead1125c86f926d77))
* **region-pack:** дистрибуция Region Pack (catalog.json, R2 публикатор и HTTPS/Range загрузчики iOS+Android) ([#139](https://github.com/iiiivaska/TraVerse/issues/139)) ([4b6edc2](https://github.com/iiiivaska/TraVerse/commit/4b6edc2fa2c030cb18b59146ec4919bb68b2d15d))
* **region-pack:** конфиг полного пака Москвы (ru-mow-moscow, МКАД), --config и слияние R2 catalog.json ([#181](https://github.com/iiiivaska/TraVerse/issues/181)) ([#184](https://github.com/iiiivaska/TraVerse/issues/184)) ([3bb1193](https://github.com/iiiivaska/TraVerse/commit/3bb1193d439daba56dd039af17b475f7f7de7b0e))
* **release:** единый Release Flow на GitHub Environments и release-please ([#160](https://github.com/iiiivaska/TraVerse/issues/160)) ([#189](https://github.com/iiiivaska/TraVerse/issues/189)) ([d4476ab](https://github.com/iiiivaska/TraVerse/commit/d4476ab4c3eb28d104975668b72e7f2778274c99))
* **release:** интегрировать app-store-compliance в релизный цикл iOS/Android ([#63](https://github.com/iiiivaska/TraVerse/issues/63)) ([7ab72d4](https://github.com/iiiivaska/TraVerse/commit/7ab72d48945a29336aec90d865b031c20166a7ba))
* **release:** предрелизная полировка [P2] Волны 4A и Store Readiness v1.0.0 ([#136](https://github.com/iiiivaska/TraVerse/issues/136)) ([#137](https://github.com/iiiivaska/TraVerse/issues/137)) ([6906f2e](https://github.com/iiiivaska/TraVerse/commit/6906f2ec8eeb2f24985c8f971b3fc0ba99135873))
* **review:** add AI PR review constitution, gpt-6.2-sol reviewer script, and closed-loop fix protocol ([fa25fa4](https://github.com/iiiivaska/TraVerse/commit/fa25fa44a1f9842d85013e1f3362851d9dd7016d))
* **review:** enforce Codex Code Review as a hard PR merge blocker (GitHub status + cross-agent hook) ([a7759fd](https://github.com/iiiivaska/TraVerse/commit/a7759fd879d92f5514f03d0d189372b6414fe4a5))
* **ride-recording-core:** C++20/C11 Walking Skeleton (WAL N-1, DEM античит, FIT/GPX/TCX/ZIP, cellset, circle clip) ([#56](https://github.com/iiiivaska/TraVerse/issues/56)) ([f443716](https://github.com/iiiivaska/TraVerse/commit/f443716cfa0d36d58fe6eb72f992277746e8df7e))
* **routing:** PR-20-1 — Valhalla RoutingPreferences v2 (roads/hills/alternates/radius) & cached iOS actor ([#230](https://github.com/iiiivaska/TraVerse/issues/230)) ([2757a7c](https://github.com/iiiivaska/TraVerse/commit/2757a7c2d83293bf6838b2242e9942ebe0d1948b))
* **site:** Free Winter Beta, Design v1.1 Topo-Paper & Amber, and live pages.dev links ([#188](https://github.com/iiiivaska/TraVerse/issues/188)) ([#190](https://github.com/iiiivaska/TraVerse/issues/190)) ([ac686ad](https://github.com/iiiivaska/TraVerse/commit/ac686ad2b4578e3b1becc85f195f0cdfd29b7324))
* **site:** статический сайт traverse.bike (/, /privacy, /terms, RU+EN) ([#147](https://github.com/iiiivaska/TraVerse/issues/147)) ([#148](https://github.com/iiiivaska/TraVerse/issues/148)) ([1c25abf](https://github.com/iiiivaska/TraVerse/commit/1c25abf34ec1044d6f9e5f5083adcdeeec483b4c))
* **storage:** PR-22-3 — SQLDelight v4 (Умный Гараж 2.2), изоляция Apple 5.1.3 и AtlasBackupService v4 ([#279](https://github.com/iiiivaska/TraVerse/issues/279)) ([05eecea](https://github.com/iiiivaska/TraVerse/commit/05eecea2639e4f77c3643f932f2d54dbe72b7915))
* **storage:** SQLDelight v3 (saved_routes), изоляция Apple 5.1.3 и N-1 бэкап v3 ([#263](https://github.com/iiiivaska/TraVerse/issues/263)) ([#265](https://github.com/iiiivaska/TraVerse/issues/265)) ([68f75b7](https://github.com/iiiivaska/TraVerse/commit/68f75b7649b6214ed2d9bc14f85a06eda3362a4b))


### Исправлено

* **android:** персистентный старт, автозагрузка Region Pack, живой MapLibre и ODbL ([#176](https://github.com/iiiivaska/TraVerse/issues/176)) ([#177](https://github.com/iiiivaska/TraVerse/issues/177)) ([5ac06ea](https://github.com/iiiivaska/TraVerse/commit/5ac06ea4d3b95489e09c034ef93909101b3f154c))
* **android:** полировка карты, Privacy Zone и ZIP-импорта ([#117](https://github.com/iiiivaska/TraVerse/issues/117)) ([#120](https://github.com/iiiivaska/TraVerse/issues/120)) ([631623b](https://github.com/iiiivaska/TraVerse/commit/631623b76c31e26a9ea0cb961bb4e1b4e7b0e62a))
* **ci:** grant checks:read and issues:read for Codex Code Review Gate GraphQL query ([70c560c](https://github.com/iiiivaska/TraVerse/commit/70c560c8d984ac15e20df5d1e56d704a1bcc5649))
* **ci:** grant pull-requests permission for gitleaks-action on PR events ([03b2e3a](https://github.com/iiiivaska/TraVerse/commit/03b2e3a802a5934128085456b4befa495d0e7301))
* **ci:** skip Russian PR template body check for dependabot[bot] PRs ([0b2665f](https://github.com/iiiivaska/TraVerse/commit/0b2665fd317728f6e8713cf2c8b06b8615a958a2))
* **ci:** фикс isInternalGroup в TestFlight ASC и двухуровневая политика AI-ревью ([#163](https://github.com/iiiivaska/TraVerse/issues/163)) ([#164](https://github.com/iiiivaska/TraVerse/issues/164)) ([f915886](https://github.com/iiiivaska/TraVerse/commit/f915886ab6892a58ce8f59f55450471bafff9de2))
* **compliance:** устранить critical/high находки стор-комплаенса на iOS и Android ([#141](https://github.com/iiiivaska/TraVerse/issues/141)) ([#144](https://github.com/iiiivaska/TraVerse/issues/144)) ([9b1ba82](https://github.com/iiiivaska/TraVerse/commit/9b1ba824aa6c46fe02cb56584a44d40a989e9cd3))
* **harness:** починить headless-запуск Claude Opus в scripts/arch-council.py ([#36](https://github.com/iiiivaska/TraVerse/issues/36)) ([#37](https://github.com/iiiivaska/TraVerse/issues/37)) ([adde429](https://github.com/iiiivaska/TraVerse/commit/adde429488250f2b0f31d78e74ca18223a01ffb5))
* **ios:** eliminate &gt;1MB SwiftUI Debug stack overflow in TraVerseRootView.screenContent ([#223](https://github.com/iiiivaska/TraVerse/issues/223)) ([341cb39](https://github.com/iiiivaska/TraVerse/commit/341cb3916628d8970f85d1902b0895ccbfab7d48))
* **ios:** GPS/синяя точка/квесты, Fog of War при pan/zoom, DevPro, Tab Bar и Гараж ([#179](https://github.com/iiiivaska/TraVerse/issues/179)) ([#183](https://github.com/iiiivaska/TraVerse/issues/183)) ([93f6fa8](https://github.com/iiiivaska/TraVerse/commit/93f6fa8a128c4e85b68765fd45252315b2fb899b))
* **ios:** NSHealthUpdateUsageDescription, macos-26 (iOS 26+ SDK) и дефолт Bundle ID com.iiiivaska.TraVerse ([#162](https://github.com/iiiivaska/TraVerse/issues/162)) ([d2e6a67](https://github.com/iiiivaska/TraVerse/commit/d2e6a6707e7d18e14b93627b6fbb4911b6c54bab))
* **ios:** обработка ошибок descent-override, карантинные сегменты Track, Route квеста и GPS-разрыв &gt;30 с ([#154](https://github.com/iiiivaska/TraVerse/issues/154)) ([#156](https://github.com/iiiivaska/TraVerse/issues/156)) ([f1e49ad](https://github.com/iiiivaska/TraVerse/commit/f1e49adfc13646059d44631ae8cf6dd7478249d7))
* **ios:** отложенный GPS-диалог, честная открытка 9:16, скраббер цепи, фильтр тумана и профиль Valhalla ([#173](https://github.com/iiiivaska/TraVerse/issues/173)) ([#175](https://github.com/iiiivaska/TraVerse/issues/175)) ([112ea11](https://github.com/iiiivaska/TraVerse/commit/112ea11a87506075463edd137638a549d919be8e))
* **ios:** первый запуск, автозагрузка Region Pack, живая карта, GPS/HUD и открытка 9:16 ([#166](https://github.com/iiiivaska/TraVerse/issues/166)) ([#170](https://github.com/iiiivaska/TraVerse/issues/170)) ([d3aaed8](https://github.com/iiiivaska/TraVerse/commit/d3aaed84aeeb73e1a4aab7fd30b260613a3d7c8b))
* **ios:** фабрики .liveEmpty, навигация «Назад», Paywall, Privacy Zone UX и сводка БД ([#167](https://github.com/iiiivaska/TraVerse/issues/167)) ([#169](https://github.com/iiiivaska/TraVerse/issues/169)) ([9b53bed](https://github.com/iiiivaska/TraVerse/commit/9b53bed8e6a76b32915c1efcbc8f5f74bc080005))
* сохранить базы и квоты при восстановлении, отфильтровать импорт iOS и исправить сборку региона ([#119](https://github.com/iiiivaska/TraVerse/issues/119)) ([78ad936](https://github.com/iiiivaska/TraVerse/commit/78ad936d02d0f082728584bb1a3147ce3dd10409))


### Производительность

* **ci:** оптимизировать фильтры и fail-fast CI для снижения расхода минут GitHub Actions ([#72](https://github.com/iiiivaska/TraVerse/issues/72)) ([496afda](https://github.com/iiiivaska/TraVerse/commit/496afda9dc1232a536ff4ceeaae74181a22b3f5d))


### Инфраструктура и CI

* **deps:** bump actions/checkout from 4 to 7 ([#24](https://github.com/iiiivaska/TraVerse/issues/24)) ([749e7a8](https://github.com/iiiivaska/TraVerse/commit/749e7a8b470fc8a4c704c0f9176f6306d6d2c555))
* **deps:** bump gitleaks/gitleaks-action from 2 to 3 ([#23](https://github.com/iiiivaska/TraVerse/issues/23)) ([11f745c](https://github.com/iiiivaska/TraVerse/commit/11f745c7c57ea78594732315f5c601e264620fe6))
* **deps:** bump gradle/actions from 4 to 5 ([#165](https://github.com/iiiivaska/TraVerse/issues/165)) ([5cc33a0](https://github.com/iiiivaska/TraVerse/commit/5cc33a0c35276bd174d9df5479c5ad087e188409))
* **gate8:** pin 3 native SDKs to v0.2.0 and verify C11 log sink consumer contract ([#95](https://github.com/iiiivaska/TraVerse/issues/95)) ([4d937cb](https://github.com/iiiivaska/TraVerse/commit/4d937cbcbbac4a10e6d1b2102dbb46f99c489c1b))
* **gate8:** закрепить четыре SDK v0.2.1 и проверить H3 C11 ([#124](https://github.com/iiiivaska/TraVerse/issues/124)) ([10d9784](https://github.com/iiiivaska/TraVerse/commit/10d9784634af5372d712cb4384d3342b73526087))
* **gates:** bump Gate 8 design-system to v0.2.0 and lift D-60 B non-UI gate ([#100](https://github.com/iiiivaska/TraVerse/issues/100)) ([#103](https://github.com/iiiivaska/TraVerse/issues/103)) ([026613b](https://github.com/iiiivaska/TraVerse/commit/026613b873e6766fc9afe3728c24cf3ed8c46a1a))
* **native:** C++ Memory Safety CI (ASan/UBSan/LSan, TSan, clang-tidy, seed_corpus replay и soak-тест) ([#128](https://github.com/iiiivaska/TraVerse/issues/128)) ([82fa443](https://github.com/iiiivaska/TraVerse/commit/82fa443583e6f0016c48a2b63575ecf65cb6ed48))
* **workflows:** обновить GitHub Actions, убрать --configure-on-demand и синхронизировать public visibility 4 SDK ([#75](https://github.com/iiiivaska/TraVerse/issues/75)) ([2f68f0b](https://github.com/iiiivaska/TraVerse/commit/2f68f0bb407327ab6b263e9068625fffe1887726))

## [Unreleased]

## [1.0.0] - 2026-12-09

**Public MVP Launch — Milestone #4**

### Добавлено

- **Античит с реальным DEM `hex_index.bin.zst`**: интегрированы распаковка `zstd_decode` в C++20-ядре, сглаживание DEM-окна `150–200 м` на iOS и Android, а также режим `USER_OVERRIDDEN_DESCENT` для легитимных скоростных спусков.
- **Дистрибуция `Region Pack`**: добавлены генератор каталога `catalog.json`, идемпотентный публикатор в Cloudflare R2 (`pipelines/region-pack-builder`) и нативные HTTPS/Range загрузчики iOS и Android с `150 MiB` WAL-резервом и защитой от HTTPS→HTTP downgrade.
- **Живой GPS и надёжность записи**: реализованы `LiveCoreLocationAdapter`, потокобезопасная синхронизация через `pthread_rwlock_t` и фоновую `walQueue`, подключение `SimulatorHost liveGraph`, политика runtime-разрешений Android (`ACCESS_FINE_LOCATION`, `POST_NOTIFICATIONS`, Foreground Service на API 34+) и дисковый 1Hz WAL crash-recovery E2E.
- **Боевая монетизация `RevenueCat`**: интегрированы боевые SDK (`purchases-ios-spm 5.107.0` / `purchases:10.30.7`), хранилище квот `IosKeychainQuotaStore`, локальные напоминания об окончании триала на 11-й день (Day-11 trial reminders) и сквозной `14d` offline grace (`ADR-004`).
- **Версии мобильных приложений `1.0.0` (build `2`)**: Android (`versionName = "1.0.0"`, `versionCode = 2`) и iOS (`MARKETING_VERSION: "1.0.0"`, `CURRENT_PROJECT_VERSION: "2"`).

### Безопасность и комплаенс

- **Store Readiness & Compliance `v1.0.0`**: добавлены ссылки на политику конфиденциальности и условия использования (`https://traverse.bike/privacy` и `https://traverse.bike/terms`), подготовлен чеклист `docs/product/gtm/store-readiness-v1.md`, пройдена проверка `check-store-compliance.sh` с результатом **`critical=0, high=0`** на iOS и Android.
- **Шифрование биллинговой идентичности Android**: внедрено шифрованное хранилище `KeystoreBillingIdentityStore` на базе `AndroidKeyStore` (`AES-256-GCM`).
- **C++ Memory Safety CI**: настроены прогоны `ASan`/`UBSan`/`LSan`, `TSan`, `clang-tidy` (50/50 файлов чисто), скрытие 230 внутренних символов H3 и воспроизведение `seed_corpus` + soak-тест.

### Инфраструктура и SDK

- **Android static `Valhalla 3.9.3` SDK**: подключена статическая сборка через NDK r28 (`c++_static`, `TV_ROUTE_WITH_VALHALLA=ON`) с выравниванием ELF на `16 KB` и размером Release APK `23.38 MiB` (`<= 55 MiB`).
- **Четыре публичных Layer-0 SDK `v1.0.0`**: автономные пакеты `traverse-ride-recording-core`, `traverse-offline-routing-core`, `traverse-map-fog-engine` и `traverse-design-system` опубликованы через Split-Push с immutable-тегом **`v1.0.0`**; Gate 8 (`consumer-contract-gate.yml`, `check-consumer-contract.py`, SwiftPM/CMake consumer-контракты) переведён на `v1.0.0`.
- **AI Code Review Gate**: PR merge gate переведён на Antigravity AI Code Review (решение основателя `D-86 A`).

## [0.1.0] - 2026-12-08

**Internal Alpha — Milestone #3**

### Добавлено

- Атлас использует офлайн-пакет центра Москвы `ru-mow-moscow-center`. На iOS подключены карта MapLibre Metal, маска тумана Metal R8, маршрутизация Valhalla 3.9.3 и пять нативных портов.
- На Android карта работает на MapLibre 13.8.0 с GLES и GPU-рендерингом тумана. ZIP-импорт читает архив через файловый дескриптор.
- Запись и импорт поездок используют Uber H3 4.2.1 для расчёта открытых ячеек. Собственные парсеры FIT, GPX и TCX поддерживают потоковый импорт из ZIP, в том числе вложенные файлы `.gz`.
- Библиотека компонентов Figma rev-007 поддерживает три режима темы — AtlasLight, AtlasDark и SunlightHUD.

### Безопасность и комплаенс

- В манифесте конфиденциальности iOS указаны отсутствие трекинга и сбора данных и причина обращения к сведениям о свободном месте. Для TestFlight добавлена декларация шифрования.
- Импорт ограничивает размер распаковки и коэффициент расширения ZIP и gzip.

### Инфраструктура и SDK

- По ADR-005 подготовлены к раздельной публикации четыре автономных SDK версии 0.2.1 — `ride-recording-core`, `offline-routing-core`, `map-fog-engine` и `design-system`.
- Общие Kotlin Multiplatform модули `domain-core`, `storage` и `presentation-core` обслуживают нативные клиенты. Интеграция со Swift использует SKIE.
- Внедрена Enterprise Observability по ADR-006 с проверкой Gate 9. Для Android Gate 3 зафиксировал размер 14.94 MiB и проверил выравнивание ELF на 16 КБ.

### Stage 1 — Продуктовая прожарка, исследования и харнес
- Инициализирован мульти-агентный харнес с кросс-агентным паритетом (Antigravity, Claude Code, Codex, Gemini CLI, Cursor, Orca).
- Внедрена четырёхслойная защита от утечки секретов (`.gitignore`, кросс-агентный `secret-guard.py`, локальные `.githooks/*` + `gitleaks`, GitHub Actions CI).
- Настроена 7-страничная архитектура Design-First в Figma (`00–99`) с двойным Changelog дизайна.
- Завершены базовые исследования Stage 1: рынок и конкуренты (`#2`), API/ToS импорта (`#3`), карты/роутинг/MAU-экономика (`#4`), аудит нейминга (`#5`, `#12`), аудитория и JTBD (`#6`).
- Закреплена стратегия веток Trunk-Based Development (`main`, короткие `<type>/issue-<N>-<slug>`, `release/vX.Y`, `hotfix/vX.Y.Z`) и политика SemVer.
