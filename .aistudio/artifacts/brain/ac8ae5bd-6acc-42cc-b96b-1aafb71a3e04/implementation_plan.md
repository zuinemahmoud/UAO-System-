# UAO System — UX Consolidation & Interactive Waveform Upgrade

Streamline overlapping controls, unify the entire interface in French, polish spacing and responsiveness while preserving the existing layout, and turn the high-resolution waveform into a complete interactive editing cockpit with live playback/looping, one-tap trim & export, A/B comparison overlay, and saveable named markers.

---

## User Review & Critical Decisions

> [!IMPORTANT]
> All four strategic choices below were confirmed during planning and govern the entire scope of this release.

- **Confirmed Decision 1 — Full French Consistency**: Every visible label, button, dialog action, empty state, tooltip, and accessibility description will be unified in natural French across the app, while keeping internal identifiers and saved data keys backward compatible.
- **Confirmed Decision 2 — Complete Interactive Waveform Suite**: All four waveform upgrades are in scope:
  1. Play, seek, and loop the active selection directly inside the waveform.
  2. One-tap trim and export straight from the selected region (using the system folder picker).
  3. A/B before-and-after waveform comparison overlay (comparing original vs. processed output).
  4. Saveable region markers with custom labels (add, rename, jump to, delete, persist & reload).
- **Confirmed Decision 3 — Streamline UX & Cut Overlapping Controls**: Eliminate duplicated bars, redundant sliders, and competing progress/action controls so every task has one obvious, fast path.
- **Confirmed Decision 4 — Keep Current Layout, Polish Spacing & Speed**: Preserve the existing tab, rail, Simple/Expert switcher, and module structure; focus on cleaner visual rhythm, consistent breathing room, `>= 48.dp` touch targets, and lighter recompositions.

> [!NOTE]
> No new permissions, third-party libraries, or cloud dependencies are required. Everything runs locally on top of the existing audio engine, streaming waveform extractor, and system document picker.

---

## 1. Overview & Core Concept

- **What It Does**: Elevates UAO System from a feature-rich toolbox into a cohesive, calm, French-first mobile audio studio where users can visually inspect a track, audition/loop any slice, compare before vs. after processing right on the waveform, drop named markers, and export trimmed audio in one tap.
- **Target Audience / Persona**: Music producers, engineers, vocalists, and creators working on Android phones and tablets who prefer fast, unambiguous French controls and visual audio feedback without clutter.
- **Key Value**: Fewer taps, zero language friction, no redundant stacked controls, and direct end-to-end flow from inspection → selection → audition → comparison → export.

---

## 2. User Experience & Visual Design

### Key User Flows

1. **Unified French Studio Experience**: Opening any screen, dialog, or quick-action sheet presents consistent French terminology (e.g., *Annuler*, *Fermer*, *Appliquer*, *Réinitialiser*, *Enregistrer le projet*, *Ajouter un marqueur*, *Sélection*, *Déplacer*, *Tout*, *Ajuster*). Screen reader descriptions match.
2. **Play, Seek & Loop Inside Waveform**:
   - Tap anywhere on the waveform to seek the live playhead immediately using the app's single shared audio player.
   - Tap **Lire la sélection** to start playback from the region start; toggle **Boucler** to continuously repeat strictly between the green start and end rails while dragging them live.
3. **A/B Before-and-After Comparison Overlay**:
   - After applying an edit (or when an output version exists), a compact mode toggle appears on the waveform header: **A (Original)**, **B (Résultat)**, or **A/B (Superposé)**.
   - Superposed mode renders both real Peak envelopes simultaneously in distinct semantic hues so gain shifts, limiter flattening, fades, and cuts are immediately visible.
4. **One-Tap Trim & Export**:
   - Directly beneath the waveform sits a streamlined action button: **Couper & Exporter…**
   - It trims the selected region non-destructively (original file SHA-256 untouched) and opens the existing system folder picker dialog to save directly where the user chooses.
