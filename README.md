# Jarvis

Claude bilan telefoningizni boshqarish uchun Android ilova. Asosiy rejimda u
Claude Duet uchun MCP konnektori bo'ladi: siz Claude Duet'da gaplashasiz, Claude esa
Jarvis orqali telefonda ilova ochadi, budilnik qo'yadi, qo'ng'iroq qiladi va hokazo.

Arxitektura va reja: [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Ikki rejim

1. **Claude Duet orqali (asosiy).** Siz Claude Duet ilovasida Claude bilan gaplashasiz
   (yozib yoki ovozli qo'ng'iroqda). Claude telefoningizda amallarni Jarvis orqali bajaradi.
   API kaliti kerak emas: Claude obunangiz ishlatiladi.
2. **O'z API kalitingiz bilan (ixtiyoriy).** Jarvis'ning o'z ovozli suhbati: "J" tugmasi,
   o'zi tinglaydi va o'qib beradi. platform.claude.com kaliti kerak, alohida pullik.

## Claude telefonda nima qila oladi

- Ilovani nomi bo'yicha ochish: "Telegramni och".
- Budilnik va taymer: "Ertalab yettiga budilnik qo'y".
- Fonar, ovoz balandligi, batareya darajasi.
- Brauzerda sayt yoki qidiruv ochish.
- Kontakt qidirish, qo'ng'iroq qilish, SMS yuborish. Har bir qo'ng'iroq va SMS oldidan
  telefon ekranida kimga (ism va raqam) va nima ketishi yozilgan karta chiqadi.
  Faqat siz **Ha**'ni bossangiz bajariladi. **Yo'q** yoki 45 soniya javobsiz qolsa, hech narsa qilinmaydi.
  Bu tekshiruv telefondagi kodda: Claude uni o'zi bosa olmaydi va chetlab o'ta olmaydi.
  (API rejimida esa ovoz bilan "ha" deysiz.)

## Claude Duet orqali (asosiy rejim)

Bir marta sozlanadi. Uch qism: relay server, telefondagi Jarvis va Claude Duet'dagi konnektor.

### 1. Ikki maxfiy qiymat tayyorlang

- **Parol** (`JARVIS_PASSWORD`): kamida 12 belgi. Claude Duet'ni ulaganda kiritasiz.
- **Telefon kaliti** (`JARVIS_PHONE_KEY`): kamida 24 belgili tasodifiy matn. Jarvis ilovasiga kiritasiz.

Parollar menejeridagi "parol yaratish" funksiyasi qulay. Ikkalasini xavfsiz joyda saqlang.

### 2. Relay'ni ishga tushiring

Ikki yo'ldan birini tanlang: o'z serveringiz (masalan Hetzner VPS) yoki bepul Render.

#### 2A. O'z serveringizda (Hetzner VPS)

Kerak bo'ladi:
- **Domen yoki subdomen**, masalan `jarvis.sizningdomen.uz`, uning **A yozuvi** serveringiz IP manziliga
  qaratilgan bo'lsin (domen sotib olgan joyingizning DNS sozlamalarida). Domen bo'lmasa, vaqtincha
  `1-2-3-4.sslip.io` ko'rinishidagi manzilni ishlatsa bo'ladi: IP'dagi nuqtalar o'rniga chiziqcha
  (masalan IP `95.217.10.20` bo'lsa, `95-217-10-20.sslip.io`).
- Serverda **80 va 443 portlar ochiq** bo'lsin. Hetzner Cloud Firewall ishlatsangiz, unda ham
  TCP 80 va 443 ga ruxsat qo'shing. Bu portlarni boshqa dastur (masalan nginx) band qilmagan bo'lsin.
- HTTPS sertifikatini Caddy o'zi oladi va yangilab turadi. Claude konnektori faqat https bilan ishlaydi.

SSH orqali serverga kirib, quyidagilarni ketma-ket bajaring:

```
# 1) Docker (agar o'rnatilmagan bo'lsa)
curl -fsSL https://get.docker.com | sh

# 2) Kodni oling
git clone https://github.com/muslimbe/food-order.git
cd food-order/relay

# 3) Sozlamalar fayli
cp .env.example .env
openssl rand -hex 24      # chiqqan matnni JARVIS_PHONE_KEY ga qo'ying
nano .env                 # JARVIS_DOMAIN, JARVIS_PASSWORD, JARVIS_PHONE_KEY ni yozing, saqlang

# 4) Ishga tushiring
docker compose up -d --build

# 5) Tekshiring (bir-ikki daqiqadan keyin "ok" chiqishi kerak)
curl https://SIZNING-DOMENINGIZ/health
```

`ufw` yoqilgan bo'lsa, portlarni oching: `ufw allow 80/tcp && ufw allow 443/tcp`.

Keyinchalik yangilash: `cd food-order && git pull && cd relay && docker compose up -d --build`.
Loglarni ko'rish: `docker compose logs -f`.

Relay manzilingiz: `https://SIZNING-DOMENINGIZ` (Claude Duet uchun oxiriga `/mcp` qo'shiladi).

#### 2B. Render'da (bepul)

1. [render.com](https://render.com) da hisob oching (bepul reja yetadi).
2. **New → Web Service** ni bosing va **Public Git Repository** ni tanlang:
   `https://github.com/muslimbe/food-order`
3. Sozlamalar:
   - **Branch:** `master`
   - **Root Directory:** `relay`
   - **Runtime:** Node
   - **Build Command:** `npm install`
   - **Start Command:** `node server.js`
   - **Instance Type:** Free
4. **Environment Variables** bo'limiga ikkitasini qo'shing:
   `JARVIS_PASSWORD` va `JARVIS_PHONE_KEY` (1-qadamdagi qiymatlar).
5. **Deploy** ni bosing. Tayyor bo'lgach, yuqorida manzil chiqadi, masalan
   `https://jarvis-relay-xxxx.onrender.com`. Brauzerda shu manzilga `/health` qo'shib
   ochsangiz, `ok` ko'rinishi kerak.

Bepul Render serveri bir muddat hech kim murojaat qilmasa "uxlaydi". Jarvis telefonda
ulangan bo'lsa, u doim murojaat qilib turadi, shuning uchun server uyg'oq qoladi.
Uxlab qolgan bo'lsa, birinchi so'rov bir daqiqagacha cho'zilishi mumkin.

### 3. Telefonda Jarvis'ni ulang

1. Jarvis APK'ni o'rnating (pastdagi "APK'ni olish" bo'limi).
2. Jarvis'ni oching. **Relay manzili** ga 2-qadamdagi manzilni (`https://...`),
   **Telefon kaliti** ga `JARVIS_PHONE_KEY` ni yozing.
3. **Ulash** ni bosing va "boshqa ilovalar ustida ko'rsatish"ga ruxsat bering.
   Ekran chetida kichik nuqta paydo bo'ladi: **yashil** ulangan, **qizil** ulanmagan.
   Nuqtani surib qo'yish mumkin, bossangiz Jarvis ochiladi.
4. **Batareya cheklovi** ni bosing va Jarvis'ga fonda ishlashga ruxsat bering,
   aks holda telefon uni uxlatib qo'yishi mumkin.
5. **Qo'ng'iroq va SMS ruxsatlari** ni bosing (kontaktlar, qo'ng'iroq, SMS).
   SMS oddiy tarif bo'yicha sizning SIM kartangizdan ketadi.

### 4. Claude Duet'ga konnektor qo'shing

1. Claude Duet'da **Settings → Plugins** (yoki **Connections**) → **Add custom connector**.
2. Nomi: `Jarvis`. Manzil: relay manzili va oxiriga `/mcp`, masalan
   `https://jarvis-relay-xxxx.onrender.com/mcp`.
3. **Connect** ni bosing. Jarvis kirish sahifasi ochiladi: `JARVIS_PASSWORD` ni kiriting.
4. Tayyor. Claude'ga yozing yoki ovozli qo'ng'iroqda ayting: "Telefonimda fonarni yoq",
   "Alisherga SMS yoz: kechroq boraman". Qo'ng'iroq yoki SMS bo'lsa, telefon ekranida
   **Ha / Yo'q** kartasi chiqadi.

Claude telefon ulanmaganini ko'rsa, "Jarvis ilovasini ochib, ulang" deb aytadi.

## APK'ni olish

1. GitHub'da reponing **Actions** bo'limini oching, eng oxirgi yashil "Build APK" ishini
   tanlang va pastdagi **jarvis-debug-apk** faylini yuklab oling. Zip ichidagi
   `app-debug.apk`'ni telefonga o'tkazing. (Yoki Android Studio'da shu reponi ochib,
   telefonga to'g'ridan-to'g'ri o'rnating.)
2. O'rnating. Telefon "noma'lum manbadan o'rnatish"ga ruxsat so'raydi: shu fayl uchun ruxsat bering.

Talablar: Android 8.0 yoki yangiroq, internet.

## O'z API kalitingiz bilan (ixtiyoriy rejim)

1. Jarvis'da **API rejimi** ni bosing, Anthropic API kalitini yozing va **Saqlash** ni bosing.
   Kalitni [platform.claude.com](https://platform.claude.com) dan olasiz; alohida pullik.
2. **Gapirish** tugmasini bosing, mikrofonga ruxsat bering.
3. **Suzuvchi tugma**: istalgan ilovada "J" ni bosib gapirasiz. Rangi: ko'k kutyapti,
   qizil tinglayapti, sariq o'ylayapti, yashil gapiryapti.
4. Bu rejim internetdan qidirishni ham qila oladi (yangiliklar, ob-havo, kurs).
5. O'zbekcha ovozli javob uchun telefonda o'zbek TTS ovozi va Google ilovasi (nutqni aniqlash) kerak.

## Kalitlar haqida

Bu repo ochiq. **Hech qanday kalit yoki parol kodga yoki repoga yozilmaydi.**
Relay paroli va telefon kaliti faqat serverda turadi: Render'ning Environment Variables
bo'limida yoki o'z serveringizdagi `relay/.env` faylida (u `.gitignore` orqali repoga kirmaydi).
Telefon kaliti va API kaliti faqat ilovaning o'zida kiritiladi va telefon xotirasida saqlanadi. `.gitignore`
`local.properties`, `.env`, `*.jks`/`*.keystore` kabi fayllarni repoga kiritmaydi.

## O'zingiz yig'ish

```
./gradlew assembleDebug
```

APK: `app/build/outputs/apk/debug/app-debug.apk`. Android SDK va JDK 17 kerak.
