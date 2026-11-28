# Clash Tracker (Android)

An overlay app that estimates the opponent's elixir and predicts their card
cycle while Clash Royale runs in the foreground.

## Before you build: things this can't do

- **Elixir count is an estimate.** During ordinary live battles the game
  hides the opponent's elixir. This app starts at 5, adds regen
  over time, and subtracts detected card costs — it will drift if a play is
  missed or misread. The on-screen "Confidence" value reflects that.
- **Cycle prediction improves as the match goes on.** Until ~5 unique
  opponent cards have been observed, there isn't enough data to guess
  what's "due" to come back around.
- **This is against Clash Royale's Terms of Service.** Supercell prohibits
  third-party tools that read/assist live gameplay. Using this carries real
  account-ban risk, especially in ranked play. This project is provided for
  personal experimentation, not distribution.
- **iOS is not possible.** Apple doesn't allow apps to capture another
  app's screen or draw persistent overlays over other foreground apps.

## Offline card catalog

The bundled catalog contains 123 battle cards and four Tower Troops as of
7 November 2026. It includes card IDs and Chinese names where the upstream
dataset has them. Tower Troops are excluded from the sample picker, and
variable-cost cards such as Mirror and Spirit Empress are recorded without a
fixed elixir deduction. The JSON records both catalog sources.

The bundled Build-A-Bot battlefield model detects enemy units locally. When
a red deployment clock appears, the app watches its location across frames
and only deducts elixir after a card has been confirmed there. Enemy field
readings are shown separately from confirmed plays. Units shared by multiple
cards, effects the model misses, and spells without recognizable units may
go uncounted. The model source and MIT license are in the vision asset notice.
Custom deployment samples can provide additional recognition for your arena.

## Add optional deployment samples on Android

1. In a friendly match or its replay, take a full portrait screenshot right
   after the opponent deploys a card. Use the same screen layout you plan to
   capture. Prefer a clear enemy deployment with a visible red marker.
2. In Clash Tracker, tap **Add deployment sample** and pick that screenshot.
3. Choose the card name. Drag a tight rectangle around the deployed unit and
   its marker, then tap **Save sample**. The app keeps up to four samples per
   card and replaces the oldest one when you add a fifth.
4. Repeat for the cards you want to track. Start the overlay again after
   importing samples.

Samples are stored on the device. You can add or replace them without
rebuilding. The bundled model works without imported samples. A card picture from
the deck screen is a different image from a unit on the battlefield. Sample
quality, cosmetics, replay layout and match effects can all affect recognition.
Try several distinct examples before relying on the estimate, and expect
unsupported or visually ambiguous plays to be missed.

## Building with no computer at all (GitHub Actions)

This repo includes `.github/workflows/build-apk.yml`, which makes GitHub's
own cloud servers compile the APK for you — you trigger it and download the
result entirely from your phone's browser. The one thing that still needs
doing once is getting this code onto GitHub in the first place.

1. **Create a GitHub account and a new empty repo** (github.com works fine
   on mobile browsers — Settings icon → "+" → New repository).
2. **Get this code into that repo.** The most reliable phone-only way:
   - **Android:** install [Termux](https://f-droid.org/packages/com.termux/)
     from F-Droid, then inside it:
     ```
     pkg install git -y
     git clone https://github.com/<you>/<repo>.git
     cd <repo>
     # copy/extract this project's files into this folder, then:
     git add .
     git commit -m "initial commit"
     git push
     ```
     (Termux can unzip the project archive too: `pkg install unzip` then
     `unzip ClashTracker.zip`.)
   - **iOS:** a git client like Working Copy can create commits and push
     from your phone, though you'll need to recreate the folder structure
     inside its app since iOS can't run arbitrary shell scripts.
   - If neither is workable, a one-time favor on any computer (library,
     friend's laptop, work PC) to push the initial commit is the fastest
     path — after that, every future change and build happens from your
     phone via the steps below.
3. **Push triggers the build automatically** (or tap "Run workflow" on the
   **Actions** tab of your repo in a mobile browser if you didn't just
   push).
4. Wait ~2–4 minutes, then open the finished run under the **Actions** tab
   and scroll to **Artifacts** — tap `app-debug` to download it as a zip.
5. Extract the zip with your phone's file manager (Android's Files app, or
   iOS Files app) to get `app-debug.apk`.
6. Tap the APK to install (Android will prompt you to allow installs from
   that app once) — this only works on **Android**; iOS can't install
   `.apk` files at all, since that's not its app format.

## Build steps (with a computer)

1. Install **Android Studio** (this is the more common way to compile an
   APK if you do have access to a computer at some point).
2. Open this folder (`ClashTracker/`) as an existing project:
   **File → Open**, select the `ClashTracker` directory.
3. Let Gradle sync (it will download OpenCV, AndroidX, etc. from Google's
   and Maven Central's repos — this needs your own internet access).
4. Connect your Android phone via USB with Developer Options + USB
   debugging enabled, or use an emulator for initial testing (screen
   capture/overlay behavior won't be meaningful on an emulator since
   there's no real game to capture).
5. **Run ▶** to install and launch on your device, or
   **Build → Build App Bundle(s) / APK(s) → Build APK(s)** to get an
   installable `.apk` file under `app/build/outputs/apk/`.
6. On first launch: tap **"Grant permissions and start overlay"**, allow
   the "draw over other apps" permission, then approve the screen-capture
   prompt. Switch to Clash Royale — the overlay should appear top-left.

## Project structure

```
app/src/main/java/com/example/clashtracker/
  MainActivity.kt      – permission requests, launches the service
  OverlayService.kt    – foreground service: capture loop + overlay window
  CardDetector.kt       – OpenCV template matching against deployment samples
  TemplateLibrary.kt    – local deployment sample storage
  PlayConfirmation.kt   – confirmation and duplicate suppression across frames
  ElixirTracker.kt      – regen timing + cost subtraction
  CycleTracker.kt       – last-4-played tracking and "likely next" guess
  CardDatabase.kt       – loads elixir_costs.json
app/src/main/assets/
  elixir_costs.json     – card name → elixir cost lookup
```

## Reasonable next tweaks

- Add a "double-elixir / overtime detected" trigger based on match-timer
  OCR instead of a fixed 2:00 assumption, in case you want to also handle
  overtime.
- Add manual correction buttons (+1/-1 elixir) in the overlay for when you
  visually catch a missed detection.