5. **Saveable Named Markers**:
   - Tapping **+ Marqueur** drops a marker at the playhead (or selection start) with a quick label prompt (e.g., *Intro*, *Refrain*, *Drop*, *Coupe*, or custom text).
   - Markers appear as labeled amber flags along the ruler and as compact scrollable chips below: tap to jump/zoom to the marker, long-press or tap the edit icon to rename or delete. Saved and restored automatically inside the project snapshot JSON (backward compatible with legacy unlabelled marker lists).
6. **Streamlined Controls & Polished Spacing**:
   - Removes the duplicated range slider directly underneath the draggable waveform handles inside the Audio Editor (replacing it with fine `-0.1 s / +0.1 s` nudge buttons or an optional collapsible *Ajustement fin* toggle for accessibility).
   - Consolidates overlapping action/status banners so only one authoritative feedback path appears at a time (e.g., top 3-mode job pop-up handles running tasks; inline cards stay clean and airy).
   - Standardizes card padding, vertical rhythm, chip spacing, and `>= 48.dp` touch targets across primary screens without changing where features live.

### Visual Identity & Theme

- **Aesthetic Direction**: Refined, calm, dark-first precision mastering console — keeping the established UAO System / MFTH Studio identity and Material 3 theme tokens (with full light/dark and custom theme compatibility).
- **Color Palette & Mood**: Uses strictly semantic `MaterialTheme.colorScheme` tokens plus established studio accents (`NominalGreen` for selected region & A/B reference harmony, `PeakAmber` for named markers, `primary` for track A peak envelope, `secondary` for track B comparison overlay & playhead, `error` for `0 dBFS` clip caps).
- **Typography & Hierarchy**: Clear contrast between compact uppercase section micro-labels (`labelSmall`), bold tabular-friendly numeric readouts (`0:42.5`, `-1.2 dB`), and generous single-line button labels that survive `115%–130%` system font scaling without awkward truncation.
- **Component Styling & Layout**: Soft rounded studio surfaces (`12–16.dp`), hairline borders (`outlineVariant`), consistent `12–16.dp` outer rhythm, horizontally scrollable chip rails where dense, and crisp `>= 48.dp` interactive targets.

### Interactive Feedback & Motion

- Smooth spring animations when toggling **A / B / A+B**, revealing the **Overview Minimap**, expanding fine adjustment controls, or jumping to a marker.
- Subtle haptic ticks when grabbing region handles, snapping to a marker, or double-tapping to zoom.
- Clear French loading, empty, and error states inside the waveform canvas and marker dialogs (never silent failures or frozen buttons).
- Reduced-motion compliance whenever Eco Mode or reduced animations are enabled.

---

## 3. Key Product Decisions & Trade-Offs

- **Decision 1 — Reuse the Single Shared Audio Player for Region Playback & Looping**
  - *Chosen Approach*: Extend the existing playback controller with optional bounded region loop start/end fractions rather than spawning a second player instance.
  - *Why*: Eliminates audio focus conflicts, keeps the top pop-up, floating mini-player, and waveform playhead perfectly synchronized, and saves memory.
  - *Alternatives Considered*: Dedicated `AudioTrack` loop player inside the editor (rejected: causes overlapping audio and duplicate lifecycle bugs).
- **Decision 2 — Non-Destructive Trim + Existing System Folder Export**
  - *Chosen Approach*: Chain the existing trim engine with the existing system folder picker flow for one-tap **Couper & Exporter…**, preserving the source file SHA-256 check.
  - *Why*: Reuses proven code paths, respects Android scoped storage with zero extra permissions, and protects user originals.
- **Decision 3 — Backward-Compatible Named Markers**
  - *Chosen Approach*: Add optional labeled markers (position fraction + label + timestamp) alongside the existing float marker list in project snapshots.
  - *Why*: Existing saved project JSON files continue loading cleanly while new saves preserve custom marker names.
- **Decision 4 — Eliminate Redundant Controls Instead of Redesigning Navigation**
  - *Chosen Approach*: Keep all tabs, rail, modes, and module placements exactly where users expect them; cut duplicate controls inside crowded cards (such as stacked waveform + slider duplicates and overlapping prompts), tighten spacing, and memoize derived UI data.
  - *Why*: Directly respects the confirmed preference for layout familiarity, speed, and reduced clutter.

