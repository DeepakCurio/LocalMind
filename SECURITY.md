# Security Policy

## Supported versions

Security fixes are currently developed against the latest code on the default
branch. Pre-release builds and old APKs may not receive fixes. When versioned
support is introduced, this policy will be updated.

## Reporting a vulnerability

Please do not publish exploitable details in a public issue.

Use GitHub's **Report a vulnerability** / private vulnerability reporting
feature for this repository, when available. This creates a private report that
is visible to the repository maintainers.

Before the repository is made public, the maintainer must verify that private
vulnerability reporting is enabled in the repository's Security settings. If
the private reporting option is unavailable, do not post credentials, exploit
code, personal data, or weaponized reproduction details publicly; use a
non-public GitHub contact route with the maintainer instead.

Include, where safe:

- affected commit, release, or app version;
- Android version and device class;
- concise impact and prerequisites;
- reproducible steps or a minimal proof of concept;
- logs with tokens, paths, personal data, and secrets removed;
- any known mitigation.

Do not access, modify, or delete data that is not yours. Do not perform
disruptive testing against other users or services. Give the maintainer a
reasonable opportunity to investigate and prepare a fix before public
disclosure.

## Scope

Examples of in-scope issues include:

- workspace boundary escapes or unauthorized file operations;
- bypasses of patch approval, execution confirmation, or high-risk tool gates;
- SSRF, unsafe redirects, DNS rebinding, or unsafe browser/network access;
- secret exposure, unsafe logging, or unintended data transmission;
- model download integrity failures or unsafe artifact installation;
- privilege escalation through exported Android components or Termux integration;
- malicious build/release workflow changes or compromised release artifacts.

A model producing incorrect code, a prompt-injection string without a demonstrated
security boundary failure, or a general feature request is not by itself a
security vulnerability.

## Response

The maintainer will acknowledge reports when reasonably possible, reproduce and
assess the issue, coordinate a fix, and publish an advisory when appropriate.
No fixed response-time SLA is promised.

## Security design notes

See [docs/SECURITY.md](docs/SECURITY.md) for implementation-level boundaries.
Security claims in documentation are not a guarantee that the application is
free of vulnerabilities.
