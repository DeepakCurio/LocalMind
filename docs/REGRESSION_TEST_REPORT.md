# Regression test report

Commands run on this machine (JDK 17, Gradle 8.9, AGP 8.7.3, compileSdk 35).

## Unit tests

```
gradle :core:data:testDebugUnitTest :core:agent:testDebugUnitTest \
       :core:inference:testDebugUnitTest :app:testDebugUnitTest
```

**251 tests, 0 failures, 0 errors, 3 skipped.**

The three skipped are `ModelArtifactTest`, which needs the real 1.2 GB model file
(`-Dlocalmind.modelFile`). Run separately against that file, they pass.

### Added in this round

`core/data/src/test/java/dev/localmind/data/WorkspaceFilePolicyTest.kt` — 6 cases:

1. `.env` at the root and nested are secret.
2. `.env.production` is secret.
3. Key material: `id_rsa`, `id_ed25519`, `.jks`, `.keystore`, `.pem`, `.key`,
   `google-services.json`, `credentials.json`, `.npmrc`, `.netrc`.
4. Lookalikes stay readable: `KeyboardInput.kt`, `config.kt`, `docs/keys.md`,
   `monkey.py`, `KeyStoreHelper.kt`.
5. Generated directories are hidden but not secret.
6. `local.properties` hidden, `build.gradle.kts` and `README.md` not; the refusal
   names the file without echoing it.

## Build

```
gradle :app:assembleDebug
```

Debug APK builds. Merged manifest and APK contents were inspected with `aapt2`
and `unzip -l` (see `docs/ANDROID_PERMISSION_AUDIT.md` and
`docs/DEPENDENCY_AUDIT.md`).

## Device tests

**NOT RUN.** No Android device or emulator was available. Nothing in this round
was exercised through the Storage Access Framework, which is where `FileStore`
actually runs — the policy is unit-tested, the provider path is not.
