# Connectify Android — native gameplay preview

The standalone Kotlin Android project in `native-root/` does not build or run the legacy React/Capacitor bundle. The old source tree remains intact. Both native modes reuse six original WebP fruit tiles from the existing repo and work offline.

- **Onet**: tap identical fruit to link them by a clear orthogonal path with at most two corners. A clear path can go outside the board. Later boards introduce large/directional tiles and gravity. This preview is untimed.
- **Match 3**: tap or swipe neighboring fruit; real cascades, strips, bombs, rainbows and combinations. An invalid swap does not spend a move.
- Hints, retry, local checkpoint/replay and independent sound/haptics controls are available in both modes. Full menus, progression/economy/theme store and legacy save import are outside the gameplay preview.

## Build and verify

Use JDK 21, Gradle 8.14.3, and Android SDK 36 with Build Tools 36.0.0. From the repository root:

```sh
bash android/gradlew -p native-root -PconnectifyProduction=true :native-engine:test :native-app:assembleRelease
```

The release assembly is unsigned until signed. In-place updates require the certificate used by the installed APK. Verify the signed file with:

```sh
python3 scripts/verify-native-preview.py Connectify-Android-Native-Preview.apk \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0"
```

The production package is `com.connectify.android`. Builds without the production flag use `com.connectify.android.preview` for internal QA only. The Kotlin port uses a new save format and does not import legacy WebView progression. Never claim an in-place installation was verified without testing a signed upgrade from the prior APK.
