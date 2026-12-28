# Store Readiness v1.0.0 (Free Winter Beta) — Apple App Store (TestFlight) & Google Play (Internal / Closed Testing)

Канонический пакет предрелизной готовности `TraVerse: Cycling Atlas` (`v1.0.0` / **бесплатная Зимняя Бета, декабрь 2026 — февраль 2027**) к публикации в **TestFlight Internal / External** и **Google Play Internal / Closed Testing (`12 testers × 14 дней`)**, согласованный с [ASO и метаданными витрин](./aso-and-store-listing.md), [ADR-003](../../adr/003-local-storage-wal-gps-provenance-and-imports.md), [ADR-004](../../adr/004-billing-entitlements-and-offline-grace.md), [ADR-006](../../adr/006-enterprise-observability-logging-and-flight-recorder.md), [политикой версионирования](../../agents/branching-and-versioning.md) и автоматизированным сканером [`scripts/check-store-compliance.sh`](../../../scripts/check-store-compliance.sh).

> **Статус запуска (Зимняя Бета, дек 2026 — фев 2027):** в период Зимней Беты все ключевые функции офлайн-исследования открыты бесплатно (`$0`, без активной коммерческой подписки). Коммерческий запуск `TraVerse Pro` / `Founding Lifetime` планируется к весеннему сезону 2027 года после валидации удержания и готовности платить в бете.

---

## 1. Юридические URL, биллинг и комплаенс-скан

### 1.1 Обязательные публичные ссылки (iOS + Android)

- **Landing / Marketing URL**: `https://traverse-bike.pages.dev`
- **Privacy Policy**: `https://traverse-bike.pages.dev/privacy`
- **Terms of Use (EULA)**: `https://traverse-bike.pages.dev/terms`
- **Support URL (Apple Guideline 1.5 / Google Play)**: `https://github.com/iiiivaska/TraVerse/issues` *(публичный трекер поддержки и баг-репортов — без риска `NXDOMAIN` и без раскрытия личного email)*
- *Примечание о кастомном домене:* будущий кастомный домен `https://traverse.bike` ещё не зарегистрирован, поэтому во всех сторах, в мобильных сборках и на статическом сайте используются живые URL `https://traverse-bike.pages.dev` и GitHub Issues до покупки и настройки DNS/MX кастомного домена.
- **Подключение в коде**:
  - **iOS**: `apps/ios/Sources/TraVerseAppUI/Support/TraVerseLegalLinks.swift` (`TraVerseLegalLinks.privacyPolicyURL()`, `TraVerseLegalLinks.termsOfUseURL()`, с поддержкой переопределения через `Info.plist` ключи `TraVersePrivacyPolicyURL` / `TraVerseTermsOfUseURL` в `apps/ios/TraVerseApp/project.yml` и безопасным fallback на `https://traverse-bike.pages.dev/{privacy,terms}`); интерактивные ссылки `Link` отображаются на экранах `PaywallProOfferView` и `SettingsBackupManualZipView` с минимальной областью касания `theme.metrics.touchMin` (`≥ 44 pt`).
  - **Android**: `apps/android/src/main/kotlin/com/traverse/app/ui/support/TraVerseLegalLinks.kt` (`TraVerseLegalLinks.privacyPolicyUrl`, `TraVerseLegalLinks.termsOfUseUrl`, указывающие на `https://traverse-bike.pages.dev/{privacy,terms}`); интерактивные ссылки через `LocalUriHandler` отображаются на экранах `PaywallProOfferScreen` и `SettingsBackupManualZipScreen` с минимальной областью касания `theme.metrics.touchMin` (`≥ 48 dp`).
- **Сверка с `ADR-004` §4 (Apple `3.1.2` / Google Play Subscriptions)**:
  - В период **Free Winter Beta (Dec 2026 — Feb 2027)** коммерческий чекаут не продвигается; все базовые офлайн-функции доступны бесплатно (`$0`).
  - При активации платного `TraVerse Pro` весной 2027 года до покупки показываются срок, локализованная цена из StoreKit 2 / Play Billing, автопродление и правила отмены, кнопка **`Продолжить бесплатно ×`** (0 задержки) и кнопка **`Восстановить покупки`**.
  - **Zero Data Lock-In**: все записанные и импортированные `Ride`, `Track`, раскрытые `Hex`, `Bike`, скачанные `Region Pack` и существующие `Privacy Zone` остаются доступными навсегда.

