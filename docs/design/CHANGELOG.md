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

## [2026-12-06] · rev-002 — Визуальный мудборд: 3 концепции Modern Outdoor Adventure + Dual-Mode Sunlight HUD (`#26`)
- **Автор / Агент**: Design-агент (Antigravity)
- **Тикет / PR**: #26 *(PR привязан к ветке `design/issue-26-figma-moodboard`)*
- **Страница(ы) Figma**: `30 · Эксперименты и черновики` (`14:5`), `00 · Обложка и Changelog` (`0:1`, узел `18:77`)
- **Ссылки на узлы**:
  - Визуальный Changelog (`00`, `rev-002`): https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=18-77
  - **`[IN REVIEW]` Концепция A — Топографический крафт (`Topographic Craft`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=27-2
    - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=27-80
    - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=27-195
    - `Share/FinishCard/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=27-273
  - **`[IN REVIEW]` Концепция B — Северная экспедиция (`Nordic Expedition`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=30-2
    - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=30-80
    - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=30-190
    - `Share/FinishCard/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=30-269
  - **`[IN REVIEW]` Концепция C — Солнечный компас (`Solar Compass / Tactile Minimal`)**: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=32-2
    - `Map/Home/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=32-80
    - `RideHUD/Active/SunlightHighContrast`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=32-191
    - `Share/FinishCard/Default`: https://www.figma.com/design/qUk9Mi2T6aDBg2O11pd6We/TraVerse?node-id=32-270
- **Смена статуса**: `WIP → IN REVIEW` *(строго на странице `30 · Эксперименты и черновики`; страница `03 · Готово к разработке` не затронута)*
- **Ломающие изменения токенов / компонентов**: `Нет` *(дизайн-токены `01` и библиотека `02` формируются в `#29` после выбора концепции основателем)*
- **Что изменилось**:
  - На странице `30 · Эксперименты и черновики` (`14:5`) созданы 3 визуально контрастные концепции мудборда (`A`, `B`, `C`) со сквозным выравниванием колонок: манифест/палитра/типографика (`tabular-nums`), `Map/Home/Default` (гибридный `Fog of War` + деликатная сетка `Hex` H3 Res 10 + прогресс района + 1-тап `Quest`), `RideHUD/Active/SunlightHighContrast` (WCAG AAA `18.6:1–19.3:1`, тройная обводка `Route`, кнопки `56pt` под перчатки) и `Share/FinishCard/Default` (`9:16` открытка `TraVerse · traverse.bike` с замаскированной `Privacy Zone` без адреса/PII).
  - Покрытые вело-edge-кейсы: читаемость на прямом солнце (`E-2`), эргономика в перчатках (`56pt` таргеты в HUD, `≥44–48pt` в Атласе), индикация офлайн-`Region Pack` и точности GPS, скрытие `Privacy Zone` со случайным сдвигом центра на открытке финиша.
  - Добавлена сравнительная матрица выбора для основателя: [`docs/design/moodboard-review.md`](./moodboard-review.md).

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
