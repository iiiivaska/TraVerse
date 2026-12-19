# Changelog дизайна (Figma)

Единый журнал всех значимых изменений в каноническом файле Figma `TraVerse` (зеркалируется визуально на странице `00 · Обложка и Changelog`, узел `18:77`). Ведётся на **русском языке**.

**Правила для всех агентов (Design и Dev):**
- **Design-агенты**: добавляйте новую запись сверху при каждом добавлении/изменении дизайн-токенов (`01`), компонентов (`02`), прототипов (`20`), переводе флоу в `[IN REVIEW]` / `[READY FOR DEV]` (`03`) или переносе в архив (`99`).
- **Dev-агенты**: читайте свежие записи здесь **до** начала работы над UI-тикетом, чтобы сразу видеть изменения токенов/компонентов и точные ссылки `?node-id=...`, а после мерджа PR фиксируйте переход `[READY FOR DEV] → [IMPLEMENTED]`.
- Записи должны быть лаконичными, в обратном хронологическом порядке, без секретов и PII.

## Шаблон записи

```markdown
## [YYYY-MM-DD] · rev-NNN — <Краткое название изменения>
- **Автор / Агент**: <Фаундер | Design-агент (Antigravity) | Dev-агент>
- **Тикет / PR**: #<issue> / PR #<pr>
- **Страница(ы) Figma**: `<название страницы>`
- **Ссылки на узлы**: `<https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=...>`
- **Смена статуса**: `<WIP → IN REVIEW | IN REVIEW → READY FOR DEV | READY FOR DEV → IMPLEMENTED | Обновление токенов/компонентов>`
- **Ломающие изменения токенов / компонентов**: `Нет` *(или список переименованных/удалённых токенов и вариантов)*
- **Что изменилось**:
  - <Пункт 1: что поменялось и зачем>
  - <Пункт 2: какие вело-edge-кейсы покрыты>
```

---

