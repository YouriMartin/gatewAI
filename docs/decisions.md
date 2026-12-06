# Implementation deviations

Decisions taken while implementing that depart from the plan they belong to, with
the reason. Per the v3 rules, review should read the deviation here rather than
rediscover it in a diff. Newest first.

Structuring decisions still go to [`technical/adr/`](technical/adr/README.md);
this file is for the smaller "the plan said X, the code does Y" record.

## v4 lot E — E.1 (`gatewai-replay` and a public dataset)

- **Six categories beyond A.1's six tags.** The plan aligns the dataset's categories
  with A.1's tags. The six tags are there with their rule and judgment, and the dataset
  adds six request shapes that the A.1 set does not hold and that a client sends:
  `exact-repeat`, `rag-repeat`, `cross-lingual` (`NO`, the evaluation sets' existing
  rule), `tool-calling`, `long-conversation` and `one-off`. "RAG-shaped prompts" are
  `template-prefix` pairs plus their exact repeats.
- **The judgment sits on an item's last request.** A.1 judges one pair of message
  lists. The replay sends conversations turn by turn, so a `-b` item's earlier turns
  are not judged. They count in the category's hit rate and in nothing else.
- **No streaming.** A request with `stream: true` is refused when the dataset is read.
  Replaying it would make the latency the first byte for some requests and the whole
  answer for others, in one column.
- **A 429 is retried within a time budget, not an attempt count.** The quickstart allows
  60 requests a minute per client, so the bucket refills one token a second, and four
  requests in flight compete for each token. With a limit of five attempts, a request
  loses all five with a probability of (3/4)^5 ≈ 24 %. That is computed, not measured,
  and it is too high for a figure that is meant to measure the gateway.
  `--max-wait` (300 s) bounds the waiting per request instead. Latency is the answered attempt's, and the wait is reported
  apart.
- **The quickstart compose passes `GATEWAI_RATELIMIT_REQUESTSPERMINUTE`** when set. It
  is a C.3 file, changed here: without it, a replay of the whole dataset takes five
  minutes of 429 waits, and CI would pay them on every commit. Unset, nothing changes.
- **Cost and CO2 cover the run's window, not the run's requests.** The green report
  takes a time range only. A per-correlation-id figure would need a new endpoint in the
  gateway, which E.1 must not change. The report says so and prints the window's
  request count beside the run's own count.
- **Commit, configuration and hardware are stated by the operator.** The tool cannot
  see the target's machine. What it can read, it reads and labels: the target's
  `build.version` from `/actuator/info`, the models from `GET /models`, and the replay
  host from the JVM. What it cannot read prints `not stated`.
- **The `template-prefix` window is checked in words.** A.1's test counts tokens with
  the embedding tokenizer, which this separate project does not load. 150 shared
  leading words are at least 150 SentencePiece tokens, so the difference is past the
  128-token window. Every pair has more than 200.
- **The dataset has no generator.** The plan asks for the generation method to be
  documented. The texts were written for the file by an AI coding assistant, the README
  says so, and `ReplayDatasetTest` enforces the rules, so the JSONL is the source to
  edit.

## v4 lot D — D.4 (the shadow report)

- **A pinned miss is priced at the model it pins.** ADR 0020 prices a `ROUTED`
  counterfactual at "the routed registry id the replay already carries". The router
  stamps none on a request that names a registered model: it honours the pin without
  classifying. The counterfactual is then priced at that pinned model, which is the
  model the chain would have called. A miss for which neither names a registry model
  (an `auto` request the router does not classify) gets no row.
- **No reported usage, no counterfactual.** The ADR borrows the token counts of the
  answer received. When the upstream reported none, there is nothing to price, and
  a zero would look like a free answer. So the request gets no row, and the report
  counts it as not evaluated. Its `request_log` row is the existing zero-token row,
  which already means "not accounted".
- **A cache `BYPASS` on replay is `ROUTED`.** The chain would still have routed and
  called a model. `PASSED_THROUGH` is kept for the requests the chain cannot honour
  (the B.1 markers), whose counterfactual copies their `request_log` row.
- **A would-hit is priced `NONE`.** An enforced cache hit's `request_log` row carries
  the baseline's pricing basis, because that basis priced its avoided cost. A
  counterfactual has no avoided figures, so the basis says that nothing was priced.
- **The report is aggregated in SQL, not in memory.** The green report loads its rows
  and sums them in the domain. The shadow report groups them in the database, as the
  D.2 wrong-hit query already does, so a long period never loads its rows. The domain
  only adds the groups up.
- **Its emissions scope comes from each row's stored energy source**, not from the
  registry. The green report still reads the scope from the current registry. ADR 0020
  rules that out for this report, and each row has stored its energy source since
  v3 C.5.
- **The wrong-hit estimate reads the assessments recorded in the period**, by their own
  `created_at`. They are not joined to the observed requests. An assessment is written
  seconds after its request, so the two sets differ only at the edges of the period.
  Reusing the D.2 query keeps the two endpoints' figures identical.
- **The would-hit rate is over the cache's `SHADOW` decisions**, not over the observed
  requests. A request whose evaluation was dropped has no decision, and counting it as
  a miss would lower the rate.
- **An empty side is labelled in the configured currency.** It has no row to take a
  currency from, so `gatewai.billing.currency` names its zero. This is the only
  configuration value the report reads, as in the green report.
- **An unknown `format` is a `400`.** The green report falls back to JSON for any
  value. Here a typo gets an error, not a body in a format the caller did not ask for.
- **The PDF styling is shared.** The green report's fonts, tables and headings moved
  into `ReportPdfStyle`, so both reports look the same. The green report's PDF is
  unchanged, and its tests pass as before.

## v4 lot D — D.3 (calibrate on production-labelled cases)

- **50 NO by default, not the roadmap's example of 20.** 20 is feasible at α = 0.10,
  but the rate one fit delivers is random: at 20 NO it exceeds 2α with probability
  0.07, at 50 with 0.02 (Beta law, ADR 0019, pinned in `ConformalSpreadTest`). The
  200 judged pairs stay.
- **A calibration per client, with a global fallback** (the roadmap left it to the
  ADR). The cache is already namespaced by client, so a threshold fitted on one
  client's traffic governs that client's requests only (`V16`, ADR 0019).
- **`source` is a body field** of `POST /v1/admin/calibration`, next to the existing
  `routingAlpha` / `cacheAlpha`, rather than a query parameter. A field the chosen
  source would ignore (`routingAlpha` on a shadow fit, `client` or `judgeModel` on a
  labelled-set fit) is a `400 invalid_request`, not silently dropped.
