# Secret Player – Poweramp-orientierte Hi-Res Output Engine

**Datum:** 2026-12-09  
**Build-Umgebung:** Linux-Sandbox ohne Android-Gerät / ohne NDK-Device-Test  

## 1. Bestandsaufnahme (vorher)

| Komponente | Status |
|------------|--------|
| Media3 ExoPlayer + DefaultAudioSink | aktiv |
| DspProcessor (Double, EQ, Resample) | aktiv |
| `setEnableFloatOutput(false)` hardcodiert | **blockierte echte Float-Ausgabe** |
| HiRes.applyToEngine setzte Float immer false | **Einstellung ohne Wirkung** |
| OutputProfiles / Diagnostics | vorhanden, teilweise angebunden |
| Spectrum FFT bei consumers=0 | aus (gut für Screen-off) |
| Resample ohne per-Buffer-GC | behoben in vorherigem Overhaul |
| Oboe / USB Exclusive / natives DSD | **nicht vorhanden** |

## 2. Neue Architektur (`com.mp.player.audio`)

```
DeviceDetector     → Caps aus AudioDeviceInfo + AudioTrack-Probe
DriverRegistry     → welche Treiber in DIESEM APK real nutzbar sind
ProfileStore       → Kategorie- + Geräteprofile (persistent JSON)
SampleRateResolver → Follow-Track, Base-Rate-Sync, Familien-Fallback
OutputEngine       → apply(): DSP + Float-Entscheidung + Session-Ist-Zustand
HiResOutputScreen  → professionelle UI mit Anforderung vs. Ist
```

### Was die Engine **wirklich** steuert

1. **DSP `targetSampleRate`** – Resampling in `DspProcessor`  
2. **Float-Pfad** – nur wenn:
   - Profil Format Float/24/32 anfordert  
   - Gerät nicht Bluetooth (BT bleibt 16-Bit-Hinweis)  
   - `AudioTrack.getMinBufferSize(..., ENCODING_PCM_FLOAT)` Probe OK  
   - dann `Engine.proc.floatOutput/preferFloatSink` **und** `DefaultAudioSink.setEnableFloatOutput(true)`  
3. **Bit-Perfect STRICT** – `bitPerfectStrict` → EQ/Reverb/Limiter-Zweige aus  
4. **Session-Info** – requested vs actual, Notes, kein Fake-Exclusive  

### Was **nicht** vorgetäuscht wird

| Feature | Status |
|---------|--------|
| USB Exclusive (Mixer-Bypass) | **nicht implementiert** – kein UAC-Host-Treiber im APK |
| Oboe / direkter AAudio-Selector | **nicht implementiert** – kein NDK-Modul |
| OpenSL ES Backend | **nicht implementiert** |
| DSD native / DoP / Remastering | **nicht implementiert** |
| Hardware-DVC | Flag only – keine OEM-API |
| BT-Codec erzwingen (LDAC/aptX) | **unmöglich** über Public API; Anzeige „unbekannt“ |
| 24-Bit packed AudioTrack ohne Float | Probe-basiert; Fallback 16-Bit |

USB-DACs laufen über **Android USB-Audio → AudioTrack** (nicht exclusive).

## 3. Sample-Rate-Logik

- Tabellen: 44.1…705.6 und 48…768 kHz  
- Follow Track / Preferred / Auto  
- Base-Rate-Sync: Hochskalierung **innerhalb** der Familie  
- Fallback: zuerst gleiche Familie, dann cross-family  
- Leere Caps: Wunsch durchreichen (Sink kann ablehnen → Safe-Fallback)

Unit-Tests: `SampleRateResolverTest` (exact, sync-up, family, cross, preferred, auto).

## 4. PlayerService-Anbindung

- `onCreate`: `OutputEngine.apply` vor Player-Bau  
- `buildAudioSink`: `setEnableFloatOutput(OutputEngine.preferFloatSinkForPlayer)`  
- Track-Wechsel: Track-Rate aus `Tracks` → `applyHiResPreference()` → `OutputEngine.apply`  
- Sink-Init-Fehler: `OutputEngine.fallbackToSafe16` + prepare  

**Hinweis:** Float-Flag am Sink ist Builder-Zeitpunkt. Wechsel 16↔Float erfordert Renderer-/Player-Neubau für volle Wirkung; Rate/STRICT wirken sofort im DSP. Bei Init-Fehler greift Safe-16.

## 5. UI

- **Einstellungen → Hi-Res Output (Engine)** – Treiber, Rate, Follow, Sync, Format, Bit-Perfect, Buffer, DVC, Live-Session, Geräteliste  
- **Audio-Information** – OutputEngine-Session-Block  
- Legacy Output-Profile / Hi-Res-Screen bleiben erreichbar  

## 6. Screen-off-Stabilität (weiterhin)

- Keine Resample-Allokation pro Buffer  
- FFT nur bei `Spectrum.consumers > 0`  
- WAKE_MODE_LOCAL + große LoadControl-Puffer  
- Focus DELAYED korrekt  

Kein S22+-Langzeittest in dieser Umgebung durchgeführt.

## 7. Tests

| Test | Ergebnis |
|------|----------|
| SampleRateResolver unit | implementiert (JUnit) |
| Full Gradle assemble | **nicht** in dieser Sandbox (kein Android SDK) |
| Gerät Float-Probe S22+ | **nicht** durchgeführt |
| USB-DAC exclusive | n/a (kein Treiber) |

## 8. Dateien

**Neu:**  
`audio/OutputModels.kt`, `SampleRateResolver.kt`, `DeviceDetector.kt`, `DriverRegistry.kt`, `ProfileStore.kt`, `OutputEngine.kt`, `HiResOutputScreen.kt`  
`test/.../SampleRateResolverTest.kt`  
`docs/POWERAMP_HIRES_ENGINE_REPORT.md`

**Geändert:**  
`PlayerService.kt`, `HiRes.kt`, `NavGraph.kt`, `SettingsScreens.kt`, `AudioInfoScreen.kt`

## 9. Fazit

Secret Player hat jetzt eine **modulare, ehrliche Hi-Res-Output-Engine** mit:

- echten Caps/Probes  
- Follow-Track + Base-Rate-Sync  
- optionalem Float-Sink (wenn Probe OK)  
- STRICT Bit-Perfect mit DSP-Bypass  
- transparenter Session-Anzeige  

Ein **vollständiger** Poweramp-Parität-Stand (USB Exclusive, Oboe, DSD, Hardware-DVC) erfordert natives C++/NDK und Geräte-QA – das ist hier klar als nicht geliefert dokumentiert, nicht als UI-Schalter gefaked.