### 1.2 Триаж автоматического сканера `check-store-compliance.sh`

После подключения `TraVerseLegalLinks` и комплаенс-фикса (Issue #141, решение `D-92 A`) прогон `./scripts/check-store-compliance.sh --bootstrap --platform both` завершается с **`exit 0`**, **`critical=0, high=0`** на обеих платформах (`apps/ios` и `apps/android`) без обхода `APP_STORE_GUARD_OK=1`:

| Платформа | Код правила | Статус триажа | Инженерное и регуляторное обоснование |
| --- | --- | --- | --- |
| **iOS** | `[CRITICAL] APPLE-2.1-STAGING-BACKEND` (`RegionPackCatalogClient.swift`) | **Исправлено (`0` срабатываний)** | Разрешение `http://` loopback (`127.0.0.1`, `localhost`, `::1`, `[::1]`) в `RegionPackPathValidator.isAllowedRemoteURL` изолировано внутри `#if DEBUG ... #endif` — Release-сборка физически не компилирует и не допускает незашифрованный `http://` loopback. |
| **iOS** | `[CRITICAL] APPLE-5.1.1-NO-ACCOUNT-DELETION` (`TraVerseRootView.swift` / `OnboardingFlowViews.swift` / `ImportPrivacyGarageBackupFlowViews.swift`) | **Исправлено (`0` срабатываний)** | Экран переименован в `OnboardingWelcomeView`, а в копирайте импорта убрано упоминание `Strava OAuth` (сняты ложные срабатывания regex `LoginView`/`OAuth`). В `TraVerse v1.0.0` **нет регистрации, логина и учётных записей** (100% local-first / zero-login), поэтому требование Apple `5.1.1(v)` не применяется. |
| **Android** | `[HIGH] BOTH-SECURE-STORAGE` (`AndroidRevenueCatClient.kt`) | **Исправлено (`0` срабатываний)** | Хранение `anonymous_app_user_id` переведено на `KeystoreBillingIdentityStore` поверх встроенного `AndroidKeyStore` (`AES/GCM/NoPadding`, 256-bit, уникальный 12-байтный IV на каждую запись, формат `v1:<base64(iv + ciphertext)>`, `minSdk 28`, 0 новых зависимостей) с прозрачной миграцией старых открытых значений и безопасным восстановлением при повреждении шифротекста или сбросе ключа. |
| **iOS** | `[MEDIUM] APPLE-ACCESSIBILITY-HAPTICS` | **Отследить до Prod** | Проверить тактильный отклик (`UIImpactFeedbackGenerator` / SwiftUI `.sensoryFeedback`) на ключевых действиях записи `Ride` и `Quest`. |
| **iOS** | `[MEDIUM] APPLE-2.3-AGE-RATING-2026` | **Обязательно в ASC** | Заполнить обновлённую анкету Apple Age Rating 2026 (13+/16+/18+ и дескрипторы контента) в App Store Connect (ожидаемый рейтинг `4+`). |
| **Android** | `[MEDIUM] GOOGLE-PLAY-CHARGEBACK-LIABILITY` | **Отследить до Prod** | При обработке возвратов/чарджбэков Google Play Billing контролировать уведомления и ответ в Play Console в течение 24 часов (Play Console Help `17068375`); локальный `EntitlementEngine` немедленно отзывает доступ при рефанде (`ADR-004 §3`). |
| **Android** | `[MEDIUM] GOOGLE-12-TESTER-RULE` | **Обязательно в Play Console** | Для нового личного аккаунта Google Play требуется Closed Testing минимум с **12 тестировщиками в течение 14 непрерывных дней** до подачи в Production (для корпоративного/Organization аккаунта ограничение не применяется). |
| **Обе** | **Регуляторные дедлайны 2026–2027** | **Обязательно до Prod** | В Play Console заполнить **EEA/UK Trader Status** (дедлайн `2027-02-01`) и пройти Android Developer Verification (`2027-01-01`). Убедиться, что R8 (`isMinifyEnabled = true`, `isShrinkResources = true`) активен в release-сборке (`2027-02-01`), `targetSdk >= 36` и `16 KB` page-size alignment (`zipalign -c -P 16`) зелёный в CI. |

---

## 2. Декларации разрешений и приватности (iOS & Android)

### 2.1 iOS (`Info.plist`, `PrivacyInfo.xcprivacy`, Apple `5.1.3`)

1. **Геолокация и фоновый режим (`ADR-003 §2.3`)**:
   - `NSLocationWhenInUseUsageDescription`: *"TraVerse uses your location to show your position on the offline cycling atlas, reveal Fog of War hexes along your ride, and generate nearby cycling Quests."*
   - `NSLocationAlwaysAndWhenInUseUsageDescription`: *"Allow background location so TraVerse can continuously record your 1Hz cycling Track and reveal Fog of War even when your screen is locked in your pocket."*
   - `UIBackgroundModes`: `location` (используется совместно с `CLBackgroundActivitySession` на iOS `17+` исключительно во время активной `Ride`; в покое фоновый GPS не работает).
2. **Apple HealthKit (`Apple 5.1.3(i)–(ii)`, `ADR-003 §2.1, §2.4 & §5`)**:
   - `NSHealthShareUsageDescription`: *"TraVerse processes your cycling workouts and routes on-device to reveal Fog of War in your personal atlas. TraVerse never uploads Health data to any server, iCloud, or third party; visual map cards and videos are created locally only if you explicitly choose to save or share them."*
   - `NSHealthUpdateUsageDescription`: *"TraVerse requests Apple Health permissions only when you choose to import cycling workouts to reveal Fog of War hexes on-device; TraVerse does not write Health data unless you explicitly opt in, and never uploads Health data to any server, iCloud, or third party."*
   - **Физическая изоляция PHI**: все записи `APPLE_HEALTHKIT` хранятся строго в `Application Support/TraVerseHealthKit/hk.sqlite`, на директории выставлен `URLResourceValues.isExcludedFromBackup = true` (исключено из iCloud и резервных копий устройства) и `NSFileProtectionCompleteUntilFirstUserAuthentication`.
   - **Запрет утечки PHI (`5.1.3(i)`)**: `hk.sqlite` физически исключён из ручного `.zip` бэкапа (`D-47 A`), из `main.sqlite` (`rides`, `saved_routes`), из сырого `.gpx` экспорта, из RevenueCat и из Sentry EU (`core.storage.hk` передаёт исключительно обезличенные числовые коды состояния без количества тренировок, длительности, дистанций и дат — проверяется в CI Gate 9).
   - **Явный пользовательский локальный визуальный экспорт (`ADR-003 §5`)**: по умолчанию внешний экспорт остаётся закрытым для Apple Health (`includeHealthKitVisualsOnDevice == false`); только после явного согласия пользователя на шторке/переключателе приложение может локально на устройстве отрендерить визуальную открытку 9:16 (PNG) или таймлапс-видео 9:16 (MP4) без пульса/биометрии/метаданных HealthKit, с обязательной маской `Privacy Zone` и временным файлом строго в `Caches/TraVerseShareTemp/` (очищается после закрытия системного `UIActivityViewController`).
   - **Право отказа**: при отказе в HealthKit приложение остаётся полностью функциональным (запись GPS, первый `Quest`, локальный импорт `.fit`/`.gpx`/`.tcx`). В настройках доступна явная очистка локальных данных HealthKit.
3. **Apple Privacy Manifest (`apps/ios/Sources/TraVerseAppUI/PrivacyInfo.xcprivacy`) & App Privacy Nutrition Label**:
   - `NSPrivacyTracking`: `false`, `NSPrivacyTrackingDomains`: `[]`.
   - `NSPrivacyAccessedAPITypes`: `NSPrivacyAccessedAPICategoryDiskSpace` с причиной `E174.1` (проверка резерва `150 MiB` для 1Hz GPS WAL перед загрузкой `Region Pack` и диагностикой, `ADR-002`/`ADR-006`).
   - **App Store Connect Privacy Nutrition Label**:
     - *Diagnostics → Crash Data* (Data Not Linked to You, App Functionality — строго allowlist-отчёты падений в Sentry EU `de.sentry.io`, без IP/PII/minidump/GPS, с переключателем opt-out в настройках).
     - *Purchases → Purchase History* (Data Not Linked to You, App Functionality — анонимный `appUserId` в RevenueCat для проверки подписки `TraVerse Pro`).
     - *Location* и *Health & Fitness*: **НЕ собираются** (100% локальная обработка на устройстве, `0` координат и `0` HealthKit PHI покидают телефон).

### 2.2 Google Play (`AndroidManifest.xml`, Data Safety & Foreground Service)

1. **Разрешения в `apps/android/src/main/AndroidManifest.xml`**:
   - `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` — запись велотрека `Ride`, показ позиции в Атласе и выбор ближайшего `Quest`.
   - `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION` — сервис `TraVerseRideRecordingService` (`android:exported="false"`, `android:foregroundServiceType="location"`), запускаемый строго из foreground при нажатии `Start Ride` с постоянным системным уведомлением, чтобы 1Hz WAL-запись не прерывалась при блокировке экрана (`ADR-003 §2.3`).
   - `INTERNET` — загрузка статических `Region Pack` из Cloudflare R2, верификация покупок Google Play Billing / RevenueCat и allowlisted crash-отчёты в Sentry EU (при включённом согласии).
   - **В `v1.0.0` на Android нет Health Connect** — соответствующие разрешения и декларации Health Connect не запрашиваются.
2. **Google Play Data Safety Form**:
   - **Does your app collect or share any of the required user data types?** → **Yes** (только обезличенные *App info and performance → Crash logs* и *Financial info → Purchase history* для App Functionality; `0` Location, `0` Health, `0` Personal Info).
   - **Is all of the user data collected by your app encrypted in transit?** → **Yes** (HTTPS/TLS 1.2+ к `de.sentry.io` и RevenueCat / Play Billing).
   - **Do you provide a way for users to request that their data is deleted?** → Аккаунты не создаются (zero-login); диагностику можно отключить в настройках (*"Share anonymous crash diagnostics"*).
   - **Data Shared with third parties**: **No** (данные не передаются рекламным сетям и брокерам; Sentry EU и RevenueCat выступают обработчиками инфраструктуры crash/billing без рекламного трекинга).

---

## 3. Чек-лист публикации v1.0.0 (TestFlight Internal & Google Play Internal)

### 3.1 Версионирование, подписи и сборка

- [ ] Зафиксировать SemVer **`1.0.0`** и монотонный build number (`CFBundleVersion` / `versionCode`) согласно [`docs/agents/branching-and-versioning.md`](../../agents/branching-and-versioning.md) на стабилизационной ветке `release/v1.0`.
- [ ] Проверить, что все ключи подписи (Apple Distribution Certificate + Provisioning Profiles, Android Play App Signing Upload Keystore, Sentry EU symbol-upload token, RevenueCat public SDK keys) хранятся строго в CI Secrets / менеджере секретов и отсутствуют в репозитории (`SECURITY.md` + `scripts/check-secrets.py`).
- [ ] Проверить, что релизные сборки удовлетворяют CI-гейтам:
  - `C++ Memory Safety CI` (ASan/UBSan/LSan, TSan, `clang-tidy` с `0` warnings);
  - `Gate 3`: размер сжатых IPA / AAB **`≤ 55 MB`**, `16 KB PT_LOAD` (`readelf -l p_align >= 0x4000` на `libtraverse_native_core.so`, `libtraverse_mapfog_gl.so`, `libsentry*.so`) и `zipalign -c -P 16`;
  - `Gate 9`: `0` утечек синтетических канареек GPS/H3/Path/HealthKit в Sentry EU и Diagnostic `.zip`; R8 `isMinifyEnabled = true` и `-assumenosideeffects` вырезают `Log.v/d/i`;
  - `./scripts/check-store-compliance.sh --bootstrap --platform both`: `exit 0`, **`critical=0, high=0`** на обеих платформах (`apps/ios` и `apps/android`), оставшиеся `[MEDIUM]` пункты задокументированы в §1.2.
- [ ] Загрузить символы отладки в Sentry EU из CI (`ADR-006 §6.4`): iOS dSYMs (`TraVerse` + `TraVerseNativeCore.xcframework` + KMP framework), Android unstripped NDK `.so` + R8 `mapping.txt`.
- [x] Опубликованы и проверены (`HTTP 200 OK`, строгий CSP `form-action 'none'`, 0 форм и cookies) реальные страницы `https://traverse-bike.pages.dev/`, `https://traverse-bike.pages.dev/privacy` и `https://traverse-bike.pages.dev/terms`, а поддержка ведёт на живой трекер `https://github.com/iiiivaska/TraVerse/issues`.

### 3.2 TestFlight Internal / External (App Store Connect — Free Winter Beta)

- [ ] Загрузить подписанный архив `v1.0.0` (Free Winter Beta) в App Store Connect (`xcrun altool` / `asc` CLI).
- [ ] Заполнить **Export Compliance**: `ITSAppUsesNonExemptEncryption = NO` (только стандартное HTTPS/TLS шифрование ОС).
- [ ] Указать Privacy Policy URL (`https://traverse-bike.pages.dev/privacy`), Terms URL (`https://traverse-bike.pages.dev/terms`), Support URL (`https://github.com/iiiivaska/TraVerse/issues`) и заполнить App Privacy Nutrition Label (§2.1) + Age Rating 2026 (`4+`).
- [ ] *(Отложено до весеннего платного запуска `v1.0.0`)* Настроить коммерческие продукты StoreKit / App Store Connect (`traverse_pro_annual`, `traverse_pro_monthly`, `traverse_founding_lifetime`) и проверить Sandbox-покупку, отмену, `Restore Purchases` и Day-11 уведомление.
- [ ] Вставить английский блок **Apple App Review Notes** (§4.1) в карточку версии и приложить/указать ссылку на тестовый `.gpx` трек.
- [ ] Распространить сборку в группы **TestFlight Internal** и **TestFlight External** (Free Winter Beta) и выполнить физический прогон (§3.4).

### 3.2.1 Автоматический 1-Click TestFlight CI/CD (GitHub Actions)

Для 1-кнопочной публикации `TraVerseApp` на бесплатных раннерах `macos-26` (`Xcode 26+` / `iOS 26+ SDK`) настроены 3 ручных `workflow_dispatch` пайплайна поверх общего reusable-пайплайна [`.github/workflows/ios-testflight-reusable.yml`](../../../.github/workflows/ios-testflight-reusable.yml) (строго `workflow_call`, никогда не запускается на `pull_request`):

| Кнопка в GitHub Actions | Файл workflow | Группа TestFlight | Beta App Review | Плавающий тег diff |
| --- | --- | --- | --- | --- |
| **`TestFlight · Internal`** | [`.github/workflows/testflight-internal.yml`](../../../.github/workflows/testflight-internal.yml) | `Internal` | Нет (мгновенно) | `tf-internal-last` |
| **`TestFlight · External Beta`** | [`.github/workflows/testflight-external.yml`](../../../.github/workflows/testflight-external.yml) | `External Beta` | Авто (`--submit-beta-review`) | `tf-external-last` |
| **`TestFlight · Release Candidate`** | [`.github/workflows/testflight-rc.yml`](../../../.github/workflows/testflight-rc.yml) | `Release Candidate` | Авто (`--submit-beta-review`) | `tf-rc-last` |

- **Разовая настройка секретов**: запусти интерактивный визард [`./scripts/setup-testflight-secrets.sh`](../../../scripts/setup-testflight-secrets.sh) — он проведёт через 4 шага (App + 3 группы, API Key `.p8`, Apple Distribution `.p12` + `.mobileprovision`, `gh secret set`) и не оставит временных секретов на диске.
- **Авто-инкремент и `What to Test`**: [`scripts/asc-testflight-distribute.py`](../../../scripts/asc-testflight-distribute.py) вычисляет следующий монотонный `CURRENT_PROJECT_VERSION` через ASC API, дожидается `VALID`, проставляет Export Compliance (`usesNonExemptEncryption=false`), обновляет `ru` + `en-US` (`<= 4000` символов) и привязывает Beta Group; [`scripts/generate-testflight-notes.py`](../../../scripts/generate-testflight-notes.py) собирает `What to Test` от тега `tf-<group>-last` (опционально через `GEMINI_API_KEY` с гарантированным `$0` fallback на детерминированный парсер Conventional Commits).
- **Dry-run без загрузки**: любой из 3 workflow можно запустить с `upload_to_asc: false` (выполнит проверку комплаенса, генерацию заметок и сборку `.xcarchive` без публикации в ASC и без обновления плавающего тега).

**Список GitHub Secrets для TestFlight CI/CD:**

| Секрет | Обязателен | Назначение |
| --- | --- | --- |
| `ASC_APP_ID` | Да | Числовой Apple ID приложения `TraVerse` в App Store Connect. |
| `APPLE_TEAM_ID` | Да | 10-символьный Team ID из Apple Developer Membership. |
| `ASC_KEY_ID` | Да | Key ID ключа App Store Connect API (роль `App Manager`). |
| `ASC_ISSUER_ID` | Да | Issuer ID (UUID) ключа App Store Connect API. |
| `ASC_API_KEY_P8_BASE64` | Да | Однострочный base64 файла `AuthKey_<KEY_ID>.p8`. |
| `IOS_DIST_CERT_P12_BASE64` | Да | Однострочный base64 сертификата Apple Distribution (`.p12`). |
| `IOS_DIST_CERT_PASSWORD` | Да | Пароль от `.p12` сертификата (импортируется во временный keychain с очисткой в `if: always()`). |
| `IOS_PROVISIONING_PROFILE_BASE64` | Да | Однострочный base64 App Store Distribution `.mobileprovision` для `com.iiiivaska.TraVerse`. |
| `GEMINI_API_KEY` | Опционально | Бесплатный AI-редактор `What to Test` (`gemini-2.5-flash`); при ошибке/отсутствии работает `$0` fallback. |
| `TRAVERSE_REVENUECAT_IOS_KEY` | Опционально | Публичный SDK-ключ RevenueCat iOS (пусто → безопасный Free fallback). |
| `TRAVERSE_SENTRY_EU_DSN` | Опционально | Sentry EU DSN `*.ingest.de.sentry.io` (пусто → локальный spool). |
| `TRAVERSE_REGION_PACK_CDN_URL` | Опционально | Переопределение CDN URL (по умолчанию live Cloudflare R2). |

### 3.3 Google Play Internal & Closed Testing (Play Console — Free Winter Beta)

- [ ] Загрузить подписанный `.aab` `v1.0.0` (Free Winter Beta) в трек **Internal testing** (`gplay` CLI / Play Console).
- [ ] Указать Privacy Policy URL (`https://traverse-bike.pages.dev/privacy`), Support URL (`https://github.com/iiiivaska/TraVerse/issues`), заполнить **Data Safety** (§2.2), **Content Rating (IARC)**, **Target Audience** и **EEA/UK Trader Status**.
- [ ] Заполнить **Foreground Service (`location`) Permissions Declaration** с короткой видео-демонстрацией старта велозаезда (`Start Ride` → активное уведомление записи → `Finish Ride`) и вставить английский блок **Google Play Review Notes** (§4.2).
- [ ] *(Отложено до весеннего платного запуска)* Настроить коммерческие SKU в Play Console (`traverse_pro_annual`, `traverse_pro_monthly`, `traverse_founding_lifetime`) и проверить через License Testers покупку, отмену и `Restore Purchases`.
- [ ] Пройти **Closed Testing** (минимум 12 активных тестировщиков × 14 непрерывных дней при личном аккаунте разработчика) в рамках бесплатной Зимней Беты перед переводом в Production.

### 3.4 Физическое 2-часовое профилирование и приемка (`ADR-006 §8.2`)

Обязательный pre-`v1.0.0` exit-прогон на реальных устройствах (**mid-tier iPhone** + **4 GB RAM бюджетный Android**) с фиксацией отчётов перед релизом в Production:

- [ ] **2-часовой прогон памяти и нативных утечек (`ADR-006 §8.2 п. 5`, Issue #115)**:
  - **iOS (`Xcode Instruments` — Leaks + Allocations)**: непрерывная 2-часовая запись `Ride` (1Hz WAL) + повторяющиеся pan/zoom по `40K Hex` `Fog of War` + переходы background/foreground (выгрузка/загрузка `Valhalla` actor) + перезагрузка стиля карты + импорт bulk `.zip`. Критерий: **`0` утечек** нативных/Swift объектов, плоское плато persistent bytes после прогрева, стабильное число открытых FD, **`0` Jetsam**.
  - **Android (`Android Studio Memory Profiler` — Native Memory + Java/Kotlin Heap)**: идентичный 2-часовой сценарий с `styleReload` / `surfaceRecreate` (`B1-split` `libtraverse_mapfog_gl.so`) и SAF FD импортом `.zip`. Снимки на `t = 15m`, `60m`, `120m`. Критерий: **`0` монотонного роста RSS** в `libtraverse_native_core.so` / `libtraverse_mapfog_gl.so`, **`0` утечек JNI refs**, стабильный `/proc/<pid>/fd`, **`0` OOM / LMKD**.
- [ ] **Аудит батареи и idle wakeups (`ADR-006 §8.2 п. 1`, `T-5`)**: 2–3 часа pocket / HUD на реальном маршруте — расход `≤ 12–15%/ч` (pocket) и `≤ 20–25%/ч` (HUD), накладные расходы наблюдаемости `< 1%`, **`0` периодических idle-таймеров** (Xcode Energy Log / Android Battery Historian).
- [ ] **Производительность карты и WAL (`ADR-006 §8.2 п. 2`, `T-1`, `T-4`)**: `40K Hex` при `pitch 60°` удерживает `p95 ≤ 16.7 ms` (60 fps); p99 задержка `tv_rec_wal_append_fix` без блокировок.
- [ ] **End-to-End Crash & `ENOSPC` учения (`ADR-006 §8.2 п. 3–4`)**:
  - Управляемый нативный C++ и KMP крэш → проверка символизированных стеков в Sentry EU с **`0` minidumps, `0` IP/PII, `0` координат GPS**.
  - Стресс-тест `10 000 events/s` (туннельный шторм) → срабатывание rate limiter без зависаний/OOM; заполнение памяти устройства до `< 150 MiB` → диагностика тихо очищается (`0 SIGBUS`), 1Hz GPS WAL продолжает запись без потерь.

---

## 4. Готовые App Review Notes (English, Copy-Paste Ready)

### 4.1 Apple App Store Review Notes (EN)

```text
App Review Notes — TraVerse: Cycling Atlas (Free Winter Beta / v1.0.0)

1. No Account / Zero-Login Architecture (Guideline 5.1.1):
TraVerse is a 100% local-first, offline-first cycling atlas with NO user accounts, NO sign-up, NO login, and NO user-data backend servers. Reviewers can test every feature immediately after launch without credentials.
Because no account is created anywhere in the app, Guideline 5.1.1(v) (in-app account deletion) does not apply. All locally stored rides and preferences are deleted when the app is uninstalled, and HealthKit-derived data can also be purged independently from Settings.

2. Step-by-Step Review Walkthrough:
- Launch the app -> tap through the zero-login welcome screen directly to your local Atlas.
- Download a Region Pack (or test offline browsing if GPS is denied — the Atlas remains usable even if Location permission is declined).
- Tap a nearby cycling Quest to preview an offline cycling Route, or start a live Ride to verify 1Hz GPS recording and Sunlight HUD mode.
- To test Activity Import without riding outdoors (winter "couch test"): open Data / Import -> "Add .FIT / .GPX / .TCX" and select any standard cycling .gpx/.fit/.tcx/.zip file from the Files app; the file is parsed 100% on-device and unlocks Fog of War hexes locally.
- Open Privacy Zone settings to verify the 500 m+ home masking radius (persisted jitter + per-export trim) and preview a masked finish postcard.
- Verify legal links in Settings / Paywall: Privacy Policy (https://traverse-bike.pages.dev/privacy) and Terms of Use (https://traverse-bike.pages.dev/terms).

3. Background Location Justification (UIBackgroundModes: location):
Continuous background location (CLBackgroundActivitySession on iOS 17+) is active ONLY while a Rider has explicitly started recording a cycling Ride, so 1Hz GPS points continue recording accurately when the phone is locked in a jersey pocket or backpack. Background location stops immediately when the Ride is finished.

4. Apple HealthKit Compliance (Guideline 5.1.3(i)–(ii)):
HealthKit integration is strictly optional and read-only (cycling workouts and routes only, imported on-device to reveal Fog of War hexes).
- All HealthKit-derived data is stored in an isolated database directory (Application Support/TraVerseHealthKit/hk.sqlite) with URLResourceValues.isExcludedFromBackup = true so zero HealthKit PHI is ever written to iCloud Backup.
- Manual .zip Atlas Backups, main.sqlite (rides, saved_routes), and raw .gpx ride exports strictly exclude all HealthKit data.
- Zero HealthKit data, workout counts, durations, distances, or GPS coordinates are sent to TraVerse servers (none exist), analytics, crash reporting (Sentry EU), billing (RevenueCat), or advertising SDKs (no ad SDKs are included).
- User-initiated visual map exports (9:16 Postcard PNG and 9:16 Time-Lapse MP4) exclude Apple Health data by default. Only if a user explicitly opts in via the in-app consent toggle/sheet ("Включить поездки из Apple Health"), the app renders the visual map graphic 100% on-device with zero biometrics (no heart rate, calories, or HealthKit workout metadata), mandatory Privacy Zone home masking, and an ephemeral cache file in Caches/TraVerseShareTemp/ (excluded from backup, never written to Documents/iCloud) handed directly to iOS UIActivityViewController and deleted immediately after share dismissal.

5. Free Winter Beta & Zero Data Lock-In (Guideline 3.1.2):
During the Free Winter Beta (December 2026 – February 2027), all core offline exploration features are open free of charge ($0) with no active paid checkout required. When optional TraVerse Pro subscriptions launch in Spring 2027, canceling Pro will never lock or delete recorded Rides, revealed Hexes, downloaded Region Packs, Privacy Zones, or manual .zip Atlas Backups.

Website: https://traverse-bike.pages.dev
Privacy Policy: https://traverse-bike.pages.dev/privacy
Terms of Use (EULA): https://traverse-bike.pages.dev/terms
Support & Issue Tracker: https://github.com/iiiivaska/TraVerse/issues
```

### 4.2 Google Play Console Review & Permissions Notes (EN)

```text
Google Play Review Notes — TraVerse: Cycling Atlas (Free Winter Beta / v1.0.0)

1. No Login Required (100% Local-First):
TraVerse requires no account creation or sign-in. Reviewers can launch directly into the Atlas and evaluate all core features (Fog of War map, Region Pack download, offline cycling Quests, live Ride recording, local .fit/.gpx/.tcx/.zip Activity Import, Privacy Zones, and manual .zip Atlas Backup via SAF) without demo credentials.

2. Foreground Service (FOREGROUND_SERVICE_LOCATION) & Location Access:
ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION are requested dynamically at runtime with an explanation before starting a live Ride. When the Rider taps "Start Ride", TraVerse starts a non-exported foreground service (TraVerseRideRecordingService, foregroundServiceType="location") displaying an ongoing notification so 1Hz GPS recording continues reliably with the screen off during a bike ride. Stopping the Ride immediately stops the foreground service and location updates. If the Rider denies location permission, the app degrades gracefully: the Atlas, offline Region Packs, and local file imports remain usable.

3. Data Safety & Privacy Posture:
- Zero GPS tracks, zero H3 hexes, zero imported activity files, and zero personal profile data leave the device.
- No advertising or marketing attribution SDKs are bundled.
- Optional anonymous crash diagnostics (Sentry EU, de.sentry.io) operate in strict allowlist mode (symbolic stack traces only — zero PII, zero IP retention, zero minidumps, zero coordinates) and can be disabled in Settings.
- When paid tiers are active, subscription status is verified via Google Play Billing / RevenueCat using an anonymous random appUserId.
- Health Connect is not used on Android.

4. Free Winter Beta & Zero Data Lock-In:
During the Free Winter Beta (December 2026 – February 2027), all core features are open at $0 during Google Play Closed Testing. All recorded rides, hexes, downloaded packs, privacy zones, and manual .zip backups remain permanently accessible under our Terms of Use (https://traverse-bike.pages.dev/terms) and Privacy Policy (https://traverse-bike.pages.dev/privacy).

Website: https://traverse-bike.pages.dev
Privacy Policy: https://traverse-bike.pages.dev/privacy
Terms of Use: https://traverse-bike.pages.dev/terms
Support & Issue Tracker: https://github.com/iiiivaska/TraVerse/issues
```
