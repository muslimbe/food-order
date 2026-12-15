# Jarvis relay

Claude Duet va telefoningizdagi Jarvis ilovasi orasidagi kichik server.
Telefon internetdan to'g'ridan-to'g'ri ochiq emas, shuning uchun:

```
Claude Duet ──HTTPS + parol bilan kirish (OAuth)──> relay /mcp
                                                      │ navbat
Jarvis ilovasi ──"ish bormi?" (long-poll)──────────> relay /phone/poll
Jarvis ilovasi ──natija─────────────────────────────> relay /phone/result
```

- Node.js 18+ kerak, boshqa kutubxona yo'q (`npm install` hech narsa yuklamaydi).
- Kalitlar kodda emas, faqat server sozlamalarida (environment variables):

| O'zgaruvchi | Nima |
|---|---|
| `JARVIS_PASSWORD` | Claude Duet'da konnektorni ulaganda kiritadigan parolingiz. Kamida 12 belgi. |
| `JARVIS_PHONE_KEY` | Telefondagi Jarvis ilovasi relay'ga ulanadigan kalit. Kamida 24 belgi, tasodifiy. |
| `PUBLIC_URL` | Serverning ochiq manzili. Render'da kerak emas (o'zi aniqlaydi). |

Ikkalasi ham uzun va tasodifiy bo'lsin (masalan parollar menejeridagi "parol yaratish" bilan).
Ularni hech kimga va hech qayerga, shu jumladan GitHub'ga yozmang.

O'z serveringizda: `cp .env.example .env`, qiymatlarni yozing va `docker compose up -d --build`.
Caddy HTTPS sertifikatini o'zi oladi (domen serverga qaratilgan, 80 va 443 portlar ochiq bo'lishi kerak).

Sinov: `node test.js` (serverni vaqtinchalik ishga tushirib, kirish va telefon yo'lini tekshiradi).

Ishga tushirish va Claude Duet'ga ulash bo'yicha qadamlar: asosiy [README](../README.md#claude-duet-orqali-asosiy-rejim).
