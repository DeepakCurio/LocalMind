# Release process

This document describes the intended GitHub source and APK release process.
It is not evidence that a release pipeline or signing setup is already
configured.

## Before a release

- [ ] Choose and record the release version and commit.
- [ ] Review all merged changes and migration notes.
- [ ] Run unit tests and build the release variant.
- [ ] Test the APK on a physical supported device.
- [ ] Verify the merged manifest and permission behavior.
- [ ] Audit resolved runtime and build dependencies; update the SBOM and notices.
- [ ] Verify model catalog URLs, exact upstream revisions, licenses, file sizes,
      full SHA-256 digests, and attribution.
- [ ] Verify the app's privacy disclosures against actual network behavior.
- [ ] Confirm native llama.cpp pin and include its license notice in artifacts.
- [ ] Check that no credentials, signing keys, local paths, or private data are
      present in source or release artifacts.

## Build and inspect

Follow [BUILD.md](BUILD.md). Build the release APK using the repository's
documented toolchain. Do not publish a debug APK as a production release.

Inspect the APK with Android build tools. Record the package ID, version code,
version name, minimum/target SDK, ABI, signing certificate fingerprint, and
SHA-256 of the final APK.

## Signing

Release signing credentials must be controlled by the maintainer and must never
be committed to Git. Use protected local credentials or a properly secured CI
secret store. Restrict access, keep secure backups, and document key rotation
and recovery. Never publish private signing material.

A future automated release workflow must use least-privilege permissions,
pinned third-party actions, protected environments/secrets, and reviewable
build provenance. Do not claim reproducible or signed provenance unless it has
been generated and verified.

## Publish on GitHub

Each GitHub Release should include:

- source tag pointing to the reviewed commit;
- release notes with user-visible changes and known limitations;
- release APK(s), clearly identifying architecture and build type;
- APK SHA-256 checksum;
- signing certificate SHA-256 fingerprint;
- SBOM in CycloneDX or SPDX format;
- third-party notices and applicable model attribution;
- test/build status and device/API coverage;
- upgrade, migration, and rollback notes where relevant.

Do not attach model weight files. The app obtains them from upstream sources.

## After publishing

- Verify the release page and each uploaded artifact.
- Download the published APK and recompute its checksum.
- Confirm signature consistency with the intended signing certificate.
- Keep source tag, release notes, SBOM, notices, and artifact checksums together.
- Monitor security reports and release issues.

## Current limitations

No claim is made here that GitHub Actions signing, SBOM generation, artifact
attestation, reproducible builds, or a release automation workflow is already
configured. Those require separate implementation and verification.
