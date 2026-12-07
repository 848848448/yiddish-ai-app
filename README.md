# Yiddish AI — Android app

Yiddish AI is the Yiddish voice assistant: one chat screen with an
English, LTR interface in the style of today's AI apps (the answers
themselves are in Yiddish). Type a question, or tap the mic button and
speak — the app hears the Yiddish (Whisper), thinks (the big free model
on Workers AI) and answers in Yiddish. Conversations are saved on the
phone and reopen from the side drawer; typed questions send the recent
conversation history, so the AI remembers the chat. Built exactly on
the dispatch-app pattern (same Gradle setup, same self-update
machinery, same release flow).

- **applicationId:** `com.yiddishai.app`
- **version:** 0.3.0 (versionCode 3)
- **Backend (live):** `https://yiddish-ai.yiddish-ai.workers.dev`
  - `POST /api/chat` — JSON `{"message": "...", "history": [{"role": "user"|"assistant", "content": "..."}]}` → `{"answer": "..."}` (history optional; server keeps the last 10 turns)
  - `POST /api/hear` — raw m4a bytes → `{"heard": "...", "answer": "..."}` (voice turns are single-shot — no history field)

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
    AndroidManifest.xml           INTERNET + RECORD_AUDIO + REQUEST_INSTALL_PACKAGES; label = @string/app_name ("Yiddish AI", res/values/strings.xml — the ONE place the display name lives)
    java/com/yiddishai/app/
      MainActivity.kt             the chat screen (English, LTR): drawer + history, bubbles, composer pill, mic, stop/regenerate
      Api.kt                      /api/chat (with history) + /api/hear (HttpURLConnection, background thread, cancellable Handle)
      Store.kt                    local conversation storage (SharedPreferences JSON: chats, titles, current id)
      Recorder.kt                 MediaRecorder → AAC m4a, 16 kHz mono, 120 s cap, cacheDir
      Ui.kt                       design system v3 (framework views, ChatGPT-style flat look, light/dark from system)
      Update.kt                   self-update check/download/install (dispatch pattern)
      UpdateActivity.kt           the updates screen (English; one stage container, whole-content state swaps)
      SettingsActivity.kt         settings: version, check for updates, clear all conversations
    res/
      drawable/                   mic/send/stop/update/check/chat/menu/new-chat/copy/share/refresh/settings/arrow-up icons + the brand mark (ic_launcher_foreground: white bubble + dots + spark; ic_launcher_background: layered-vector gradient)
      mipmap-anydpi-v26/          adaptive launcher icon (brand mark on the gradient background)
      values/colors.xml           launcher background colour (legacy; the adaptive icon uses the drawable above)
      values/strings.xml          app_name = "Yiddish AI" — the display name lives here only
      xml/file_paths.xml          FileProvider paths (update APK in cache/updates)
```

No Gradle wrapper is committed — CI uses `gradle/actions/setup-gradle`,
exactly like dispatch-app.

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
