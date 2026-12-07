# Дизайн-система, токены, кликабельный прототип и экраны `[READY FOR DEV]` v1.0 (`#29`, `rev-004`–`rev-006`)

> **Статус**: **`[READY FOR DEV]`** — утверждено основателем (`D-60 B`: «По фигме ок») и заморожено в каноническом файле Figma [`TraVerse`](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse) на страницах `01 · Дизайн-токены` (`12:2`), `02 · Библиотека компонентов` (`12:3`), `03 · Готово к разработке` (`14:3`, 5 секций `[READY FOR DEV]` · 19 экранов) и `20 · Прототипы (интерактивные)` (`14:4`, живой кликабельный референс).
> **Гейт разработки (`docs/design/README.md`)**: **СНЯТ (`rev-006`, `D-60 B`)**. Все 5 утверждённых флоу (19 экранов `390×844`, 177 живых `INSTANCE` из `02`, 617 узлов с Variables из `01`) перенесены в машиночитаемые секции **`[READY FOR DEV]`** на `03 · Готово к разработке` (`14:3`). Разблокирован **Трек 3** (`packages/design-system` Фаза 2 + продакшн-экраны `apps/ios` & `apps/android`).

---

## 1. Утверждённое направление (`D-49 A`) и тюнинг палитры/UX

Основа: гибридная система тем **Porcelain Light (день по умолчанию) + Graphite Dark (вечер/ночь) + высококонтрастный Sunlight HUD (руль)** в стиле **«3D Map/Garage + Not Boring Software / Any Distance Tactile Precision UI»**.

Что дотюнено при переходе от мудборда Раунда 2 (`30`) к боевой дизайн-системе (`01`/`02`/`20`):
- **Собранная приборная палитра**: кислотный янтарь заменён на благородный приборный `#F5A600` (Light/Sunlight) и `#FFB81C` (Dark) в паре с глубоким графитом `#0A0C0F` (контраст манёвра `>12:1` на прямом солнце); усилены вторичные и приглушённые чернила (`#434B59` / `#5D6675` на светлой базе, контраст `>5:1` WCAG AA на всех leader-строках).
- **Чистые матовые поверхности без «мыльного стекла»**: чёткая ступень `surface/base` → `surface/dock` → `surface/card` → `surface/elevated` → `surface/inverse-pill`.
- **Эргономика руля и Safe Areas**: соблюдены верхний отступ `59pt` (Dynamic Island, все плавающие элементы ниже `y = 62pt`), нижний `34pt` (Home Indicator), боковые `20pt` поля (защита системного жеста «Назад» Android), таргеты `44pt` (базовые), `52pt` (Lock/Voice HUD) и `64pt` (янтарная кнопка Pause HUD).
- **Запрещённые элементы строго отсутствуют**: нет радиального компаса, нет 3D-глобуса (`ADR-002`, `D-46 A`), нет токсичных стриков и RPG-лута.

---

## 2. Дизайн-токены (`01 · Дизайн-токены`, `12:2`)

Из-за ограничения Figma Starter API (1 mode на коллекцию) семантическая тема оформлена тремя зеркальными коллекциями (`Theme/AtlasLight`, `Theme/AtlasDark`, `Theme/SunlightHUD`), каждая из которых ссылается на единую скрытую коллекцию `Color/Primitives` (`scopes = []`). Все **147 переменных** имеют явные `scopes` (ноль `ALL_SCOPES`) и `codeSyntax` для `WEB`, `iOS` (SwiftUI) и `ANDROID` (Jetpack Compose), и проверены через `get_variable_defs`.

