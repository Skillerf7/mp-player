# Secret Player – Fix- & Feature-Status (2026-12-09)

## Erledigt in diesem Durchlauf

### 1. Audio Engine / DSP (`Dsp.kt`)
- **Resampling**: Kontinuierliche Phase über Buffergrenzen (negative Restphase erlaubt, Interpolation mit `lastIn`).
- Kein künstliches Clamp von `resamplePhase` auf 0, das Samples verlieren würde.
- Korrekte Out-Frame-Anzahl mit Limit-Trim.
- **Anti-Aliasing** (One-Pole LP) bei Downsampling (`inRate > outRate`).
- **Spectrum-Tap** in `processResampled()` wie im 1:1-Pfad.
- **onFlush/onReset**: setzt `resamplePhase`, `lastIn`, `aaState` zurück.
- **autoCompOn**-Setter setzt `dirty`, damit `autoCompDb` sofort neu berechnet wird.
- ReplayGain bleibt in Preamp-Pfad (bereits vorhanden).

### 2. Hi-Res (`HiRes.kt`)
- `applyToEngine` nutzt `resolve()`-Sample-Rate vorrangig vor Rohwert aus Store.
- Float-Sink bleibt bewusst deaktiviert (ehrliche 16-Bit-Ausgabe).
- Kommentar zu Media3-Reconfigure-Grenzen (Rate-Wechsel oft erst nach prepare/Track).

### 3. Library / DB (`LibraryDb.kt`)
- `deleteUris()` löscht jetzt konsistent: `tracks`, `analysis`, `analysis_deep`, `play_history`, `play_skips`, `lyrics`, `listen_totals`, `personal_genre`, `personal_bpm`, `personal_rec_feedback`, `analysis_attempt`, `ml_genre`.

### 4. Online Cover / Privacy (`Covers.kt`)
- Default `allowOnline = false` (kein automatischer Netz-Zugriff ohne explizite Freigabe).

### 5. Local AI Model Manager (neu)
Neue Dateien:
- `ai/llm/LocalModelStore.kt` – SAF tree URI, persistierbare Permissions, Auswahl, Auto-Load-Flag
- `ai/llm/LocalModelScanner.kt` – rekursiver Scan nach `.gguf`, Größe/Status, ohne Dateiinhalt zu laden
- `ai/llm/GgufRuntime.kt` – Backend-Interface + **StubGgufBackend** (kein Fake-Erfolg)
- `ai/llm/LocalModelsScreen.kt` – UI: Ordner wählen, scannen, auswählen, laden/entladen, RAM-Hinweis
- `NativeLlmSlot.kt` – an Runtime angebunden; `interpret()` bleibt null ohne native Lib
- Navigation: `settings/ai/local-models`
- Einstieg in `AiSettingsScreen` + ehrliche Hinweise in `ModelManager`

**Wichtig:** In diesem Build ist **keine** native llama.cpp/JNI-Bibliothek enthalten.
Ordnerwahl, Persistenz und Scan funktionieren. Laden/Inferenz schlagen bewusst mit klarer Fehlermeldung fehl, bis eine echte Runtime angebunden wird. Kein vorgespielter „Modell geladen“-Status.

### 6. Tests
- `ConversationFlowTest`: korrekter Import `kotlin.coroutines.EmptyCoroutineContext`
- `ConstraintReasoningTest`: Import `TrackInfo`
- `DialogContextTest`: Helper `Assistant.say` → `handle()`
- `AssistantTest`: Internet-Permission-Test an reales Manifest angepasst (INTERNET für optionale Cover)

### 7. Docs / Build
- README: Hinweis auf ggf. fehlende `gradle-wrapper.jar` und Erzeugung via `gradle wrapper`

---

## Offen / teilweise

| Bereich | Status | Begründung |
|--------|--------|------------|
| Echte GGUF-Inferenz | Nicht integriert | Kein natives llama.cpp im Repo; JNI/.so-Build und Geräte-RAM-Test nötig |
| BPM / Deep Analysis Feinschliff | Nicht angefasst | Großer Scope; keine Regression ohne Geräte-Audio |
| PlaylistStore blocking write | Nicht angefasst | Async-Refactor + Kollisionsstrategie Track.id |
| IntentEngine / PlayerBrain Feinschliff | Nicht angefasst | Umfangreiche Logik; gezielte Unit-Tests empfohlen |
| Audio Focus DELAYED | Nicht angefasst | CallDucking/PlayerService Review offen |
| Genre ONNX fehlendes Modell | Unverändert | Fallback/NOTICE bleibt; kein Fake-Modell |
| Vollständige CI-Build-Verifikation | Nicht ausgeführt | Kein Android SDK/NDK in dieser Umgebung |
| Biquad Soft-Transition | Minimal | Inactive-Reset bleibt; Crossfade nicht implementiert |

---

## Geänderte / neue Dateien (Auswahl)

**Geändert:** `Dsp.kt`, `HiRes.kt`, `LibraryDb.kt`, `Covers.kt`, `AiSettingsScreen.kt`, `NavGraph.kt`, `ModelManager.kt`, `NativeLlmSlot.kt`, diverse Tests, `README.md`

**Neu:** `LocalModelStore.kt`, `LocalModelScanner.kt`, `GgufRuntime.kt`, `LocalModelsScreen.kt`, `docs/FIX_STATUS_2026-12.md`

---

## Nächste Schritte (Empfehlung)

1. Native Runtime: llama.cpp Android-Build (ABI arm64-v8a) als `jniLibs` + JNI-Wrapper, dann `StubGgufBackend` ersetzen.
2. Nach Runtime: Geräte-Test Laden 0.5B Q4, Inferenz, RAM, Abbruch.
3. `PlaylistStore.commit` asynchronisieren; Track-ID-Kollisionen absichern.
4. `CallDucking` + `AUDIOFOCUS_REQUEST_DELAYED` prüfen.
5. Unit-Tests lokal mit `./gradlew test` (Wrapper-JAR erzeugen).
6. BPM Half/Double-Time-Kalibrierung mit Referenztracks.
