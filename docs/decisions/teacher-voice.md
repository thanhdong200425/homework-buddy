# Teacher voice for the 🔊 buttons

- Decided: 2026-11-20 (not final; no plan file yet)
- Moved here from Claude memory on 2026-11-27.

## Latest choice (2026-11-20, later in the day)

- A mix of two services:
  - AI texts: Google Cloud TTS `vi-VN-Chirp3-HD-Achernar` (free 1M characters a month).
    The key is `GOOGLE_TTS_KEY` in `server/.dev.vars`.
  - Fixed texts: ElevenLabs voice "Thảo" with `eleven_v4`, made once (about 1.5k credits).
- Open questions:
  - Texts with variables (nickname greeting, "Chuỗi N ngày" in `streakSpeech` /
    `celebrationSpeech`).
  - Fixed audio in the APK, or in R2.

## Interview decisions (2026-11-20)

- Scope: all 🔊 buttons (fixed texts and AI texts).
- Voice: "Thảo - Soft, Calm and Gentle" (voice_id `558B1EcdabtcSdleer40`, northern accent, free
  plan OK) with `eleven_v4` (1 credit per character). `eleven_v4_turbo` (0.5 credit per
  character) was not compared yet. Samples: `build/voice-samples/`.
- Errors, no network or no credit: fall back to the current Android vi-VN TextToSpeech.
- No credit: also send one Telegram message a month to the parent.
- Data: sending the child's nickname and homework text to ElevenLabs is OK.
- Cache: the Worker stores audio in R2. Fixed texts are kept forever. Audio of AI texts is
  deleted after 90 days (same rule as photos).
- Budget: the ElevenLabs Starter plan ($1 the first month, then $6). The plan may be cancelled
  for the Free plan (10k credits a month), because the app is not commercial.
- The same ElevenLabs plan is also used for marketing videos of another app, so credits may not
  be enough for both. Agree on credit sharing or a monthly cap before planning.
- Why: explanations and hints should sound like a real teacher.

## Notes

- Everything goes through the Worker (the app never calls third parties). Keys only in Worker
  secrets or `server/.dev.vars`. Contract changes go in `server/CONTRACT.md`.
- Check that the Free plan can use Voice Library voices through the API before relying on it.
