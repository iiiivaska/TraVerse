# Как Rider найдёт TraVerse в сторах

Витринное имя на обеих платформах — **TraVerse: Cycling Atlas**, подпись под иконкой — **TraVerse**. Первый экран отвечает на вопрос «куда свернуть сегодня вечером?». Для миниатюры используем контрастную линию веломаршрута, пересекающую границу Fog of War. Проверка на телефоне: после одного взгляда на первые три кадра Rider может указать новый поворот и объяснить, что там откроется.

## Срез поиска в США, 6 декабря 2026

Для каждого запроса взяли до восьми результатов публичного Apple Search API (software, US) и первые восемь уникальных ссылок на приложения в HTML Google Play (en, US). Ниже примеры из выборки. Порядок на телефоне зависит от устройства и аккаунта. Объём спроса из этих данных определить нельзя.

| Запрос | Apple | Google Play | Что меняем в подаче |
| --- | --- | --- | --- |
| traverse | Учебное Traverse, Traverse Fitness, Backcountry Maps | Учебное Traverse, фитнес, Traverse 3D | Пишем полное имя в постах и даём прямые ссылки со своего домена. [Apple](https://itunes.apple.com/search?country=us&entity=software&limit=8&term=traverse) · [Play](https://play.google.com/store/search?q=traverse&c=apps&hl=en&gl=US) |
| fog of war cycling | MyWhoosh, Zwift, Bikemap | Приложения с туманом, шахматы, CycleGo | На первом кадре видны улица и след велосипеда в реальном районе. [Apple](https://itunes.apple.com/search?country=us&entity=software&limit=8&term=fog%20of%20war%20cycling) · [Play](https://play.google.com/store/search?q=fog%20of%20war%20cycling&c=apps&hl=en&gl=US) |
| cycling atlas | Atlas Cycling: Ride & Compete, FarOut, Ride with GPS | Велокарты, Maplocs, cycle.travel | Сразу показываем личный Атлас и доступный за вечер Quest. [Apple](https://itunes.apple.com/search?country=us&entity=software&limit=8&term=cycling%20atlas) · [Play](https://play.google.com/store/search?q=cycling%20atlas&c=apps&hl=en&gl=US) |
| bike exploration | Fort Wayne Bike Maps Explorer, Trailforks, Bikemap | Bikemap, TrailLink, Ride with GPS | Показываем домашний район и выбор следующей улицы. [Apple](https://itunes.apple.com/search?country=us&entity=software&limit=8&term=bike%20exploration) · [Play](https://play.google.com/store/search?q=bike%20exploration&c=apps&hl=en&gl=US) |

**Три коллизии имени.** У Explore Your World тоже открывается карта по прошлым поездкам — отличает именно следующий велоповорот, выбранный одним тапом. У Backcountry Maps в центре внимания горные склоны и условия в горах. У Traverse 3D — объёмный рельеф. В миниатюре TraVerse используем плоскую уличную сетку, вид с руля и крупное слово Cycling. Регистр букв сам по себе коллизию не разрешает. Для первых двух подтверждены карточки Apple, для третьего — обе площадки. [Explore Your World](https://apps.apple.com/us/app/id1369515409) · [Backcountry Maps](https://apps.apple.com/us/app/id6775427376) · [Traverse 3D, Apple](https://apps.apple.com/lv/app/id6819080434) · [Traverse 3D, Play](https://play.google.com/store/apps/details?id=com.habitat.traverse) · [Решение по имени](./naming-round-3.md)

| Альтернатива | Что увидит Rider и какой вопрос должен снять наш листинг | Проверенные источники, 06.12.2026 |
| --- | --- | --- |
| komoot | Планирование по виду спорта. Как выбрать цель без долгой настройки? | [Apple](https://apps.apple.com/us/app/id447374873) · [Play](https://play.google.com/store/apps/details?id=de.komoot.android) |
| Fog of World | Туман хранит воспоминания о путешествиях. Как он помогает выбрать следующую велопоездку? | [Apple](https://apps.apple.com/us/app/id505367096) · [Play](https://play.google.com/store/apps/details?id=com.ollix.fogofworld) |
| Wandrer | Новые улицы и прогресс райдера. Сколько действий до следующего открытия с телефона? Карточка для Android-телефона не подтверждена. | [Apple](https://apps.apple.com/us/app/id1612829967) · [Издатель](https://wandrer.earth/) |
| Squadrats | Сбор квадратов и скачивание региона. Куда повернуть, чтобы открыть новый Hex? | [Apple](https://apps.apple.com/us/app/id1665905597) · [Play](https://play.google.com/store/apps/details?id=com.squadrats.mobile) |
| Strava | Запись и обмен спортивными достижениями. Есть ли цель у спокойной вечерней Ride? | [Apple](https://apps.apple.com/us/app/id426826309) · [Play](https://play.google.com/store/apps/details?id=com.strava) |
| Bikemap | Веломаршруты и GPS. Что из района уже исследовано мной? | [Apple](https://apps.apple.com/us/app/id625759466) · [Play](https://play.google.com/store/apps/details?id=com.toursprung.bikemap) |
| cycle.travel | Карты, велопланирование и офлайн. За что возвращаться после загрузки карты? | [Apple](https://apps.apple.com/us/app/id1619632879) · [Play](https://play.google.com/store/apps/details?id=com.geowiki.cycle_travel_android) |

## Готовые поля EN-US

Копировать только содержимое ячейки. Длина учитывает пробелы и пунктуацию. Тексты описывают целевой релиз и подлежат сверке с релизной сборкой. What's New подготовлен для поля заметок, когда оно доступно (Apple использует его для обновлений). [Справка Apple](https://developer.apple.com/help/app-store-connect/reference/app-information/platform-version-information/) · [Справка Play](https://support.google.com/googleplay/android-developer/answer/9859152)

| Стор | Поле | Символов / предел | Текст |
| --- | --- | --- | --- |
| iOS | Title | 23/30 | TraVerse: Cycling Atlas |
| iOS | Subtitle | 24/30 | Find new streets by bike |
| iOS | Keywords | 85/100 | offline,map,fog,war,exploration,ride,route,planner,gravel,touring,gps,quest,discovery |
| iOS | Promotional Text | 133/170 | Take a different turn on tonight's ride. Tap for a Quest into nearby Fog of War and watch a new street appear in your personal atlas. |
| iOS | Description | 623/4000 | Where does that side street go? Open your atlas, find the edge of your Fog of War and tap for a cycling Quest. Download your home Region Pack before you leave. You can then plan a Route, follow turns and record your Ride offline inside the region. Bring past Rides along by opening your own GPX, FIT or TCX files on your phone. Set a Privacy Zone before sharing a finish postcard. Your home pack, Ride history and first Quest are included, with three more smart Quests each month. Optional TraVerse Pro adds unlimited smart Quests and more regions. Your recorded Rides and revealed Hexes stay accessible after cancellation. |
| iOS | What's New | 135/4000 | Explore your neighborhood by bike. Pick a Quest, follow it offline in a downloaded Region Pack and see which streets your Ride reveals. |
| Play | Title | 23/30 | TraVerse: Cycling Atlas |
| Play | Short Description | 77/80 | Explore new streets by bike with offline cycling Quests and a personal atlas. |
| Play | Full Description | 756/4000 | Pick a different turn on your usual cycling loop. TraVerse shows where you have ridden and where the Fog of War still covers the map. Tap for a Quest that takes you toward nearby unexplored streets. Download your home Region Pack before heading out to plan a Route, see the next turn and record your Ride offline in that region. Bring past Rides into your atlas from your own GPX, FIT or TCX files. Your phone reads the files locally. Set a Privacy Zone, preview your finish postcard and share it when you choose. Start with your home region, unlimited recording and imports, a first Quest and three more smart Quests per month. Choose TraVerse Pro for unlimited smart Quests and additional regions. Canceling keeps your history and discoveries accessible. |

## Семь кадров для каждой платформы

Использовать реальные экраны соответствующей сборки и демонстрационный район. Первый ряд миниатюр должен читаться до открытия полной карточки.

| № | Заголовок EN | Подзаголовок EN | Что видно |
| --- | --- | --- | --- |
| 1 | Find the turn you always miss | Your rides lift the Fog of War. | Та же петля вчера и сегодня на одной карте. Короткий новый отрезок открывает улицу у парка. |
| 2 | Pick tonight's Quest | One tap finds a Route into unexplored streets. | Атлас в покое, кнопка Quest, предложенная цель и длительность 15–30 минут. |
| 3 | See your next turn | A daylight display for the handlebars. | Sunlight HUD с крупной стрелкой, расстоянием и контрастным фоном. На карте одна ближайшая развилка. |
| 4 | Ride beyond the signal | Download a Region Pack before you set off. | Статус готовности региона, построенный Route и ведение в авиарежиме внутри границы пакета. |
| 5 | Bring your riding history | Open your files right on your phone. | Локальный выбор файлов и число восстановленных Ride. На устройстве видна первая открытая улица. |
| 6 | Choose what others see | Preview your postcard with your Privacy Zone applied. | Готовая открытка с замаскированными Hex и концами Track, без центра зоны, адреса и контура дома. |
| 7 | Explore further with Pro | Add regions and keep your discoveries. | Следующий Region Pack и доступная история. В кадре остаётся видимый выход к Атласу, без ценовых плашек. |

## Очерёдность локализации

| Локаль | Версия, приоритет | Что проверяем с местным Rider |
| --- | --- | --- |
| EN-US | v1.0, основной | Слова streets и bike, мили, тарифы в USD |
| EN-GB | v1.0, второй | Neighbourhood, местные единицы и цена из стора |
| DE | v1.1, первый | Естественность Radtour, переносы длинных слов в HUD |
| NL | v1.1, первый | Fietsroute и смысл открытия рядом с домом |
| FR | v1.1, второй | Balade à vélo, читаемость акцентов в кадре |
| ES | v1.1, второй | Ruta en bici, варианты испанского по целевому рынку |
| RU | v1.1, третий | «Веломаршрут», понятность названия Quest и доступность биллинга в выбранном регионе |

Очередь v1.1 предварительная. Основатель сверяет страны листа ожидания, доступность пакетов, поддержку языка в приложении и качество перевода. Для каждой локали повторить подсчёт полей (включая байты Keywords), обновить тексты кадров и проверить их на маленьком экране.

## Перед подачей сборки

- [ ] Сверить первые 7 кадров с реальными экранами и проверить офлайн в загруженном регионе, включая построение и перерасчёт. При серверном запасном варианте удалить неподтверждённое обещание из обеих карточек и кадра 4. Правила точности метаданных распространяются и на цены в картинках. [Apple 2.3](https://developer.apple.com/app-store/review/guidelines/#accurate-metadata) · [Play](https://support.google.com/googleplay/android-developer/answer/9898842)
- [ ] На iOS чтение выбранных велосипедных поездок и маршрутов из HealthKit только после разрешения, с конкретной целью в usage string. При отказе доступен первый Quest. Исключить БД, журнал и кэш с PHI из iCloud Backup; проверить isExcludedFromBackup и отсутствие передачи в маркетинг, аналитику, рекламные SDK или открытки из HealthKit-данных. В Android v1.0 отсутствует Health Connect. Сверить App Privacy, Data safety, использование фоновой геолокации и объяснение при старте записи. [Apple 5.1.3](https://developer.apple.com/app-store/review/guidelines/#health-and-health-research) · [Play Data safety](https://support.google.com/googleplay/android-developer/answer/10787469)
- [ ] Провести покупку, отмену, восстановление и возврат в Free через StoreKit / Play Billing. До оплаты видны срок, полная локальная цена, автопродление, условия отмены, срок пробного периода, условия использования и политика конфиденциальности. Напоминание за три дня при разрешённых уведомлениях. Возможность продолжить бесплатно видна сразу. [Apple 3.1.2](https://developer.apple.com/app-store/review/guidelines/#subscriptions) · [Play](https://support.google.com/googleplay/android-developer/answer/9900533)
- [ ] Юрист проверяет гайд ручной выгрузки, лицензию FIT-парсера, бренд и формулировки до коммерческого запуска. В открытом тексте витрин используются названия форматов. Для Garmin-источника сохранить производителя и модель из FIT и проверить подпись «Garmin [модель]» на открытке по решению проекта. Не обещать партнёрство или прямую интеграцию. [Ограничения §5–6](../04-constraints-and-risks.md) · [Условия §19](https://www.strava.com/legal/terms)
- [ ] Дать ревьюеру демонстрационный GPX и путь от запуска без логина до завершённой Ride с Privacy Zone. Проверить ссылки поддержки и политики, и доступность просмотра Атласа после отказа в доступе к GPS. До появления сборки эти пункты остаются релизными проверками.
