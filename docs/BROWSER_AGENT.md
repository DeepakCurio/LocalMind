# Browser: research and automation

Two features, deliberately separate. Merging them is how an agent ends up
clicking "buy" because a page told it to.

## Research (read-only)

`web_search` · `web_open` · `web_find_in_page` · `web_fetch_document` ·
`docs_search`

- Requires the **network** toggle. Off by default.
- Every response carries the source URL, title and retrieval time, so the model
  can cite and the user can check.
- `web_open` extracts the article with a density heuristic: strip scripts, nav,
  footers and forms, keep the densest prose subtree. A 2,400-word page becomes a
  few thousand characters, not a megabyte of HTML.
- `web_find_in_page` returns only the matching lines with context, for pages
  where the answer is one row of a table.
- `docs_search` restricts a search to one domain (`site:`), for official docs.
- Response size, timeouts and content type are bounded. Non-text is refused.

## Snapshot identity

A page state is identified by a **random** `snapshotId`, not by its URL or its
element count. Two page states can look identical, and an element index that
still resolves is not proof that it is the same element. So:

- every snapshot gets a fresh id;
- `onPageStarted`, a blocked redirect, a reload or a DOM replacement clears it;
- `click`/`type` carry the id the model saw, and the controller refuses a call
  whose id is not the current one;
- navigation has its own sequence number, so a callback from an older load
  cannot complete a newer request;
- `open()` has a bounded timeout and always clears the pending callback.

## Automation (controlled)

Requires the **second** toggle, `allowBrowserAutomation`, on top of network.

`BrowserController` exposes a page *snapshot*, not a scripting channel:

```
PageState(url, title, text, elements[Element], capturedAt)
Element(id, tag, role, label, editable, sensitive)
```

- Element ids are assigned by the snapshot (`e0`, `e1`, …). The model never
  guesses a CSS selector, and the controller refuses an id it did not publish.
- `click(id)`, `type(id, text)`, `scroll`, `back`, `reload`, `close`.
- `type` into a **sensitive** field is refused at the controller, not just by
  policy: password, OTP, CVV, card, PIN, token, recovery.
- Only interactive elements are published — no page HTML, no cookies, no
  storage.

## Approval binding

A risky click needs an approval that is bound to **this** action:

| Bound to | Why |
|---|---|
| origin | an approval on one site must not work on another |
| snapshotId | the page must not have changed since you looked at it |
| elementId | approving one button must not authorise another |
| action | approving a click must not authorise typing |
| time (120 s) | an approval left on screen does not stay valid all day |
| one use | the token is consumed on the first call |

Typing into a password, OTP, card, PIN, recovery or token field is refused at
the controller, with or without an approval.

### WebView hardening

- No privileged JavaScript bridge. Snapshotting is a one-shot
  `evaluateJavascript` returning JSON.
- `allowFileAccess`, `allowContentAccess`, `allowFileAccessFromFileURLs`,
  `allowUniversalAccessFromFileURLs` all off; mixed content never allowed.
- Every navigation is validated by `UrlSafetyValidator` in
  `shouldOverrideUrlLoading`, so a redirect inside the page is checked too.
- Session state can be cleared from Settings ("Delete all local data" closes the
  page and drops the session).

## Action permissions

| Action | Requirement |
|---|---|
| Open a public page, read text, scroll | network enabled |
| Click an ordinary link | allowed |
| Click something that looks sensitive | user confirmation |
| Type into a normal field | allowed |
| Type into a password / OTP / card field | **blocked** |
| Submit a form, upload, download | user confirmation |
| Sign in, change account, pay | user action; the model never sees the secret |

## What is not built

- Multi-tab management (`browser_tabs`, `browser_select_tab`).
- Download manager with destination confirmation (`browser_download`).
- Form submission as an automated action — the policy allows it with
  confirmation, but there is no tool that submits a form yet.

The UI says "research" or "controlled browsing" and never "full browser
automation".
