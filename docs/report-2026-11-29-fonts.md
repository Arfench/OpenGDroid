# Отчёт: запуск движка на устройстве + фикс шрифтов

Дата: 29.11.2026
Коммит: `f6bc9f0` — `fonts: fill engine font slots from the game's own Roboto before launch`
Устройство: SM-S711B, Android 14 (API 34), Mali-G76, GL ES 3.2
Режим запуска: DeX, окно freeform на дисплее 2

---

## 1. Что было сломано

Движок запускался, грузил все библиотеки и рендерил кадры, но интерфейс был пустым:
каждый текст меню рисовался пустым местом. В логе — стена ошибок:

```
I/SRCENG: Found font: platform/resource/linux_fonts/dejavusans.ttf
I/SRCENG: Failed to load custom font file 'platform/resource/linux_fonts/dejavusans.ttf'
...
vr l10n: font asset 'vr_overlay/fonts/dejavusans.ttf' is missing;
         text in that script will not render.
```

Причина: движок ищет шрифты по фиксированным относительным путям внутри игрового дерева,
а розничная установка Garry's Mod их не содержит — десктопная сборка использовала системный
стек шрифтов, поэтому эти файлы никогда не входили в поставку игры. На Android системного
фолбэка нет, и получается тихий отказ: fps нормальный, картинка пустая.

Запрашиваемые слоты — 5 имён в 3 каталогах, всего 15:

| Каталог | Назначение |
|---|---|
| `platform/resource/linux_fonts/` | плоский UI |
| `vr_overlay/fonts/` | VR-оверлей |
| `platform/resource/vr_overlay/fonts/` | VR-оверлей (альтернативный путь) |

Имена: `dejavusans.ttf`, `dejavusans-bold.ttf`, `dejavusans-oblique.ttf`,
`dejavusans-boldoblique.ttf`, `liberationmono-regular.ttf`.

---

## 2. Что сделано

Новый модуль `src/fonts.rs` — `ensure(game_dir)` заполняет все 15 слотов из того, что реально
есть на устройстве:

1. `garrysmod/resource/fonts/Roboto-*.ttf` — Roboto поставляется вместе с Garry's Mod;
2. `/system/fonts/Roboto-*.ttf`, `/system/fonts/DroidSans*.ttf` — системный фолбэк
   для урезанных установок.

Свойства:

- **Существующие файлы не перезаписываются.** Если пользователь положил настоящий DejaVu —
  он остаётся. Повторный запуск ничего не пишет (только `stat`).
- **Ошибки не фатальны.** `GameActivity` логирует отчёт и продолжает запуск: отсутствие шрифта
  стоит читаемости, а не запуска.
- **Отчёт в JSON:** `{"ready":bool,"total":int,"created":[...],"present":[...],"missing":[...],"failed":[...]}`,
  пути относительные — стабильны между установками.

Точки входа:

| Слой | Символ |
|---|---|
| Rust | `fonts::ensure()` |
| JNI | `Java_com_opengdroid_core_Core_ensureFonts` |
| C ABI | `opengdroid_ensure_fonts` |
| Java | `Core.ensureFonts(String gameDir)` |
| Вызов | `GameActivity.provisionFonts()` — до старта SDL-потока |

---

## 3. Проверка

### Тесты

```
cargo test --lib  →  64 passed; 0 failed
```

Из них 4 новых по шрифтам:

- `fills_every_slot_from_the_game_fonts` — все 15 слотов заполняются, содержимое совпадает;
- `leaves_existing_files_alone` — положенный вручную файл выживает;
- `second_run_creates_nothing` — повторный прогон идемпотентен;
- `reports_slots_with_no_source` — каждый слот учтён ровно один раз.

### На устройстве

Ключевая проверка: **все ручные копии шрифтов удалены**, затем установлен новый APK.
Шрифты создало само приложение при старте:

```
GameActivity: шрифты: {"ready":true,"total":15,"created":[
  "platform/resource/linux_fonts/dejavusans.ttf", ... ,
  "vr_overlay/fonts/liberationmono-regular.ttf", ... ,
  "platform/resource/vr_overlay/fonts/liberationmono-regular.ttf"],
  "present":[],"missing":[],"failed":[]}
```

Результат в логе движка:

| Метрика | До | После |
|---|---|---|
| `Failed to load custom font` | десятки на кадр | **0** |
| `vr l10n: font asset ... missing` | 5 | **0** |
| FPS | ~50 (с падениями) | **59.8** |
| `frame ms p50 / p95` | 20.0 / 21.0 | **17.0 / 17.0** |
| `work ms p50` | 20.0 | **7.0** |

---

## 4. Состояние сборки

- Все 36 библиотек движка загружены: `{"all_loaded":true,"entry_symbol":true,"failed":[]}`,
  включая `libengine.so`, `libphonon.so`, `libtogl.so`, `libshaderapivulkan.so`.
- Главное меню дошло: в логе карусель фонов GMod, 3261 карта, 3050+ материалов.
- Память: `pss=220MB rss=393MB`, утечек в `HL2VR-TEXMEM` нет
  (`uploadErrors=0 nameCollisions=0 doubleFrees=0 incomplete=0`).

---

## 5. Что осталось

### 5.1 `ClassNotFoundException: com.sourcevrport.platform.GModSteamPersona`

Не фатально: движок ловит исключение и продолжает работу. Но аватары и имена друзей Steam
не отображаются. Класс есть в оригинальном `GDroid-0.1.31.apk` (`classes.dex`), в нашем APK
отсутствует. Зависимости для переноса:

- `GModSteamPersona` (2457 строк smali) + `$Entry` + 3 лямбды + `GModSteamPersona-IA`;
- `GModSteamSession` (59 КБ smali) + `$Listener` + 7 лямбд;
- пакет `in.dragonbra.javasteam` — **1578 smali-файлов** (это основная масса).

Оценка: перенос требует подключить весь JavaSteam, иначе `NoClassDefFoundError` на
`PersonaStateCallback`. Делать отдельной задачей.

### 5.2 Скриншоты с внешних дисплеев

`screencap -d 2` и `-d 74` отдают файлы 0 байт (защита вывода на внешних дисплеях).
Визуальная проверка меню через adb на этом устройстве недоступна — только по логам.
Обход: запускать движок на встроенном дисплее 0.

### 5.3 Запуск через adb

`GameActivity` не exported, поэтому напрямую не стартует. Рабочая схема:
`MainActivity` → тап по «ЗАПУСТИТЬ ДВИЖОК». Приложение живёт на дисплее 2 (DeX), и
`input tap` без `-d 2` бьёт в выключенный дисплей 0 — тап молча уходит в никуда.
Правильно: `adb shell input -d 2 tap 902 469`.

---

## 6. Изменённые файлы

| Файл | Строк |
|---|---|
| `src/fonts.rs` | новый, 275 |
| `src/api.rs` | +17 |
| `src/ffi.rs` | +18 |
| `src/jni_bridge.rs` | +25 |
| `src/lib.rs` | +1 |
| `android/Core.java` | +12 |
| `android/app/GameActivity.java` | +21 |
