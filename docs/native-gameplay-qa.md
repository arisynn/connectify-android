# Native Android gameplay: QA gate

**Scope.** The two modes are independent. The prior TypeScript engine is a reference, not a runtime dependency. The focus here is playability, not proof of parity with the entire old campaign, account, store, or progression.

## Reproducible logic checks

Run the Gradle engine test task from the native build, including `id.connectify.core.NativeSmokeTest`. These checks use only the engine's public action API; they do not exercise the Android touch dispatcher.

- **Opening stress:** 1,000 seeds per mode (levels 1–80) must start in play and expose a hint without a forced reshuffle. Repeat hints after an existing selection on the first level to catch stale selection states.
- **Onet:** 6 levels × 4 seeds. Consume every hinted pair by tapping both anchors. Require matching colors, legal path bounds, open sides, no crossing occupied cells or sibling footprints, and at most two right-angle turns, score growth, stable final frame, and an empty winning board. Verify terminal input does not change the result.
- **Match 3:** 8 levels × 4 seeds. Alternate two-tap moves and adjacent swaps through victory or loss; each legal turn consumes exactly one move regardless of cascade depth. A terminal loss can be valid; a board with moves left and no continuation is not.
- **Legacy fixtures:** first 10 Match 3 boards retain dimensions, move budgets, primary goals and targets from `src/config/match3.config.ts`. Frozen cells reject direct swaps; a free reshuffle must retain their IDs and coordinates.
- **Negative controls:** on four opening boards, independently predict an adjacent non-match by examining local axes after a hypothetical swap. Check the engine rejects it without charging a move or changing the board.

These are deterministic samples, not a mathematical guarantee of solvability or a benchmark of UI latency.

## Device checks still required

On a clean install and an upgrade fixture, start offline. Try Onet paths through the outer border, Match 3 near-edge swipes, rapid taps, and simultaneous touches during a cascade. End a level, retry, and confirm the result is awarded once. Background mid-animation, return, then force-stop and relaunch after a settled move. Verify progress, audio mute, haptic toggle, and that reduced-motion mode doesn't change play. Check narrow and tall screens. Record APK hash, Android version, device, and frame times during dense cascades before reporting performance.