- **A DELETE the roadmap did not list**: `DELETE /v1/admin/calibration/cache/{clientId}`,
  so a client can go back to the global row (ADR 0019's ratchet exit).
- **`fit_summary` on every new row**, labelled-set fits included, and a modelled
  spread (`modelledRateP90`) on shadow fits: the labels are purged with the decision
  tables, and the summary is what still says what a threshold rests on.
- **The prediction set left `SemanticCacheAdvisor`** for `CachePredictionSet`: the
  advisor passed Checkstyle's 500-line limit once the client lookup was added. Same
  for the service tests, split into `ConformalCalibrationServiceShadowTest`.
- **The explanation API still reports the global cache calibration** as "in force
  now"; the decision row's own `calibrationScope` says which one decided. Recorded in
  `limitations.md`.

## v4 lot D — D.2 (would the cached answer have been right?)

- **The assessment is its own table, not columns on `cache_decision`.** The cache
  decision is recorded inside the cache advisor, before the replay returns; the
  comparison happens after. Updating that row would break "decisions as persisted,
  never rewritten", so `would_hit_assessment` holds it and joins on `correlation_id`.
- **The judge call gets its own correlation id** in `request_log` (linked from the
  assessment), not the shadow request's: a second `request_log` row under the same
  id would make one request look like two.
- **An unparseable judge reply is UNSURE**, not a separate outcome: it is no evidence
  either way, and the rate excludes it like any UNSURE. A failed call is `FAILED`,
  with no verdict.
- **The judge sees the whole conversation**, not only the last turn: the cache scope
  already guarantees the context was identical, and a turn like "and in French?" is
  ungradable without it.
- **The judge runs inside the shadow concurrency limit.** A slow judge holds a permit,
  so under load it causes drops (counted) rather than unbounded work.
- **The API is `GET /v1/admin/shadow/wrong-hits`**, admin-only; the roadmap left the
  endpoint open, and D.4's `/v1/reports/shadow` will carry the rate into the report.
- **The interval is Wilson 95 % only**; no configurable level, since the API states the
  confidence on every row.

## v4 lot D — D.1 (shadow mode per client)

- **An ADR the roadmap did not plan.** Serving a shadow client's plain requests by
  pass-through breaks the `AGENTS.md` rule that the chain is the path for every request
  it can honour, so it is recorded as [ADR 0018](technical/adr/0018-shadow-mode-serves-by-pass-through.md)
  and the rule is amended. D.3's calibration ADR, announced as 0018, becomes 0019.
- **The verdict is a replay of the real chain, not a separate computation.** The
  roadmap says the gateway "computes the cache verdict and the routing verdict". It does
  so by running the request through the advisor chain with `ShadowReplayAdvisor` in
  place of the model call, so the verdicts cannot drift from the code that enforces
  them, and the cache stores the real answer exactly as it would have.
- **One decision row per kind, not two.** A shadow request the chain could have
  honoured records no `BYPASS`/`PASSTHROUGH_*` rows for the way it was served: its trace
  is the replay's, stamped `SHADOW`, and the model that served it is in `request_log`.
  A shadow request the chain cannot honour keeps its pass-through rows, stamped
  `SHADOW`, because they are also what `ENFORCE` would have done.
- **"Logged with the admin client id"** is both an INFO log line and two columns on the
  client row (`mode_changed_at`, `mode_changed_by`), the last change only. No history
  table: none of the other admin actions keeps one, and the log has every change.
- **Not planned: refusing the async endpoint and MCP `routed_chat` for shadow clients**
  (`unsupported_in_shadow_mode`). Both could only serve a shadow client through the
  chain, which would apply its decisions to it. The guard sits in the use cases, so a
  future entry point inherits it.
- **Not planned: `X-GatewAI-Mode: SHADOW`** on a shadow client's answer, so a client
  can see which mode served it.
- **The latency acceptance is met by construction and by a test, not by a figure.**
  `ShadowModeAcceptanceTest` blocks the replay and the answer still arrives; on the
  request thread shadow adds a permit, a virtual-thread start and, on a stream, one JSON
  parse per event after it is sent. No benchmark was run; the number belongs to E.2's
  overhead benchmark, which measures the pass-through path anyway.

## v4 lot C — C.4 (demo data and screenshots)

- **Mock egress only, for now.** The roadmap takes real traffic when the maintainer
  provides an endpoint and key; none was provided, so the committed images say
  `Mock egress` and their tiles show what the mock gives: no price declared and
  local models outside the emissions scope, so zero cost and "excluded from scope".
  That is the honest picture of this run, not a staged one. `scripts/screenshots.sh`
  takes a real preset with `GATEWAI_DEMO_PROVIDER` whenever there is one.
- **The explanation image leaves out the decision table.** The "why this decision"
  panel is one section: the last 20 decisions, then the explanation. Captured whole,
  it was 3,024 px high for 1,504 wide (at 2×), mostly table. The image starts at the
  prompt box; the table still appears in the dashboard, and the trace of the run is
  in the script's output.
- **Explained by prompt, not by clicking a past row.** A stored decision answers
  `PROMPT_UNAVAILABLE` for attribution and counterfactuals (only hashes are kept), so a
  clicked row would show the decision without the part the panel exists for. The
  explained prompt is one the traffic sent, with two clauses so that the attribution
  has two segments.
- **Not planned: `GATEWAI_PORT` in `docker-compose.quickstart.yml`.** The screenshot
  stack runs on `18080` so it does not collide with a dev instance or a user's
  quickstart on `8080`. Default unchanged.
- **The `playwright` library, not `@playwright/test`.** It is one capture script, not
  a test suite; the runner would add a config file and a reporter for nothing.
- **No CI job for the screenshots.** It would download a browser on every run, and an
  image diff would fail on the capture date alone. The acceptance asks for one command
  that regenerates them, not for CI to.

## v4 lot C — C.3 (quickstart on the published image)

- **Presets are Spring profiles, selected by one variable.** `GATEWAI_PRESET` sets
  `SPRING_PROFILES_ACTIVE`. `mock` already was a profile; `openai-compatible` is a new
  profile file in the jar; `ollama` has no file, because the default configuration
  *is* the Ollama one and the compose file only points it at the host. A profile
  keeps the preset usable outside compose (`SPRING_PROFILES_ACTIVE=openai-compatible
  java -jar …`), where placeholders in `application.properties` for the provider of
  every entry would have spread one preset across the default file.
- **The `openai-compatible` preset reuses the three default entries** (`local-small`
  …) rather than declaring new ones: the registry binds as a map merged across
  property sources, so new entries would have *added* to the Ollama ones, not
  replaced them. The keys keep their `local-` names, which show in the startup log;
  clients see the model ids (`/v1/models`), not the keys.
- **Not planned: startup refuses an unresolved placeholder.** Property binding keeps
  an unset `${VAR}` without a default as literal text, so the preset booted and failed
  on the first request. `EgressProviderConfiguration` now fails on `${` in a model
  id, or in the base URL or API key of a referenced instance, naming the variable but
  never the value.
- **The `ollama` preset pulls nothing by default** (`OLLAMA_PULL_MODEL_STRATEGY`
  defaults to `never` in the quickstart file only). The lot's goal is "point it at a
  model you already have"; with the application default (`when_missing`), forgetting
  the three variables would have started a ~3 GB pull into the user's own Ollama.
- **Three distinct model ids are still required** by both real presets: the registry's
  uniqueness rule is unchanged, and an Ollama with one model cannot fill the three
  tiers. Relaxing it is out of scope (the roadmap leaves the defaults to the
  maintainer); the README and the compose file say so.
- **No `init.sql`**: the vector store creates the `vector` extension, so the
  quickstart is one downloadable file. The other compose files keep theirs.
- **The timing is not from a clean machine**: 22 s was measured on the maintainer's
  workstation with fresh volumes and the images already pulled, and the README says
  exactly that. A clean-machine figure stays open.
- **The CI check covers `mock` only**, as the acceptance asks. The two other presets
  were run by hand (see the progress log) and their property resolution is
  unit-tested.

## v4 lot C — C.2 (one name, one story, docs that match the code)

- **The database name stays `greenaiproxy` in the two stacks with a volume.**
  `POSTGRES_DB` only applies to an empty volume, so a new default in
  `docker-compose.yml` or `compose.yaml` would point an existing install at a
  database that does not exist (and `.env.example`, `scripts/dev.sh` and the
  `getting-started.md` reset command follow them). The cluster stack and CI keep no
  volume and now use `gatewai`. `CHANGELOG.md` carries the upgrade note. The
  quickstart compose of C.3 is new, so it can start on `gatewai`.
- **Positioning wording**: the maintainer picked "The LLM gateway you can audit."
  The roadmap's "PostgreSQL as the only dependency" is written "its only
  *infrastructure* dependency", because the providers it routes to are
  dependencies too.
- **The MCP server is renamed `gatewai`** (was `gatewai-green-proxy`) and reports the
  jar's version through `@project.version@` instead of a fixed `0.1.0`. Not in the
  roadmap, but the server name is the one place an MCP client shows the product
  name. Its instructions no longer say "CSRD-grade": the PDF itself says it is not
  an externally assured disclosure.
- **Doc drift found beyond the roadmap's examples, and fixed**: `attribution.md`
  (embeddings "through an HTTP port", "the same local Ollama"), `features.md`
  (tools and images "refused until pass-through lands"; pass-through has shipped),
  `vllm-semantic-router-comparison.md` ("single-instance", and multi-provider and
  clustering still listed as gaps), `functional-choices.md` ("a demo/portfolio
  context"). Two other claims were tested on a live gateway and turned out wrong:
  - `api-reference.md` said streamed failures are reported inline on the SSE
    stream. A failure before the first chunk gets the ordinary error envelope. A
    failure after it ends the stream without an error event and without `[DONE]`.
    The doc now says so. Sending an OpenAI-style error event instead is a code
    change, left for later.
  - The 429 from gatewAI's own rate limiter is `{"error":"rate limit exceeded"}`,
    not the OpenAI envelope. Documented as it is, not changed: C.2 is a docs batch.
- **No configuration reference page was written.** The user path in `docs/README.md`
  points at the existing one in `routing.md` (providers, registry, failover,
  pricing) and at `application.properties`, where every property is commented. One
  page covering every `gatewai.*` property would be a doc with nothing to keep it in
  sync with the code.
- **Client compatibility says what was checked and how.** Open WebUI v0.12.0 and curl
  were run live. The SDKs (OpenAI Python, Vercel AI, LangChain) are request
  *shapes* replayed in tests, which is not a client run. C.3's tested-versions
  table will replace that section's second half.

## v4 lot C — C.1 (a release people can pull and verify)

- **arm64 is tested on a native arm64 runner, not under QEMU.** The roadmap says
  "arm64 under QEMU in the workflow" — written for a runner that only has amd64. The
  repository is public, so GitHub's `ubuntu-24.04-arm` runner is available, and it
  tests the arm64 natives (ONNX Runtime, DJL tokenizer) on real hardware rather than
  through an emulator with its own failure modes. QEMU is still used, but only to
  *build* the arm64 runtime stage (`apt-get`, `useradd`): the Dockerfile builds the
  jar on `$BUILDPLATFORM` because it is architecture-independent (both natives are
  inside it), so Maven never runs emulated.
- **The image is pushed by digest and tagged only after the smoke tests.** The
  roadmap lists the push to `:<version>` and `:latest` before the acceptance
  checks. Read literally, a failed boot would leave a broken, pullable tag. Here
  `:<version>` (and `:latest`) are added by `docker buildx imagetools create` once
  both architectures answered, and the step fails if the tag does not resolve to the
  tested and attested digest. Checked on a local registry: re-tagging an index with
  one source keeps its digest.
- **Pinning goes beyond `uses:`.** The base images and the Dockerfile frontend are
  pinned by digest in the `Dockerfile`, and BuildKit and the QEMU `binfmt` installer
  in `release.yml`: `setup-qemu-action` and `setup-buildx-action` otherwise pull
  `tonistiigi/binfmt:latest` and `moby/buildkit:buildx-stable-1`, which is the
  same hole as a tag-pinned action. Dependabot's `docker` ecosystem keeps the
  Dockerfile digests moving; the two workflow images are bumped by hand.
- **Dependabot waits 7 days** (`cooldown`) before proposing a version update. That
  was not in the roadmap. Security updates are exempt, according to GitHub's docs.
- **Action versions are at least ~2 weeks old where a choice existed**:
  `docker/login-action` v4.6.0 rather than v4.7.0 (published the day before), and
  `actions/setup-java` v6.0.1 rather than v6.1.0 (10 days). The major bumps (checkout
  v4→v7, setup-java v4→v6, upload-artifact v4→v7) were checked against each
  action's `action.yml`: every input the workflows pass still exists.
- **The rationale is quoted from what the cited page says.** The roadmap's wording
  ("the TeamPCP campaign", "an unpinned Trivy dependency") is not on
  <https://docs.litellm.ai/blog/security-update-march-2026> as read on 2026-10-24.
  That page attributes the compromise to the Trivy dependency of LiteLLM's CI
  security-scanning workflow and stolen credentials. `security.md` says that much
  and no more.
- **The version is visible at runtime.** `build-info` was added to
  `spring-boot-maven-plugin` so that `GET /actuator/info` serves `build.version`.
  The bug-report template asks for the version, and the smoke test checks that the
  tag's version reached the running jar. Without it, a user would have no answer
  except the image tag.
- **Pre-release tags** (`v0.1.0-rc.1`) are published as GitHub pre-releases, never
  move `:latest`, and may use the `[Unreleased]` changelog section. A final tag must
  have its own section, or the run stops before building.
- **The release does not rerun the tests.** It refuses a commit that is not on
  `main`, where CI runs on every push, and the image build skips tests as it always
  has. `releasing.md` asks for a green CI on the tagged commit.
- **Small hardening in the existing workflows:** `ci.yml` now declares
  `permissions: contents: read`, and every checkout uses `persist-credentials: false`.
- **`SECURITY.md` response times** (acknowledge within 7 days, assess within 30) are
  a proposal for the maintainer to confirm. Reports go through GitHub private
  vulnerability reporting, which must be enabled in the repository settings. No
  e-mail address is published.

## v4 lot B — B.6 (split pricing and an explicit currency)

- **The `_eur` names are renamed, not kept.** The roadmap left the choice open. The
  columns become `request_log.cost` / `cost_avoided` (`V13`), the domain fields
  `cost` / `costAvoided`, the metrics `gatewai_cost_total{currency,pricing_basis}` /
  `gatewai_cost_avoided_total{currency}`, and the report API fields `total_cost` /
  `total_cost_avoided`, next to `currency`. A name that says EUR over a USD figure is
  exactly the kind of wrong reading this project refuses. The report's old
  `total_cost_eur` / `total_cost_avoided_eur` stay for one release as copies, as
  `cost-per-1k-tokens` does. The metrics and the MCP tool result are renamed outright:
  no committed dashboard read the old metrics, and the MCP schema is read by an
  assistant, not by code that would break.
- **A third pricing basis value means "no price".** The roadmap lists `NONE` without
  defining it. It is a registry entry with no price at all, now the default for the
  local models: their `cost-per-1k-tokens=0.0` lines are removed, so they read *not
  priced* instead of *blended at zero*.
- **Currencies are never added up.** The roadmap asks for an explicit currency, not
  for mixed periods. A report that spans a change of `gatewai.billing.currency` has
  one total per currency, `currency` and `total_cost` are `null` in the JSON, and the
  CSV and PDF print one row per currency. Converting would need a rate source the
  gateway does not have.
- **The currency is validated once, in the `GreenAccountant` bean.** An unknown ISO
  4217 code fails startup there. The accountant stamps the currency on every metric it
  produces, so a row cannot be written without one.
- **Anthropic's cache tokens are added back to the prompt.** Not in the plan, which
  only says "read cache-read tokens". Spring AI passes Anthropic's `input_tokens` on as
  the prompt, and that excludes cache reads and writes, while OpenAI's
  `prompt_tokens` includes its cached tokens. Without the adjustment the same request
  would have a different prompt count, and so a different energy figure, depending on
  the provider.
- **Cache writes are priced at the input rate, and storage fees are not priced.**
  The roadmap only names cached input. The chain sends no `cache_control`, so it does
  not cause Anthropic cache writes. Both gaps are in `limitations.md`.
- **The example prices were fetched, not recalled.** Claude Opus 4.8 and Gemini 2.5
  Flash list prices come from the vendors' pricing pages, read 2026-10-22, and are
  quoted with their URL. They are in USD, and the comments say to set the currency
  accordingly.
- **No ADR.** The batch changes a unit and a label, not a structure. ADR 0006's
  baseline is unchanged in what it compares, only in how it is priced.

## v4 lot B — B.5 (ordered failover inside a tier)

- **The order is binding order plus an optional `priority`.** The roadmap left the
  choice open. Binding order alone is not enough: Spring Boot binds a map from every
  property source in precedence order, so entries from environment variables or a
  profile file land **before** those of `application.properties`. `priority` (lowest
  first; entries without one follow in binding order) states the order where that
  matters, and the startup log prints every tier's chain.
- **Client-side retries are off, not capped.** ADR 0017 explains the choice. It costs
  single-entry tiers their in-gateway retry on a transient 5xx/429. Finding it also
  showed what the retries were doing: Spring AI's Ollama model retried a blocking call
  10 times with a backoff of up to 3 min per attempt.
- **A real bug fixed on the way: `openai`/`openai-compatible` calls failed at 60 s.**
  The hard-coded `OPENAI_TIMEOUT` went into the SDK as the bound on the **whole** call
  (`Timeout.request`, which `read` defaults to), so any blocking or streamed answer
  longer than 60 s failed. The instance's `connect-timeout`/`read-timeout` replace it,
  with no whole-call bound.
- **`gatewai.passthrough.timeout` is removed** rather than kept beside the new
  per-instance `read-timeout`, which now bounds the same wait on the pass-through path.
  Two timeouts for one provider would disagree. B.3 introduced the property and no
  release has shipped it.
- **Health is per registry entry, not per provider instance.** The roadmap says "an
  instance is skipped". A 429 is often per model, and one model's rate limit should not
  cool down every model of its provider. A provider that is down trips each of its
  models within a few requests anyway.
- **When every entry of a chain is cooling down, the chain is tried as declared.** The
  roadmap only says "skipped for a cooldown, then probed". Skipping everything would
  turn three failures on a single-entry tier into 30 s of certain errors, even after the
  provider recovered. The cooldown reorders; it never refuses.
- **The chain's provider errors are now `UpstreamFailureException`.** Failover needed
  one vocabulary for "transient" on both paths. As a consequence, an SDK error on the
  chain reaches the client as 429/502/504 with ADR 0016's codes instead of a generic 500,
  and Ollama's as a 502 instead of a 503. The 503 row is gone from `api-reference.md`.
- **The conversation store gained `reassign`.** "The conversation follows the model
  that actually answered" could not go through `record`, whose never-downgrade rule
  keeps the recorded model at an equal tier (A.3). `reassign` moves a live record to
  another model of the **same** tier only, so a concurrent upgrade by another node
  still wins.
- **The failover counter tags model ids.** The metrics rule says model ids are never
  tags. The roadmap names `from` and `to`, and they are **registry** ids, which the
  configuration bounds. The exception is written down in `observability.md` and in the
  recorder.
- **Failovers are not in the explain API.** The roadmap asks for a trace and a metric,
  both done (`failover_event`, `gatewai_failover_total`). Adding them to
  `GET /v1/admin/decisions/{correlationId}` is left for when someone asks.
- **`JdbcConversationAffinityStore.reassign` is covered by an integration test that
  was not run here.** The `-Pit` suite needs Postgres on port 5432, which another
  project's container held at the time. The unit suite covers `reassign` through the
  in-memory store.

## v4 lot B — B.4 (pass-through, streaming)

- **A disconnect is recorded as a counter and a log line, not as a `request_log` row.**
  The roadmap says a disconnect "is recorded" without saying where. The tokens of a
  cut stream are unknown: their count only arrives in the last chunk. A row would
  hold either a zero, which reads as a measured zero, or an estimate, which this
  project does not present as data. So: a WARN log with the correlation id, and
  `gatewai.passthrough.streams{outcome}`, with `completed` and `upstream_failed` counted
  beside it so the disconnect share is a ratio.
- **The upstream is opened before the SSE response.** Not in the plan, which only
  said "relayed". Opening it on the request thread costs nothing, turns an upstream
  refusal into an HTTP error in the OpenAI envelope instead of an error inside a
  committed stream, and lets the stream carry `X-GatewAI-Cache`/`X-GatewAI-Model`,
  which the chain's streams cannot.
- **`gatewai.passthrough.timeout` bounds the first byte of a stream, not its length.**
  A five-minute cap on a whole agent turn would cut legitimate answers. The ingress's
  SSE timeout (10 min) still bounds the stream.
- **Only the usage-only chunk is dropped.** "The usage chunk is dropped" could also
  mean stripping `usage` from every chunk. A chunk with choices *and* usage (vLLM's
  continuous usage stats) is relayed unchanged: rewriting content chunks would break
  "relayed as it came" for a field clients ignore.
- **The manual coding-agent check is not done yet.** It needs the maintainer's pick of
  agent, a local Ollama model with tool support and a cloud key. B.4's code and stub
  tests are complete. The `getting-started.md` record waits for that run.

## v4 lot B — B.3 (pass-through, non-streaming)

- **What Anthropic's compatibility layer ignores is refused, not forwarded.** The
  roadmap forwards every marked request to the target's OpenAI-format endpoint.
  Anthropic's page (read 2026-10-20) documents that its layer ignores
  `response_format`, `logprobs`, `logit_bias`, audio and file parts, and requires
  `n` = 1. Forwarding those would answer a different request, which B.1 exists to
  refuse. The outbound port therefore declares, per provider type, what an endpoint
  ignores, and the service refuses those requests with a 400 before anything is sent
  or traced. Nothing is declared for `openai`, `openai-compatible` or `ollama`: their
  upstream answers for itself.
- **Upstream errors are mapped by who has to act, not all to 502.** The roadmap said
  "relayed, mapped to the OpenAI envelope under the no-leak rule". The chain maps
  every provider rejection to 502. On pass-through a 400/413/422 is usually the
  client's request (a tool schema the model refuses), so it comes back as a 400
  `upstream_rejected` naming the status. A 429 stays a 429 so SDKs back off, 401/403/404
  stay 502 (the gateway's configuration), and a timeout is a 504. The upstream body is
  never relayed.
- **`default-model` takes a registry model id, and is checked at startup.** "A
  registry id" could have meant the registry key. The model id is what a client pins
  with and what `GET /v1/models` lists, so one name works everywhere. An id the
  registry does not hold fails startup instead of failing the first tool call.
- **The accounting moved to `RequestAccounting`.** "The same code as the chain" is
  now literal: both services build one from the same collaborators.
  `ChatCompletionService` kept its constructor, so its tests did not change.
- **The pass-through routing decision carries no strategy and no config version.**
  Nothing was classified, and both values live in the infrastructure layer. A
  `CLIENT_PINNED` row records the configured strategy; a `PASSTHROUGH_*` row records
  none rather than a strategy that did not run.
- **The credential guard checks every declared `anthropic` instance**, not only the
  referenced ones. The scope boundary says "an `anthropic` instance". An unused
  subscription token in the configuration is the same mistake, waiting for a registry
  edit to become live.

## v4 lot B — B.2 (`GET /v1/models`)

- **`created` is always `0`.** The roadmap asked for a value that is stable across
  restarts. The registry records no date, and a startup time or a hash of the id
  would look like a date without being one; `0` is stable and reads as "unknown".
  `limitations.md` says so.
- **`auto` is a reserved id.** The roadmap only said `auto` means "let gatewAI
  route". A registry entry with `model-id: auto` would pin every request that asks
  for routing, so the startup check that already rejects duplicate ids now rejects
  that one too.
- **The streaming fix was not in the plan.** Testing the walkthrough showed every
  streamed response was cut short after `[DONE]`: the async dispatch that ends an SSE
  response was denied, because `ApiKeyAuthenticationFilter` only set the
  thread-local context. It now also saves it in the request attributes, which
  Spring Security reloads on that dispatch. The alternative — `permitAll()` on
  async and error dispatches — is shorter but stops authorizing them instead of
  restoring the identity.
- **The walkthrough was run through Open WebUI's API, not by clicking.** The four
  checks used the endpoints its UI calls (`/api/models`, `/api/chat/completions`,
  `/api/v1/tasks/title/completions`), against the published v0.12.0 image. It
  proves the integration end to end, but not the UI rendering itself.

## v4 lot B — B.1 (message shapes, forwarded parameters)

- **The egress options fix was not in the plan.** The roadmap asked for forwarded
  parameters to reach "each provider's options"; checking that against a stub server
  showed the cloud egress did not work at all. Spring AI 2.0's `OpenAiChatModel`
  casts the prompt's options to `OpenAiChatOptions` (a `ClassCastException` on every
  routed call to an `openai` or `openai-compatible` instance), and
  `AnthropicChatModel` swaps any other options type for empty ones — no model, no
  `max_tokens`. Only Ollama was rebuilt with native options. `DelegatingChatModel`
  now merges the request's options over **the target instance's own options** for
  every type, which also keeps its model, credentials and Anthropic's default
  `max_tokens`. The unit tests had not caught it because they mocked the provider
  models; `DelegatingChatModelWireTest` builds them as production does.
- **The seed rides on a `ChatOptions` subtype.** Spring AI has no portable seed, and
  the options are rebuilt twice before the egress (the `ChatClient` merge, the
  router). `GatewaiChatOptions` survives both — the delegating model's default
  options are of that type, and the router now `mutate()`s instead of rebuilding.
  The alternatives were a Scoped Value (not reliably bound on the streaming path's
  Reactor threads) or the advisor context (which never reaches the `ChatModel`).
- **A seed beyond 32 bits is not sent.** The OpenAI and Ollama clients take an
  `Integer`; the ingress accepts any JSON integer rather than turn a valid request
  into a deserialisation error.
- **`openai` sends `max_completion_tokens`; `openai-compatible` keeps
  `max_tokens`.** OpenAI deprecated `max_tokens` and its reasoning models reject it;
  vLLM-style servers are the ones that still expect it. `max_completion_tokens`
  wins when a client sends both.
- **A `response_format` of `text` is not marked**, nor are `n: 1`,
  `logprobs: false`, an empty `logit_bias` or empty `tools`: they ask for the
  default, which the chain already gives. Unknown part types are marked
  (`OTHER_CONTENT`) and kept with their JSON.
- **The refusal lives in two places.** The controllers refuse before anything
  starts — a stream must fail with a 400, not an SSE error event — and the use
  cases refuse too (`LlmRequest.requireServableByChain`), so a marked request cannot
  reach the chain through another caller. The OpenAI error handler now covers the
  async endpoint as well.
- **Unknown roles are a 400, and the chain no longer invents user messages.**
  `SpringAiLlmClient` used to map any unknown role to a user message; it now throws
  for anything but `system`/`user`/`assistant`, since tool roles are marked and
  never reach it. The evaluation harness's role mapping is unchanged: the dataset
  uses none of the new roles.

## v4 lot A — A.3 (conversation-sticky routing)

- **A conversation with no record is recorded too.** The roadmap records turn 1
  and updates the record on an upgrade, and floors a no-record conversation on
  max(last turn, first turn) at every turn. Recomputed at every turn, that floor
  lets turn 3 drop back below a hard turn 2, which breaks "never comes back down".
  So the `FIRST_TURN_FLOOR` decision is written as the record, and the next turn
  is `STICKY` or `UPGRADED` like any other.
- **"System messages" in the fingerprint means those before the first user
  message.** Clients that inject a system message later (a date, a retrieved
  document) would otherwise change the fingerprint mid-conversation. A first turn
  and its follow-ups see the same set by construction.
- **The router stamps the registry model id on its responses, and the cache stores
  it as `routed_model`.** The roadmap's "a turn-1 cache hit records the cached
  answer and its model" needs a *registry* id. The cache only had the provider's
  name for the model (`cached_model`), which is often a dated variant the
  registry does not know. Entries written before A.3 have no `routed_model`, so a
  hit on one records nothing.
- **Three columns on `routing_decision`, not new `DecisionReason` values.** "Each
  case distinguishable" is met by `conversation_routing` (`STICKY` · `UPGRADED` ·
  `FIRST_TURN_FLOOR`). `classified_tier` keeps what the turn alone was worth, now
  that `chosen_tier` can differ from it, and `conversation_fingerprint` lets one
  conversation be followed. `decision_reason` keeps summarising the classifier
  only, so it stays comparable with v2/v3 rows and its Micrometer tag does not
  change.
- **Retention is enforced at read, not by the purge.** A lookup ignores a record
  older than the TTL, and the upsert replaces one as if absent. The purge only
  reclaims space, so a late purge never changes a routing decision.
- **`FieldDigest` extracted from `CacheScope`.** The fingerprint uses the same
  length-prefixed encoding. `CacheScope` now delegates to it, byte for byte: a
  new test pins a scope hash computed independently of the Java code.
- **Integration tests ran against a throwaway pgvector on port 55432**
  (`SPRING_DOCKER_COMPOSE_ENABLED=false`), because another project's Postgres
  holds 5432 on the development machine. The three context-load tests that need
  Ollama on :11434 could not start there; every mock-profile integration test,
  the new store test included, passed.

## v4 lot A — A.2 (scope the cache by conversation context)

- **`hnsw.iterative_scan` replaced by a metadata index, after measuring.** The
  approved ADR 0014 said A.2 would enable `hnsw.iterative_scan = relaxed_order`
  and check it on real pgvector. The check (pgvector 0.8.3, 23,000 entries, one
  popular turn duplicated in 3,000 scopes, `PgVectorStore`'s own query) found a
  scope's entry in 3 of 20 lookups with it off, `relaxed_order`, `strict_order`
  and a raised `max_scan_tuples` alike — iterative scans cannot reach what the
  HNSW graph does not connect, and identical vectors disconnect it. A GIN
  `jsonb_path_ops` index on `metadata::jsonb` found 20 of 20 in 0.18 ms, so that
  is what shipped, and ADR 0014's consequence was rewritten with the numbers
  before it was accepted. It is created at startup by `PgVectorMetadataIndex`
  because Spring AI creates `vector_store` after Flyway runs.
- **The long-turn case is a lookup, not a bypass** (`EXACT_MATCH_ONLY` on a `HIT`
  or `MISS`), as ADR 0014 records against the roadmap's wording.
- **`stop` survives the router.** `RoutingAdvisor.reroutePrompt` rebuilt options
  keeping only temperature, max tokens and top-p. Keying the cache on `stop`
  while the model never received it would store answers generated without it, so
  `stopSequences` is now carried through — one line of B.1, pulled forward. The
  other forwarded parameters stay with B.1.
- **`user` and `stop` survive deferral.** `DeferredJobJson` now writes both;
  jobs stored earlier read back with neither. Dropping `user` there would have
  silently undone end-user isolation for asynchronous requests.
- **`CachedResponseStream` became `CachedResponses`** and `CacheLookup` was
  split out of the advisor, to keep `SemanticCacheAdvisor` under the 500-line
  Checkstyle limit; both are cohesive on their own (response plumbing, request
  description).
- **The decision panel shows the reason and a short scope id.** Not asked for by
  the batch; it is two lines, and a scope hash in the API that no screen shows
  would be traceability in name only.
- **Noticed, not fixed:** `stop` as a single string (which the OpenAI API also
  accepts) is not deserialised by `ChatCompletionRequest`, which declares a list.
  That is a request-shape question and belongs to B.1.

## v4 lot A — A.1 (measure the conversation blind spot)

- **One rate per tag, not two.** The plan asked for both metrics per tag. Each
  tag carries a fixed judgment (the labelling rules make it so), so a NO tag has no
  YES case to compute `same_context_hit_rate` on, and the reverse. The report
  prints the one that exists and a dash for the other; the overall row has both.
- **Per-tag baselines, flat keys.** `baselines.json` gains
  `conversationCrossContextHitRateMax.<tag>` and
  `conversationSameContextHitRateMin.<tag>`: a per-tag ceiling is what lets A.2
  prove each collision category closed, and an overall ceiling at 1.0 would only
  say that something is still served. The ceilings sit at 1.0 today, which checks
  nothing yet — that is the recorded "before", as the batch asked.
- **The dataset checks got their own class.** `ConversationDatasetTest` holds the
  labelling-rule, collision/paraphrase-shape and tokenizer checks;
  `EvaluationHarnessTest` only scores. The split was forced by the 500-line
  Checkstyle limit, and it also separates two kinds of failure: bad labels versus
  a regressed cache.
- **The harness maps roles itself.** `SpringAiLlmClient.toSpringMessage` is
  private; the evaluator mirrors it for `system`/`user`/`assistant`, the only roles
  the dataset uses. B.1 changes that mapping (`developer`, `tool`); if it adds a
  role to the dataset, the evaluator must follow.

## v3 lot C — C.5 (self-describing rows, region reporting)

- **Eight provenance columns, not the three the plan named.** `grid_zone`,
  `grid_intensity_g_per_kwh` and `energy_source` were the plan's list; the other five
  each answer an acceptance criterion the plan also set. `provider` makes the
  by-provider breakdown possible without resolving a model id against today's
  registry; `region_provenance` is how an export can say *for the data it is showing*
  which regions were assumed; `grid_zone_source` and `dispatch_zone` are where C.3's
  promised recorded-versus-applied distinction actually lands; `pue` names the
  overhead already inside `energy_kwh`. All nullable, so pre-`V9` rows stay readable.
- **The coefficient set is deliberately not stored.** "A row re-derives its own
  number" is satisfied for emissions (`grams_co2 = energy_kwh x
  grid_intensity_g_per_kwh`, asserted after a round-trip) and for immutability (a
  coefficient edit moves new rows only, asserted). It is *not* satisfied for energy:
  re-deriving kWh from the two token counts would need a per-row snapshot of
  prefill/decode/fixed, which is three more columns on every request. The limit is
  stated in `green-accounting.md` and `data-model.md` rather than quietly implied.
- **A pre-C.5 row comes back `UNKNOWN`, not "gateway default".** The entity only
  builds a `GreenProvenance` when at least one column is present; otherwise the row
  aggregates under `unattributed` / `unknown`. Defaulting it to the gateway's zone
  would have back-dated an attribution onto history that never had one.
- **Zones that emitted nothing stay in the breakdown.** Local egress is out of scope,
  but it served traffic; dropping its bucket would make a report look like that
  traffic never happened. It appears with 0 gCO2 under `unattributed` / `ollama`.
- **Found by reading the real PDF, not the test: the unattributed bucket was labelled
  "known".** The first implementation's region column was a binary
  assumed-or-known, so rows with *no region at all* were presented as known — the
  exact class of false claim this lot exists to remove. Now "no region attributed", in
  the PDF, the CSV and the dashboard chip, with a test per surface.
- **`EmissionsBreakdown.assumedRegions` is wrapped in `List.copyOf` on top of the
  stream's own list.** SpotBugs' `EI_EXPOSE_REP` does not recognise
  `stream().toList()` as a defensive copy, and a record accessor hands it straight
  out. One redundant copy of a list of at most a handful of zone ids.
- **No new Micrometer tags.** Region and provider would be tempting as metric
  dimensions, but zone cardinality is operator-controlled and a bad config would
  multiply every `gatewai_*` series. Reporting reads the table instead.

## v3 lot C — C.4 (a sourced energy estimate)

- **The scalar became a value object, not three loose fields.** `ModelDefinition`
  now holds an `EnergyProfile` (prefill, decode, fixed, source, overhead flag), which
  is where the C.1 invariant moved: an unaccounted profile with any non-zero
  coefficient throws, a negative coefficient throws, and an omitted source is derived
  from the coefficients. Config follows the same shape — C.1's flat `energy-source`
  became `energy.source` — so the five settings that belong together bind together.
  `EvalConfig`'s registry parser had to switch from `lastIndexOf('.')` to
  `indexOf('.')`, since the property path is now nested.
- **A fifth field earned its place: `energy.includes-datacenter-overhead`.** Google's
  published figure is full-stack (accelerator + host + idle + datacenter overhead),
  EcoLogits' parametric one is GPU-level. Multiplying the first by PUE counts cooling
  twice; not multiplying the second understates it. Deriving the answer from
  `EnergySource` was tempting and wrong — a vendor is free to publish an IT-only
  number — so the boundary is declared, defaults to `false` (PUE applies, the
  overstating direction), and is verified live: a `pue=1.5` provider serving a
  full-stack entry still books exactly 0.00024 kWh.
- **`DEFAULT_PUE = 1.2` rather than 1.0.** C.2 deliberately left an undeclared PUE
  null; C.4 had to decide what null costs. 1.0 would claim a datacenter with zero
  overhead — the C.1 mistake in a new place — so the default is the top of
  EcoLogits' published 1.09–1.20 per-provider range, cited in the constant's javadoc.
- **`account(...)` takes two `ModelSite`s and a `TokenUsage` instead of eight
  scalars.** The honest signature after C.3 + C.4 would have been (used, baseline,
  promptTokens, completionTokens, usedIntensity, baselineIntensity, usedPue,
  baselinePue, cacheHit). Grouping "a model and the conditions it ran under" is what
  the domain actually means, and it is what C.5 will persist per row.
- **`fixed` is 0 for the modelled example, on purpose.** EcoLogits' only non-token
  term is proportional to generation latency (~2 % of the GPU term at 10 s), so there
  is no latency-free constant to put there. Inventing a reference latency to fill the
  field would be false precision; the field exists for vendor per-prompt figures,
  where it is the entire number.
- **Mistral's LCA is cited and deliberately unused.** 1.14 gCO2e per 400-token
  response (ADEME + Carbone 4, ISO 14040/44) is *emissions*, not energy, and includes
  embodied impacts that sit outside lot C's location-based Scope 2 boundary.
  Back-converting it to kWh through an assumed grid intensity would be arithmetic
  laundering, so `green-accounting.md` explains why it is not a coefficient.
- **Two findings from reading the sources rather than recalling them.** EcoLogits'
  *current* fit is per-output-token on an H100 at batch 64 with an exponential batch
  term (α 1.17e-6, β −1.12e-2, γ 4.05e-5) — not the 0.4-era A100 linear fit — and its
  request energy multiplies per-GPU token energy by the **number of GPUs the model's
  memory requires** (60 for ~2T parameters at 16 bits). That multiplier is why the
  shipped modelled figure lands ~10× above Google's measured median-prompt number,
  which the doc states rather than hides.

## v3 lot C — C.3 (resolve the intensity per request)

- **The avoided figure's baseline is now priced at its own grid, which the batch did
  not ask for.** C.3 as planned fixes the intensity of the *served* model. But
  `GreenAccountant` used one intensity for both sides, so "what Claude would have
  emitted" was computed at the grid of the local box that actually answered — the
  same wrong-grid error, one step removed, and it survives into every avoided-CO2
  headline. `account(...)` gained a second intensity parameter (the single-intensity
  overload stays for callers with no region information). Measured live: a local
  request's avoided figure is 0.0245 gCO2 at Anthropic's 350, not 0.0161 at the
  gateway's 230.
- **`operatorControlled` is derived from the provider type, not configured.** The
  plan says the dispatch zone overrides the region only "for providers the operator
  controls", without saying how the gateway knows. Adding a fifth property would put
  the question to the operator twice; instead the adapter derives it — self-hostable
  type (`ollama`, `openai-compatible`) **and** not an explicitly `assumed` region.
  That second half is what keeps a hosted OpenAI-compatible endpoint (OpenRouter)
  out, using config the operator already writes, and declaring nothing keeps the
  default local setup controlled — which is what carbon-aware dispatch has always
  assumed. An unknown provider is never controlled.
- **This widened C.2's `ProviderRegions` port**: `findByProvider` now returns an
  entry for **every declared instance**, with a null region when none was declared,
  because `operatorControlled` is meaningful for an instance that declared no region
  (the zero-config Ollama case). C.2's "absent rather than defaulted" test became
  "present, but declares no region"; the fallback behaviour it protected is
  unchanged — `isDeclared()` now carries it.
- **`GATEWAY_DEFAULT` resolves to a null zone rather than to a zone id.** Naming the
  gateway's zone (the obvious candidate being
  `gatewai.carbon.electricity-maps.zone=FR`) would have silently changed every
  non-attributed request from the flat 230 to `zone-intensities.FR=56`, i.e. a
  behaviour change smuggled in under a refactor. The resolver says "no attribution"
  and the caller uses `gramsCo2PerKwh()`, exactly as before. C.5 stores the source,
  so a row still explains itself.
- **`CarbonZoneResolver` lives in `domain/model` and takes plain values**, not the
  two out ports — ArchUnit's onion rule forbids a domain *model* from reaching the
  ports package (same constraint that shaped `ReportAggregator` in C.1). The service
  gathers provider + mapped zone + dispatch zone; the domain owns only the
  precedence. No new adapter package, so `ArchitectureTest` needed no change, which
  the plan expected it might.
- **`resolveZone` is package-visible on `ChatCompletionService`** so a test can
  assert the *recorded-not-applied* dispatch zone. Nothing persists it until C.5, and
  inventing a metric or a log line for it now would be a second surface to migrate.

## v3 lot C — C.2 (region and PUE on the provider instance)

- **The two out ports landed in C.2, not C.3.** The batch as planned only adds
  properties; properties nothing reads are dead config, and the acceptance criteria
  ("an unknown region logs once, falls back") are not testable without a consumer.
  So `ProviderRegions` and `CloudRegionZones` (domain out ports) plus their adapters
  ship here, and C.3 is left with what it is actually about: the resolution chain and
  the recorded-versus-applied distinction. `ArchitectureTest` needed no new package —
  both adapters live in already-declared ones (`infrastructure/llm`,
  `infrastructure/carbon`).
- **The shipped `region` for Anthropic and OpenAI is `US-MIDA-PJM`, not `US`.** The
  plan's example used `region=US`, which reads as more honest at the right
  granularity — but `US` is an *aggregate* zone in ElectricityMaps with
  `tier: null` and 60 subzones, so it has no live intensity to fetch (checked against
  `/v3/zones` on 2026-09-13). A region that cannot be priced live would quietly
  disable the live provider for every cloud call. PJM is where the largest
  concentration of US-East cloud capacity sits, it is `TIER_A`, and the provenance
  label says `assumed` out loud. `gatewai.carbon.zone-intensities.US-MIDA-PJM=350`
  ships with it so the offline default is not Europe's number.
- **A value already shaped like a zone id is passed through verbatim**, which is what
  makes `region=FR` and `region=US-MIDA-PJM` work without a mapping entry. The cost
  is a limit stated in `green-accounting.md` and pinned by a test: a *mistyped* zone
  id is indistinguishable from one the gateway has not heard of, so it is taken at
  face value and the intensity provider falls back for an id it cannot price. C.5's
  stored zone is what makes a wrong one visible after the fact.
- **Asymmetric failure modes, on purpose.** A missing region only **warns** (the
  zero-config promise: boot must not depend on carbon configuration), while
  `pue < 1.0` **fails the context** naming the property — that is not a missing value
  but an impossible one. Both verified on a real boot.
- **PUE is carried, not applied, and a missing one stays `null` rather than becoming
  1.0.** Defaulting to 1.0 would silently claim a datacenter with zero overhead,
  which is the C.1 mistake in a different place. What an absent PUE costs is C.4's
  decision, where the energy figure is actually computed.
- **The built-in table is deliberately small (37 regions) and does not include
  Bedrock/Azure OpenAI model-region aliases.** Those endpoints are configured as
  `openai-compatible` instances with the operator's own region, which is `KNOWN` —
  the case that needs no table.

## v3 lot C — C.1 (local egress out of scope)

- **The harness's carbon-savings baseline was made conditional instead of being
  lowered.** Booking local egress at zero takes `gramsCo2SavedRatio` to 0 on the
  shipped registry, which failed `savingsMeetBaseline` (floor 0.35). Lowering the
  floor would have deleted the guard; so `SavingsEstimator.Estimate` now reports
  `carbonAccounted()`, the floor is asserted only when it holds, and otherwise the
  test asserts the opposite — that **no** saving is computed from unaccounted
  models. The value in `baselines.json` is untouched. The case this protects is not
  the default but a *mixed* registry: an accounted premium baseline over
  unaccounted local tiers would have printed a **100 % carbon saving** simply
  because the cheap tier is unmetered, which is the false claim C.1 exists to stop.
  `report.md` prints `not determinable` with the reason instead of a percentage.
- **The avoided figure is labelled too, which the batch did not ask for.** C.1
  requires a footnote where an excluded actual sits next to a *non-zero* avoided
  figure. But the avoided number comes from the same coefficients, so when part of
  the activity is unaccounted it is not complete either — the CSV and PDF therefore
  suffix the avoided metric as well (`basis excluded from scope for N inference(s)`)
  and the dashboard replaces the gCO₂ KPI with "excluded from scope" when nothing
  at all is accounted. A test asserts no CO2-unit row in an all-excluded CSV export
  reads as a bare zero, and that row was the one that would have.
- **Exclusion is derived from the current registry, not from the row.**
  `RequestLog` has no `energy_source` column until C.5, so `GreenReportService`
  resolves the label per served model id through `ModelRegistry`, and a model that
  has left the registry resolves to **accounted** (never silently dropped from the
  totals). Asserted in `GreenReportServiceTest`, documented in
  `green-accounting.md`, and closed by C.5.
- **`ReportAggregator` takes a domain `EnergySourceLookup`, not the `ModelRegistry`
  port.** ArchUnit's onion rule forbids a domain *model* depending on a domain
  *service* (the ports package), and the aggregator is a model. A one-method domain
  interface keeps it dependency-free; the lambda that reads the registry lives in
  the application service, where the port belongs.
- **The `NOT_ACCOUNTED` + non-zero-coefficient combination fails fast rather than
  being normalised to zero.** Silently zeroing a configured number hides an
  operator mistake; `ModelDefinition`'s compact constructor throws with the offending
  key and value. The mirror case is a convenience and not a claim: omitting
  `energy-source` derives it (`0` → `NOT_ACCOUNTED`, else `MODELLED`), so zeroing a
  coefficient cannot accidentally keep a "modelled" label.

## v3 lot B — B.5 (prove it, then say it)

- **`NodeIdentity` went into the domain, which needs justifying.** Two adapters
  need the same string — the deferred-job store writes it to `claimed_by`, the
  metrics adapter publishes it as the `instance` tag — and ArchUnit forbids one
  adapter depending on another, correctly. The alternatives were duplicating the
  `host:pid` fallback in both (two sources for one value, free to drift) or an
  untyped shared bean (the same coupling with the compiler switched off). A
  framework-free value object in `domain/model` is the honest place: the point of
  the class is precisely that the two names must be one name.
- **The scenario is a script, not a JUnit test.** The plan allowed either. A test
  would need the compose stack up before the JVM that asserts against it, which is
  orchestration JUnit is bad at and `docker compose` is good at — and the artefact
  worth having is one a reader can run and watch. It exits non-zero, so CI can run
  it later without rewriting it.
- **Checks are written so they can fail.** Three of them were rewritten after the
  first green run, because they would have passed without the mechanism: counting
  purge log lines passes with no gate at all (the second node finds nothing to
  delete either way), so the lock is taken from `psql` instead; the rate-limit
  check budgets the greedy refill instead of demanding `allowed == limit`; and
  which node ran which job is *reported*, since it is emergent, with "exactly once"
  asserted from `request_log` instead.
- **`set -o pipefail` plus `grep -q` is a trap.** `grep -q` exits on the first
  match, killing `curl` with SIGPIPE, and under `pipefail` the pipeline reports
  that failure rather than the match. The metrics check failed against an endpoint
  that visibly carried the tag. Replaced with `grep -c`, which reads to the end.
- **A `LOGGING_LEVEL_` environment variable cannot name a class.** Relaxed binding
  lowercases the property, and `...persistence.advisoryleaderlock` is not
  `...persistence.AdvisoryLeaderLock`. The DEBUG level had to go on the package.
  Worth writing down because the failure is silent — the variable is accepted and
  simply does nothing.
- **The two nodes' concurrent cold start never actually raced**, in three attempts.
  Both booted, exactly one admin was seeded, and the second node took the idempotent
  path each time because the first had already committed ~1 s earlier. The
  criterion's *outcome* is verified; the *mechanisms* are covered deterministically
  by the unit tests and by B.4's `psql`-held-lock run. Said plainly rather than
  presented as a reproduced race.

## v3 lot B — B.4 (leader-gated scheduled work)

- **Transaction-scoped lock, not session-scoped.** `pg_advisory_lock` is the
  better-known one and it is the wrong one here: it must be released by hand, so a
  node killed mid-job holds it until its connection is reaped, and "one node died"
  becomes "nothing runs any more". `pg_try_advisory_xact_lock` is released by the
  commit, the rollback, or the connection dying. The consequence is that the job
  runs **inside** the lock's transaction — noted in the class, because a future job
  writing through a different `DataSource` would silently fall outside it.
- **Lock ids are declared in an enum, not hashed from a job name.** Hashing is
  shorter and has a failure mode nobody sees coming: two jobs colliding on a key
  silently serialize against each other, and the bug only appears when a third job
  is added. `LeaderTask` makes adding a gated job a decision someone took, the same
  discipline ArchUnit applies to adapter packages. Ids are namespaced by
  `"gatewai".hashCode()` — specified by the JDK, so it is stable forever — so
  another application sharing the database cannot collide either.
- **The admin seeding is gated too, which the plan did not ask for.** B.4's third
  criterion only requires that the unique-constraint race not fail a startup. That
  fixes the *configured-key* mode; it does nothing for the *random-key* mode, where
  two nodes generate two different keys, break no constraint, and produce two
  admins with two "copy this now" log lines. The lock is what makes that one admin,
  and it costs three lines given the abstraction now exists. Both defences ship
  because they cover different failures.
- **The constraint catch sits at the transaction boundary, not around the insert.**
  The first version wrapped `repository.save(...)`, which reads as the obvious
  place and would never have fired: the insert joins the lock's transaction, so the
  violation surfaces at **commit**, out of `runIfLeader`. Caught one frame further
  out instead, with the reason written next to it.
- **The gate was verified by holding the lock from `psql`, not by watching two
  nodes.** The natural experiment is worthless here — a second node purging after
  the first finds nothing to delete, so "only one node logged a purge" is equally
  consistent with no gate at all. Taking the lock from an outside session makes the
  skip observable, and makes the two sides agreeing on the lock id part of the
  evidence rather than an assumption.
- **`LeaderLock` stays in `infrastructure/persistence`, not in a domain port.**
  Same reasoning as B.3's rate limiter: it coordinates infrastructure, no use case
  ever calls it, and a domain port for "am I the one who should run this" would be
  an abstraction the domain never uses.

## v3 lot B — B.3 (distributed rate limiting)

- **`SELECT … FOR UPDATE`, not the advisory-lock strategy.** The plan offered
  either. Bucket4j's advisory-lock proxy manager keys on a `bigint`, so a string
  client id would have to be hashed to 64 bits — and a hash collision there does
  not fail, it silently merges two tenants' quotas. Row locking takes the id as it
  is (`PrimaryKeyMapper.STRING`). Deliberately **no** `SKIP LOCKED` either, unlike
  B.2's claim: two requests from one client *must* queue on the same counter.
- **The default store stays `memory`.** The plan's wording ("move Bucket4j to a
  Postgres-backed store … keep the in-memory implementation behind a property")
  reads as making Postgres the default. The measurement argued the other way:
  3.8 ms p95 per limited request against 21–24 µs, on a single node that is
  *already correct* without it. Most self-hosted deployments are that single node,
  and paying a row lock on every chat request to protect the ones that scale out
  without reading the docs is the wrong trade. The cost of the choice is stated
  four times over (`security.md`, `clustering.md`, `limitations.md`, the property
  comment) and B.5's two-replica compose sets it.
- **`RateLimiter` became the interface and the old class was renamed.** The
  acceptance criterion asks that the single-node tests still pass *unchanged*. They
  do, assertion for assertion; the one edit is `new RateLimiter(...)` →
  `new InMemoryRateLimiter(...)` in the fixture, plus the class rename that the
  `{Class}Test` convention then requires. Keeping the old name on the in-memory
  implementation to avoid touching two lines would have left the codebase with a
  `RateLimiter` that is one of two limiters.
- **The limit and the `Retry-After` are shared statics on the interface.** Not
  tidiness: with two stores, "60 requests per minute" and "round the wait up to at
  least a second" must have exactly one definition, or the two paths drift into
  enforcing subtly different things and the difference only shows up in production.
- **The persisted-bucket trap was found by asking, not by failing.** A stored
  bucket carries the bandwidth it was created with, so editing
  `requests-per-minute` would have been a setting that silently did nothing until
  the rows were deleted. Fixed with an implicit configuration replacement whose
  *version is the limit itself*, so any change to the number replaces the stored
  config. `ADDITIVE` inheritance over `PROPORTIONALLY`: an operator raising a limit
  because clients are throttled wants the headroom now, not after a refill window.
  Both directions verified — including accidentally, when a bucket left over from a
  100 000/min latency run started a 6/min node with zero tokens.
- **The limiter fails open.** A rate limiter whose bookkeeping is unavailable
  should not convert that into an outage. Nearly unobservable in practice: API-key
  auth reads the same database one filter earlier.
- **It stays in `adapter/in/web`, with a `DataSource`, rather than going through a
  domain out port.** Every other persistence adapter in this project sits behind a
  port in `infrastructure/persistence`, so this is a real inconsistency. The
  alternative was a domain port whose contract is "consume a token from a bucket" —
  a token-bucket abstraction in the domain that no use case ever calls, wrapping
  bytes whose layout belongs to a library. Rate limiting is transport policy; it
  lives with the filter that applies it, and the schema is still documented in
  `data-model.md` like everything else.
- **`ObjectProvider` for both the `DataSource` and the `MeterRegistry`.** Injecting
  them directly broke all eight `@WebMvcTest` slices that import `SecurityConfig`
  and have neither. Resolving the DataSource only on the Postgres branch, and falling
  back to a throwaway registry, keeps a filter-chain test about the filter chain.

## v3 lot B — B.2 (persist deferred jobs)

- **`findQueued()` was removed from the port, not supplemented.** The plan says
  "claim with `SELECT … FOR UPDATE SKIP LOCKED`", which could have been a new
  method beside the old one. Leaving `findQueued()` in place would have left a
  correct-looking way to read the queue and then write each status — two
  operations, and with two workers a race both of them win. The port now only
  hands out jobs one claim at a time, so the unsafe pattern is not expressible.
- **One job per claim, not a batch.** The obvious reading of "claim" is "claim the
  next N". It has a bug: the lease of every job in the batch starts when the batch
  was taken, so the last job of a slow batch can have its lease expire before it
  begins, and be requeued while it is still waiting its turn. Claiming one at a
  time makes the lease start when the work does, lets two workers interleave on one
  queue instead of splitting it into blocks, and keeps `job-lease-ms` a statement
  about one completion. The per-tick bound moved to the loop
  (`gatewai.dispatch.max-jobs-per-tick`), where it belongs — it exists so one node
  cannot monopolise a full queue, not to size a lease.
- **The claim is two statements, not `UPDATE … RETURNING`.** A native
  `SELECT id … FOR UPDATE SKIP LOCKED LIMIT 1` followed by a JPA load-and-mutate of
  that locked row, inside one transaction. `UPDATE … RETURNING` would be one round
  trip, but it takes the entity out of JPA's hands and needs its own row mapping;
  the extra `findById` hits a row this transaction already holds a lock on. The
  statement that has to be exactly right is spelled out in SQL, which was the
  priority.
- **The JPA store lives in `infrastructure/persistence`, not
  `infrastructure/dispatch`.** The in-memory one it replaces was in `dispatch`.
  Every `@Entity` and Spring Data repository in this project is in `persistence`,
  and `data-model.md` documents the schema from there; splitting the JPA
  conventions across two adapter packages to preserve the old file's address would
  have been the worse trade. `dispatch` keeps what is actually about dispatching:
  the worker, its properties and its scheduling.
- **A completion writes columns, not rows.** `claimed_by` and `lease_expires_at`
  are not in the domain `DeferredJob` — they are about running the queue, not about
  the job — so saving a completed job merges onto the existing row instead of
  replacing it. Otherwise the write that finishes a job would erase the record of
  which node ran it. Same discipline as B.1's config writes, for the same reason.
- **`DeferredJob.running(zone)` survived, and is used by the entity.** The
  `RUNNING` transition moved out of the application service (where it was a
  separate, non-atomic write) into the claim. Rather than re-implement the
  transition in the entity, `claim()` calls the domain method and then adds the
  lease columns: one definition of what entering `RUNNING` means, used in
  production rather than kept alive by tests.
- **B.4's open question about the dispatch worker is answered here.** The plan
  leaves "leader-gated or `SKIP LOCKED`" to be chosen. `SKIP LOCKED`, with no gate:
  a leader lock would elect one dispatcher and idle the rest, which is the opposite
  of what a shared queue buys. Recorded in the B.4 section so the batch does not
  re-open it.
- **Prompt retention is named, not solved.** The queue now persists prompts in
  clear text, which the heap-based store did not, and nothing purges them. Adding a
  retention worker was in reach but is not B.2's scope, and it would need the
  leader gating B.4 is about. It is written down in three places instead of being
  smuggled in as a bonus.

## v3 lot B — B.1 (persist and propagate the routing config)

- **B.0 shipped with B.1 instead of on its own.** The plan makes B.0 a separate
  writing batch. Its output is `clustering.md`, and that file is also where B.1's
  propagation window, counter semantics and failure modes belong — writing the
  inventory first, then immediately rewriting one of its rows plus adding three
  sections, would have been two commits describing one state of the code. The
  inventory is complete and every row names the batch that owns it, so the lot's
  acceptance criterion is still checkable row by row.
- **The two writers are column-scoped, which the plan did not ask for.** The plan
  says "`RoutingConfigPort` gains a persistent implementation". The obvious shape
  is one `save(config, band)`, and it has a bug: a node's cached copy can be a
  poll interval stale, so a rules edit on node A written from that copy would
  silently revert a band edit made on node B a second earlier. `saveConfig` and
  `saveCascadeMarginBand` each touch only their own columns, under
  `SELECT … FOR UPDATE`. The cost is that one `PUT` produces two revisions, which
  is visible in the logs and harmless — the second write carries the final state.
- **The seed is `INSERT … ON CONFLICT DO NOTHING`, not a caught constraint
  violation.** The first draft was "check absent, insert, catch the violation,
  re-read". Worse in two ways: a JPA merge of an entity with an assigned id turns
  into an *update* when the row exists, so the loser of a concurrent first start
  would have overwritten the winner's configuration with its own defaults — the
  exact divergence the batch removes — and the recovery needed a second
  transaction to survive the rollback. One native statement makes losing the race
  a no-op with nothing to catch. Verified in psql: `INSERT 0 0`, winner intact.
- **The defaults are not seeded by the migration.** They live in
  `ClassifierProperties` and `application.properties`, bilingual route examples
  included; duplicating them in `V6` would have created two sources for one set
  of values with nothing keeping them equal. The first node to start writes them
  instead.
- **`@PostConstruct`, not `ApplicationRunner`, for the initial read.** Runners fire
  after the web server is accepting connections, which leaves a window where
  requests route on defaults the cluster has already replaced. Failures propagate
  and stop startup, which changes nothing operationally: `ddl-auto=validate`,
  Flyway and `AdminSeedRunner` already make this database a boot requirement.
- **`PersistentRoutingConfigPort` decorates `ClassifierRoutingConfigAdapter`
  rather than replacing it.** The plan's wording — "the in-memory adapter becomes
  a per-node cache over it" — reads as a rewrite of that class. Keeping it a
  separate `RoutingConfigPort` and marking the new one `@Primary` costs one
  annotation and buys a unit-testable write-through with no database, plus an
  obvious fallback for a future single-node mode.
- **The change counter's per-node semantics were measured, not assumed.** The plan
  asks that `gatewai_routing_config_changes_total` increment once per node per
  change. It does (1.0 on each of two nodes for one edit) — but only on a node
  that has *observed* the previous version, because the tracker recomputes on the
  request path. A node serving no traffic between two edits counts nothing. That
  qualifier is now next to the drift panel in `observability.md`.

## v3 lot A — A.5 (native image, docs, ADR)

- **The embedding hints live in `infrastructure/llm`, not in the web package.**
  The plan says "extend `NativeRuntimeHintsTest`", which sits in
  `adapter/in/web` alongside the DTO hints it covers. Putting ONNX resource
  patterns there would have made the web adapter the home of an infrastructure
  concern for no reason other than the test's address. `EmbeddingNativeRuntimeHints`
  is imported by `EmbeddingConfiguration` and tested by a sibling
  `EmbeddingNativeRuntimeHintsTest`; both hint sets keep the same shape.
- **The resource hint embeds the model in the binary, and that is a choice with
  a way out.** Registering `onnx/**` puts ~130 MB inside a native image. The
  alternative — `file:` URIs and the model shipped beside the binary — is
  documented in [`technical/native.md`](technical/native.md) rather than
  configured by default, because the default should be the one that works
  without extra deployment steps.
- **JNI reachability is declared, not proven, and the docs say so.** The
  `ai.onnxruntime` types the runtime instantiates from native code are
  registered by name, but only a GraalVM build can show that set is complete.
  Native status stays *native-ready, not validated* — v3 lot A added hints and a
  test, not a claim.
- **The drift sweep found more than the three known items.** `overview.md`, the
  vLLM comparison, `observability.md` and `README.md` still described embeddings
  as an Ollama concern, and `SPRING_AI_OLLAMA_BASE_URL` was still exported by
  CI, `scripts/dev.sh` and the plug & play compose for an auto-configuration
  A.1 excluded. Removed; `dev.sh` now passes `OLLAMA_BASE_URL`, which is the
  variable the egress provider actually reads.

## v3 lot A — A.4 (fixtures, baselines, calibration)

- **A latent bug from A.1, found by running the acceptance rather than assuming
  it.** `SpringAiTextEmbedder` still read `${spring.ai.ollama.embedding.options.model}`
  — a property A.1 deleted — so it resolved to `"unknown"` and stamped that on
  every calibration it fitted. The damage is subtle and exactly the kind this
  project cares about: staleness compares the stored model id to the current one,
  and `"unknown" == "unknown"` means **a calibration fitted on another model would
  have looked current forever**. Fixed to read `gatewai.embedding.model-id`, with
  a test (`InProcessEmbeddingModelTest.embedderReportsTheShippedModelId`) that
  fails if the provenance ever degrades to the default again.
- **`route-similarity-threshold` 0.60 → 0.25, chosen from a sweep, not from the
  calibrated value.** The sweep plateaus at 80–82 % between 0.15 and 0.30 and
  collapses above 0.35; the conformal fit lands independently at 0.2221, which
  corroborates the plateau. 0.25 sits **mid-plateau rather than at the argmax**
  (0.22 and 0.30 both score 82.0 %): this constant is the *fallback* used when no
  calibration is in force, and tuning a fallback to the peak of one labelled set
  is the mistake calibration exists to correct. It also keeps a few hand-overs
  (7 per 100) rather than routing everything by embedding, which preserves the
  designed escape hatch for prompts unlike any route.
- **The cache threshold stayed at 0.92 while the routing one moved.** Both are
  model-scale constants, but they are not the same kind of choice: the cache errs
  toward refusing, and on the new model 0.92 refuses *more* (FN 45.5 % → 61.4 %)
  while serving *fewer* wrong answers (FP 16.1 % → 14.3 %). Moving it would have
  bought hit rate with wrong answers, which is the trade this cache is documented
  not to make. The cost is recorded rather than hidden: 13 % hit rate calibrated,
  against 22 % on the old model.
- **Two baselines were loosened, which the plan says needs a justification.**
  `cacheFalseNegativeRateCalibrationMax` 0.57 → 0.66 and
  `cacheFalseNegativeRateTestMax` 0.48 → 0.64, because the same fixed threshold
  refuses more on the new model. The false-positive ceilings **tightened** in the
  same commit (0.21 → 0.15 and 0.18 → 0.16), which is the other half of that
  trade; the note is in `baselines.json` itself so the next reader finds it where
  the numbers are.

## v3 lot A — A.3 (model selection)

- **No `optimum-cli` export.** The plan says to export the candidates with
  `optimum-cli`; the measurement used the **pre-exported int8 ONNX** from the
  `Xenova/*` HuggingFace repos instead. It is the same artifact — an int8 export
  of the same checkpoint — without adding a Python/torch toolchain to a Java
  build, and it made the three candidates comparable within one session. If a
  future candidate has no published ONNX export, the toolchain comes back.
- **`multilingual-e5-small` was scored without its `query:` / `passage:`
  prefixes**, because that is how this gateway would run it: nothing in the
  cache advisor or the classifier prefixes text, and adding asymmetric prefixes
  would break ADR 0007's shared-vector assumption. The measurement is therefore
  of *the configuration we could ship*, not of the model's published ceiling.
  Stated in [`technical/evaluation.md`](technical/evaluation.md) so the number is
  not mistaken for a benchmark score.
- **The provisional model won, so nothing was re-recorded twice.**
  `paraphrase-multilingual-MiniLM-L12-v2` is confirmed on the numbers, not kept
  by inertia: 82.0 % calibrated routing against 73.0 % (EN-only MiniLM) and
  81.0 % (e5). The losing models were deleted from the tree after scoring.
- **The measurement runs left the tree on the committed v2 fixtures, on
  purpose.** Scoring a candidate means re-recording fixtures; after the last run
  the working copy was restored with `git checkout -- src/test/resources/eval/fixtures`
  so the re-record stays a **deliberate act in A.4**, as the plan asks. The
  harness is therefore still red on the model-mismatch assertion at the end of
  A.3, exactly as it was at the end of A.1.
- **Two findings handed to A.4 rather than fixed here.** The shipped
  `route-similarity-threshold=0.60` belongs to `nomic-embed-text`'s scale and
  hands 88 of 100 prompts to the heuristic on the new model (calibrated
  threshold: 0.2221); and α = 0.10 now costs 88.6 % cache false negatives. Both
  are configuration defaults that change `routing_config_version`, so they must
  move **before** the fixtures are recorded, not after — which is A.4's first
  step, not A.3's last.

## v3 lot A — A.2 (dimensions and vector schema)

- **`schema-validation=true` was tested as a default and rejected.** It looks
  like the fail-fast guard this project favours, and on an existing 768-wide
  table it is: startup dies with `Actual vector dimensions is 768, required
  vector dimensions is 384`. But Spring AI validates **instead of** creating, so
  the same flag fails a *fresh* install with `Table vector_store does not exist`.
  It ships commented in `application.properties` as a pre-flight check, and the
  default stays `initialize-schema=true` with no validation.
- **The silent-degradation path is now documented because it was reproduced.**
  Booting at 384 against a 768 table starts cleanly and answers every request;
  the cache simply never works again. Worth writing down precisely: the advisor
  catches the lookup error, traces `outcome = ERROR`, and returns before
  `cacheStore`, so the table does not grow either. The trace is what makes this
  detectable, which is a v2 batch 2 feature paying off in a v3 upgrade.
- **The full-stack acceptance run skipped the Ollama container.** The criterion
  says `docker compose -f docker-compose.yml up --build`; the image was built
  from that file, but the stack was started as pgvector + gateway with
  `--no-deps` and the `mock` profile. What A.2 is about is the **cache at 384
  from a jar-packaged model**, and starting Ollama would have added a ~3 GB
  chat-model pull that tests nothing here. Verified in that run: `vector(384)`,
  the HNSW cosine index, MISS→HIT, and the jar→`/tmp` model copy on a non-root
  user. Chat egress through the containerized Ollama is unchanged from v1 and
  covered by the plug & play stack.

## v3 lot A — A.1 (in-process ONNX embedding)

- **`dimensions=384` landed in A.1, not A.2.** A.1's own acceptance criterion is
  a completion "with cache + routing running", and the cache cannot store a
  384-dim vector in a table declared at 768 — the two are one change or neither
  works. A.2 keeps what it is actually about: the **upgrade path** for an
  existing 768-dim database, verified on real data, and the fresh-stack check.
- **DJL's PyTorch engine and model-zoo are excluded in `pom.xml`.** Not in the
  plan; found by watching the first test run download `libtorch_cpu.so` and
  friends (~250 MB) from `publish.djl.ai`. Inference is ONNX Runtime and DJL is
  only here for the tokenizer, so the engine is dead weight — and a network
  round trip on the very path this batch takes offline. Verified: the five
  embedding tests pass with both excluded.
- **The bundled `all-MiniLM-L6-v2` inside `spring-ai-transformers` is unusable.**
  Its `model.onnx` is a **133-byte Git LFS pointer**, and the auto-configuration
  defaults point at GitHub URLs, so the "bundled" default is a 90 MB download at
  first start. That is what forced shipping our own resource, and it is why
  `InProcessEmbeddingModelTest` asserts the committed files are megabytes rather
  than pointers.
- **The provisional model is multilingual, and it is fetched rather than
  committed.** The plan said not to default to `all-MiniLM-L6-v2`; measured int8
  exports are 22.9 MB (MiniLM, EN-only) against 118.3 MB for both multilingual
  candidates, which is over GitHub's 100 MB per-file limit. EN/FR from the first
  batch was worth more than a small repository, so the model is a **build-time
  dependency**: `download-maven-plugin` fetches it at `generate-resources`
  against a pinned SHA-256, into the classpath output, cached in `~/.m2`.

  **This replaced an earlier decision, and the reversal is the interesting
  part.** The batch first tracked the model with Git LFS. That is what the
  choice looked like before anyone priced it: GitHub Free allows **1 GB of LFS
  bandwidth per month, account-wide**, and at 135 MB per fetch with two CI jobs
  per push, the quota is gone after three or four pushes. The push that failed
  (a 112.8 MB blob committed before `git-lfs` was installed) forced the question
  early enough to answer it properly. The five lot-A commits were rewritten so
  the blob never entered the pushed history.
- **`EvalFixtureRecorderTest` lost its `integration` tag.** It needed Ollama;
  it now builds the same in-process model the application ships, from the same
  properties, so it needs no infrastructure at all. What kept an automated run
  from rewriting fixtures was never the tag but the `-Deval.record=true` gate,
  which stays. The command is now
  `./mvnw test -Dtest=EvalFixtureRecorderTest -Deval.record=true`.
- **Ollama stays declared in `compose.yaml`, under the `inference` profile.**
  The acceptance criterion said the service should be gone; removing it outright
  would also remove the default egress from `./mvnw spring-boot:run`, leaving a
  dev run unable to answer a real request without the `mock` profile or a cloud
  key. The profile satisfies what the criterion was for — `docker compose up`
  starts Postgres alone — without breaking the local-first promise.
  `scripts/dev.sh` passes `--profile inference`, because dev mode exists to send
  real requests.
- **New limit, worth stating: the tokenizer truncates at 128 tokens.** A prompt
  longer than that is embedded from its opening. For routing this is close to
  harmless (length is already a deterministic signal upstream); for caching long
  prompts it is a real limit, now in
  [`functional/limitations.md`](functional/limitations.md). A.3 should weigh it
  when comparing candidates.
- **A.1 ends with one red test, deliberately.** `EvaluationHarnessTest`
  refuses fixtures recorded against `nomic-embed-text` — the staleness detector
  doing its job. The plan puts the re-record in A.4 ("do the re-record
  deliberately, not reactively"), so it is not pulled forward here.