---

## 4. Technical Architecture & Data Strategy *(Technical Reference)*

### Architecture & Component Diagram

```text
┌──────────────────────────────────────────────────────────────────────┐
│                         UAO System UI Shell                          │
│  (Existing Tabs / Rail / Simple-Expert Modes / 3-Mode Top Job Popup) │
└──────────────────┬───────────────────────────────────┬───────────────┘
                   │                                   │
        ┌──────────▼──────────┐             ┌──────────▼──────────┐
        │   Audio Editor &    │             │   French Copy &     │
        │   Analyze Screens   │             │  Spacing Polish     │
        │  (Unified Controls) │             │ (All Active Views)  │
        └──────────┬──────────┘             └─────────────────────┘
                   │
        ┌──────────▼──────────────────────────────────────────┐
        │         High-Resolution Waveform Cockpit            │
        │  • Peak + RMS Envelope (A)  • Overlay Envelope (B)  │
        │  • Pinch/Button Zoom (32×)  • Overview Minimap      │
        │  • Playhead & Tap-to-Seek   • Region Loop Rails     │
        │  • Named Marker Flags       • Clip & dB Telemetry   │
        └─────┬───────────────────┬───────────────────┬───────┘
              │                   │                   │
   ┌──────────▼────────┐ ┌────────▼────────┐ ┌────────▼──────────┐
   │  Shared Playback  │ │ Streaming PCM   │ │  Non-Destructive  │
   │  Controller       │ │ Peak+RMS Cache  │ │  Trim & SAF       │
   │  (Seek + A–B Loop)│ │ (Bounded LRU)   │ │  Folder Export    │
   └───────────────────┘ └─────────────────┘ └────────┬──────────┘
                                                      │
                                            ┌─────────▼──────────┐
                                            │ Named Markers &    │
                                            │ Project JSON Store │
                                            └────────────────────┘
```

### Data Model & State

- **Region Loop State**: Optional `(loopStartMs, loopEndMs)` bounds managed inside the single shared audio playback engine, with automatic wrap-around when bounded looping is enabled and immediate clearing when playback stops or switches tracks.
- **Comparison Waveform (`A` / `B` / `A+B`)**: Secondary bounded-memory Peak + RMS snapshot extracted lazily off the main thread for the latest processed output file, cleared cleanly when switching source tracks.
- **Named Marker Record**: Position fraction (`0..1`), custom French/user label, and optional creation timestamp — serialized cleanly in project JSON while still parsing legacy float-only marker arrays.
- **UI Display Mode**: Compact tri-state selector (`A`, `B`, `AB`) plus an optional collapsible *Ajustement fin* flag so the main editing surface stays clean by default.

### Interactive Component & State Mapping

- **Waveform tap** → converts X coordinate through active viewport → seeks shared audio player immediately → playhead updates across waveform, mini-player, and fullscreen player.
- **Play Selection / Loop toggle** → starts active track at region start → enables/disables bounded loop on the shared player → dynamically updates loop boundaries whenever handles move.
- **A / B / A+B switch** → switches rendered envelope layers between original track, processed output, or dual-layer overlay with instant visual contrast and zero blocking on the main thread.
- **One-tap Couper & Exporter…** → runs non-destructive trim on a background thread with source integrity check → emits progress through the 3-mode top job pop-up → opens the system folder picker to save the finished output.
- **Marker chip / flag actions** → add at playhead/start with label prompt, tap chip to seek & pan viewport to marker, rename or delete inline, persist/reload via project JSON with clear French status feedback.
- **Spacing & Speed Pass** → replaces unmemoized per-frame list allocations with `remember` / `derivedStateOf`, removes duplicate inline banners/sliders, enforces `>= 48.dp` targets, and translates remaining mixed English labels into natural French across active dialogs and studio screens.

### Verification Strategy

- Pure JVM unit tests covering: bounded A–B loop wrap-around math, A/B comparison delta helpers, backward-compatible named marker JSON serialization/deserialization, and French label safety on filter states.
- Full Android build verification plus regression run of the existing test suite (`69` suites / `360` tests) and updated APK/archive packaging once approved.
