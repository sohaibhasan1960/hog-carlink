# 0093. Отчёт о неудачной связи с машиной (connectIssues)

Дата: 2026-12-16. Статус: принято владельцем («نعم، نفّذه»), правило Firestore ещё не выложено.

## Зачем

Владелец хочет видеть, почему люди не могут связать HOG со своей машиной, чтобы убрать преграды и связаться с ними.
Существующий автоотчёт (AutoReport.linkFailed) срабатывает только когда сессия CarLife уже была, раз на ГУ и версию, и
шлёт текст во «входящие» поддержки. Он не видит отказов до сессии (Bluetooth, Wi-Fi машины, соединение) и не даёт
счёта по полям.

## Решение

1. **Где видно, до чего дошло.** Чистый автомат `link/diag/ConnectLog` читает те же строки WL, что и TripLog
   (TripRecorder отдаёт ему каждую строку). Попытка начинается с тех же строк, что и рейс TripLog: `trigger car-near|auto-start`
   или `link session` (USB) и кончается вместе с рейсом TripLog. Этапы по порядку:
   `bt` (машина рядом) → `wifi` (`net car-available`, `p2p joined`, `trip stage net`) → `connect` (`tcp accept`,
   `link session`) → `handshake` (`tcp ready`, `hs HU_PROTOCOL_VERSION`, `hs HU_INFO`) → `video` (`hs first-video`).
   Этап отказа - первый недостигнутый. `trigger no-account` - отказ на этапе `activation` (приложение не активировано).
2. **Ошибка - только код.** Последнее событие-ошибка WL как `фаза.событие` (`tcp.timeout`, `p2p.no-ip`,
   `net.iface-fail`, `trigger.car-wifi-down`, `link.rx-silence` и т.п.) и класс конца сессии (`network|cable|other`).
   Свободный текст (причина конца сессии, исключения, `transportLabel` с IP и серийником USB) не уходит никогда.
3. **Что не отказ.** Стоп пользователя (`session-end` с причиной «стоп») без неудачных попыток до него - а Стоп
   после нескольких неудачных попыток или ошибки всё же отказ (человек сдался); рейс только с `car-near` без автостарта и
   без попытки сети короче 2 минут (машина просто рядом, например у дома); рейс с видео.
4. **Сколько.** Один отчёт `fail` на рейс, со счётчиком попыток (сессии без видео плюс `rearm after=early-fail`).
   Один отчёт `recovered` на первый рейс с видео после отправленного `fail`, с тем же `attemptId`. Не больше 3 в сутки.
   **Ранний `fail` (2026-12-17).** ГУ дошла до телефона, а телефон её отверг (`tcp reject why=subnet`): `fail` уходит
   сразу, не дожидаясь конца рейса, один раз за попытку и только если попытка на этот момент уже отказ. Конец такого
   рейса второй `fail` не шлёт; `recovered` - как обычно. Повод: первая настоящая поездка с hog.71 - 6 отказов
   «subnet», рейс не закрылся, отчёта не было.
   Если пользователь ответил «нет» на вопрос автоотчёта (AutoReport.consent == NO), не шлём ничего, и очередь,
   накопленную до ответа, выбрасываем. Id документа - `attemptId-kind`: повтор не плодит дубликаты.
   Известные пределы: попытка не переживает смерть процесса (ConnectLog только в памяти); у неактивированного
   телефона отправка создаёт анонимный аккаунт Firebase (почты в отчёте нет); правило не мешает подписанному
   пользователю создать много документов или вписать чужую почту - читает их только владелец.
5. **Доставка.** Отчёт кладётся в настройки (одна очередь, до 5 штук) и уходит фоновой задачей, когда есть
   проверенный интернет (Wi-Fi машины его не даёт), как UsageSeen. 400/403 - выбросить и посчитать, не повторять;
   seen/profiles это не трогает.
6. **Поля** (`connectIssues/{auto-id}`, только создание): `uid`, `email` (пусто, если нет), `attemptId`, `kind`
   (`fail|recovered`), `stage`, `error`, `endClass`, `attempts`, `durationS`, `transport` (`usb|wifi|`), `phoneMaker`,
   `phoneModel`, `android`, `sdk`, `app`, `gms`, `activated`, `mode` (`desktop|aa`), `huMaker`, `huModel`, `carlife`,
   `huSize`, `at` (время сервера).
   Данные ГУ берутся из строк WL этой попытки (`hs HU_INFO`, `hs VIDEO_ENCODER_INIT`), не из глобального
   CarLifeState: иначе отказ машины Б покажет машину А. До HU_INFO эти поля пустые.
