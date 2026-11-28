# Dashboard guide

The dashboard is a lightweight single-page app served by the gateway itself at
<http://localhost:8080/>. It is a thin client over the same `/v1` API — anything
it shows, you can also get via the API.

## Connecting

At the top you enter your **API key** and click **Test connection**. The key is
kept in the browser (local storage) and sent as a Bearer token on every call. A
successful connection shows `Connected ✓` with the number of requests over the
last 30 days; a failure shows the error.

> Trade-off: holding the key in the browser is acceptable for a self-hosted
> internal tool. See [`functional-choices.md`](functional-choices.md).

What you see next depends on your key's role: the **metrics** sections work with
any valid key; the **admin** sections (API keys, routing config) require an
**admin** key and otherwise show an "admin key required" message.

## KPI cards (last 30 days)

Three headline numbers for the trailing 30 days:

- **`<currency>` saved · `<basis>`** — money avoided versus a premium-by-default
  baseline, thanks to cache + routing (`total_cost_avoided`), labelled with the
  report's currency and pricing basis (v4 B.6). When the period mixes currencies the
  tile says so instead of adding them up. Unless every request is split-priced, the
  `pricing_note` is shown under the tiles.
- **gCO₂ avoided** — emissions avoided versus that same baseline
  (`total_grams_co2_avoided`).
- **Cache hit rate** — share of requests served from the semantic cache.

These are the "headline savings" figures; treat the carbon value as directional
(see [`limitations.md`](limitations.md)).

## Trends (30 days)

Two **sparklines** showing the daily evolution over the last 30 days:

- **`<currency>` saved / day**
- **gCO₂ avoided / day**

They are backed by `GET /v1/reports/green/series` (one point per day).

## Model mix

A horizontal bar per model showing how many requests each model served over the
window — a quick read on how often the router stayed local/entry vs went premium,
and how much the cache absorbed.

## CSRD reports

A date-range picker (**From** / **To**) and two buttons, **Download CSV** and
**Download PDF**. These call `GET /v1/reports/green` with the chosen range and the
selected `format`, and download the file (fetch + Blob, so the Bearer header is
sent). Use these to feed CSR / CSRD disclosures.

## API keys (admin only)

Client/key administration:

