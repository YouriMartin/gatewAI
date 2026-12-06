# Changelog

All notable changes to gatewAI are recorded here. The format follows
[Keep a Changelog 1.1.0](https://keepachangelog.com/en/1.1.0/), and versions follow
[Semantic Versioning](https://semver.org/spec/v2.0.0.html). Before 1.0.0, a minor
version may break configuration or the API; the entry says how to upgrade.

The release workflow publishes the section of the tagged version as the GitHub
release notes, and refuses a final tag that has none — see
[`docs/developpment/releasing.md`](docs/developpment/releasing.md).

## [Unreleased]

The first published release: everything below is new to anyone pulling an image.

### Added

- **OpenAI-compatible ingress**: `POST /v1/chat/completions` (streaming and not),
  `GET /v1/models`, an async endpoint for carbon-aware deferred jobs, and an MCP
  server on `/mcp`. Content as a string, text parts or `null`; `developer`, `tool`
  and `function` messages; `max_completion_tokens`, `top_p`, penalties, `seed`,
  `stream_options.include_usage`.
- **Provider-agnostic, local-first egress**: `anthropic`, `openai`,
  `openai-compatible` and `ollama` instances under `gatewai.providers.<name>`, no API
  key required by default, and an unknown model id is a 400, never a fallback.
- **Semantic cache scoped by conversation context** (ADR 0014): similarity on the
  last user turn only inside an identical scope (history, pinned model, `user`,
  `stop`); in-process ONNX embeddings, so no model server is needed to decide.
- **Routing** by semantic routes, an optional calibrated cascade, and
  conversation-sticky model choice (ADR 0015); every cache and routing decision
  traced, explained and exposed in the admin API and the dashboard.
- **Pass-through** for requests the chain cannot honour — tools, non-text parts,
  `response_format`, `n > 1`… — forwarded as written to one registered model,
  streamed or not, still rate-limited, traced and accounted (ADR 0016).
- **Ordered failover inside a tier** on connection failure, timeout, 429 or 5xx
  before the first byte, traced as `failover_event` (ADR 0017).
- **Cost and carbon accounting**: split input, output and cached-input pricing in an
  explicit currency; location-based Scope 2 carbon figures, sourced and labelled,
  never presented as measured (ADR 0013).
- **Operations**: per-client API keys and rate limits, Prometheus metrics, a Svelte
  dashboard bundled in the jar, and multi-replica operation on one PostgreSQL.
- **Release pipeline**: a multi-arch image (`linux/amd64`, `linux/arm64`) on
  `ghcr.io/yourimartin/gatewai` with an SBOM and a verifiable build-provenance
  attestation; the version is stamped from the tag and served on `/actuator/info`.
- **Troubleshooting guide** listing every client-facing error and how to find a
  request by its `X-Request-Id`.
- **Quickstart on the published image**: `docker-compose.quickstart.yml` (pgvector
  and the gateway, nothing to build) with three egress presets chosen by
  `GATEWAI_PRESET` — `mock`, an `ollama` already running on the host, or any
  `openai-compatible` endpoint. CI runs the README's quickstart commands on every
  commit.
- **The three default model ids are environment variables**: `GATEWAI_MODEL_SMALL`,
  `GATEWAI_MODEL_MEDIUM`, `GATEWAI_MODEL_LARGE` (defaults unchanged).
- **Demo traffic and reproducible screenshots**: `scripts/demo-traffic.sh` replays
  30 synthetic requests (repeats, paraphrases, a three-turn conversation, a
  pass-through tool call) against any running gateway; `scripts/screenshots.sh`
  regenerates the README's dashboard pictures from it in one command, each stamped
  with where its traffic came from and the date. `GATEWAI_PORT` moves the
  quickstart's port off 8080.
- **Startup refuses an unresolved placeholder** in a model id, or in the base URL or
  API key of a referenced provider instance, naming the variable to set — such a
  value used to bind as literal `${…}` text and fail on the first request.
- **Shadow mode per client** (ADR 0018): an admin puts a client in `SHADOW`
  (`PUT /v1/admin/clients/{id}/mode`, or the dashboard). Its requests get the
  upstream answer of the model they name, unchanged (`X-GatewAI-Mode: SHADOW`), while
  the cache and the router decide off the request path and record what they would have
  done, stamped `SHADOW`. The cache warms up as it would in production.
  `gatewai_shadow_decisions_total{outcome}`, `gatewai.shadow.max-concurrent`.
- **Would a would-hit have been right?** Every shadow would-hit is compared with the
  answer the client received by embedding similarity; on a sample
  (`gatewai.shadow.judge.sample-rate`, off by default) an LLM judge grades it under a
  versioned rubric. `GET /v1/admin/shadow/wrong-hits` and the dashboard give the
  wrong-hit rate per client with its Wilson 95 % interval, its sample size and the
  label "judged by <model>, not by a human". No answer text is stored.
- **Calibrate the cache on shadow labels** (ADR 0019): `POST /v1/admin/calibration`
  with `"source": "shadow"` fits the cache threshold on the judge's verdicts, for one
  client (that client's own row) or pooled (the global row). It counts only labels
  above the threshold in force, under one judge and one rubric, and needs 200 judged
  pairs of which 50 NO (`gatewai.conformal.shadow.min-pairs` / `min-negatives`),
  else a 409 with the counts. Every row keeps a summary of what it was fitted on;
  `DELETE /v1/admin/calibration/cache/{clientId}` returns a client to the global row;
  each cache decision records which calibration decided (`calibrationScope`).
- **`gatewai-replay` and a public dataset** (`tools/replay/`, `datasets/`): a CLI,
  outside the gateway build, that replays a JSONL of OpenAI chat requests against any
  OpenAI-compatible base URL — gatewAI, or the same upstream without it — sending
  conversations turn by turn with the answers received and tool calls as round trips.
  It writes `report.md` (hit rate per category, cross-context hits, latency p50/p95,
  tool calling, the decision trace, cost and CO2 from `GET /v1/reports/green`),
  `requests.csv` and `summary.json`, headed by commit, configuration, hardware and
  date. `datasets/replay-v1.jsonl`: 236 synthetic EN/FR items (308 requests), CC0, in
  categories aligned with the conversation evaluation set. CI replays it on the
  quickstart's `mock` preset and asserts what conversation scoping guarantees.
- **`GATEWAI_RATELIMIT_REQUESTSPERMINUTE`** is passed to the quickstart's gateway
  when set, to lift the 60 requests per minute for a replay.

### Changed

- **One name: gatewAI.** The dashboard, its HTML title and the MCP server no longer
  carry the project's former name. The MCP server reports itself as `gatewai` (was
  `gatewai-green-proxy`) with the jar's version (was a fixed `0.1.0`).

### Fixed

- **`POST /v1/admin/clients` without `"admin"` is no longer a 400.** The flag is
  optional and defaults to `false`; on a source build it was required, because
  Jackson 3 refuses a missing primitive.

### Security

- **OpenTelemetry 1.67.0** (was 1.62.0 from the Spring Boot parent):
  `opentelemetry-api` was flagged for quadratic CPU in W3C `tracestate` parsing
  (GHSA-ccrj-gw8r-854m).
- **Tomcat 11.0.27**: the `tomcat.version` pin to 11.0.25 had become a downgrade
  once the parent moved to 4.1.2; dropped, with the Jackson pins the parent now
  matches.

### Upgrading from a source build

- **The database name does not change.** The compose stacks that keep data in a
  volume (`docker-compose.yml`, `compose.yaml`) still create and use `greenaiproxy`,
  because `POSTGRES_DB` only applies when a volume is first initialised: renaming the
  default would point an existing install at a database that does not exist. Only
  the volume-less stacks (the cluster demo, CI) now use `gatewai`. Nothing to do.
- **MCP clients** key their configuration by the name you gave the server, so the
  server's rename needs no change on their side.
- **Existing calibrations become global labelled-set rows** (`V16`, applied by Flyway
  at startup): their thresholds and provenance are unchanged, and they have no
  `fitSummary`, since none was recorded when they were fitted. Nothing to do.