| Коллекция / Доска | Узел Figma | Кол-во | Состав и назначение |
| --- | --- | --- | --- |
| `Color/Primitives` | `VariableCollectionId:60:2` | 37 | Шкалы `porcelain/0..400`, `slate/300..950`, `amber`, `cobalt`, `emerald`, `vermilion`, `fog/*`, `privacy/*` (скрыты из пикеров) |
| `Theme/AtlasLight` | [18:109](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-109) | 27 | `surface/*`, `border/*`, `ink/*`, `accent/*`, `map/*` (день по умолчанию) |
| `Theme/AtlasDark` | [18:109](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-109) | 27 | Зеркальные алиасы для вечернего/ночного `Graphite Dark` |
| `Theme/SunlightHUD` | [18:109](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-109) | 27 | Усиленный контраст `>12:1` / `>18:1` для руля под прямым солнцем |
| `Metrics` | [18:111](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-111) | 18 | `spacing/xs..3xl` (`4..32`), `radius/sm..pill` (`8..999`), `touch/min|hud-secondary|hud-primary` (`44/52/64`), `safe-area/*` (`59/34/20`) |
| `Typography` + 11 Text Styles | [18:110](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-110) | 11 + 11 | `Oswald Bold` (Hero/HUD), `JetBrains Mono` (`tabular-nums`, перечёркнутый ноль), `Inter` (UI/Body) + стресс-блок RU/DE |
| 3 Effect Styles | `Elevation/*` | 3 | `Elevation/Dock`, `Elevation/FloatingControl`, `Elevation/CardSubtle` |

### Ключевые цветовые пары

| Токен | `AtlasLight` | `AtlasDark` | `SunlightHUD` | Семантическая роль |
| --- | --- | --- | --- | --- |
| `surface/base` | `#F7F8FA` | `#0A0C0F` | `#FFFFFF` | Базовый фон экрана |
| `surface/dock` | `#FFFFFF` | `#16191F` | `#FFFFFF` | Матовая нижняя шторка / док |
| `surface/card` | `#F1F3F6` | `#1E222A` | `#F1F3F6` | Карточка / панель внутри дока |
| `surface/inverse-pill` | `#111317` | `#F7F8FA` | `#0A0C0F` | Инверсная капсула-хедер |
| `ink/primary` | `#111317` | `#F7F8FA` | `#0A0C0F` | Основной текст и цифры |
| `ink/secondary` | `#434B59` | `#A5AEBD` | `#2A2F3A` | Подзаголовки и описания (`>7:1`) |
| `ink/muted` | `#5D6675` | `#828C9D` | `#434B59` | Лейблы leader-строк (`>5:1`) |
| `accent/amber` | `#F5A600` | `#FFB81C` | `#F5A600` | Приборный янтарь (Пауза `64pt`, баннер манёвра) |
| `accent/corridor` | `#1D4ED8` | `#528BFF` | `#1D4ED8` | Открытый коридор / `Hex` H3 Res 10 |
| `accent/record-green` | `#15803D` | `#22C55E` | `#15803D` | Активная запись WAL 1 Гц / Офлайн ОК |
| `accent/timer-red` | `#D92D20` | `#FF5A4E` | `#D92D20` | Таймер / Карантин `suspected_motorized` / Потеря GPS |
| `map/fog` | `#D6DCE6` (78%) | `#0B0E14` (80%) | `#C8D0DC` (72%) | Единый GPU-слой `Fog of War` (`ADR-002`) |
| `map/privacy-zone` | `#7C3AED` (22%) | `#A78BFA` (28%) | `#7C3AED` (22%) | Маска `Privacy Zone` (`jitter 50–150 м`) |

---

## 3. Библиотека компонентов (`02 · Библиотека компонентов`, `12:3`)

Все **25 `COMPONENT_SET`** привязаны к переменным из `01`, оформлены с явными вариантами и размещены в 4 системных секциях:

