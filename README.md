# Jarvis

Claude asosidagi, ovoz bilan boshqariladigan Android yordamchi. Boshqa ilovalar
ochiq turganda ham suzuvchi "J" tugmasi orqali ishlaydi.

Arxitektura va reja: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Nimalar qila oladi (v0.1)

- O'zbekcha (yoki ruscha, inglizcha) gapni tinglab, Claude bilan javob beradi va ovoz chiqarib o'qiydi.
- Ilovalarni nomi bo'yicha ochadi: "Telegramni och".
- Budilnik va taymer qo'yadi: "Ertalab yettiga budilnik qo'y".
- Fonarni yoqadi/o'chiradi, ovoz balandligini o'zgartiradi, batareyani aytadi.
- Kontaktga yoki raqamga qo'ng'iroq qiladi va SMS yuboradi: "Alisherga qo'ng'iroq qil",
  "Onamga SMS yoz: kechroq boraman". Har safar Jarvis kimga (ism va raqam) va nima ketishini
  o'qib beradi va siz "ha" demaguningizcha hech narsa qilmaydi. "Yo'q" yoki boshqa gap bekor qiladi.
  Bu tekshiruv kodda, Claude uni chetlab o'ta olmaydi.
- Brauzerda sayt yoki qidiruv ochadi.
- Internetdan qidirib javob beradi (yangiliklar, ob-havo, kurs).
- Suzuvchi tugma: istalgan ilovada bosib gapirasiz. Tugma rangi: ko'k kutyapti,
  qizil tinglayapti, sariq o'ylayapti, yashil gapiryapti.
- Telefonning yordamchi tugmasi (Home'ni uzoq bosish) orqali ochilishi mumkin.

## Telefonda sinash

1. **APK'ni oling.** GitHub'da reponing **Actions** bo'limini oching, eng oxirgi
   yashil "Build APK" ishini tanlang va pastdagi **jarvis-debug-apk** faylini yuklab oling.
   Zip ichidagi `app-debug.apk`'ni telefonga o'tkazing.
   (Yoki Android Studio'da shu reponi ochib, telefonga to'g'ridan-to'g'ri o'rnating.)
2. **O'rnating.** Telefon "noma'lum manbadan o'rnatish"ga ruxsat so'raydi: shu fayl uchun ruxsat bering.
3. **API kalitini kiriting.** Jarvis'ni oching, **Sozlamalar**'ga Anthropic API kalitini
   yozing va **Saqlash**'ni bosing. Kalitni [platform.claude.com](https://platform.claude.com)
   (Claude Console) dan olasiz; API foydalanish uchun alohida pul to'lanadi.
4. **Gapiring.** **Gapirish** tugmasini bosing, mikrofonga ruxsat bering.
5. **Boshqa ilovalar ustida ishlatish.** **Suzuvchi tugma**'ni bosing va
   "boshqa ilovalar ustida ko'rsatish"ga ruxsat bering.
6. **Qo'ng'iroq va SMS.** Sozlamalarda **Qo'ng'iroq va SMS ruxsatlari** tugmasini bosing
   (kontaktlar, qo'ng'iroq, SMS). SMS oddiy tarif bo'yicha sizning SIM kartangizdan ketadi.
7. (Ixtiyoriy) Telefon sozlamalarida **Standart ilovalar → Raqamli yordamchi** bo'limida
   Jarvis'ni tanlash mumkin bo'lsa, tanlang.

Talablar: Android 8.0 yoki yangiroq, internet, telefonda Google ilovasi (nutqni aniqlash uchun).
O'zbekcha ovozli javob uchun telefonda o'zbek TTS ovozi bo'lishi kerak; bo'lmasa Jarvis ruscha
yoki standart ovozda o'qiydi.

## Kalitlar haqida

Bu repo ochiq. **API kaliti hech qachon kodga yoki repoga yozilmaydi.** U faqat ilovaning
sozlamalarida kiritiladi va telefondagi ilova xotirasida saqlanadi. `.gitignore`
`local.properties`, `.env`, `*.jks`/`*.keystore` kabi fayllarni repoga kiritmaydi.

## O'zingiz yig'ish

```
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Android SDK va JDK 17 kerak.
