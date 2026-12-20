# Matn Ovoz

Matnni ovoz chiqarib o'qiydigan Android ilova. 1-bosqich: hammasi telefonning o'zida, internetsiz ishlaydi.

## Imkoniyatlar

- Matn yozish yoki **Joylash** tugmasi bilan buferdan qo'yish.
- Boshqa ilovadan **Ulashish → Matn Ovoz** qilsangiz, matn darhol o'qiladi.
- Matnni belgilab, menyudan **Ovoz chiqarib o'qish** ni tanlash mumkin.
- O'qish, pauza (gap o'rtasidan emas, shu gapdan davom etadi), to'xtatish.
- Tezlik (0.25–3×) va ohang (0.5–2×).
- Telefondagi ovoz dvijogi va ovoz/tilni tanlash. O'zbekcha ovoz bo'lsa, o'zi tanlanadi.
- Butun matnni bitta WAV audio faylga saqlash.
- Sozlamalar va oxirgi matn eslab qolinadi.

## O'zbek tili haqida

Ovoz sifati telefonda o'rnatilgan dvijokka bog'liq. Google TTS o'zbek tilini qo'llamaydi.
O'zbekcha o'qitish uchun o'zbek ovozi bor dvijok o'rnatib, ilovada uni tanlang.
Telefondagi o'zbekcha ovoz server variantiga qaraganda sun'iyroq eshitiladi.

## APK olish

`matn-ovoz/` papkasi o'zgarganda GitHub Actions debug APK yig'adi:
**Actions → Matn Ovoz APK → oxirgi ishga tushirish → Artifacts → matn-ovoz-debug-apk**.
Zip ichidagi `app-debug.apk` ni telefonga o'rnating (noma'lum manbadan o'rnatishga ruxsat kerak bo'ladi).
Har bir yig'ishda debug kaliti yangi bo'ladi, shuning uchun yangi APK'ni o'rnatishdan oldin eskisini o'chirish kerak bo'lishi mumkin.

Android Studio'da: `matn-ovoz` papkasini oching va **Run** ni bosing, yoki `./gradlew assembleDebug`.

## Tuzilishi

- `engine/SpeechEngine.kt` — ovoz manbai uchun interfeys (ovozlar, tezlik, ohang, o'qish, faylga yozish).
- `engine/AndroidTtsEngine.kt` — Android TextToSpeech orqali oflayn amalga oshirish.
- `TextChunker.kt` — matnni gaplarga bo'ladi (pauza/davom etish va uzun matnlar uchun).
- `WavMerger.kt` — bo'laklarni bitta WAV faylga birlashtiradi.
- `SpeechViewModel.kt` — holat, sozlamalar, saqlash.
- `MainActivity.kt` — ekran.

## 2-bosqich: server varianti

Tabiiyroq o'zbekcha ovoz uchun `SpeechEngine` interfeysini amalga oshiradigan `ServerTtsEngine`
qo'shiladi: matnni serverga yuboradi, audio qaytarib oladi va ijro etadi. Dvijoklar ro'yxatiga
"Server" bandi qo'shiladi; ekran, gaplarga bo'lish, pauza va saqlash o'zgarmaydi.