| Секция | Компонент (`COMPONENT_SET`) | Узел Figma | Варианты и назначение |
| --- | --- | --- | --- |
| **Кнопки, поля и контролы** ([18:117](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-117)) | `Control/ButtonPrimary` | `62:64` | `Theme=Light\|Dark\|Sunlight`, `State=Default\|Pressed\|Disabled\|Loading` (`54pt`) |
| ↳ | `Control/ButtonSecondary` | `62:78` | `Theme=Light\|Dark\|Sunlight`, `State=Default\|Disabled` (`48pt`) |
| ↳ | `Control/ButtonRoundHUD` | `62:125` | `Theme=Light\|Dark\|Sunlight`, `Role=Pause (64pt)\|Lock\|Voice\|Marker (52pt)` |
| ↳ | `Control/PillSwitcher` | `62:147` | `Theme=Light\|Dark`, `Active=Left\|Right` (`44pt`) |
| ↳ | `Control/TactileScrubber` | `62:200` | `Theme=Light\|Dark\|Sunlight` (точечный скраббер Not Boring) |
| ↳ | `Control/InverseHeaderPill` | `62:211` | `Theme=Light\|Dark\|Sunlight` (инверсная капсула-хедер) |
| ↳ | `Control/LeaderRow` | `62:245` | `Theme=Light\|Dark`, `Accent=Default\|Cobalt\|Amber\|Red` |
| **Навигация, карточки и шторки** ([18:118](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-118)) | `System/iOSStatusBar` | `62:274` | `Theme=Light\|Dark` (`54pt` Dynamic Island safe area) |
| ↳ | `System/HomeIndicator` | `62:280` | `Theme=Light\|Dark` (`34pt` bottom gesture clearance) |
| ↳ | `Nav/TopFloatingBar` | `62:310` | `Theme=Light\|Dark` (чип локации + `48pt` слои/рецентр, поля `20pt`) |
| ↳ | `Sheet/TactileDock` | `62:321` | `Theme=Light\|Dark\|Sunlight` (матовая шторка, радиус `24pt`) |
| ↳ | `Card/QuestPreview` | `62:371` | `Theme=Light\|Dark`, `Offline=Ready\|Downloading` (+ 3D-превью гаража) |
| ↳ | `Card/BikeSummary` | `62:401` | `Theme=Light\|Dark` (профиль `Valhalla`, пробег, цепь/колодки) |
| ↳ | `Card/RegionPackRow` | `62:467` | `Theme=Light\|Dark`, `State=Default\|Downloading\|OfflineError\|Installed` |
| ↳ | `Card/PaywallTier` | `62:523` | `Plan=Annual\|Monthly\|Lifetime`, `Selected=True\|False` |
| **Карта, Туман и HUD** ([18:119](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-119)) | `HUD/ManeuverBanner` | `63:18` | `Theme=Sunlight\|Dark` (баннер манёвра `>12:1`) |
| ↳ | `HUD/MetricCell` | `63:65` | `Theme=Light\|Dark\|Sunlight`, `Accent=Primary\|Cobalt\|Red` |
| ↳ | `HUD/RecordingChip` | `63:76` | `State=RecordingOffline\|Paused\|GpsLostTunnel` |
| ↳ | `Map/PrivacyZoneBadge` | `63:90` | `Theme=Light\|Dark` (`Privacy Zone скрыта` + `© OpenStreetMap contributors`) |
| ↳ | `Card/AntiCheatQuarantine` | `63:116` | `Theme=Light\|Dark` (`suspected_motorized` + `[Оставить обрезку]` / `[Это был спуск]`) |
| **Состояния** ([18:120](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-120)) | `State/OfflineBanner` | `63:127` | `Theme=Light\|Dark` (авиарежим / локальный `Valhalla` активен) |
| ↳ | `State/GpsLostBanner` | `63:145` | `Theme=Sunlight\|Dark` (тоннель `< 300 м`, WAL 1 Гц сохранён) |
| ↳ | `State/EmptyFogCard` | `63:165` | `Theme=Light\|Dark` (холодный старт 0%: квест 15 мин vs импорт) |
| ↳ | `State/ErrorToast` | `63:173` | `Tone=Error\|Success\|Info` (ENOSPC/WAL, SHA-256 бэкап, дедупликация) |
| ↳ | `State/LoadingSkeleton` | `63:185` | `Theme=Light\|Dark` (матовый скелетон загрузки) |

---

## 4. Экраны `[READY FOR DEV]` (`03 · Готово к разработке`, `14:3`) и референсный прототип (`20`, `18:132`)

После явного апрува основателя (`D-60 B`) все **5 флоу (19 экранов `390×844`, 177 живых `INSTANCE` из `02`, 617 узлов с Variables из `01`, 0 безымянных `Frame 412`, 0 наложений)** перенесены на страницу **`03 · Готово к разработке` (`14:3`)** в 5 машиночитаемых секций `[READY FOR DEV]`. Интерактивный прототип на `20 · Прототипы` ([18:132](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-132), 51 кликабельный переход `ON_CLICK → NAVIGATE`, 5 `flowStartingPoints`) сохранён нетронутым как эталон навигации и переходов.

