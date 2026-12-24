# Matn Ovoz

Matnni ovoz chiqarib o'qiydigan Android ilova. 1-bosqich: hammasi telefonning o'zida, internetsiz ishlaydi.

## Imkoniyatlar

- Matn yozish yoki **Joylash** tugmasi bilan buferdan qo'yish.
- Boshqa ilovadan **Ulashish → Matn Ovoz** qilsangiz, matn darhol o'qiladi.
- Matnni belgilab, menyudan **Ovoz chiqarib o'qish** ni tanlash mumkin.
- O'qish, pauza (gap o'rtasidan emas, shu gapdan davom etadi), to'xtatish.
- Tezlik (0.25–3×) va ohang (0.5–2×).
- **Gapiring Edge**: o'zbekcha ovoz ilovaning ichida, internetsiz va boshqa dvijok o'rnatmasdan ishlaydi.
  Ayol va erkak ovozi, bir necha uslub (kitob o'qish, yangilik, ertak, rasmiy, iliq suhbat).
- Telefondagi boshqa ovoz dvijoklarini (Google TTS, RHVoice va h.k.) ham tanlash mumkin.
- Butun matnni bitta WAV audio faylga saqlash.
- Sozlamalar va oxirgi matn eslab qolinadi.

## O'zbek tili haqida

Standart dvijok Gapiring Edge: model ilova ichida (taxminan 96 MB), birinchi ochilishda telefonga yoziladi.
Android kutubxonasida matn normallashtirgich yo'q, shuning uchun raqamlar, sanalar, vaqt va foizlar
ilovaning o'zida so'zga aylantiriladi (`engine/UzbekText.kt`).
Gapiring bilan tezlik va ohangni pleyer o'zgartiradi; WAV faylga esa odatiy tezlikda yoziladi.
Telefonda Gapiring qanchalik tez ishlashi hali o'lchanmagan.

## APK olish

`matn-ovoz/` papkasi o'zgarganda GitHub Actions debug APK yig'adi:
**Actions → Matn Ovoz APK → oxirgi ishga tushirish → Artifacts → matn-ovoz-debug-apk**.
Zip ichidagi `app-debug.apk` ni telefonga o'rnating (noma'lum manbadan o'rnatishga ruxsat kerak bo'ladi).
Har bir yig'ishda debug kaliti yangi bo'ladi, shuning uchun yangi APK'ni o'rnatishdan oldin eskisini o'chirish kerak bo'lishi mumkin.

Android Studio'da: `matn-ovoz` papkasini oching va **Run** ni bosing, yoki `./gradlew assembleDebug`.

## Tuzilishi

- `engine/SpeechEngine.kt` — ovoz manbai uchun interfeys (ovozlar, tezlik, ohang, o'qish, faylga yozish).
- `engine/GapiringEngine.kt` — Gapiring Edge (o'zbekcha, ilova ichida).
- `engine/UzbekText.kt` — raqamlarni o'zbekcha so'zga aylantiradi.
- `engine/AndroidTtsEngine.kt` — Android TextToSpeech orqali oflayn amalga oshirish.
- `TextChunker.kt` — matnni gaplarga bo'ladi (pauza/davom etish va uzun matnlar uchun).
- `WavMerger.kt` — bo'laklarni bitta WAV faylga birlashtiradi.
- `SpeechViewModel.kt` — holat, sozlamalar, saqlash.
- `MainActivity.kt` — ekran.

## 2-bosqich: server varianti

Tabiiyroq o'zbekcha ovoz uchun `SpeechEngine` interfeysini amalga oshiradigan `ServerTtsEngine`
qo'shiladi: matnni serverga yuboradi, audio qaytarib oladi va ijro etadi. Dvijoklar ro'yxatiga
"Server" bandi qo'shiladi; ekran, gaplarga bo'lish, pauza va saqlash o'zgarmaydi.

## Litsenziyalar va mualliflik

Gapiring by Gapi (https://gapi.uz), an adaptation of Kyutai Pocket TTS (https://huggingface.co/kyutai/pocket-tts), CC BY 4.0.

Gapiring kutubxonasi kodi MIT, model va ovozlar CC BY 4.0. Batafsil: `NOTICE.md`.