- **Create a key** — enter a client **name**, optionally tick **admin**, click
  **Create a key**. The new key is displayed **once** ("copy it, shown only
  once") — copy it immediately.
- **Client table** — lists each client with **Name**, **Role** (admin/user),
  **Status** (active/revoked) and **Mode** (`enforce`/`shadow`), plus a **Revoke**
  action for active clients.
- **Shadow / Enforce** (v4 D.1) — switches an active client's mode from its next
  request on. In `shadow` the client is served by the model it names, unchanged, and
  the cache and the router only record what they would have done; those decisions
  carry a dashed **shadow** tag in *Why this decision*. The change is recorded with
  the admin key that made it.

Revoking disables the key immediately. Only hashes of keys are stored, so a lost
key cannot be recovered — create a new one.

## Shadow mode: would the cache have been right? (admin only)

One row per shadow client and judge, over the last 30 days (v4 D.2):

- **Would-hits** — how often the cache would have answered.
- **Answer similarity** — the mean similarity of the cached answer to the one the
  client received; a dashed *beyond window* tag counts the answers too long for the
  embedding to see whole.
- **Judged** and **Wrong-hit rate (95 %)** — the share an LLM judge rejected, with
  its interval and its sample size. Shown only when the judge is on
  (`gatewai.shadow.judge.sample-rate`).
- **Unsure** — verdicts excluded from the rate, plus failed judge calls.
- **Judge** — always says which model judged under which rubric, and that it was not
  a human.

## Shadow report: paid against would have paid

What gatewAI would have done for shadow clients over a period, against what they
actually paid (v4 D.4, [`GET /v1/reports/shadow`](../technical/api-reference.md)). The
figures are recomputed from the rows stored for the period: editing a price today
does not change last month's report.

- **Client** — an admin key picks one shadow client, or all of them pooled. Any other
  key sees its own client only.
- **Coverage** — requests observed and evaluated. The ones not evaluated (dropped under
  load, failed, no usage reported) are left out of both sides, and the panel says how
  many.
- **Paid / Would have paid** — requests, would-hits, cost with its pricing basis,
  energy, and CO2 with its emissions scope, then each side's pricing and scope notes.
  The *would have paid* side is **modelled**: it is priced with the token counts of the
  answer the client received. An unaccounted model's zero says *excluded from scope*.
- **Cards** — paid minus would have paid (modelled), the would-hit rate over the
  cache's decisions, and the wrong-hit rate with its interval and judge label. A rate
  with nothing to divide shows `—`, never `0`. The saving and the wrong-hit rate are
  not netted.
- **Routing mix** — where gatewAI would have sent the requests: `cache` for would-hits,
  `pass-through` for what the chain cannot honour, then one bar per model.
- **Download CSV / PDF** — the same report, with its basis and scope on the page.

## Routing config (admin only)

Read and hot-tune the router without a restart:

- **Strategy** — `embedding` (default: semantic routes, works in any language),
  `cascade` (routes first, classifier model only on an ambiguous tier),
  `heuristic` (free: length + keywords) or `llm` (small-model classifier).
  `embedding` and `cascade` need at least one route; the cascade's ambiguity
  band is set in configuration
  (`gatewai.classifier.cascade-margin-band`), not here.
- **Entry threshold (chars)** — text longer than this routes at least to the entry
  tier (heuristic, and fallback of the other strategies).
- **Premium threshold (chars)** — text longer than this routes to premium.
- **Premium keywords (comma-separated)** — substrings that force the premium tier
  (e.g. `refactor, architecture, security`). Heuristic only.
- **Semantic routes** — the embedding strategy's configuration. Each route has a
  **name**, a **target tier** and **example prompts** (one per line, any
  language). A request follows the route whose examples are semantically
  closest; below the **similarity threshold** (0–1, default 0.60) the heuristic
  decides. Add examples that look like your real traffic — 5–15 short prompts
  per route work well, and you can mix languages freely.

Click **Save** to apply (`PUT /v1/admin/routing`); changes take effect on the next
request. A `Saved ✓` confirmation appears.

## Why this decision (admin only)

The last 20 requests as the gateway decided them, and what carried each
decision.

- **The table** — one row per request: time, short correlation id, cache
  outcome, chosen tier, decision reason, and the **margin** (`top1 − top2`).
  A request the cache answered shows `HIT` and *served from cache* instead of a
  tier: the router never ran, which is itself the explanation. A small margin is
  the signal worth looking for — the tier was nearly something else.
- **Click a row** — the decision as stored: tier and model, configured strategy
  versus the one that actually decided (they differ on a hand-over), cascade
  escalation, confidence (top score, margin, threshold, conformal set) and, for
  a hit, which earlier request wrote the answer that was served.
- **Paste a prompt** — the analysis, against the rules in force right now:
  which segments carried the match (bars are each segment's share of the
  positive contribution; a **red** bar is a segment that pulled *away* from the
  matched route) and where the request would have gone instead — *"CLOUD_ENTRY,
  had it looked more like «Summarize this article», missed by 0.04"*.

Clicking a past request shows *"only prompt hashes are stored…"* under both
analyses rather than an empty list. That is deliberate: no plaintext prompt is
persisted, so a past request cannot be re-embedded. Paste the prompt to analyse
it.

The line at the bottom is the **provenance** — embedding model, routing config
version, calibration status and date. Two explanations taken either side of a
route edit are not comparable, and this is where you see it.

## Notes

- All figures are scoped by your API key's client when per-client namespacing is
  on, so different keys can see different numbers.
- The dashboard is intentionally minimal (Svelte, no chart-library runtime) to
  keep the bundle small — consistent with the project's green stance.
