# Contributing

Thanks for considering a contribution to Local-Coding-AI. Contributions should
improve the implementation without weakening the boundaries that protect a
user's workspace and device.

## Before opening a pull request

1. Search existing issues and pull requests.
2. For a substantial change, open an issue first to agree on scope.
3. Keep changes focused. Avoid unrelated formatting or generated-file churn.
4. Explain the problem, the approach, alternatives considered, and trade-offs.
5. Do not include secrets, private project files, model weights, keystores,
   credentials, personal data, or large generated artifacts.

## Development environment

See [docs/BUILD.md](docs/BUILD.md) for the toolchain and build steps. The
project uses Kotlin, Android Gradle Plugin, Gradle, Android SDK/NDK, CMake, and
a pinned llama.cpp source checkout.

Do not run untrusted scripts or binaries from a contribution merely because
they appear in a pull request. Review build scripts, Gradle plugins, dependency
changes, native code, and workflow changes before executing them.

## Tests and evidence

Run the narrowest relevant tests first, then the broader checks when practical:

```bash
./gradlew test
./gradlew :app:assembleDebug
```

For native inference changes, also follow the pinned llama.cpp build steps in
[docs/BUILD.md](docs/BUILD.md). For model catalog changes, follow
[docs/MODEL_SELECTION.md](docs/MODEL_SELECTION.md) and
[docs/MODEL_LICENSES.md](docs/MODEL_LICENSES.md).

In the pull request, state:

- what changed and why;
- tests actually run and their results;
- tests not run and why;
- device/API coverage, if tested;
- security, privacy, permission, performance, and memory implications;
- dependency and license changes;
- migration or rollback considerations.

Never claim a test passed if it was skipped, not run, or only inferred.

## Design constraints

Changes must preserve, or explicitly justify changing, these project boundaries:

- file operations remain inside the user-selected workspace;
- writes are previewed and require the documented approval mechanism;
- destructive or high-risk actions remain explicitly confirmed;
- network access and browser automation remain separately gated;
- untrusted file and web content is treated as data, not authority;
- model output is not treated as proof that a build or test succeeded;
- downloads are validated before installation;
- resource limits and cancellation remain explicit.

A security boundary change requires tests and a clear threat-model explanation.

## Dependencies and licenses

Every new dependency must have a concrete need, a maintained upstream, a pinned
version, a license that can be redistributed under, and a review of its
transitive and build-time effects. Do not add a package based only on an AI
recommendation or an unverified package name.

Update [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and the release SBOM
when dependency composition changes. Model weights require the separate process
in [docs/MODEL_LICENSES.md](docs/MODEL_LICENSES.md).

## Developer Certificate of Origin

Contributions are accepted under the Developer Certificate of Origin (DCO)
1.1. By signing off each commit, you certify that you have the right to submit
the contribution under the project's license.

Add a sign-off to every commit:

```bash
git commit -s -m "Describe the change"
```

The resulting commit message must include a line like:

```
Signed-off-by: Your Name <your.email@example.com>
```

Use your real name and an email address you control that is associated with
your Git commits. Do not copy another person's sign-off. If you cannot make
the DCO certification, do not submit the contribution.

The full DCO 1.1 text is in [DCO](DCO).

## Pull request checklist

- [ ] The change is focused and explained.
- [ ] Tests were run and results are reported honestly.
- [ ] No secrets, private data, or generated binaries were added.
- [ ] Security and privacy boundaries were considered.
- [ ] Dependency and license changes are documented.
- [ ] Every commit has a valid DCO sign-off.
- [ ] Documentation and user-visible behavior agree.