7. **Никогда не уходит:** место, SSID, BSSID, пароль Wi-Fi, номер машины, улицы, содержимое экрана, список
   приложений, IP, серийник USB, канал ГУ.
8. **Текст.** В `acc_note` и в разделе «الخصوصية» - фраза: при неудачной связи приложение шлёт технический отчёт о
   телефоне и экране машины, без места и сети. Без упоминания сборок продавцов.

## Правило Firestore (черновик; выкладывает владелец до выпуска)

Пишется и проверяется отдельно (firestore-rules-author и независимый аудит); окончательный текст - в разделе ниже
после проверки. Создание - только своим uid, `hasOnly` по полям п.6, размеры ограничены, `at == request.time`;
чтение и удаление - только владелец; изменение - никому.

Текст блока (вставить внутрь `match /databases/{database}/documents`, рядом с profiles; функции signedIn, isOwner,
str уже есть в живых правилах):

```
    // ADR 0093: connect-issue reports (create-only, owner reads)
    match /connectIssues/{id} {
      allow create: if signedIn()
        && request.resource.data.keys().hasOnly(['uid', 'email', 'attemptId', 'kind', 'stage', 'error', 'endClass',
             'attempts', 'durationS', 'transport', 'phoneMaker', 'phoneModel', 'android', 'sdk', 'app', 'gms',
             'activated', 'mode', 'huMaker', 'huModel', 'carlife', 'huSize', 'at'])
        && request.resource.data.keys().hasAll(['uid', 'email', 'attemptId', 'kind', 'stage', 'error', 'endClass',
             'attempts', 'durationS', 'transport', 'phoneMaker', 'phoneModel', 'android', 'sdk', 'app', 'gms',
             'activated', 'mode', 'huMaker', 'huModel', 'carlife', 'huSize', 'at'])
        && request.resource.data.uid == request.auth.uid
        && str(request.resource.data.email, 120)
        && (request.resource.data.email == '' || request.resource.data.email.matches('^[^@ ]+@[^@ ]+[.][^@ ]+$'))
        && str(request.resource.data.attemptId, 40) && request.resource.data.attemptId.matches('^[A-Za-z0-9-]{8,40}$')
        && request.resource.data.kind in ['fail', 'recovered']
        && request.resource.data.stage in ['bt', 'wifi', 'connect', 'handshake', 'activation', 'video']
        && str(request.resource.data.error, 60) && request.resource.data.error.matches('^[a-z0-9.-]*$')
        && request.resource.data.endClass in ['', 'network', 'cable', 'other']
        && request.resource.data.attempts is int && request.resource.data.attempts >= 1 && request.resource.data.attempts <= 1000
        && request.resource.data.durationS is int && request.resource.data.durationS >= 0 && request.resource.data.durationS <= 86400
        && request.resource.data.transport in ['', 'usb', 'wifi']
        && str(request.resource.data.phoneMaker, 40) && str(request.resource.data.phoneModel, 60)
        && str(request.resource.data.android, 12)
        && request.resource.data.sdk is int && request.resource.data.sdk >= 1 && request.resource.data.sdk <= 100
        && str(request.resource.data.app, 40)
        && request.resource.data.gms is bool && request.resource.data.activated is bool
        && request.resource.data.mode in ['desktop', 'aa']
        && str(request.resource.data.huMaker, 60) && str(request.resource.data.huModel, 60)
        && str(request.resource.data.carlife, 30)
        && str(request.resource.data.huSize, 20) && request.resource.data.huSize.matches('^([0-9]{2,5}x[0-9]{2,5})?$')
        && request.resource.data.at == request.time;
      allow read, delete: if isOwner();
    }
```

## Порядок

Сначала правило, потом выпуск: без правила отчёт получит 403 и будет выброшен (не вред, но и не польза).

## Последствия

- Владелец видит в консоли Firebase `connectIssues`: этап, код, телефон, ГУ, почту - и может написать человеку.
- Ещё одна запись в Firestore на неудачный рейс (не больше 3 в сутки на телефон).
