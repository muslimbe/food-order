# Jarvis: arxitektura va reja

## Maqsad

Telefonni ovoz bilan boshqaradigan, Claude asosidagi shaxsiy yordamchi.
To'liq Android operatsion tizimi (custom ROM) juda katta ish va telefonni
"root"lashni talab qiladi, shuning uchun birinchi versiya oddiy Android ilova
sifatida qurildi. U boshqa ilovalar ochiq turganda ham suzuvchi tugma orqali ishlaydi.

## Asosiy rejim: Claude Duet + MCP

```
 Siz ──gap/yozuv──> Claude Duet ──MCP (HTTPS, OAuth)──> relay/server.js (Render)
                                                           │  navbat
                              Jarvis BridgeService <──long-poll──┘
                                     │  natija ──> /phone/result ──> Claude
                                     ▼
                     AndroidDeviceActions / PhoneActions
                     (qo'ng'iroq va SMS: ekranda Ha / Yo'q kartasi)
```

- `relay/server.js`: MCP Streamable HTTP serveri (JSON javoblar). Claude'ning custom
  connector'i uchun OAuth 2.1: dinamik ro'yxatdan o'tish, PKCE (S256), parol bilan kirish sahifasi,
  imzolangan tokenlar (kirish 1 soat, yangilash 90 kun). Kirish urinishlari cheklangan
  (15 daqiqada 5 xato). Tashqi kutubxonasiz, Node 18+.
- `relay/tools.js`: Claude ko'radigan 13 ta tool (12 ta telefon amali va `phone_status`).
- `BridgeService.kt`: telefonda foreground service. Relay'dan ish kutadi (long-poll),
  bajaradi va natijani qaytaradi. Ekranda kichik nuqta (yashil/qizil) turadi: Android 15
  fon ilovaga boshqa ilovani ochishga faqat uning oynasi ko'rinib turganda ruxsat beradi.
- `ConfirmOverlay.kt`: qo'ng'iroq va SMS uchun Ha / Yo'q kartasi. Savol matnini kod
  o'zi tuzadi (ism, raqam, SMS matni). Javob 45 soniyada bo'lmasa, bekor bo'ladi.

## Ixtiyoriy rejim: o'z API kaliti bilan

```
 Mikrofon ──> SpeechRecognizer ──> matn ──> JarvisBrain ──> Claude API
                                                │   ▲
                                 tool chaqiruvi │   │ natija
                                                ▼   │
                                        AndroidDeviceActions
                                   (ilova ochish, budilnik, fonar ...)
                                                │
 Karnay  <── TextToSpeech  <── javob matni <────┘
```

| Fayl | Vazifasi |
|---|---|
| `brain/JarvisBrain.kt` | Suhbatni saqlaydi, Claude'ga yuboradi, tool chaqiruvlarini bajaradi. Android'ga bog'liq emas. |
| `AndroidDeviceActions.kt` | Claude so'ragan telefon amallarini bajaradi. |
| `VoiceController.kt` | Tinglash, o'ylash, gapirish sikli. Butun ilova uchun bitta. |
| `PhoneActions.kt` | Kontakt qidirish, qo'ng'iroq va SMS'ni tayyorlash. Bajarish faqat tasdiqdan keyin. |
| `Confirm.kt` | Foydalanuvchi javobi aniq "ha" yoki "yo'q" ekanini kodda aniqlaydi. |
| `OverlayService.kt` | Har qanday ilova ustida turadigan suzuvchi "J" tugmasi (foreground service). |
| `MainActivity.kt` | Asosiy ekran: suhbat, sozlamalar, ruxsatlar. Telefon yordamchisi sifatida ham ochiladi. |
| `BridgeService.kt` | Claude Duet rejimi: relay bilan aloqa, tool'larni bajarish. |
| `ConfirmOverlay.kt` | Qo'ng'iroq va SMS uchun ekrandagi Ha / Yo'q kartasi. |
| `Settings.kt` | Relay manzili, telefon kaliti, API kaliti, model, til: faqat telefonda saqlanadi. |

## Texnologiyalar

- Kotlin, Android 8.0+ (minSdk 26), qo'shimcha UI kutubxonalarisiz.
- Claude API: Anthropic'ning rasmiy Java/Kotlin SDK'si (`com.anthropic:anthropic-java`).
  Model: `claude-opus-5-5`, `effort: low` (tezroq javob uchun). Sozlamalarda boshqa
  model nomini yozish mumkin. Claude rad etsa, API zaxira modelga o'tadi (server-side fallback).
- Nutqni aniqlash: Android `SpeechRecognizer` (odatda Google). O'zbekcha `uz-UZ`.
- Ovozli javob: Android `TextToSpeech`. O'zbek ovozi bo'lmasa, ruscha yoki standart ovoz.
- APK GitHub Actions'da yig'iladi (`.github/workflows/android.yml`).

## Xavfsizlik

- Repo ochiq (public), shuning uchun hech qanday kalit repoga yozilmaydi.
  Relay paroli va telefon kaliti serverning environment variables'ida, telefon kaliti va
  API kaliti esa faqat telefondagi ilova xotirasida turadi.
- Relay'ga Claude faqat siz parol bilan kirib ruxsat bergandan keyin ulanadi.
  Telefon relay'ga alohida uzun kalit bilan ulanadi.
- Claude Duet rejimida qo'ng'iroq va SMS faqat siz telefon ekranida **Ha** ni bosganingizdan
  keyin bajariladi. Buni Claude ham, relay ham chetlab o'ta olmaydi.
- Qo'ng'iroq va SMS: Claude faqat amalni tayyorlaydi. Ilova ism, raqam va matnni o'zi o'qib beradi,
  keyingi gapingizni kodda tekshiradi va faqat aniq "ha" bo'lsa bajaradi. Tasdiq 2 daqiqadan keyin eskiradi.

## Keyingi qadamlar

1. "Hey Jarvis" uyg'otish so'zi (masalan Porcupine yoki Vosk bilan, doimiy tinglash).
2. Rasmiy "Digital assistant app" sifatida ro'yxatdan o'tish (VoiceInteractionService).
3. Ekrandagi narsalarni o'qish va bosish uchun Accessibility Service (eng kuchli, lekin ehtiyotkorlik talab qiladi).
4. Telegram xabarlari, kalendar (har biri tasdiqlash bilan).
5. Imzolangan release APK va avtomatik yangilanish.
