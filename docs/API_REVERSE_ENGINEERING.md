# Turning a site into an API, on a phone

Source of the method: `kalil0321/reverse-api-engineer` (MIT, 6.5k stars) — a
Python CLI that opens a browser, captures network traffic to a HAR file, and has a
model write a typed API client from what the site actually requested.

## What cannot be ported, and why

**Traffic capture.** RAE drives Playwright or a browser MCP server and records
every request. An Android app cannot do that to its own WebView: TLS is terminated
inside the app and the traffic is not interceptable without a proxy, a certificate
and a system-level trust change. There is no HAR here, and no amount of code in
this repository would produce one.

So an endpoint that is only visible at runtime — one built from a signed request,
or emitted by a script after three clicks — cannot be discovered by this app. The
honest answer in that case is "read the page, or ask the user", and the skill says
exactly that.

## What is ported

Two read-only tools, both behind the network grant, both `Tier.NETWORK_READ`:

| Tool | Does | Returns |
|---|---|---|
| `api_discover` | fetches a page and finds endpoint references in its markup and inline scripts — `fetch(…)`, `axios.get(…)`, `url: "…"`, quoted `/api/…` paths, absolute endpoints | deduped absolute URLs, in page order, assets and `javascript:` excluded |
| `api_probe` | GETs one endpoint | status, content type, byte count, and for JSON a **shape**: keys and types, arrays by their first element, depth-capped at 3 and 60 lines |

`api_probe` never returns the raw body. A 200 KB response would fill a 4K context
and tell the model less than `id: number, title: string, price: object` does. The
raw body appears only when the response is not JSON, capped at 400 characters.

Neither tool can send a body: they are GET probes, so they cannot create, change or
delete anything on the other side.

## The procedure the agent follows

`SkillRegistry` now carries a `reverse-api` procedure, selected when the request
mentions an api, an endpoint, json, scraping or reverse engineering:

1. `api_discover {url}` → candidate endpoints.
2. `api_probe {url}` on one → status, type, shape.
3. Repeat for each endpoint the client needs. A 401/403 means a session or a
   header; say so rather than guessing one.
4. Write the typed client into the project with `patch_preview`, one file, using
   the shape that was actually seen. Never invent a field.

Step 4 is where this app differs from RAE: it writes into the user's project
through the normal patch approval, so the generated client is reviewable before it
exists.

## Licence

RAE is MIT. No code is copied here: the tools are new Kotlin, and the procedure is
written for this app's tool names. The method — discover, probe, generate — is the
part that was adopted, and this file records where it came from.
