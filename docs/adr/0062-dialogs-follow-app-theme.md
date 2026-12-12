# 0062. Диалоги следуют теме приложения; TalkBack получает роли из Kit

- Статус: принято
- Дата: 2026-12-12
- Источники: обзор HOG 2026-12-12 (08 R14, R8, R5, §9 п.3 — решение менеджера проекта по поручению владельца HOG),
  `res/values*/themes.xml`, `ui/Kit.kt` (`a11yRole`, `sectionTitle`), `ui/HomeScreen.kt`

## Контекст

`Theme.Headswap.Dialog` был всегда тёмным. Тексты в своих view диалогов берут цвета темы приложения (`clr(on)`),
поэтому в светлой теме выходил тёмный текст на тёмном фоне (диалог лицензии: 1.07–1.31:1). Строки Kit (ToggleRow,
RadioRow, pill) собраны из LinearLayout и для TalkBack не имели ни роли, ни состояния; заголовков не было.

## Решение

- Диалог: `values/` — `DeviceDefault.Light.Dialog.Alert` с акцентом `@color/acc` (6.4:1 на белом), `values-night/` —
  прежний тёмный с `acc_dlg`. Ночной вариант выбирают `AppTheme.wrap` (light/medium/dark) и система (system).
  Аудит: свои цвета в диалогах — `clr()` (следует теме) или `dialogTextColor()`; жёсткие светлые цвета только в
  карточке `UpgradeNotice` (сама выбирает по `isNight`) и в `MushafActivity` (свой тёмный диалог, тема не меняется).
- `a11yRole(className, checked)` на строке: Switch/RadioButton с состоянием, внутренний виджет скрыт от TalkBack.
  pill — Button, `sectionTitle` — заголовок, плитки главной — Button без `contentDescription` (читаются заголовок и подпись).

## Альтернативы

- Чинить каждый диалог через `dialogTextColor` (08 R8) — 30+ мест в чужих файлах, корень остаётся.
- Заменить строки на настоящие Switch/RadioButton — больше правок разметки, тот же результат для TalkBack.

## Последствия

- Новые диалоги не должны брать цвета, рассчитанные на тёмный фон: только `clr()` или `dialogTextColor()`.
- `accessibilityPaneTitle` при push/back и заголовок `scaffold` — после слияния G2 (MainActivity, SettingsScreen).
- Не проверено TalkBack на телефоне; контраст `acc_dlg` на #303030 — 4.49:1 (было так и раньше).