## [2026-12-19] · rev-008 — TraVerse Design v1.1 PR-1: аддитивные токены C1+C2, frontier-only шейдер тумана (Metal + GLESv3) и Android UI/навигация/Гараж/HUD
- **Автор / Агент**: Dev-агент (Antigravity) по утверждённой спецификации `[READY FOR DEV]` Флоу 6–8
- **Тикет / PR**: #186
- **Страница(ы) Figma**: `03 · Готово к разработке` (`14:3`, секции `178:875`, `179:865`, `180:957`), `01 · Дизайн-токены` (`12:2`)
- **Ссылки на узлы**:
  - Заголовок релиза `v1.1 [READY FOR DEV]`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=178-865
  - `[READY FOR DEV]` Флоу 6 · Единая навигация (`Tab Bar + Back + HUD Rule`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=178-875
  - `[READY FOR DEV]` Флоу 7 · Чистый Гараж (3D-слот), Back, Данные и Настройки: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=179-865
  - `[READY FOR DEV]` Флоу 8 · Карта C1+C2, Fog of War и Sunlight/Night HUD: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=180-957
- **Смена статуса**: `READY FOR DEV → В реализации (PR-1: токены + шейдер + Android; iOS — отдельный PR-2)`
- **Ломающие изменения токенов / компонентов**: `Нет` *(строго аддитивное расширение `packages/design-system` с 147 до 235 переменных; сохранена 100% обратная совместимость v1.0 токенов и API `packages/map-fog-engine` для `apps/ios`)*
- **Что изменилось**:
  - В `packages/design-system/tokens/` добавлены семантические токены Гибрида C1+C2 (`map.ground/park/water/water-stroke/road-fill/road-casing/cycleway/contour/frontier-stroke/frontier-halo/track/planned-route`, `map.hex-interior-opacity = 0.0`, `surface.atlas-dock`, `surface.atlas-card`, `border.atlas-subtle`, `hud.maneuver-bg/maneuver-ink/timer-red/metric-accent`, `typography.font-size.hud-speed = 58` / `Display/HUDSpeed`), перегенерированы Swift, Kotlin и `map-tokens.json` (`0` нарушений `check_zero_hardcode.py` и Gate 1).
  - В `packages/map-fog-engine` обновлён однопроходный фрагментный шейдер Fog of War (Metal iOS + GLESv3 Android) на правило C2: `0%` внутренних рёбер H3 и янтарный контур `~2.6px` + мягкий ореол `6–7px` строго по внешнему периметру раскрытых ячеек и Privacy Zone.
  - В `apps/android` внедрены: картография C1 «Топо-Бумага и Янтарь» (День/Ночь), единый Material 3 `NavigationBar` (`80dp`, 4 вкладки `Атлас / Гараж / Данные / Настройки`) с авто-скрытием в Онбординге, `Active Ride HUD` и push-экранах, чистый Atlas Dock, чистый нативный Гараж со слотом `BikeShowcaseSlot3DReady` и скрабберами цепи/колодок, push-экран `GarageEditBike`, вкладки `Данные` и `Настройки`, а также непрозрачный Sunlight & Night HUD (`>12:1`, `58sp` скорость, красный таймер `30sp`, карточки `До финиша квеста` и `Открыто гексов`, `64dp` Пауза).

---

## [2026-12-08] · rev-007 — Финализация `[IMPLEMENTED]` всех 5 флоу и выделение Team Library `TraVerse · Design System` (3 нативных режима, Figma Professional)
- **Автор / Агент**: Design-агент (Antigravity)
- **Тикет / PR**: #106 (фиксация мерджа `#101 · PR #104` iOS SwiftUI и `#102 · PR #105` Android Jetpack Compose)
- **Страница(ы) Figma**:
  - Файл `TraVerse` (`qUk9Mi2T6aDBg2O11pd6We`): `00 · Обложка и Changelog` (`0:1`), `03 · Готово к разработке` (`14:3`)
  - Новый файл Team Library `TraVerse · Design System` (`XjgJuYVYMwClpgDdE9EhT1`): `00 · Обложка и Changelog` (`0:1`), `01 · Дизайн-токены` (`1:2`), `02 · Библиотека компонентов` (`1:3`)
- **Ссылки на узлы**:
  - **Файл `TraVerse` (`qUk9Mi2T6aDBg2O11pd6We`)**:
    - Визуальный Changelog (`00`, строка `rev-007`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-77 (`rev-007`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=111-865)
    - Страница `03 · Готово к разработке` (5 секций `[IMPLEMENTED]` · 19 экранов · 177 живых инстансов): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-3
      1. `[IMPLEMENTED] Флоу 1 · Онбординг и холодный старт (#101 · PR #104 / #102 · PR #105)`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-126
      2. `[IMPLEMENTED] Флоу 2 · Главная карта, Туман войны и офлайн-паки (#101 · PR #104 / #102 · PR #105)`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-226
      3. `[IMPLEMENTED] Флоу 3 · Активный заезд, Sunlight HUD и Пост-райд (#101 · PR #104 / #102 · PR #105)`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-611
      4. `[IMPLEMENTED] Флоу 4 · Импорт, Privacy Zone, Гараж и Ручной .zip бэкап (#101 · PR #104 / #102 · PR #105)`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-890
      5. `[IMPLEMENTED] Флоу 5 · Этический Paywall Pro и Free vs Pro (#101 · PR #104 / #102 · PR #105)`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1172
  - **Новый библиотечный файл `TraVerse · Design System` (`XjgJuYVYMwClpgDdE9EhT1`, Team Library)**:
    - Корневой URL: https://www.figma.com/design/XjgJuYVYMwClpgDdE9EhT1
    - `00 · Обложка и Changelog` (обложка `1:115`, changelog `1:135`): https://www.figma.com/design/XjgJuYVYMwClpgDdE9EhT1?node-id=0-1
    - `01 · Дизайн-токены` (3 нативных Variable Modes `Theme`: `2:6`, типографика `2:460`, метрики/тени `2:522`): https://www.figma.com/design/XjgJuYVYMwClpgDdE9EhT1?node-id=1-2
    - `02 · Библиотека компонентов` (все 25 `COMPONENT_SET` в 4 секциях `[SYSTEM]`: `3:6`, `4:2`, `5:2`, `5:86`): https://www.figma.com/design/XjgJuYVYMwClpgDdE9EhT1?node-id=1-3
- **Смена статуса**: `READY FOR DEV → IMPLEMENTED` + `Выделена Team Library (Figma Professional · 3 native Variable Modes)`
- **Ломающие изменения токенов / компонентов**: `Нет` *(все 37 примитивов, 27×3 режимов `Theme`, 18 `Metrics`, 11 `Typography`, 11 Text Styles и 3 Effect Styles программно сверены 1:1 с `packages/design-system/tokens/` — 0 расхождений; на `03` сохранены все 19 экранов и 177/177 живых `INSTANCE`)*
- **Что изменилось**:
  - В файле `TraVerse` (`qUk9Mi2T6aDBg2O11pd6We`) все 5 секций на `03 · Готово к разработке` (`14:3`) и их визуальные бейджи заголовков переведены в статус `[IMPLEMENTED]` со ссылками на `#101 · PR #104` (iOS SwiftUI) и `#102 · PR #105` (Android Jetpack Compose); сверху в визуальный Changelog (`18:77`) добавлена строка `rev-007` (`111:865`).
  - В команде `TraVerse` (`team::1711867256022457934`, план Figma Professional, `200 MCP/day`) создан выделенный библиотечный файл **`TraVerse · Design System`** (`XjgJuYVYMwClpgDdE9EhT1`) с единой коллекцией `Theme` на **3 нативных Variable Modes** (`AtlasLight` / `AtlasDark` / `SunlightHUD`, без прежнего обходного разделения на 3 коллекции), полными `scopes` и `codeSyntax` (`WEB`/`iOS`/`ANDROID`), 11 Text Styles, 3 Effect Styles и всеми 25 `COMPONENT_SET`.
  - **1-кликовый шаг в Figma UI для основателя**: переместить `TraVerse · Design System` (`XjgJuYVYMwClpgDdE9EhT1`) в папку `01 · Design System (Library)` и нажать `Publish library`.
  - Документация `docs/design/README.md` и `AGENTS.md` синхронизирована под Figma Professional (`200 MCP/day`) и Team Library.

---

## [2026-12-07] · rev-006 — Промоушен всех 5 флоу (19 экранов) в `[READY FOR DEV]` на `03 · Готово к разработке` (апрув основателя `D-60 B`)
- **Автор / Агент**: Design-агент (Antigravity) + апрув Фаундера (`D-60 B`: «По фигме ок»)
- **Тикет / PR**: #29 (финальное закрытие; разблокирован Трек 3: `packages/design-system` Фаза 2 + экраны `apps/ios` & `apps/android`)
- **Страница(ы) Figma**: `00 · Обложка и Changelog` (`0:1`), `03 · Готово к разработке` (`14:3`) *(эталонный кликабельный прототип на `20 · Прототипы` `14:4` сохранён без изменений)*
- **Ссылки на узлы**:
  - **Визуальный Changelog (`00`, добавлена строка `rev-006`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-77 (`rev-006`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=89-2)
  - **Страница `03 · Готово к разработке` (5 секций `[READY FOR DEV]` · 19 экранов · 177 живых инстансов · 617 узлов с Variables)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-3
    1. **`[READY FOR DEV] Флоу 1 · Онбординг и холодный старт (#29)`**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-126
       - `Onboarding/Welcome/ZeroLogin`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-9
       - `Onboarding/RegionPack/Downloading`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-63
       - `Onboarding/Import/HealthKitOneTap`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-118
       - `Onboarding/Trial/SoftSkip`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-161
    2. **`[READY FOR DEV] Флоу 2 · Главная карта, Туман войны и офлайн-паки (#29)`**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-226
       - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-234
       - `Map/Home/Dark`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-318
       - `Map/Home/Offline`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-402
       - `Map/Home/ColdStartFog`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-481
       - `Map/ReliefMode/Toggle`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-538
    3. **`[READY FOR DEV] Флоу 3 · Активный заезд, Sunlight HUD и Пост-райд (#29)`**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-611
       - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-619
       - `RideHUD/Anomaly/GpsLostTunnel`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-711
       - `PostRide/AntiCheat/SuspectedMotorized`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-772
       - `PostRide/ShareCard/PrivacyZone`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-839
    4. **`[READY FOR DEV] Флоу 4 · Импорт, Privacy Zone, Гараж и Ручной .zip бэкап (#29)`**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-890
       - `Import/Local/BulkZip`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-898
       - `Settings/PrivacyZone/Edit`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-958
       - `Garage/BikeDetail/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1037
       - `Settings/Backup/ManualZip`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1122
    5. **`[READY FOR DEV] Флоу 5 · Этический Paywall Pro и Free vs Pro (#29)`**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1172
       - `Paywall/Pro/Offer`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1180
       - `Paywall/Pro/FreeComparison`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=88-1242
- **Смена статуса**: `IN REVIEW → READY FOR DEV` *(явный апрув основателя `D-60 B`; снят гейт на старт Трека 3)*
- **Ломающие изменения токенов / компонентов**: `Нет` *(все 177 `INSTANCE`-связей на `02` и 617 привязанных Variables на `01` сохранены 1:1)*
- **Что изменилось**:
  - Все 5 утверждённых флоу (`rev-005`, 19 экранов `390×844`) клонированы со страницы `20 · Прототипы` (`18:132`, оставлена живым референсом без изменений) на страницу **`03 · Готово к разработке` (`14:3`)** в 5 машиночитаемых секций `[READY FOR DEV]` с переиспользованием прежней заглушки `18:126` (0 пустых секций, 0 наложений, 0 отвязанных инстансов).
  - На `00 · Обложка и Changelog` сверху в таблицу `18:77` добавлена зеркальная строка **`rev-006`** (`89:2`) со статусом `READY FOR DEV`, ссылками на все 5 секций `03` и фиксацией разблокировки Трека 3 (`packages/design-system` Фаза 2 + экраны `apps/ios` & `apps/android`).
  - Полная раскладка страницы `03` (`14:3`) и таблица `18:77` визуально проверены по свежим PNG-скриншотам через `get_screenshot` и приложены к PR.

---

## [2026-12-07] · rev-005 — Этап B микрополировки (`02`/`20`) и синхронизация визуального Changelog (`00`, `18:77`)
- **Автор / Агент**: Design-агент (Antigravity)
- **Тикет / PR**: #29 (Этап B — закрытие очереди 2-го прохода микрополировки; `03 · Готово к разработке` по-прежнему не затрагивалась до апрува основателя)
- **Страница(ы) Figma**: `00 · Обложка и Changelog` (`0:1`), `02 · Библиотека компонентов` (`12:3`), `20 · Прототипы (интерактивные)` (`14:4`)
- **Ссылки на узлы**:
  - **Визуальный Changelog (`00`, добавлены строки `rev-005` и `rev-004`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-77 (`rev-005`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=86-10, `rev-004`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=86-2)
  - **`[SYSTEM]` Библиотека компонентов (`02`)**:
    - Осветлённые заголовки 25 секций (`#93C5FD`, контраст `>10:1` на `#111720`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-117, https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-118, https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-119, https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-120
    - `Card/BikeSummary`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=62-401
    - `State/EmptyFogCard`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=63-165
    - `State/ErrorToast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=63-173
  - **`[IN REVIEW]` Прототип v1.0 (`20`, 5 отполированных экранов)**:
    - `Onboarding/Trial/SoftSkip`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-155
    - `Map/Home/Dark`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-306
    - `PostRide/ShareCard/PrivacyZone`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-613
    - `Settings/Backup/ManualZip`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-888
    - `Paywall/Pro/FreeComparison`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-1002
- **Смена статуса**: `IN REVIEW` *(очередь 6 микрополировок и визуальный Changelog `18:77` закрыты; ждёт апрува основателя перед переносом в `[READY FOR DEV]` на `03 · Готово к разработке`)*
- **Ломающие изменения токенов / компонентов**: `Нет` *(только типографика, переносы `HEIGHT`, auto-layout и контраст заголовков на канвасе)*
- **Что изменилось**:
  - На `02 · Библиотека компонентов` осветлены все 25 заголовков секций `Heading/*` на тёмном фоне (`#1D4ED8` → `#93C5FD`, контраст `>10:1`); в `Card/BikeSummary` (`62:401`) зафиксирован `Badge/BikeKm` в `HUG` с `Col/BikeTitle` в `FILL` без вылета за `316pt` и сокращена подпись `КОЛОДКИ: 1100/1500 КМ`; в `State/EmptyFogCard` (`63:165`) расширен `EmptyDesc` до 3 строк (`textAutoResize = "HEIGHT"`, `AUTO`-высота варианта `194pt`) без наезда на кнопки; в `State/ErrorToast` (`63:173`) включён перенос `textAutoResize = "HEIGHT"` + `FILL` + `AUTO`-высота (`minHeight = 44pt`).
  - На `20 · Прототипы` устранены все 5 длинных текстовых переполнений: `Onboarding/Trial/SoftSkip` (`64:155`, шапка, 3 строки таймлайна и 3-строчный legal-футер), `Map/Home/Dark` (`64:306`, eyebrow `ВЕЧЕРНИЙ · 30 МИН`), `PostRide/ShareCard/PrivacyZone` (`66:613`, нижняя подпись с переносом в `314pt`), `Settings/Backup/ManualZip` (`66:888`, полный 5-строчный блок `PhiDesc` по Apple 5.1.3 и 2-строчный перенос `ErrorToast`), `Paywall/Pro/FreeComparison` (`66:1002`, компактные ключи/значения всех 8 строк `Free vs Pro` с видимыми leader-линиями и `AUTO`-высотой `Card/LifetimeHonesty`).
  - На `00 · Обложка и Changelog` в визуальную таблицу `18:77` сверху добавлены зеркальные строки `rev-004` (`86:2`) и `rev-005` (`86:10`) в стиле `rev-003` (`56:2`). Все правки подтверждены визуальным осмотром 5 свежих PNG-скриншотов (`18:77`, `18:120`, `64:155`, `66:888`, `66:1002`).

---

## [2026-12-07] · rev-004 — Дизайн-токены (`01`), Библиотека компонентов (`02`) и Кликабельный прототип v1.0 (`20`)
- **Автор / Агент**: Design-агент (Antigravity)
- **Тикет / PR**: #29 (Этап A — сборка и ревью; `03 · Готово к разработке` не затрагивалась до апрува основателя)
- **Страница(ы) Figma**: `01 · Дизайн-токены` (`12:2`), `02 · Библиотека компонентов` (`12:3`), `20 · Прототипы (интерактивные)` (`14:4`)
- **Ссылки на узлы**:
  - **`[SYSTEM]` Дизайн-токены (`01`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-2
    - Цвета (`AtlasLight` / `AtlasDark` / `SunlightHUD`, 147 Variables): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-109
    - Типографика и RU/DE стресс-тест: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-110
    - Отступы, радиусы, таргеты `44/52/64pt` и iOS/Android Safe Areas: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-111
  - **`[SYSTEM]` Библиотека компонентов (`02`, 25 `COMPONENT_SET`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-3
    - Кнопки, поля и контролы: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-117
    - Навигация, карточки, шторки и системный хром: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-118
    - Карта, Туман войны и HUD заезда: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-119
    - Состояния (Офлайн, GPS, Пустой туман, Тосты, Скелетоны): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-120
  - **`[IN REVIEW]` Кликабельный прототип v1.0 (`20`, 5 флоу · 19 экранов · 51 переход · 5 `flowStartingPoints`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-132
    - Флоу 1 старт (`Onboarding/Welcome/ZeroLogin`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-5
    - Флоу 2 старт (`Map/Home/Default`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=64-223
    - Флоу 3 старт (`RideHUD/Active/SunlightHighContrast`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-396
    - Флоу 4 старт (`Import/Local/BulkZip`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-667
    - Флоу 5 старт (`Paywall/Pro/Offer`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=66-941
- **Смена статуса**: `WIP → IN REVIEW` *(ждёт ревью основателя, полевой тест Sunlight HUD и интервью 5–10 райдеров перед переносом в `[READY FOR DEV]` на `03 · Готово к разработке`)*
- **Ломающие изменения токенов / компонентов**: `Нет` *(первичная публикация системы переменных `01` и библиотеки `02`)*
- **Что изменилось**:
  - На `01 · Дизайн-токены` созданы **147 системных Figma Variables** (`Color/Primitives`, `Theme/AtlasLight`, `Theme/AtlasDark`, `Theme/SunlightHUD` — разделены по коллекциям из-за лимита 1 mode на плане Figma Starter, `Metrics`, `Typography`) с явными `scopes` и `codeSyntax` (`WEB`/`iOS`/`ANDROID`), 11 Text Styles (`Oswald Bold`, `JetBrains Mono`, `Inter`) и 3 Effect Styles. Уточнена приборная палитра по заметке основателя `D-49 A` (благородный янтарь `#F5A600`, контраст >12:1 в `Sunlight HUD`, тёмно-сланцевые вторичные чернила AA/AAA).
  - На `02 · Библиотека компонентов` собраны **25 переиспользуемых `COMPONENT_SET`** со всеми вариантами тем/состояний (`Default|Pressed|Disabled|Loading|OfflineError`), переиспользованы 3D-подложки карты и гаража (`imageHash`) с мудборда Раунда 2.
  - На `20 · Прототипы` собраны **5 сквозных кликабельных флоу (19 экранов `390×844`, 177 живых инстансов, 0 `Frame 412`, 51 переход `ON_CLICK → NAVIGATE`, 5 `flowStartingPoints`)**, включая все вело-edge-кейсы (`docs/design/README.md` §6), ручной `.zip` бэкап без HealthKit PHI (`D-47 A`) и этический Paywall `TraVerse Pro` (`App Review 3.1.2`).
  - Полная спецификация и отчёт самопроверки зафиксированы в [`docs/design/design-system-and-prototype.md`](./design-system-and-prototype.md).
  - **Примечание по лимиту Figma Starter MCP**: в самом конце 2-го прохода косметической полировки сработал месячный лимит вызовов Figma MCP плана Starter (`tier: starter`). Вся сборка `01`/`02`/`20`, переходы, аудит, правка `01` и 22 PNG-скриншота завершены; добавление зеркальной строки `rev-004` в узел `18:77` на странице `00` и 6 точечных микроправок переноса текста на `02`/`20` (подробно описаны в §5 спецификации) поставлены в очередь на первое окно после сброса квоты или апгрейда плана (вместе с фидбеком основателя до переноса в `03`).

---

## [2026-12-07] · rev-003 — Финальный визуальный мудборд Раунда 2 (2 ветки: 3D Map/Garage + Not Boring / Any Distance Tactile Precision UI)
- **Автор / Агент**: Design-агент (Antigravity) + отбор Фаундера (19 картографических/3D-лайков + 8 UI-референсов Not Boring / Any Distance)
- **Тикет / PR**: #26
- **Страница(ы) Figma**: `30 · Эксперименты и черновики` (`14:5`), `00 · Обложка и Changelog` (`0:1`, узел `18:77`)
- **Ссылки на узлы**:
  - Заголовок Раунда 2: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=50-2
  - **`[IN REVIEW]` Ветка 1 · Сумеречный 3D-Атлас (`Graphite Dark + Tactile Precision UI`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=50-12
    - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=50-136
    - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=50-222
    - `PostRide/ShareCard/PrivacyZone`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=51-2
    - `Garage/BikeDetail/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=51-63
  - **`[IN REVIEW]` Ветка 2 · Светлый 3D-Атлас (`Porcelain Light + Tactile Precision UI`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=52-2
    - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=52-126
    - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=52-213
    - `Map/ReliefMode/Toggle`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=53-2
    - `PostRide/ShareCard/PrivacyZone`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=53-88
    - `Garage/BikeDetail/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=53-148
  - **`[IN REVIEW]` Матрица выбора / Гибридная система тем**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=53-226
  - Визуальный Changelog (`rev-003` на `00`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=56-2
- **Смена статуса**: `WIP → IN REVIEW` *(ждёт апрув фаундера перед стартом `#29` — токены `01` и библиотека `02`)*
- **Ломающие изменения токенов / компонентов**: `Нет` *(исследование на странице `30`, токены `01` и компоненты `02` не менялись)*
- **Что изменилось**:
  - Собраны 2 цельные визуальные ветки Раунда 2 (9 экранов `390×844` + 6 карточек спецификаций + матрица выбора), объединяющие 3D-картографию `MapLibre Native` (`fill-extrusion`, `pitch 60°`, единый полупрозрачный GPU-слой `Fog of War` `alpha 0.70–0.85`, тонкие H3 Res 10 `Hex`), 3D-гараж с настенной картой последнего маршрута и тактильный приборный UI-язык **Not Boring Software / Any Distance** (`Oswald Bold` hero-цифры + `JetBrains Mono` с перечёркнутыми нулями, инверсные капсулы-хедеры, leader-строки, точечные скрабберы, силуэтный график высот, матовые поверхности вместо «мыльного стекла» и сигнальный янтарь `#FFB000`).
  - Покрыты вело-edge-кейсы: дневная читаемость `Sunlight HUD` (>10–12:1 контраст, таргеты `64pt` Пауза и `52–56pt` под перчатки), офлайн-индикация (`● ЗАПИСЬ · ОФЛАЙН`), отдельный переключаемый режим рельефа `Map/ReliefMode/Toggle` (`ADR-002`, без радиального компаса), `Privacy Zone` на открытках `9:16` с атрибуцией `© OpenStreetMap contributors`.
  - Строго исключены запрещённые элементы: радиальный компас, 3D-глобус (`D-46 A`), стрики и примитивные плоские заглушки карт.

## [2026-12-06] · rev-002 — Архивация Раунда 1 мудборда (отклонён в `D-41 E`)
- **Автор / Агент**: Координатор (Antigravity) + Фаундер
- **Тикет / PR**: #26 / Draft PR #31 (закрыт без мержа)
- **Страница(ы) Figma**: `99 · Архив` (`14:6`), `30 · Эксперименты и черновики` (`14:5`)
- **Ссылки на узлы**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-6
- **Смена статуса**: `IN REVIEW → DEPRECATED`
- **Ломающие изменения токенов / компонентов**: `Нет`
- **Что изменилось**:
  - Раунд 1 мудборда (`A/B/C`) отклонён основателем (`D-41 E`) из-за плоских примитивных заглушек вместо реальной картографии и перенесён в `99 · Архив` (`27:2`, `30:2`, `32:2`). Страница `30 · Эксперименты и черновики` очищена под Раунд 2.

## [2026-12-06] · rev-001 — Расширение до полной 7-страничной архитектуры `00–99` на русском
- **Автор / Агент**: Координатор (Antigravity) + Фаундер
- **Тикет / PR**: Настройка харнеса (Stage 1)
- **Страница(ы) Figma**: `00 · Обложка и Changelog` (`0:1`), `01 · Дизайн-токены` (`12:2`), `02 · Библиотека компонентов` (`12:3`), `03 · Готово к разработке` (`14:3`), `20 · Прототипы (интерактивные)` (`14:4`), `30 · Эксперименты и черновики` (`14:5`), `99 · Архив` (`14:6`)
- **Ссылки на узлы**:
  - Файл: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse
  - Обложка (`00`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-2
  - Визуальный Changelog (`00`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-77
  - Дизайн-токены (`01`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-2
  - Библиотека компонентов (`02`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=12-3
  - Готово к разработке (`03`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-3
  - Прототипы (`20`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-4
  - Эксперименты и черновики (`30`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-5
  - Архив (`99`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=14-6
- **Смена статуса**: `Расширено до 00–99`
- **Ломающие изменения токенов / компонентов**: `Нет`
- **Что изменилось**:
  - Файл `TraVerse` перенесён в `Drafts`, созданы все 7 страниц `00–99` на русском языке.
  - Каждая страница оформлена единым баннером-гейтом и размеченными секциями `[SYSTEM]`, `[READY FOR DEV]`, `[PROTOTYPE]`, `[WIP]`, `[EXPERIMENTAL]`, `[DEPRECATED]`.
  - Обновлены Обложка (`18:2`) и визуальный Changelog (`18:77`), проверены визуально через скриншоты Figma.

## [2026-12-06] · rev-000 — Запуск системы Design-First и структуры Figma
- **Автор / Агент**: Координатор (Antigravity)
- **Тикет / PR**: Настройка харнеса (Stage 1, до начала UI)
- **Страница(ы) Figma**: Стартовая инициализация
- **Ссылки на узлы**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse
- **Смена статуса**: `Система инициализирована`
- **Ломающие изменения токенов / компонентов**: `Нет`
- **Что изменилось**:
  - Задана система Design-First в Figma, машиночитаемые префиксы секций и двойной Changelog (Figma + Git).
