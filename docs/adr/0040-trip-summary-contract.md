# 0040. Сводка поездки (ملخّص الرحلة) — одна, из строк `WL trip …`, на диске каждую минуту

- Статус: принято
- Дата: 2026-12-12
- Источники: обзор HOG 2026-12-12 (01 R1, 02 R3/R8, 03 §6.3, 04 R2, 05 س2, 06 R2, 09 R1; ревью партии 1 OFI-3),
  `link/diag/TripLog.kt`, `support/TripRecorder.kt`, `link/diag/WLog.kt`, ADR 0016

## Контекст

Шесть частей обзора захотели своих полей в сводке поездки (связь по фазам, качество видео, причина разгрузки,
азан, хифз, мусхаф). Три разных формата сломали бы друг друга. `TripRecorder` терял поездку при смерти процесса
(«рейс не сохраняется на диск»). Строки, на которые опирается `logdiag_rules.json`, менять нельзя (ADR 0016).

## Решение

**Формат.** Новые строки только с фазой `trip` (строковым литералом: `WLog.ev("trip", "<событие>", k to v, …)` —
константу в `WLog` не добавляем, чтобы ветки G2–G5 собирались без G1). Старые строки WL не трогаем, а где их хватает —
читаем их. Значения: только числа, `0/1` и слова из списков ниже. **Нельзя:** SSID, имена сетей, улицы, координаты,
адреса, MAC, email, свободный текст. Длительности — в мс (`…Ms`), счётчики — целые.

**Семантика: всё — события или приращения**, никаких накопленных итогов в строках. `TripLog` сам складывает.
Поэтому сохранение раз в минуту и восстановление после смерти процесса не удваивают счёт (теряется максимум минута).
Неизвестные события и ключи `TripLog` молча пропускает (тест `TripLogContractTest.unknownLinesIgnored`).

| Группа | Кто пишет | Строка | Поле сводки |
|---|---|---|---|
| Связь: ACL | есть | `WL trigger acl-connected` / `car-near` / `auto-start` | начало поездки, `t0` фаз |
| Связь: сеть машины | **G2** (новая) | `WL trip stage name=net` — телефон в сети ГУ (P2P, хотспот или «Wi-Fi машины») | `aclToNetMs`; запасной признак — `WL p2p joined` |
| Связь: сигнал | есть | первый `WL tcp accept` (или `WL link session` по USB) | `netToSignalMs` |
| Связь: 6/6 | есть | `WL tcp ready` | `signalToSixMs` |
| Связь: видео | есть | `WL hs first-video` | `sixToVideoMs` |
| Связь: «ГУ перезагрузилась» | **G2** (новая) | `WL trip hu-reboot` — Wi-Fi и BT машины пропали вместе (≤ 5 с) | `huReboots` |
| Связь: удержание | есть | `WL link wait-wake-off heldMs=N` | `heldMs` (сумма) |
| Связь: FGS | есть | `WL trigger fgs-fail` | `fgsFails` |
| Связь: смерть процесса | **G1** | `WL trip proc-death reason=<low_memory\|crash\|anr\|other\|unknown>` — при старте, если на диске открытая поездка | `procDeaths` |
| Связь: канал ГУ | **G1** | `WL trip hu channel=<цифры>` (STATISTIC_INFO, только цифры) | `channel` (последний) |
| Готовность (установка) | **G2** (01 R4) | `WL trip ready batOpt=0/1 bgRestricted=0/1 bucket=<int> cdm=0/1` | последнее значение |
| Качество видео | **G1** | `WL trip video winMs=N inFrames=N outFrames=N idrWaitMs=N freezeMaxMs=N mode=pt\|tc` раз в минуту | `video_inFrames`, `video_outFrames`, `video_idrWaitMs` (без мусхафа на весь экран), `video_winMs` — суммы; `video_freezeMaxMs` — max; отношение вых/вх считает `TripLog.goodVideo` |
| Режим видео | **G1** | `WL trip video-mode to=pt\|tc why=split\|split-end\|thermal\|error` | `video_switches` |
| Разгрузка (02 R8) | **G5** | `WL trip throttle cause=thermal\|call\|load level=WARM\|HOT\|CRITICAL ms=N` — в конце эпизода | `throttle_<cause>Ms`, `throttle_critical` |
| Азан (04 R2) | **G3** | `WL trip adhan ev=start\|aa-start\|blocked\|done\|cut kind=adhan\|iqama loss=none\|transient\|permanent huPaused=0/1` | `adhan_started`, `adhan_aaStart`, `adhan_done`, `adhan_cut`, `adhan_blocked`, `adhan_lossPermanent` |
| Хифз (05 س2) | **G4** | `WL trip hifz ev=page-done page=<1..604>` | `hifz_pages` (число страниц) |
| Мусхаф (06 R2) | **G1** | `WL trip mushaf ev=open mode=split\|full auto=0/1`, `ev=refuse why=<…>`, `ev=close why=button\|moving\|peek\|drop\|stale`, `ev=peek`, `ev=return src=car\|gps\|none` | `mushaf_open`, `mushaf_openAuto`, `mushaf_refuse`, `mushaf_peek`, `mushaf_close_<why>`, `mushaf_return_<src>` |
| Мусхаф, время | **G1** | `WL trip mushaf-min splitMs=N fullMs=N peekMs=N nospeedMs=N gpsAgeMaxMs=N fastInSplit=N` раз в минуту, если было что-то ненулевое | суммы, max |
| Режим моста (10 R1) | **G9** | `WL trip bridge mode=aa\|desktop` — на каждое подключение | `bridge.desktop` (последнее: 1 — свой лаунчер) |
| Итог | **G1** | `WL trip summary …` — все поля одной строкой при закрытии | для `logdigest`/поддержки |

