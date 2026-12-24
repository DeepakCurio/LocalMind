# Privacy

This policy describes the current design documented in the repository. It must
be checked against the built release, all transitive SDKs, and actual network
behavior before each public APK release. It is not a substitute for a platform
store privacy disclosure where one is required.

## Core design

The application is designed around on-device coding assistance. The language
model runs locally through llama.cpp. The repository does not declare a cloud
LLM provider or account-based sync service.

That does not mean the app is always offline or that no data can ever leave the
device. The app includes user-invoked network features and downloads model
artifacts from upstream hosts.

## Data handled on the device

Depending on features used, the app may store:

- conversations and local agent memory;
- selected workspace references and indexed project information;
- model files and model metadata;
- settings and preferences;
- tool/audit records, proposals, approvals, jobs, and browser-session state;
- temporary downloads and recoverable deleted-file data.

The repository documents a Settings flow for deleting local app data. Downloaded
models are retained when other local data is cleared, because they can be large
and can be downloaded again.

Android backup is disabled in the current manifest, and backup/data-extraction
rules are configured to exclude app data. Verify these rules in the merged
release APK.

## Network features and information sent

Network access is not a blanket permission for the agent. The app's documented
network tools require the network grant, and browser automation requires a
separate grant.

When a user chooses to use a network feature:

- Model downloads contact the configured upstream model/artifact host. The host
  receives ordinary connection metadata such as IP address and request headers.
- Web search/open/document tools send the requested query or URL to the selected
  network destination. The destination receives the request and normal
  connection metadata.
- Browser automation visits pages and performs user-authorized interactions.
  Websites can receive the information normally sent by a browser, including
  page requests and any text the user explicitly enters.
- Termux execution is an optional local integration. Commands run under Termux's
  own permissions. The app passes an argument array to the backend rather than
  constructing a shell command string.

The app's local model inference is not intended to send prompts to a hosted AI
provider. However, if the user explicitly invokes web tools or browser actions,
the selected query, URL, page request, or entered content may be sent to the
relevant external website/service.

## Analytics and advertising

The current declared app dependencies inspected for this documentation change
do not include an identified analytics, advertising, or crash-reporting SDK.
No analytics or advertising feature is documented as part of the product.

This is a source-level finding, not proof about every transitive dependency or
every future build. Recheck the resolved dependency graph and network behavior
before release. Do not add analytics, advertising, or crash-reporting services
without updating this policy and the relevant user disclosures.

## Data sharing and sale

The project does not document a developer-operated cloud account, server-side
conversation store, or data-sale business model. Do not interpret this as a
claim that third-party websites used by the user do not receive request data.
Their own privacy policies govern their services.

## Permissions

The current manifest requests network access, foreground service and
notification-related permissions, wake lock, network-state access, optional
battery-optimization exemption, and the optional Termux run-command permission.
It also declares `MANAGE_EXTERNAL_STORAGE` for broader user-selected workspace
access. This permission is sensitive and must be clearly explained and reviewed
against the distribution channel's rules. The detailed matrix is in
[docs/ANDROID_PERMISSION_AUDIT.md](docs/ANDROID_PERMISSION_AUDIT.md).

The app does not declare camera, microphone, contacts, location, or SMS
permissions in the inspected manifest. Recheck the merged manifest for each
release because libraries can add permissions.

## Children's privacy

The project does not intentionally target children or knowingly collect
personal information from children through a developer-operated service.
Because the app has no documented developer-operated account service, there is
no account registration flow described here. Distribution and age-rating
requirements still depend on the platform and jurisdiction.

## Changes

This policy must be updated when data handling, SDKs, permissions, model
providers, network behavior, backup behavior, or distribution channels change.

## Verification required before public release

- [ ] Inspect the release APK's merged manifest.
- [ ] Resolve and audit all runtime and build dependencies, including transitive SDKs.
- [ ] Review every network destination and request payload.
- [ ] Verify no hidden analytics, advertising, or crash-reporting integration.
- [ ] Test local data deletion and backup/transfer exclusions.
- [ ] Ensure in-app disclosures match this policy.
