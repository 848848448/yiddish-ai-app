# Yiddish AI — Android app

Yiddish AI is the Yiddish voice assistant: one chat screen with an
English, LTR interface in the style of today's AI apps (the answers
themselves are in Yiddish). Type a question, tap the mic button and
speak, or attach a photo or a document and ask about it — the app
hears the Yiddish (Whisper), sees the photo (the vision model),
reads documents (text directly; a PDF's first pages through the
vision model), thinks (the big free model on Workers AI) and
answers in Yiddish. Answers stream in word by word and can be read
aloud by the phone's own voice (Hebrew TTS — there is no Yiddish
voice). Conversations are saved on the phone and reopen from the
side drawer; every turn — typed, spoken, photo or document — sends
the recent conversation history, so the AI remembers the chat.
Reminders live in the drawer too: pick a text and a time, and an
AlarmManager alarm posts a notification on this phone — or just
ask in the chat ("remind me tomorrow at 8") and the reminder is
set from your words. The AI also keeps a memory: facts about the
owner live on the server and join every chat — say "remember
that…" in a chat to add one, and the drawer's Memory screen lists,
adds and forgets them. The drawer manages the chats too (search,
rename, pin, share, delete), and the gallery can send up to three
photos in one turn, answered together. The drawer also opens our
own Yiddish dictionary: words live on the server, each one asked
of the brain once and then served from the collection forever —
and the welcome screen shows one of them as the Word of the Day. Built exactly
on the dispatch-app pattern (same Gradle setup, same self-update
machinery, same release flow).

