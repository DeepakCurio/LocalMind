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
