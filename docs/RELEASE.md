# Making a release

Releases are built and signed at home; GitHub never has the key.

1. In `local.properties`: `RELEASE_SIGNING` is the path of the file with the keystore's place and passwords (see `app/build.gradle.kts`), and `MAPS_API_KEY_RELEASE` is a Google key for **Maps SDK for Android only**, limited to `cx.exc.daash` and the SHA-1 of that keystore.
2. Raise `versionCode` in `app/build.gradle.kts`, commit and push.
3. `./gradlew :app:testDebugUnitTest :app:assembleRelease -PappVersion=1.0.0 -PversionSuffix=`
4. Check it: `apksigner verify --print-certs` must show the same certificate as the last release. Install it on a phone without DAASH and open every screen: it is compressed, unlike a debug build.
5. `gh release create v1.0.0 DAASH-v1.0.0.apk --title "DAASH v1.0.0" --notes-file notes.md`

The app offers the newest release by its tag, `v` and numbers. **Keep a copy of the keystore and its passwords somewhere safe:** without them no update can be made.
