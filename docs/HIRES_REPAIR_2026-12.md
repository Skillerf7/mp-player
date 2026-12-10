# Hi-Res Output Repair (gezielter Bugfix)

## Fehlerursachen
1. **Einstellungen kamen nie an.** `Einstellungen > Hi-Res / Ausgabe` (Modus, Rate, Bit-Tiefe) schrieb nur in den Store.
   `HiRes.applyToEngine` gab nichts weiter, `OutputEngine.apply` las ausschliesslich das Geraete-Profil
   (Lautsprecher/Kabel/BT: 16 Bit, Rate Auto). Ergebnis: Anzeige "Hi-Res", Pfad = Standard.
2. **Sink-Eingang auf 16 Bit festgenagelt.** `buildAudioSink` laeuft einmal; `setEnableFloatOutput(profilwert)` war i. d. R. false.
   Media3 wandelte 24/32-Bit-Quellen dadurch VOR dem DspProcessor in 16 Bit. Jetzt immer `true` (nur Eingang; der
   AudioTrack-Ausgang bleibt allein vom DspProcessor bestimmt).
3. **Rate/Format einen Titel zu spaet.** Die Quellrate wurde erst nach `onMediaItemTransition` gesetzt. Jetzt loest der
   DspProcessor die Zielrate in `onConfigure` mit der echten Quellrate auf (`rateResolver`).
4. **Keine Geraeteerkennung.** Faehigkeiten wurden nur beim Titelwechsel gelesen. Neu: `AudioDeviceCallback`, Probe-Cache
   wird geleert, Fallback-Sperre aufgehoben, Sink wird nur bei geaendertem Plan neu aufgebaut (Queue/Position bleiben).
5. **Probe war keine Probe.** `getMinBufferSize() > 0` sagt nicht, dass ein AudioTrack oeffnet. Jetzt wird ein Track
   probeweise erzeugt (`STATE_INITIALIZED`) und sofort freigegeben; Ergebnis gecacht.
6. **Fallback wurde sofort ueberschrieben.** Nach AudioTrack-Fehler setzte der naechste Titelwechsel Float/Rate wieder
   (Fehlerschleife). Jetzt Sperre mit Ursache bis Geraete-/Einstellungswechsel.
7. **Status mischte Plan und Ist.** Neu `HiResTruth`: angefordert / geprueft / vom DSP angeboten / von Media3 als
   geoeffnet gemeldet (`AnalyticsListener.onAudioTrackInitialized`). "Aktiv" nur, wenn der gemeldete AudioTrack zum Plan passt.

## Nicht geaendert
EQ, Bass, Limiter, Headroom, ReplayGain, Visualizer, Bibliothek, Presets, DSP-Mathematik.

## Grenzen (nicht nachweisbar ueber oeffentliche APIs)
Was der Samsung-Audio-HAL / AudioFlinger hinter dem AudioTrack macht (internes Resampling auf Mixerrate, Ausgabe-Bittiefe
am Wandler), ist nicht messbar. Die Anzeige sagt das ausdruecklich. Kein USB-Exclusive, kein Oboe/AAudio-Direktpfad.
