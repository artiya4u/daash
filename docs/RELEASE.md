# Making a release

GitHub builds, signs and publishes it (`.github/workflows/release.yml`).

Once, at home: put `RELEASE_SIGNING` (the path of the file with the keystore's passwords, see `app/build.gradle.kts`) and `MAPS_API_KEY` in `local.properties`, then run `scripts/release_secrets.sh`. The maps key must be for **Maps SDK for Android only**, limited to `cx.exc.daash` and the SHA-1 of that keystore: anyone can read it in the app.

For each release:

1. Raise `versionCode` in `app/build.gradle.kts`, and write what is new in `docs/releases/v1.0.1.md`. Commit and push.
2. `git tag v1.0.1 && git push origin v1.0.1`

The tests run first. It stops if the signature isn't the one of the releases before. The app offers the newest release by its tag. **Keep a copy of the keystore and its passwords somewhere safe:** GitHub doesn't give them back, and without them no update can be made.