**Конец поездки.** `auto-off` (без `session=true`) больше не закрывает поездку сразу: если в течение 60 с машина
вернулась (`acl-connected`, `car-near`, `auto-start`, `link session`), поездка продолжается (01 R1). Тишина 30 мин —
как раньше.

**«Квалифицированная поездка»** (01 §7.2ج): в поездке был `tcp ready` (6/6) или ГУ хотела CarLife
(`link session`). Поле `qualified=0/1`. Знаменатель индикатора 1 и порог «хорошего видео» (02 §9.ج: ожидание IDR
< 1% связи, `freezeMaxMs` < 3000, `outInRatio` ≥ 0.9, без CRITICAL) — вторичные, только в сводке, решения по ним нет.

**Диск.** `TripRecorder` раз в минуту (и на каждом `trip summary`) пишет состояние `TripLog` в prefs
`trip_summaries/open` (JSON чисел), а также сразу на `link session`, её конце и `auto-off`. При старте процесса
открытая поездка восстанавливается и пишется `WL trip proc-death`, только если последнее сохранение моложе 10 мин и
поездка не ждала после `auto-off`; иначе она закрывается отдельной сводкой без `proc-death` (ревью G1, п. 1).
Имена полей в `WL trip summary` и `list_json` — без точек (`conn.` снимается, остальные точки → `_`). Готовые сводки хранятся как раньше (текст, последние 10) плюс JSON чисел рядом (`list_json`).

**Где остаётся.** Сводка только на телефоне. Пользователь может сам отправить её («مشاركة») или в zip поддержки
(`LogShare`), который он отправляет вручную: строки `WL trip` и так в логе. **Из любого автоматического отчёта
(`support/AutoReport`, хвост лога) строки `WL trip` исключаются; фильтр делает владелец этого файла G6** (решение
менеджера по ревью G1, п. 3; до слияния G6 хвост автоотчёта их ещё содержит). Автоматической отправки сводки нет и не будет без
решения владельца (`acc_note`, строка 28 плана — «معلّق للمالك»; `LogShare.kt` этой записью не меняется).

## Альтернативы

- Отдельная строка `EV <домен> <событие>` (09 R1(أ)) — отвергнуто: весь путь (`WLog.tap` → `TripLog`) уже читает `WL`,
  а фаза `trip` так же отделена от старых строк и правил `logdiag`.
- Накопленные итоги в каждой строке — отвергнуто: после восстановления с диска их пришлось бы вычитать.
- Хранить только текст сводки — нельзя пересчитать на другом языке и сравнить поездки; JSON добавлен рядом,
  старый текстовый список оставлен для `recent()` и экрана поддержки.

## Последствия

- Новая строка для сводки — только с фазой `trip` и только по этой таблице; новое поле — правка этой записи.
- Правила `logdiag_rules.json` на `WL trip` не опираются; маркеры не должны начинаться с общего префикса `WL trip`.
- Пересмотреть, когда владелец решит про отправку сводки (01 R2).
- 09 R1(ج), 2026-12-12 (G10): `TripRecorder.saveOpen` ставит `setProcessStateSummary` = `hogtrip=1`/`hogtrip=0` (API 30+,
  только 0/1), `CrashLog` пишет её полем `в_рейсе=1|0|-` в строку `EXIT` журнала на телефоне. Из всего отправляемого (хвост
  запроса поддержки и автоотчёта, архив) поле вырезает `AutoReport.redact` (решение менеджера M1: новых данных наружу нет);
  поля сводки не меняются.