| Секция `[READY FOR DEV]` на `03` | Экран (`<Эпик>/<Экран>/<Состояние>`) | Узел `03` (`READY FOR DEV`) | Референс `20` (`PROTOTYPE`) | Инстансы | Ключевые переходы и edge-кейсы |
| --- | --- | --- | --- | --- | --- |
| **Флоу 1 · Онбординг и холодный старт** ([18:126](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-126)) | `Onboarding/Welcome/ZeroLogin` | [88:9](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-9) | [64:5](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-5) | 7 | 0 логинов, local-first → `RegionPack/Downloading` |
| ↳ | `Onboarding/RegionPack/Downloading` | [88:63](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-63) | [64:59](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-59) | 9 | 45с превью + фоновая загрузка + явный `OfflineError` + `Докачать по Wi-Fi` |
| ↳ | `Onboarding/Import/HealthKitOneTap` | [88:118](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-118) | [64:113](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-113) | 6 | 1-тап HealthKit (`hk.sqlite`, Apple 5.1.3) + ветка «0 треков / Android / Garmin» |
| ↳ | `Onboarding/Trial/SoftSkip` | [88:161](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-161) | [64:155](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-155) | 9 | Мягкий 14д триал после Первого `Quest` + напоминание за 3д + `Продолжить бесплатно` |
| **Флоу 2 · Главная карта, Туман войны и офлайн-паки** ([88:226](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-226)) | `Map/Home/Default` | [88:234](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-234) | [64:223](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-223) | 11 | `Porcelain Light` 3D-город, `Fog of War`, H3, 1-тап `Quest` → HUD / Dark / Relief / Garage / Import / Privacy / Pro |
| ↳ | `Map/Home/Dark` | [88:318](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-318) | [64:306](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-306) | 11 | `Graphite Dark` тема через `Theme/AtlasDark` → Light / Offline / ColdStart / HUD |
| ↳ | `Map/Home/Offline` | [88:402](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-402) | [64:389](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-389) | 11 | Полный авиарежим, локальный `Valhalla` (210 мс, 0 КБ сети), экспорт `.gpx` |
| ↳ | `Map/Home/ColdStartFog` | [88:481](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-481) | [64:467](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-467) | 6 | 100% закрытый `Fog of War` со стартовой искрой → 15-мин квест или импорт |
| ↳ | `Map/ReliefMode/Toggle` | [88:538](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-538) | [64:523](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-523) | 8 | Переключатель `АТЛАС / РЕЛЬЕФ`, `relief.pmtiles`, силуэтный профиль высот (без компаса) |
| **Флоу 3 · Активный заезд, Sunlight HUD и Пост-райд** ([88:611](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-611)) | `RideHUD/Active/SunlightHighContrast` | [88:619](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-619) | [66:396](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-396) | 13 | Баннер манёвра `>12:1`, `● ЗАПИСЬ · ОФЛАЙН`, `52pt` Lock/Voice + `64pt` Pause |
| ↳ | `RideHUD/Anomaly/GpsLostTunnel` | [88:711](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-711) | [66:487](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-487) | 10 | Потеря GPS / тоннель `< 300 м`, честный статус, `WAL 1 Гц fsync OK`, без телепортаций |
| ↳ | `PostRide/AntiCheat/SuspectedMotorized` | [88:772](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-772) | [66:547](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-547) | 8 | Подсвеченный красный авто-хвост `4.2 км · 64 км/ч` + `[Оставить обрезку]` / `[Это был спуск]` |
| ↳ | `PostRide/ShareCard/PrivacyZone` | [88:839](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-839) | [66:613](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-613) | 7 | Открытка `9:16`, `+24 ГЕКСА`, маска `Privacy Zone`, `© OpenStreetMap contributors`, `traverse.bike` |
| **Флоу 4 · Импорт, Privacy Zone, Гараж и Ручной .zip бэкап** ([88:890](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-890)) | `Import/Local/BulkZip` | [88:898](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-898) | [66:667](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-667) | 11 | Потоковый Guided Bulk ZIP, дедупликация `H3 ≥ 60%`, 3-шаговый гайд (без Strava OAuth) |
| ↳ | `Settings/PrivacyZone/Edit` | [88:958](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-958) | [66:726](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-726) | 10 | Радиус `500 м` / `1 км` / `1.5 км`, сохранённый `jitter 50–150 м` + `<trkseg>`, доступно на Free |
| ↳ | `Garage/BikeDetail/Default` | [88:1037](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1037) | [66:804](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-804) | 10 | 3D-гараж с настенной картой, профиль `Valhalla`, пробег `1 428 км`, обслуживание цепи/колодок |
| ↳ | `Settings/Backup/ManualZip` | [88:1122](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1122) | [66:888](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-888) | 10 | Ручной `.zip` бэкап/восстановление `main.sqlite` (`D-47 A`), явно без HealthKit PHI (`hk.sqlite`) |
| **Флоу 5 · Этический Paywall Pro и Free vs Pro** ([88:1172](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1172)) | `Paywall/Pro/Offer` | [88:1180](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1180) | [66:941](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-941) | 7 | `$29.99/год` + `$4.99/мес` + `Founding Lifetime $79.99`, 14д триал + напоминание за 3д, `×`, `Восстановить покупки`, `Zero Data Lock-in`, EULA/Privacy |
| ↳ | `Paywall/Pro/FreeComparison` | [88:1242](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1242) | [66:1002](https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-1002) | 13 | Спокойное сравнение Free vs Pro + честные границы `Founding Lifetime` (подходит для Van Westendorp интервью) |

