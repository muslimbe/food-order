# Jarvis: arxitektura va reja

## Maqsad

Telefonni ovoz bilan boshqaradigan, Claude asosidagi shaxsiy yordamchi.
To'liq Android operatsion tizimi (custom ROM) juda katta ish va telefonni
"root"lashni talab qiladi, shuning uchun birinchi versiya oddiy Android ilova
sifatida qurildi. U boshqa ilovalar ochiq turganda ham suzuvchi tugma orqali ishlaydi.

## Qanday ishlaydi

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
| `Settings.kt` | API kaliti, model, til: faqat telefonda saqlanadi. |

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
  API kaliti ilovaning o'zida kiritiladi va faqat telefondagi ilova xotirasida turadi.
- Qo'ng'iroq va SMS: Claude faqat amalni tayyorlaydi. Ilova ism, raqam va matnni o'zi o'qib beradi,
  keyingi gapingizni kodda tekshiradi va faqat aniq "ha" bo'lsa bajaradi. Tasdiq 2 daqiqadan keyin eskiradi.

## Keyingi qadamlar

1. "Hey Jarvis" uyg'otish so'zi (masalan Porcupine yoki Vosk bilan, doimiy tinglash).
2. Rasmiy "Digital assistant app" sifatida ro'yxatdan o'tish (VoiceInteractionService).
3. Ekrandagi narsalarni o'qish va bosish uchun Accessibility Service (eng kuchli, lekin ehtiyotkorlik talab qiladi).
4. Telegram xabarlari, kalendar (har biri tasdiqlash bilan).
5. Imzolangan release APK va avtomatik yangilanish.