- **applicationId:** `com.yiddishai.app`
- **version:** 0.10.0 (versionCode 10)
- **Backend (live):** `https://yiddish-ai.yiddish-ai.workers.dev`
  - `POST /api/chat` — JSON `{"message": "...", "history": [{"role": "user"|"assistant", "content": "..."}], "stream": true}` → plain `{"answer": "..."}`, or with `"stream": true` a `text/event-stream` of `data:` chunks (`choices[0].delta.content`, ends with `data: [DONE]`); the server also injects live weather (Monroe NY) and live news headlines when the question is about them (history optional; server keeps the last 10 turns)
  - `POST /api/listen` — raw m4a bytes → `{"heard": "...", "raw": "..."}` (the server's learning fixer corrects the raw Whisper output into "heard"; "raw" is what the hearer actually wrote — the app keeps it on the message so a wrong fix can be corrected; the app then answers via `/api/chat`, so voice turns carry history)
  - `POST /api/fix` — JSON `{"heard": "<the raw words>", "meant": "<the correct Yiddish>"}` → `{"ok": true}` (teaches the fixer one correction pair; long-press a voice message → "Fix what I said")
  - `POST /api/see` — JSON `{"image": "<base64 jpeg>", "question": "...", "history": [...]}` → `{"seen": "...", "answer": "..."}` (the app downscales photos to max 1024px / JPEG 80 before sending; the server rejects very large images; for a PDF the app renders the first 3 pages the same way, keeps each page's "seen" text, and sends the combined text to /api/doc)
  - `POST /api/doc` — JSON `{"text": "...", "question": "...", "history": [...]}` → `{"answer": "..."}` (document questions; the server caps text at 20,000 chars — longer fails with 413; text files are decoded as UTF-8 with a windows-1255 fallback)
  - `POST /api/remind` — JSON `{"message": "..."}` → `{"reminder": {"text": "...", "at": "YYYY-MM-DDTHH:MM"} | null}` ("at" is America/New_York local time; the app calls it when a fresh chat message asks for a reminder, and creates the phone reminder itself)
  - `GET /api/memory` → `{"facts": [{"id": ..., "fact": "..."}]}` (newest first); `POST /api/memory` — JSON `{"fact": "..."}` → `{"ok": true, "id": ...}`; `POST /api/memory/delete` — JSON `{"id": ...}` → `{"ok": true}` (the cross-chat memory: facts the server keeps about the owner and brings into every conversation; the drawer's Memory screen lists/adds/deletes them)
  - `POST /api/remember` — JSON `{"message": "..."}` → `{"fact": "..." | null}` (extracts one clean fact from a "remember that…" chat message; the app then saves it via `POST /api/memory` and toasts "I'll remember that")
  - `GET /api/stats` → `{"fixes": N, "memory": M}`; `GET /api/fixes` → `{"fixes": [{"id": ..., "heard": "...", "meant": "...", "hits": N}]}` (most-used first); `POST /api/fixes/delete` — JSON `{"id": ...}` → `{"ok": true}` (the Admin screen's server view: plain database reads, no AI, so they answer even when the daily brain budget is used up)
  - `GET /api/word?w=<word>` → `{"entry": {"word": "...", "meaning": "...", "english": "...", "example": "...", "similar": [...]}, "saved": true|false}` (our own Yiddish dictionary, kept on the server: a word is asked of the brain once, then served from the collection forever — a first lookup of a new word can still hit the daily budget, a known word never does); `GET /api/words` → `{"words": [{"word": "...", "english": "..."}]}` (newest first — everything the collection holds); `GET /api/wordoftheday` → `{"entry": {...}}` (one word per day for the welcome screen's card; fails quietly until the day's word is generated)
  - When the free daily neuron budget runs out, requests fail with an error body naming the daily allocation (`4006` / "daily free allocation") — Api spots it and the chat shows a plain "free daily limit is used up" line instead of the generic failure
  - `POST /api/hear` — raw m4a bytes → `{"heard": "...", "answer": "..."}` (still live for the demo page; the app no longer uses it)

## Layout

```
settings.gradle.kts / build.gradle.kts / gradle.properties
RELEASE_NOTES.md                  newest ## section feeds version.json notes (English only)
.github/workflows/
  build.yml                       debug APK on every push
  release.yml                     signed release + GitHub Release + version.json
app/
  build.gradle.kts                namespace/applicationId com.yiddishai.app, signing from env
  keystore.p12                    LOCAL ONLY (gitignored) — CI fetches its own copy, see below
  src/main/
    AndroidManifest.xml           INTERNET + RECORD_AUDIO + REQUEST_INSTALL_PACKAGES + POST_NOTIFICATIONS + SCHEDULE_EXACT_ALARM; label = @string/app_name ("Yiddish AI", res/values/strings.xml — the ONE place the display name lives)
    java/com/yiddishai/app/
      MainActivity.kt             the chat screen (English, LTR): drawer + history (search, rename, pin, share, delete), bubbles, composer pill (attach/mic/send/stop), streaming answers, speak buttons, photo (up to 3 from the gallery) + document turns, stop/regenerate/continue, "Fix what I said" corrections, message editing, reminders-from-chat, memory-from-chat
      RichText.kt                 hand-rolled assistant-answer renderer: paragraphs, bold, inline code, lists, and fenced code panels with per-block Copy buttons (including live during streaming); also extracts the speakable non-code text
      Api.kt                      /api/chat (plain + SSE streaming with plain-retry fallback) + /api/listen (heard + raw) + /api/fix + /api/see + /api/doc + /api/remind + memory (/api/memory list/add/delete, /api/remember) + admin (/api/stats, /api/fixes list/delete) + dictionary (/api/word lookup, /api/words list, /api/wordoftheday) (HttpURLConnection, background thread, cancellable Handle); also detects the daily-allocation failure body
      Theme.kt                    the appearance resolver: the owner's theme (system/light/dark) and answer text size preferences from Store, turned into Ui's palette + text scale
      Store.kt                    local conversation storage (SharedPreferences JSON: chats incl. photo paths — single or multi — document paths + names, the hearer's raw words, titles incl. owner-renamed custom titles, pins, current id) + the speak-auto setting
      Recorder.kt                 MediaRecorder → AAC m4a, 16 kHz mono, 120 s cap, cacheDir
      Speaker.kt                  on-device TTS (Hebrew voice) for speaking answers; queued while the engine warms up, plain failure callback when no voice exists
      Photos.kt                   photo import: downscale to 1024px, EXIF rotation, JPEG 80 into files/photos/, thumbnails
      Docs.kt                     document import: copy into files/docs/ (text capped at 2 MB), UTF-8/windows-1255 decode, PDF page rendering (first 3 pages, 1024px JPEGs) + page count
      Reminders.kt                reminder storage + AlarmManager scheduling (exact when allowed, else inexact) + the notification channel
      ReminderReceiver.kt         posts the reminder notification when an alarm fires
      RemindersActivity.kt        the Reminders screen (list, add form with date/time pickers, delete, notifications permission)
      MemoryActivity.kt           the Memory screen (the server-kept facts about the owner: list newest-first, add verbatim, delete)
      DictionaryActivity.kt       the Dictionary screen (our own server-kept Yiddish dictionary: look a word up — meaning, English, example, similar-word chips — and browse everything collected so far; opens pre-filled from the Word of the Day card)
      Ui.kt                       design system v3 (framework views, ChatGPT-style flat look, grouped cards + settings rows; light/dark + answer text scale resolved from the owner's theme/size preferences via Theme.kt)
      Update.kt                   self-update check/download/install (dispatch pattern)
      UpdateActivity.kt           the updates screen (English; one stage container, whole-content state swaps)
      SettingsActivity.kt         the full Settings screen (grouped cards: Appearance — theme + answer text size; Voice — speak-answers-automatically + speech speed; Data — export / clear all conversations; Admin door; About — version + check for updates)
      AdminActivity.kt            the Admin screen (server status + counts from /api/stats, the learning fixer's correction pairs from /api/fixes with delete — plain database reads, no AI, so it works even when the daily brain budget is used up)
    res/
      drawable/                   mic/send/stop/update/check/chat/menu/new-chat/copy/share/refresh/settings/arrow-up/attach/speaker/alarm/bell/delete/doc/pin/memory/book/theme/text-size/admin icons + the brand mark (ic_launcher_foreground: white bubble + dots + spark; ic_launcher_background: layered-vector gradient)
      mipmap-anydpi-v26/          adaptive launcher icon (brand mark on the gradient background)
      values/colors.xml           launcher background colour (legacy; the adaptive icon uses the drawable above)
      values/strings.xml          app_name = "Yiddish AI" — the display name lives here only
      xml/file_paths.xml          FileProvider paths (update APK in cache/updates, camera captures in files/photos)
```

No Gradle wrapper is committed — CI uses `gradle/actions/setup-gradle`,
exactly like dispatch-app.

## Known limits

- **Reminders do not survive a reboot.** They are held by
  AlarmManager and there is no BOOT receiver yet, so a reminder set
  for after a phone restart will not fire (it still shows in the
  list, as "Passed"). Re-setting it after the restart works.
- **Spoken answers use the phone's Hebrew voice** — there is no
  Yiddish TTS voice; the Yiddish text is read with Hebrew-style
  pronunciation. If the phone has no usable voice at all, the Speak
  button shows "Voice is not available on this phone".
- **The vision reading behind photo answers is imperfect** — the
  brain's answer is the product, and it can misread a photo.

## How the release flows

1. Bump `versionCode`/`versionName` in `app/build.gradle.kts`, add the new
   section at the top of `RELEASE_NOTES.md` (English, only what this
   update does).
2. Run the **release** workflow (Actions tab → Run workflow, or push a
   `v*` tag). It:
   - fetches the signing keystore from the `KEYSTORE_URL` repo secret
     (see below) into `app/keystore.p12`,
   - builds the signed release APK with `KEYSTORE_PASSWORD` /
     `KEY_PASSWORD` repo secrets,
   - stages `YIDDISH-AI.apk` + a generated `version.json`
     (`versionCode`, `versionName`, `apk`, `apkUrl`, `notes` — notes =
     the newest RELEASE_NOTES.md section),
   - publishes both to the GitHub release `v<versionName>` (re-runnable;
     assets are uploaded with `--clobber`).
3. The app checks
   `https://github.com/848848448/yiddish-ai-app/releases/latest/download/version.json`
   on every start; when a newer versionCode exists it opens the updates
   screen, downloads `YIDDISH-AI.apk` and hands it to the system
   installer. Same keystore every time, so updates install over the old
   app.

## Signing

One PKCS12 keystore, alias **`yiddishai`**, 10-year self-signed cert,
generated locally (openssl — no keytool on this machine):

- `app/keystore.p12` — the local copy in this tree (gitignored, never
  committed).
- `~/workspace/yiddish-ai/keystore.b64.txt` — base64 of the same file,
  kept as a backup.
- The password lives ONLY in `~/workspace/yiddish-ai/secrets.local`
  (chmod 600) as `KEYSTORE_PASSWORD` / `KEY_PASSWORD`.

**What the workflow expects:** the `release.yml` above restores the key
by downloading it from the **`KEYSTORE_URL`** secret — the same
mechanism dispatch-app actually uses (its keystore is served from an
unguessable token URL on the yidstatus-relay-cache worker's `/k/<token>`
route; the base64-secret variant in dispatch's older scaffold is NOT
what the live dispatch workflow uses). So before the first release:

1. Host this keystore at a fresh unguessable token URL (e.g. add it to
   the relay worker's `/k/` route like dispatch's, or any private
   file URL that serves the raw .p12 bytes).
2. In the new repo's Settings → Secrets → Actions, create:
   - `KEYSTORE_URL` — that URL,
   - `KEYSTORE_PASSWORD` and `KEY_PASSWORD` — the value from
     `~/workspace/yiddish-ai/secrets.local`.

## What remains before the first release

- [ ] Create the GitHub repo **`848848448/yiddish-ai-app`** and push
      this tree (the `android/` folder's contents are the repo root).
- [ ] Host the keystore + set the three repo secrets listed above.
- [ ] First CI run is the first real compile — there is no Android SDK
      on this machine, so the code was statically reviewed only.
- [ ] Then install the release APK on a phone and test the mic flow
      against the live worker (first real Whisper round-trip).