---

## 5. Отчёт самопроверки, гипотезы багов и закрытие 2-го прохода микрополировки (`rev-005`)

### Проверка 4 гипотез багов (`#29`)
1. **Гипотеза 1 (Тёмные паттерны / App Review 3.1.2)**: проверен `Paywall/Pro/Offer` (`66:941`) и `Onboarding/Trial/SoftSkip` (`64:155`). Присутствуют видимый крестик `Бесплатно ×` в шапке и нижняя кнопка `ПРОДОЛЖИТЬ БЕСПЛАТНО (3 КВЕСТА/МЕС)`, кнопка `Восстановить покупки`, явная сумма `$29.99/год (~$2.50/мес)`, 14д триал с напоминанием за 3 дня, `Zero Data Lock-in`, ссылки на EULA/Privacy и честные условия автопродления. Фальшивых таймеров нет.
2. **Гипотеза 2 (Поломка офлайн-UX)**: проверены `Onboarding/RegionPack/Downloading` (`64:59`, явное состояние `OfflineError` с кнопкой `ПОВТОРИТЬ` и сохранённым прогрессом `68%`), `Map/Home/Offline` (`64:389`, авиарежим + установленный пак + экспорт `.gpx`) и `RideHUD/Anomaly/GpsLostTunnel` (`66:487`, тоннель с `WAL 1 Гц fsync OK`).
3. **Гипотеза 3 (Длинные строки RU/DE)**: в `01` добавлен явный RU/DE стресс-блок (`18:110`); все 6 точечных клипов длинных русских строк на `02`/`20`, выявленные при первом проходе, полностью устранены в `rev-005` (ниже) с программной проверкой границ (`overflow = false`) и визуальным осмотром PNG.
4. **Гипотеза 4 (Конфликт iOS/Android Safe Areas)**: проверено на всех 19 экранах (включая расширенные в `rev-005` `64:155`, `64:467`, `66:888`, `66:1002`) — верхняя граница контента `≥ 62pt` (ниже `Dynamic Island 59pt`), нижняя граница кнопок `≤ 719pt` (запас `> 90pt` над `Home Indicator 34pt`), боковые поля `20pt` (защита системного жеста «Назад» Android).

### Итоги 2-го прохода микрополировки (Stage B · `rev-005`, закрыто)
Очередь микрополировки и синхронизации визуального Changelog полностью выполнена в `rev-005` с соблюдением политики экономии Figma Starter MCP (10 успешных вызовов MCP, страница `03 · Готово к разработке` `14:3` не затрагивалась):
1. **`02 · Библиотека компонентов` (`12:3`)**:
   - Все 25 заголовков секций `Heading/*` в `18:117`, `18:118`, `18:119`, `18:120` осветлены на тёмном фоне `#111720` (`#1D4ED8` → `#93C5FD`, контраст `>10:1` WCAG AAA).
   - `Card/BikeSummary` (`62:401`): `Badge/BikeKm` закреплён в `HUG` (`77×24`), `Col/BikeTitle` переведён в `FILL` (`239px`, суммарно ровно `316px` без вылета), профиль сжат до `Valhalla: Лёгкий гревел · По умолч.`, подпись колодок сокращена до `КОЛОДКИ: 1100/1500 КМ` (`122px` внутри `152px`).
   - `State/EmptyFogCard` (`63:165`): `EmptyDesc` переведён в `textAutoResize = "HEIGHT"` + `FILL` (полные 3 строки `51px`), оба варианта `Light`/`Dark` переведены в `primaryAxisSizingMode = "AUTO"` (`350×194`, `overlap = false`, проверен инстанс на `Map/Home/ColdStartFog` `64:467`).
   - `State/ErrorToast` (`63:173`): для всех 3 тонов (`Error`/`Success`/`Info`) включён перенос `textAutoResize = "HEIGHT"` + `FILL` и `counterAxisSizingMode = "AUTO"` (`minHeight = 44pt`).
