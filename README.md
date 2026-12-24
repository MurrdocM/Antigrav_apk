# Antigravity Remote (Android) v1.1.0

Нативний Android-клієнт (WebView-обгортка на Kotlin + Jetpack Compose) для роботи з оновленим веб-інтерфейсом `https://antigravity.google.com/` (Remote Agents, Remote Control, MCP Apps, Generative UI, Swarm та Marketplace-плагіни).

## Можливості (v1.1.0)
- **Єдина панель та Deep Links:** За замовчуванням відкривається `https://antigravity.google.com/` із перемикачем між **Remote Agents** (`/remote/`) та **Remote Control** (`/r/<instance-id>`). Підтримується відкриття посилань `https://antigravity.google.com/...` напряму в додатку та передача тексту/URL через системне меню «Поділитися».
- **Авторизація OAuth, Passkeys та 2FA:** Динамічний User-Agent із актуальною версією Chromium WebView та `Sec-CH-UA` Client Hints, підтримка WebAuthn / Passkeys (`androidx.webkit:1.18.0`), багаторівневий стек спливаючих вікон (OAuth-плагіни Marketplace, Google Cloud, `/automation`) із навігацією та кнопкою «Відкрити у браузері», а також безпечні `intent://` інтенти для 2FA.
- **Робота з файлами та Scoped Storage:** Розумний вибір файлів для коду, `.md`, `SKILL.md`, `.zip` архівів і PDF (без блокування розширень у Android `DocumentsUI`), опціональне фото з камери через `FileProvider`, та надійне збереження `blob:`, `data:` (base64 і URL-encoded) і `https:` артефактів у **Downloads** через `MediaStore` із CSP-безпечним перехопленням `<a download>`.
- **Голос, інтерактивні віджети та стійкість:** Запити дозволів мікрофона/камери на вимогу (без спаму при старті), повноекранний режим для Generative UI / 3D / MCP Apps, нативні діалоги JS, `BFCache`, Service Worker, авто-відновлення після аварійного завершення WebView-процесу у фоні та опція «Не вимикати екран».
- **Збереження та очищення сесії:** Атомарне завантаження налаштувань через DataStore (без гонитви при старті), синхронізація `CookieManager` та повне очищення `Cookies` + `WebStorage` + кешу.

## Як завантажити готовий APK
1. Перейдіть у вкладку **Actions** у цьому репозиторії на GitHub.
2. Відкрийте останній успішний запуск воркфлоу **Android APK Build**.
3. Унизу сторінки в блоці **Artifacts** завантажте:
   - `Antigravity-Remote-Release` (оптимізована, стиснута версія для щоденного використання)
   - або `Antigravity-Remote-Debug` (відлагоджувальна версія).
4. Розпакуйте ZIP-архів та встановіть `.apk` на смартфон.
