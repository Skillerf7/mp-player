# Secret Player – Audio Engine Overhaul & Background Stability

**Datum:** 2026-12-09  
**Zielgerät (Nutzer):** Samsung Galaxy S22+, Android 16  
**Hinweis:** In dieser Entwicklungsumgebung **kein** reales S22+-Gerät – keine Behauptung bestandener 30-Minuten-Screen-off-Tests.

## Bestandsaufnahme

Bereits vorhanden und beibehalten/erweitert:

- `MediaSessionService` + Media3 ExoPlayer als einzige Playback-Quelle
- `WAKE_MODE_LOCAL` + erhöhte LoadControl-Puffer (30–120 s)
- `CallDucking` mit korrektem `AUDIOFOCUS_REQUEST_DELAYED` (kein vorzeitiges Play)
- `Spectrum.consumers` – FFT nur bei aktiven Visualizer-Consumern
- `OutputProfiles` / `AudioDiagnostics` (Grundgerüst)
- Aurora-Pulse Theme + 10 Visualizer-Typen

## Behobene / verschärfte Probleme

### 1. Screen-off Stottern (Hauptursachen-Mitigation)

| Maßnahme | Detail |
|----------|--------|
| **Keine GC-Allokation im Resample-Pfad** | `processResampled` nutzt wiederverwendete `resampleRaw`-Puffer statt `Array` pro Buffer |
| **FFT nur bei UI** | `tap()` kehrt sofort zurück wenn `Spectrum.consumers == 0` |
| **Viz acquire/release** | `VizCanvas` hält Consumer nur solange composiert und `active` |
| **WakeMode** | `C.WAKE_MODE_LOCAL` (PARTIAL_WAKE_LOCK während isPlaying) |
| **Puffer** | min 30s / max 120s / playback 2.5s / rebuffer 5s |
| **Focus** | Play erst bei GRANTED; DELAYED setzt nur `playWhenReady` |

**Nicht behauptet:** OEM-Doze, BT-Stack und Kernel-Scheduler auf S22+ sind hier nicht messbar. Nutzer soll 30‑Min‑Screen-off + BT testen und Diagnose exportieren.

### 2. Audio Focus

- `AUDIOFOCUS_REQUEST_DELAYED` → `holdingFocus = false`, Log, kein `play()`
- `AUDIOFOCUS_GAIN` → Focus halten + `play()` wenn `playWhenReady`
- `togglePlayPause` respektiert Focus-Ergebnis

### 3. Hi-Res / Output-Profile (Poweramp-Prinzip, ehrlich)

- Profile: Speaker / Wired / Bluetooth / USB / Other
- Pro Profil: Sample-Rate-Ziel, Follow-Track, Base-Rate-Sync, Bit-Perfect-Modus, Buffer-Bias, DVC-Flag (Flag only)
- `HiRes.applyToEngine` bindet aktives Profil + Caps + Track-Rate
- `pickSupportedRate` klemmt an gemeldete Caps, optional 44.1/48-Familie
- Rate-Liste erweitert (bis 768 kHz **als Auswahl**, nur wenn Caps erlauben)
- **Float-Sink bleibt aus** – stabiler 16-Bit AudioTrack-Pfad; interne DSP-Pipeline Double
- **Kein USB Exclusive**, **kein Fake-24-Bit-DAC**, **kein erfundenes BT-Codec-Label**

### 4. Bit-Perfect STRICT

- `Engine.proc.bitPerfectStrict` → EQ/Reverb/Limiter-Zweige aus (`c.on && !bitPerfectStrict`)
- UI zeigt Status unter Audio-Information

### 5. Track-Rate / Follow-Track

- Bei `onMediaItemTransition`: Sample-Rate aus selected `Tracks` → `trackSampleRateHz`
- `applyHiResPreference()` pro Track (leichtgewichtig)

### 6. Transparenz

- **Audio-Information**-Screen: Caps, Profil, DSP, Diagnose
- **Output-Profile**-Screen: bearbeitbare Kategorie-Profile
- `AudioDiagnostics.summary()` / `clear()` / `exportText()`

## Architektur (Ausgabe)

```
Decoder (Media3)
  → DspProcessor (Double, optional EQ/…, optional Resample auf targetSampleRate)
    → DefaultAudioSink (PCM 16-Bit, enableFloatOutput=false)
      → Android AudioTrack / OEM-Pfad (BT-Codec / Speaker / USB je System)
```

Media3 bietet **keinen** Poweramp-OpenSL/AAudio-Hi-Res-Treiber und keinen echten USB-Exclusive-Bypass. Das wird in UI und Docs klar gesagt.

## UI (Aurora Pulse)

- Theme, Visualizer Gallery/Fullscreen, Player-Backdrop: fortgeführt
- Neu: Settings-Einträge Audio-Information, Output-Profile
- Library/EQ/Analysis/Assistant: Theme-Farben; tiefes Pixel-Redesign dieser Screens bleibt iterativ

## Geänderte / neue Dateien (Auswahl)

**Kern:** `Dsp.kt`, `HiRes.kt`, `PlayerService.kt`, `CallDucking.kt` (bereits korrekt), `AudioDiagnostics.kt`, `OutputProfiles.kt`  
**Neu UI:** `AudioInfoScreen.kt`, `OutputProfilesScreen.kt`  
**Nav/Settings:** `NavGraph.kt`, `SettingsScreens.kt`  
**Docs:** dieser Bericht

## Manuelle Tests (S22+) – Checkliste

1. Screen off 30+ min Speaker  
2. Screen off 30+ min Bluetooth  
3. BT disconnect/reconnect  
4. FLAC 44.1 / 48 / 96 – Audio-Info prüfen  
5. Bit-Perfect STRICT: EQ hörbar aus  
6. Visualizer an → Spectrum consumers >0; Screen off → 0 und FFT aus  
7. Diagnose-Zeile nach Stotter-Verdacht prüfen  

## Offene Hardware-Grenzen

- Echter USB Exclusive / DSD / Hardware-DVC: nicht mit Media3 allein
- BT-Codec-Anzeige: Android liefert nicht überall zuverlässig Codec/Rate
- 24/32-Bit Sink: auf vielen Samsung-Geräten instabil → bewusst 16-Bit-Ausgabe