2. **`20 · Прототипы` (`14:4`) и `00 · Обложка и Changelog` (`18:77`)**:
   - `Onboarding/Trial/SoftSkip` (`64:155`): укорочена шапка (`ШАГ 3 ИЗ 3 · 14Д ТРИАЛ` + `Бесплатно ×`, `350px`, `overflow = false`), 3 строки таймлайна (`ДЕНЬ 1 · СЕГОДНЯ`, `ДЕНЬ 11 · ПУШ`, `ДЕНЬ 14`, все `319/319px`, `overflow = false`) и `LegalFooter` переведён в `HEIGHT` (`42px`).
   - `Map/Home/Dark` (`64:306`): eyebrow сжат до `ВЕЧЕРНИЙ · 30 МИН` (`115px` внутри `232px`).
   - `PostRide/ShareCard/PrivacyZone` (`66:613`): нижняя подпись `PostcardPrivacyNote` обновлена до `Зона «Дом» скрыта (jitter 50–150 м) · 100% локально` с переносом `HEIGHT` в `314px`.
   - `Settings/Backup/ManualZip` (`66:888`): `PhiDesc` переведён в `HEIGHT` (`85px`) и синий блок `Card/NoHealthKitPHI` в `AUTO` (`132px`) — видны все 5 строк текста по Apple 5.1.3; тост `Toast/BackupVerified` корректно переносится на 2 строки (`54px`), нижняя кнопка заканчивается на `y = 719pt`.
   - `Paywall/Pro/FreeComparison` (`66:1002`): все 8 строк таблицы `Free vs Pro` переведены на компактный формат `FREE … · PRO …` (`overflow = false` во всех 8 строках с видимой leader-линией), `Card/LifetimeHonesty` в `AUTO`.
   - `00 · Обложка и Changelog` (`18:77`): сверху в таблицу `18:81` вставлены зеркальные визуальные строки `rev-004` (`86:2`) и `rev-005` (`86:10`) в стиле `rev-003` (`56:2`). Все 5 критичных узлов (`18:77`, `18:120`, `64:155`, `66:888`, `66:1002`) визуально проверены по свежим PNG-скриншотам.

### Итоги промоушена в `[READY FOR DEV]` (`rev-006`, апрув основателя `D-60 B`)
- **Основание**: явный апрув основателя («По фигме ок», снятие гейта `D-60 B`).
- **Перенос на `03 · Готово к разработке` (`14:3`)**: 5 машиночитаемых секций `[READY FOR DEV]` (`18:126`, `88:226`, `88:611`, `88:890`, `88:1172`), 19 экранов `390×844`, `177/177` живых инстансов (`0` отвязанных), `617` узлов с привязанными Variables из `01`, `0` наложений, прежняя пустая заглушка `18:126` переиспользована под Флоу 1; прототип на `20 · Прототипы` (`18:132`) сохранён полностью нетронутым (`24/24` дочерних узлов).
- **Двойной Changelog**: сверху в `00 · Обложка и Changelog` (`18:77`) добавлена строка `rev-006` (`89:2`, бейдж `READY FOR DEV`), синхронизирована с [`docs/design/CHANGELOG.md`](./CHANGELOG.md).
- **Визуальная проверка и разблокировка Трека 3**: оба свежих PNG-скриншота (`14:3` и `18:77`) осмотрены и приложены к PR; снят блокер на `packages/design-system` Фаза 2 и продакшн-вёрстку экранов `apps/ios` & `apps/android`.
