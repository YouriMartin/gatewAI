# Limitations

gatewAI is maintained by one person and has a deliberate scope. These limits are
**owned, not hidden** — read them before relying on the numbers or deploying for
real traffic. Where relevant, the technical rationale is linked.

## Carbon figures are directional, not audited

- **Self-hosted inference is excluded from scope.** The gateway cannot meter the
  energy of a model running next to it, so the local registry entries — the shipped
  default — declare `energy-source=not-accounted` and contribute **nothing** to the
  totals. Every export says *"excluded from scope"* rather than printing `0 gCO2`,
  and on an all-local setup the "CO2 avoided" figure is zero for the same reason:
  the premium baseline it compares against is itself unaccounted. Metering it needs
  host counters (RAPL / NVML) plus a per-model calibration, which is a later lot.
- **Cloud energy coefficients are sourced, not measured.** Each one is a
  prefill/decode pair derived from a published method (EcoLogits' parametric model,
  NVIDIA's H100 figures) or taken from a vendor's own measurement, with the source
  and read-date recorded; reports label them `modelled` or `vendor-published`. Two
  limits remain: for a closed model the active-parameter count is itself an estimate,
  so the honest output is a **range** of which only the midpoint is stored; and
  nothing here is metered at the GPU. Read absolute energy/CO2 as **directional**.
- **Average vs marginal intensity.** Real-time intensity (when enabled) uses the
  grid **average**, while an *additional* load is actually served by the
  **marginal** plant. The greenest-zone *ranking* is reliable; the absolute gCO2
  is not.
- **Geography is accounting, not physical.** Carbon-aware "geo" routing chooses an
  accounting zone; it does **not** physically execute the request in another
  region. The benefit is reportable, not a real relocation. (Temporal deferral is
  real.)

Full discussion:
[`../technical/carbon-intensity-reliability.md`](../technical/carbon-intensity-reliability.md).
For audited CSRD claims you would need measured energy factors, marginal
intensity, real multi-region execution and a documented methodology.

## Cost figures are your declared prices, not an invoice

- **The prices are the operator's.** gatewAI multiplies the tokens a provider reports
  by the rates you declare under `pricing.*`. It never fetches a tariff, so a stale
  price makes a stale cost. The commented examples carry their source and read-date
  for that reason.
- **No currency conversion.** Every price is in `gatewai.billing.currency`. Provider
  list prices are usually USD: set `USD`, or convert them yourself. A period that
  spans a change of currency has one total per currency and no grand total.
- **Self-hosted models are not priced** by default, so their cost reads `0`,
  labelled `NONE` (not priced), not free. Hardware, power and staff are not modelled
  per token.
- **Cached input is only as good as the provider's report.** OpenAI and Anthropic
  report the prompt tokens served from their cache. Ollama, most self-hosted servers
  and Anthropic's OpenAI-compatibility layer do not, and then every prompt token is
  priced at the input rate. The report counts those requests
  (`pricing_note`).
- **Not modelled:** prompt-cache *writes* (priced at the input rate; Anthropic bills
  them higher, but the gateway sends no `cache_control`), cache storage fees (Gemini
  bills per hour), long-context surcharges, batch discounts and reasoning-token
  details beyond what `completion_tokens` already counts.
- **Rows written before v4 B.6 stay `BLENDED` and `EUR`.** They are not re-priced.
  `cost-per-1k-tokens` still works for one release, priced as `BLENDED`, with a
  startup warning.

## Egress providers: local-first by default; any mix by configuration

- Out of the box the egress is **100% local**: the three routing tiers map to
  three Qwen sizes (`qwen2.5` 0.5b/1.5b/3b) on the bundled Ollama, pulled at
  startup — the gateway needs **zero API keys**. (See
  [`../technical/routing.md`](../technical/routing.md) for the
  `DelegatingChatModel` and provider instances.)
- **Any provider mix is opt-in configuration**: declare instances under
  `gatewai.providers.<name>` (`anthropic`, `openai`, `openai-compatible` — vLLM,
  LM Studio, llama.cpp, OpenRouter, DeepSeek… — or more `ollama` servers) and
  point registry entries at them. Only instances referenced by the registry are
  built, and startup fails fast on missing keys/endpoints.
- **Several entries in one tier fail over in order** (v4 B.5); see
  [Failover inside a tier](#failover-inside-a-tier).
- The default local models are small (chosen for speed and pull size); swap in
  larger local models or a cloud tier for frontier quality — see the commented
  examples in `application.properties`.

## Many OpenAI request fields are accepted but ignored

Since v4 B.1 the ingress reads every message shape the Chat Completions API
allows — string or array `content`, the `developer` role, tool calls and tool
results — and forwards `temperature`, `max_tokens`/`max_completion_tokens`,
`stop`, `top_p`, the penalties and `seed` where the provider supports them
([`api-reference.md`](../technical/api-reference.md) has the table per provider
type). In particular:

- **Streaming is supported** (Phase 7.5): `stream: true` returns Server-Sent
  Events (`chat.completion.chunk` deltas + `[DONE]`), including a synthetic stream
  on a cache hit, and a final usage chunk with `stream_options.include_usage`.
- **Tools, images, audio, files, `response_format`, `n > 1`, `logprobs` and
  `logit_bias` are passed through, not routed or cached** (v4 B.3, ADR 0016): see
  the next section.
- **Anthropic ignores `presence_penalty`, `frequency_penalty` and `seed`**: the
  Messages API has no such parameters. A `seed` beyond 32 bits is not sent to any
  provider (the OpenAI and Ollama clients take a 32-bit seed).
- Only `/v1/chat/completions` and `/v1/models` are implemented from the OpenAI
  surface (no `/v1/embeddings`, `/v1/responses`, etc.). `/v1/models` lists the
  registry plus `auto`; its `created` is always `0` — the registry has no dates.

## Pass-through: forwarded, traced and accounted, but not optimised

A request the advisor chain cannot honour (tools, non-text parts, `response_format`…)
is forwarded as-is to one model ([ADR 0016](../technical/adr/0016-pass-through-what-the-chain-cannot-honour.md)).
What that costs:

- **No semantic cache and no routing.** Those requests are never classified and
  never cached. The default target is the **first `cloud-premium` entry**, the
  expensive choice. Set `gatewai.passthrough.default-model` (a local model with tool
  support keeps tool calls local-first), or pin a model per request.
- **A stream the client abandons is not accounted.** A disconnect cancels the upstream
  call, but the provider bills what it already generated, and the token count only
  arrives in the stream's last chunk. The stream is counted
  (`gatewai_passthrough_streams_total{outcome="client_disconnected"}`) and logged
  with its correlation id, but it has no `request_log` row. A green report
  under-counts by exactly those streams.
- **Only `data` is relayed on a stream.** SSE comments and `event:`/`id:` fields
  from the upstream are dropped. OpenAI-format servers do not use them.
- **The deferred endpoint and MCP still refuse marked requests.**
- **Failover only for the default model, and only before the stream opens.** A
  request sent to `gatewai.passthrough.default-model` fails over inside that model's
  tier (v4 B.5); a pinned one does not, unless `gatewai.failover.pinned=true`. A
  stream fails over only until the upstream has answered 2xx. See
  [Failover inside a tier](#failover-inside-a-tier).
- **Anthropic goes through its OpenAI SDK compatibility layer.** Anthropic presents it
  as a way to test and compare models, "not considered a long-term or
  production-ready solution for most use cases", and it **does not support prompt
  caching** (<https://platform.claude.com/docs/en/api/openai-sdk>, read 2026-10-20).
  It also hoists every system message to the top of the conversation. The layer
  ignores `response_format`, `logprobs`, `logit_bias`, audio and file parts, and
  requires `n` = 1. gatewAI refuses those requests with a 400 for an `anthropic`
  target rather than forward them to be silently degraded. A native OpenAI →
  Messages translation is not planned before a user asks.
- **Upstream support is the upstream's business.** A self-hosted
  `openai-compatible` server, or an Ollama model without tool support, answers for
  itself. Its 400/422 comes back as `upstream_rejected`, without its body.
- **Usage is what the upstream reports.** An answer without `usage` is logged with
  zero tokens and a warning in the log. In the green report that zero means *not
  reported*, not *measured zero*. OpenAI, Anthropic's layer, Ollama and vLLM all
  report usage on a non-streamed answer. On a stream, gatewAI asks for it with
  `stream_options.include_usage`. A server that ignores that option leaves the stream
  logged with zero tokens and the same warning.
- **The response's `model` is the provider's name**, often a dated variant. The
  registry id is in `X-GatewAI-Model` and in `request_log`.

## Shadow mode: verdicts, and a judge's grades

Shadow mode (v4 D.1, [ADR 0018](../technical/adr/0018-shadow-mode-serves-by-pass-through.md))
records what the cache and the router would have done for a client, while it receives
the upstream answer of the model it names. Know what it does not do yet:

- **Whether a would-hit would have been right is judged by a model, not a person**
  (v4 D.2). The wrong-hit rate comes from an LLM judge on a sample, labelled
  `judged by <model> (rubric <version>), not by a human`. A judge has its own error
  rate, which nothing here measures; read the interval as the uncertainty of the
  sample, not of the judge. UNSURE verdicts, and replies the rubric does not allow
  (read as UNSURE), are excluded from the rate and counted beside it.
- **The judge is off by default**, because it costs a model call per sampled
  would-hit (accounted under the client `gatewai:shadow-judge`). Without it there is
  only the answer similarity, which says two answers *read alike*, not that the cached
  one is right: two answers giving different numbers in the same sentence embed almost
  identically. The embedding sees the first 128 tokens of each answer (default model);
  `beyond_window` counts the would-hits where that cut an answer.
- **The answer received is the reference.** The judge grades the cached answer against
  what the model answered this time, so a would-hit is only as "wrong" as the two
  answers differ; a model that would have answered badly both times is not caught.
- **A shadow client must name its model.** `auto` (or no `model`) goes to
  `gatewai.passthrough.default-model`; any other unregistered name is a 400. Shadow
  never routes the client's request: that would be applying a decision.
- **Only `/v1/chat/completions` serves a shadow client.** The async endpoint and the
  MCP `routed_chat` tool answer `unsupported_in_shadow_mode`: they could only serve it
  through the chain.
- **The replay costs what the decision costs**: an in-process embedding, a vector
  search and, when the routing strategy calls an LLM (`llm`, or the cascade's third
  level), a classifier call. It runs off the request path, but it is not free.
- **Under load, some requests are not evaluated.** Past `gatewai.shadow.max-concurrent`
  concurrent replays, a replay is dropped and counted, and that request has no decision
  row. Watch `gatewai_shadow_decisions_total{outcome="dropped"}`.
- **The shadow report's "would have paid" is modelled** (v4 D.4). The model gatewAI
  would have chosen never ran, so its cost is priced with the token counts of the answer
  the client received. Another model would have answered at another length. A request
  that was dropped, failed or reported no usage is counted as *not evaluated* and left
  out of both sides. Requests served before `V17` have no mode and do not appear at all.
- **No figure yet for the latency it adds.** By construction the client does not wait
  for the replay (a test blocks the replay and the answer still arrives); on the request
  thread shadow adds a permit, a virtual-thread start and, on a stream, one JSON parse
  per event after the event is sent. That has not been benchmarked: E.2's overhead
  benchmark is where the number belongs.
- **Rapid repeats undercount would-hits.** In `ENFORCE` a miss is stored before the
  answer returns; in shadow it is stored by the replay, after. Two identical requests
  sent back to back can both read `MISS` (seen on the mock stack, 2026-11-04: the same
  question twice in a row missed twice, then hit after a 3 s pause). The would-hit rate
  is a slight underestimate for bursty repeats.
- **The answer is read in memory and never stored by shadow itself.** On a miss the
  cache stores it under its usual rules, which is what it would have done in `ENFORCE`.

## Shadow calibration: a judge's labels, above a floor

The cache can be calibrated on shadow labels (v4 D.3,
[ADR 0019](../technical/adr/0019-calibrate-the-cache-on-shadow-labels.md)): per
client, or pooled into the global row. Know what such a threshold promises:

- **The guarantee is about the judge's NO, not a person's.** "At most α of the pairs
  this judge would reject are served." The judge's own error rate is not measured,
  and it grades against the answer received this time, not a correct one. A row says
  so (`labelledBy: judged by <model> (rubric <version>), not by a human`).
- **A shadow fit can only raise the threshold.** Labels exist only above the threshold
  that was in force, so a fit never learns that a lower one would be safe, and each
  fit raises the next one's floor. Removing a client's row (`DELETE`) returns it to
  the global threshold, but a new fit then needs a fresh sample observed in `SHADOW`
  under that threshold. Until near-misses are judged (not scheduled), that is the
  only way down.
- **It needs many labels.** 200 judged pairs of which 50 NO by default, and NO is the
  rare class. As arithmetic, not a measurement: with the judge sampling 5 % of
  would-hits and 10 % of judged pairs NO, 50 NO takes about 10,000 would-hits above
  the floor. 50 is chosen so that one fit rarely serves twice the
  wrong answers it promises (modelled at 2 % for α = 0.10); the summary states the
  modelled spread of every fit, never a measured one.
- **Ambiguous sets and UNSURE pairs are outside the sample.** A request whose
  candidates were too close to call was never served, so never judged; at a higher
  threshold some of them would be served. The summary counts them
  (`ambiguousBecomingServable`). UNSURE verdicts are excluded and counted.
- **Nothing watches a row once the client enforces.** The judge runs in shadow only,
  and staleness is by embedding model, never by drift. Recalibrate by hand.
- **A fit cannot be rerun after retention.** The labels are purged with the decision
  tables; the row keeps a summary of what it was fitted on, not the labels.
- **The explanation API reports the global cache calibration.** A decision row
  records which calibration decided it (`calibrationScope`), but the provenance an
  explanation adds ("what is in force now") is the global one.

## Failover inside a tier

A tier with several registry entries fails over from one to the next on a connection
failure, a timeout, a 429 or a 5xx ([ADR 0017](../technical/adr/0017-ordered-failover-inside-a-tier.md)).
What it does not do:

- **A tier with one entry has no failover, and no retry either.** Since v4 B.5 the
  provider clients' own retries are off: the gateway's failover is the only retry
  layer. A single 503 from the only model of a tier reaches the client (as a 502).
  The official OpenAI SDKs retry 429 and 5xx by themselves; a second entry in the
  tier is the way to ask the gateway for resilience.
- **A timeout can cost twice.** A request that times out fails over, and the first
  provider may still bill what it generated. That is why `read-timeout` defaults to
  5 minutes: a long blocking answer is slow, not broken. Shorten it per instance only
  where a provider is known to answer fast.
- **Nothing fails over after the first byte.** A stream that breaks halfway ends
  for the client as it did before. The partial answer is not resent from another
  model.
- **Never across tiers.** A local tier whose only model is down does not go to the
  cloud. Declare a cloud entry *in* the local tier to get that, and accept that
  its traffic is then billed.
- **Cooldowns are per node.** Each replica learns an outage on its own, in up to
  `gatewai.failover.failure-threshold` failed calls (default 3), and probes on its
  own ([`clustering.md`](../technical/clustering.md#failover-health-v4-b5)). When
  every model of a tier is cooling down, they are all tried anyway, so a cooldown
  never refuses a request.
- **The order of a tier is behaviour.** Entries bound from environment variables or
  a profile file come before those of `application.properties`; set `priority` when
  entries come from several sources. The startup log prints each tier's chain.
- **`routing_decision` names the first target, not the answering model.** After a
  failover, `request_log`, `X-GatewAI-Model` and the green accounting name the model
  that answered, and `failover_event` holds each move. Join on the correlation id.
- **A pinned request does not fail over** unless `gatewai.failover.pinned=true`. Its
  failures still count towards the model's cooldown.

## Semantic cache trade-offs

- **The conversation around the last message — measured in v4 A.1, fixed in
  v4 A.2.** Until A.2 the cache key was the last user message only (and only its
  first 128 tokens): two conversations under one API key that both ended with
  "Give me an example in Java" got the same answer, and in a support bot whose
  system prompt carried the customer's data, one customer could receive the
  answer written for another. Since A.2
  ([ADR 0014](../technical/adr/0014-scope-the-cache-by-conversation-context.md))
  the last turn is compared only inside an identical context — system prompts,
  history, a pinned model, the OpenAI `user` field and `stop` must all match
  exactly — and a turn longer than the embedding window is matched exactly.
  Measured on the same 100 labelled conversation cases, real advisor, fixed 0.92:

  | | before (A.1) | after (A.2) |
  |---|---|---|
  | served across contexts (must be 0) | **64 / 64** | **0 / 64** |
  | served in the same context — reworded follow-up | 2 / 18 (11.1 %) | 1 / 18 (5.6 %) |
  | served in the same context — reworded first turn | 6 / 18 (33.3 %) | 6 / 18 (33.3 %) |

  What it still does not do, and what it costs:
  - **Conversations with more than one prior exchange bypass the cache**
    (`gatewai.cache.max-history-messages`, default 3). That is the drop in the
    second row: correctness bought with hits, and shown rather than hidden.
  - **A reworded follow-up rarely hits even in the same context.** Short,
    history-dependent turns move a lot in embedding space when reworded.
  - **Isolation between end users of one API key needs the `user` field.** A
    client that does not send it, and whose system prompt does not carry the
    end user's data, shares cached answers across its end users for identical
    conversations.
  - **Entries cached before A.2 are never served again**; they only take space
    until deleted ([`data-model.md`](../technical/data-model.md#vector-cache-pgvector)).
  - **An identical popular turn stored in many conversations can hide an entry
    from a large scope** on pgvector's HNSW index. A small scope is searched
    exactly through a metadata index, and a miss here costs a model call, never
    a wrong answer (measurement in ADR 0014).
  - **There is no switch to turn the cache off.**

  See [`evaluation.md`](../technical/evaluation.md#what-the-conversation-set-found-v4-a1).
- **A question and its translation can share an answer.** The embedding model is
  multilingual and places translations close together. With no system prompt to tell
  their scopes apart, "How many legs does a spider have?" and "Combien de pattes a une
  araignée ?" are one lookup. The public replay dataset measured 3 of 6 translated
  pairs served the other language's cached answer at the fixed 0.92 threshold
  (similarities 0.946–0.990, [`evaluation.md`](../technical/evaluation.md#what-the-reference-run-found)).
  A system prompt that names the output language keeps the languages apart.
- A high-enough similarity can return a **stored answer for a prompt that only
  looks similar**, which may be wrong or stale for the new intent. Tune the
  threshold for your tolerance.
- The default **TTL is 0 (no expiry)**: cached answers are reused indefinitely
  until evicted, so time-sensitive or fast-changing content can go stale. Set a
  TTL for such workloads.
- Cache quality is bounded by the embedding model — since v3 lot A an
  in-process ONNX model (`paraphrase-multilingual-MiniLM-L12-v2`, 384 dim, EN/FR).
- **Measured (v3 batch A.4)**: on 300 hand-labelled `(query, cached entry)`
  pairs, the shipped 0.92 threshold wrongly serves **14 %** of the answers it
  should have refused and wrongly refuses **61 %** of those it could have served.
  (On the previous embedding model the same constant gave 16 % / 46 % — the
  threshold did not move, the similarity scale under it did.) No
  single threshold makes both small — the two distributions overlap. A residual
  ~4 % of false positives is irreducible by **any** threshold: they are questions
  whose answer changed since it was cached, a freshness problem a TTL fixes and
  similarity cannot.
- **Calibrated (v2 batch 3, re-fitted in v3 A.4)**, the threshold is fitted
  rather than guessed: **0.9526** at α = 0.10. On the current model it holds the
  wrong-answer rate at 14 % while the hit rate falls from 25 % to **13 %**, so
  fewer wrong answers is bought with more model calls — and on this model the
  bill is higher than it was. The
  guarantee is **marginal, not per-request**: "at most α of non-servable pairs
  are served" describes the population, never your request. It also assumes the
  calibration cases are exchangeable with production traffic; the shipped labels
  are deliberately adversarial, so the measured rates read as a worst case and
  the promise transfers only as far as that resemblance holds. See
  [`evaluation.md`](../technical/evaluation.md) and
  [`conformal-calibration.md`](../technical/conformal-calibration.md).
- Not suitable as-is for strictly personalized or real-time answers unless you
  raise the threshold / set a TTL / rely on per-client namespacing.

## Complexity classifier is fallible

- The default **embedding** classifier is only as good as its route examples
  and its embedding model: `paraphrase-multilingual-MiniLM-L12-v2` covers
  EN/FR, and other languages need their own examples to match reliably.
  Requests unlike any example fall back to the heuristic. Its tokenizer
  truncates at **128 tokens**, so a long prompt is embedded from its opening
  — deliberate for routing (length is already a deterministic signal), a real
  limit for caching long prompts.
- The **heuristic** classifier uses length and a finite (bilingual EN/FR)
  keyword/code-block list. It can misroute: a short but genuinely hard question may
  go `LOCAL`, and a long but trivial one may go `CLOUD_PREMIUM`.
- The **LLM** strategy is more nuanced but adds a small classification call and can
  still be wrong.
- The router optimizes for cost tier, not for guaranteed answer quality on every
  request.
- **Measured (v3 batch A.4)**, on 300 hand-labelled prompts: the default
  embedding strategy picks the labelled tier **81 %** of the time at the shipped
  0.25 threshold and **82 %** calibrated, against the heuristic's **34 %** on the
  same set. Errors split 12 over-routed / 7 under-routed per 100.
- **The threshold belongs to the embedding model — shipping the wrong one is
  expensive.** On the previous model (`nomic-embed-text`) the shipped 0.60 gave
  62 %, mostly by *under*-routing: prompts below the bar fall back to the
  heuristic, which sends short text to `LOCAL`. Calibration lifted that to 83 %.
  The in-process model has a different scale — at 0.60 it would hand 88 of 100
  prompts to the heuristic — which is why the default moved to 0.25.
- **A calibrated threshold carries a stated guarantee, not a per-request
  promise**: coverage is marginal over the distribution (measured 91 % against a
  90 % target), so it says nothing about *your* prompt. The carbon saving moves
  with accuracy too — 38 % here, printed next to the 7 under-routed requests per
  100 that partly produce it. See
  [`evaluation.md`](../technical/evaluation.md) and
  [`conformal-calibration.md`](../technical/conformal-calibration.md).
- **The cascade (v2 batch 4) is opt-in, and its benefit is not measured.** It
  escalates 23 % of requests to the classifier model and those requests hold
  61 % of the routing errors, so the gate targets the right ones. Whether the
  model *fixes* them cannot be measured hermetically: the harness has no model
  server, and with level 3 stubbed by the heuristic the cascade scores 6 points
  below the routes alone. Turn it on only where the classifier model is better
  than the heuristic on hard prompts, and watch
  `gatewai_cascade_escalations_total`.
- **A client can bypass routing.** Naming a registered model id pins it (v2
  batch 4), which is the point — the gateway is also a plain proxy — but it means
  the green router only governs traffic that does not pin. Set
  `gatewai.classifier.client-pinning=false` to make routing mandatory.

## Conversation-sticky routing

The classifier still reads the last user turn only. Since v4 A.3
([ADR 0015](../technical/adr/0015-conversation-sticky-routing.md)), a conversation
keeps its model unless a later turn needs a higher tier, so "ok, and in Java?"
after a hard question stays on the premium model it started on. Fixed in the
direction that costs money, on purpose. What it does not do:

- **A conversation is recognised by its opening, not by an id.** Chat Completions
  has none. The fingerprint is the system messages before the first user message,
  the first user message and the first answer. **Clients that trim or rewrite
  history** (summarise old turns, drop the system prompt, strip or reformat the
  first answer, inject a different first message) produce a new fingerprint. Their
  later turns fall back to the **first-turn floor**: max(this turn, first user
  message), recorded from there. That floor is safe but can change model once.
- **Conversations with identical openings share a floor.** Same system prompt,
  same first question, same first answer → one record. A premium follow-up in one
  of them raises the floor of all of them for 24 h. A cached first answer makes
  identical openings more likely, which is exactly the case of a FAQ bot behind
  the cache.
- **Stickiness costs money.** Every short follow-up in a premium conversation is
  billed at premium. That is the trade: not answering the second half of a hard
  conversation with the local model, and not forfeiting the provider's prompt
  cache on the whole history at every change of model. `routing_decision` makes
  the cost countable: `chosen_tier <> classified_tier` is the set of turns the
  conversation held up.
- **One database round trip per routed follow-up** (an indexed read and an
  upsert), included in `routing_latency_ms`. A database that cannot be reached
  degrades the turn to its first-turn floor and is logged; it never fails the
  request.
- **Retention is 24 h since the last turn** (`gatewai.routing.conversation-ttl`).
  A conversation resumed after that starts again from its first-turn floor.
- **Pinned requests are never sticky.** A client that names a registered model
  gets it on every turn, and a conversation whose first turn was pinned has no
  record. If its later turns are routed, they start from the first-turn floor.

## Attribution is an approximation, and reads more precise than it is

Since v2 batch 7 the gateway can say which parts of a prompt carried its routing
decision, by removing each segment and measuring what the similarity loses
([`attribution.md`](../technical/attribution.md)).

- **It assumes contributions are roughly additive**, which is strictly false for
  a contextual encoder: removing "not" changes what every other word means. The
  method is a useful indication of *which words mattered*, not a decomposition
  of the decision. The `share` column looks like a percentage — it is a
  normalization of positive contributions, nothing more.
- **It explains the match, not the ranking.** Why the winning route beat the
  others is a different question.
- **It costs n + 1 local embedding calls**, capped at 20 segments and cached, and
  it runs only when someone asks. It is still the heaviest thing v2 can ask of
  the embedding model.
- **Sentence boundaries are imperfect.** The JDK's `BreakIterator` breaks after
  abbreviations ("Ask Dr. | Martin…"), which costs one extra segment. Accepted
  rather than patched per language.

## Counterfactuals explain the ranking, not the final tier

Since v2 batch 8 the gateway can also say where a request would have gone
instead, and by how little it missed
([`attribution.md`](../technical/attribution.md)).

- **They describe which route came closest**, which is the whole answer only when
  the router took the routes' word for it. A similarity below threshold, a
  fallback, a cascade escalation or a client-pinned model id can all send the
  request somewhere the ranking does not predict — the stored decision is what
  says what actually happened.
- **A gap is not a probability.** It is a cosine difference against the routes
  configured *now*: it says how close the ranking was, not how likely the other
  outcome was.
- **They move when the routes do.** Nothing is cached, so an answer always
  reflects the current configuration — and two answers taken either side of a
  route edit are not comparable.

## A past decision replays; its analysis does not

`POST /v1/admin/decisions/explain` returns the stored decision for a past
request in full, but its attribution and counterfactuals come back as
`PROMPT_UNAVAILABLE`
([`decision-tracing.md`](../technical/decision-tracing.md)).

- **The decision trace stores no plaintext prompt**, only a SHA-256 hash, and
  both analyses have to re-embed the text. Paste the prompt to analyse it against
  the current rules — which is a different question, and the response says so.
- **The semantic cache is the exception**, and it is one worth knowing: it stores
  the question and the answer, because that is what it replays. It is namespaced
  per client and can be given a TTL; a deployment that must retain no prompt text
  turns the cache off, not the tracing (see the compliance note in
  [`decision-tracing.md`](../technical/decision-tracing.md)).
- **The trace is not an audit log.** Rows are purged on a retention timer
  (`gatewai.decisions.retention-days`, 90 days) and carry no actor. A 404 on a
  request you know happened usually means retention passed, or recording is off.
- **Traceability is not certification.** The trace supports the transparency
  angle of the EU AI Act for a component that routes and caches; gatewAI is
  infrastructure and claims no compliance of its own. Article 50's obligations
  apply from 2 August 2026 and bind the **provider or deployer of the AI
  system** — sources and scope in the compliance note.

## Running more than one replica

**Supported since v3 lot B**, and demonstrated rather than asserted:
`docker-compose.cluster.yml` starts two replicas behind an nginx balancer on one
PostgreSQL, and `scripts/cluster-smoke.sh` exercises every mechanism against it.
The last run: config propagated node→node in ~4 s, 12 deferred jobs split 7/5
across the nodes with each executed exactly once, a 60/min quota held cluster-wide
(62 allowed / 8 refused, the 2 extra being the greedy refill during the burst),
both nodes skipping the gated purge while its lock was held, one admin client
seeded by two nodes booting together, and each node tagging its metrics with its
own `instance`.

**One setting a cluster must change.** Rate-limit buckets are in the heap by
default, so the 60 req/min limit is per process and N replicas allow N × the
quota. Set `gatewai.ratelimit.store=postgres` (v3 lot B.3) — it costs ~3.8 ms p95
per limited request, which is why a single node, where the heap is correct and
free, keeps the cheap default.

**What stays node-local, and why that is fine:**

- the **attribution LRU cache** — keyed on prompt hash + embedding model + config
  version, so a miss costs a recomputation, never a wrong answer;
- the **conformal snapshot** — a read-through cache with a 60 s TTL, so nodes
  converge within a minute of a recalibration;
- the **semantic route index** — derived from the shared configuration and rebuilt
  when it changes.

**What to know before scaling out:**

- `gatewai_routing_config_changes_total` counts the edit **each node observed**, so
  one edit reads as N summed across replicas. Read it per `instance`, or take the
  `max` — the provisioned drift panel does.
- A deferred job whose execution outlives `gatewai.dispatch.job-lease-ms` (5 min)
  can be requeued and run twice. Concurrent claims are exactly-once; a lease
  expiry is at-least-once, deliberately.
- Every node must reach the same PostgreSQL, and nothing else. There is no Redis,
  no ZooKeeper, no leader election to operate: coordination is `SKIP LOCKED`
  claims and advisory locks in the database you already run.

Full state-by-state inventory:
[`../technical/clustering.md`](../technical/clustering.md).

## Deferred jobs keep prompts, with no retention

The carbon-aware queue stores the request in clear text — it has to, since the job
runs long after the client is gone — and **nothing purges it**: completed jobs stay
in `deferred_job` until deleted by hand. The endpoint is opt-in and disabled by
default (`gatewai.dispatch.enabled=false`); the vector cache is the only other
place prompt text is persisted, and that one has a TTL.

## Carbon-aware dispatch is off by default

The async endpoint and the greenest-zone worker are **disabled by default**
(`gatewai.dispatch.enabled=false`). Submitting async jobs without enabling the
worker will queue them without execution.

## Security scope

- Authentication is **API-key only** (Bearer). There is no OAuth, SSO or session
  login.
- The dashboard keeps the key **in the browser** (local storage) — acceptable for
  a self-hosted internal tool, not for a public multi-user deployment.
- `/actuator/health`, `/actuator/info` and `/actuator/prometheus` are **public** to
  ease scraping; restrict them by network/firewall in production.
- Real-time carbon (ElectricityMaps) and any provider keys require secrets you
  supply via environment variables.

## Build / validation gaps

- The **GraalVM native image** is "native-ready" but the full native compilation is
  not validated in this environment (see
  [`../technical/native.md`](../technical/native.md)); PDF export in particular may
  need extra native resource hints.

## Summary

gatewAI convincingly demonstrates the *architecture and direction* of a green LLM
gateway. The **savings logic, caching, routing and reporting are real**, and the
runtime **runs as a cluster** (v3 lot B — one setting to change, one compose file
to prove it); the **absolute carbon numbers are sourced estimates rather than
measurements** — labelled as such, per region and per provider — and the **provider
matrix is minimal by default**. Plan accordingly.
