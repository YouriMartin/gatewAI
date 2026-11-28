# Data model

All persistence lives in **one PostgreSQL** database: the relational metrics/admin
tables (JPA) and the vector cache (pgvector) share it. Sources:
`infrastructure/persistence/*` and the pgvector vector store.

## Why one database

Fewer containers, less RAM, one backup/restore story — consistent with the green
stance, and adequate for the workload. The vector store is accessed only through
Spring AI's `VectorStore` interface, so it can be moved to Qdrant later without
touching the cache logic.

## `request_log` (metrics)

Persisted once per served request by `RequestAccounting` (the chain and pass-through)
(`RequestLogEntity` ⇄ domain `RequestLog` ⇄ `JpaRequestLogAdapter`).

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | PK |
| `correlation_id` | varchar(64) | ingress-assigned id shared by every record of the same request (v2 batch 0.3), indexed, nullable |
| `timestamp` | instant | when served |
| `model` | text | model that actually served it |
| `prompt_hash` | char(64) | **SHA-256 of the prompt** — the prompt text is not stored |
| `prompt_tokens`, `completion_tokens`, `total_tokens` | int | usage; `prompt_tokens` includes cached prompt tokens |
| `cached_prompt_tokens` | int | prompt tokens the provider served from its prompt cache (v4 B.6); **NULL = not reported**, not zero |
| `latency_ms` | bigint | wall-clock latency |
| `client_id` | text | owning client (from the request context), nullable |
| `mode` | varchar(16) | `ENFORCE` · `SHADOW` (`V17`, v4 D.4): a `SHADOW` row is what a shadow client actually paid for a request served by pass-through. A judge call is `ENFORCE`, even inside a shadow replay. Rows before `V17` read `ENFORCE` |
| `cost` | double | actual cost, in `currency` (`cost_eur` until v4 B.6, which held whatever currency the prices were in) |
| `energy_kwh` | double | estimated energy |
| `grams_co2` | double | estimated emissions |
| `cost_avoided` | double | saved vs premium baseline, in `currency` (`cost_avoided_eur` until v4 B.6) |
| `pricing_basis` | varchar(16) | `SPLIT` / `BLENDED` / `NONE` — how `cost` was priced (v4 B.6); pre-v4 rows `BLENDED` |
| `currency` | varchar(3) | ISO 4217 code of both costs (v4 B.6); pre-v4 rows `EUR` |
| `grams_co2_avoided` | double | saved vs premium baseline |
| `cache_hit` | boolean | served from cache |
| `provider` | text | provider instance that served it (v3 lot C.5), indexed, nullable |
| `grid_zone` | varchar(64) | grid zone the emissions were booked at; `NULL` = the gateway's own default, indexed |
| `grid_intensity_g_per_kwh` | double | the intensity actually applied, so `grams_co2 = energy_kwh × intensity` re-derives on the row |
| `grid_zone_source` | varchar(32) | `DISPATCH` / `PROVIDER_REGION` / `GATEWAY_DEFAULT` — which step of the C.3 chain gave the zone |
| `dispatch_zone` | varchar(64) | what carbon-aware dispatch chose; set while `grid_zone_source ≠ DISPATCH` means **recorded, not applied** |
| `region_provenance` | varchar(16) | `KNOWN` / `ASSUMED` — was that region a fact or a declaration |
| `energy_source` | varchar(32) | `NOT_ACCOUNTED` / `VENDOR_PUBLISHED` / `MODELLED` |
| `pue` | double | datacenter overhead already inside `energy_kwh` |

The green columns flatten the `GreenMetrics` value object; the eight provenance
columns flatten `GreenProvenance` (v3 lot C.5) and are **all nullable** — a row written
before `V9` keeps NULLs and comes back as `GreenProvenance.UNKNOWN`, aggregating under
`unattributed` / `unknown` rather than as a fabricated attribution. What is
deliberately absent is the coefficient set: `energy_kwh` is the output of the model in
force at the time, so history is immutable and a coefficient edit only moves new rows,
but re-deriving kWh from the token counts would need a per-row snapshot of
prefill/decode/fixed. Rows are effectively immutable (`updatable = false`). Reporting
reads them via `findBetween(from, to)` and aggregates in memory (`ReportAggregator`),
which is also where the by-region and by-provider splits come from.

`correlation_id` comes from `CorrelationIdFilter`, which honours an inbound
`X-Request-Id` (or generates a UUID) and always echoes it back on the response.
`ApiKeyAuthenticationFilter` binds it into `RequestContext`, so the whole advisor
chain shares it. It is null when there was no HTTP request — a direct use-case
call — and equals the job id on the deferred dispatch path.

> Privacy by design: only a **hash** of the prompt is stored, never the text. The
> prompt text does live in the vector cache (needed for similarity search), scoped
> per client.

## `routing_decision` and `cache_decision` (decision tracing)

Written off the request path by `AsyncDecisionRecorder` (v2 batch 2), one row per
decision. Both join back to `request_log` on `correlation_id`.

`routing_decision`: `prompt_hash` + `prompt_length` · `embedding_model` ·
`routing_config_version` (see below) · `strategy` vs `effective_strategy` (they
differ on a hand-over) · `justification` (**JSONB**, the sealed
`ClassificationJustification` from batch 1) · `decision_reason` ·
`chosen_tier` / `chosen_model_id` · `routing_latency_ms` (the decision only,
excluding the LLM call) · `conformal_set` / `conformal_alpha` (v2 batch 3) ·
`escalated_to` (v2 batch 4) · `conversation_routing`, `classified_tier` and
`conversation_fingerprint` (`V11`, v4 A.3).

`conversation_routing` ∈ `STICKY` · `UPGRADED` · `FIRST_TURN_FLOOR`; null on a
first turn and on a pinned request ([ADR 0015](adr/0015-conversation-sticky-routing.md)).
`classified_tier` is what the last user turn alone was worth; `chosen_tier` is
the tier the request was sent to, so `chosen_tier <> classified_tier` is exactly
the set of turns a conversation held up. `conversation_fingerprint` is the
opening's hash, the same on every turn of one conversation. Rows written before
`V11` hold null in all three.

Both tables carry `mode` (`V14`, v4 D.1): the mode of the client the request was
decided for. `ENFORCE` is what the gateway did; `SHADOW` is what it **would** have
done for a shadow client, which received the upstream answer of the model it named
([ADR 0018](adr/0018-shadow-mode-serves-by-pass-through.md)). Rows written before
`V14` read `ENFORCE`, which is what they were.

`decision_reason` ∈ `MATCH` · `AMBIGUOUS_ESCALATED` · `CLIENT_PINNED` ·
`BELOW_THRESHOLD_FALLBACK` · `ERROR_FALLBACK` · `NO_MODEL_FOR_TIER`.

`cache_decision`: `outcome` (`HIT` \| `MISS` \| `BYPASS` \| `ERROR`) ·
`similarity_score` and `runner_up_score` (the implicit margin) · `threshold` ·
`matched_entry_id` / `matched_entry_age_seconds` · `origin_correlation_id` ·
`embedding_model` · `conformal_status` (v2 batch 3) · `reason` and
`cache_scope` (`V10`, v4 A.2) · `calibration_scope` (`V16`, v4 D.3).

`reason` ∈ `EMPTY_PROMPT` · `HISTORY_TOO_LONG` (both `BYPASS`) ·
`EXACT_MATCH_ONLY` (a last turn past the embedding window) · `MAX_TOKENS` (a
candidate longer than the request allowed); null on a plain `HIT` or `MISS`. v4
B.3 will add `PASSTHROUGH_<feature>`. `cache_scope` is the SHA-256 of the
conversation scope the lookup ran in ([ADR 0014](adr/0014-scope-the-cache-by-conversation-context.md)):
a hash, never text, so a hit can be traced to the context it was allowed in.
Rows written before `V10` hold null in both; nothing is back-filled.
`calibration_scope` ∈ `CLIENT` (the client's own calibration decided) · `GLOBAL` ·
`NONE` (the fixed threshold decided); null on rows written before `V16`, which
are not back-filled.

Seven properties worth knowing:

- **A cache hit has no routing decision.** The cache runs upstream of the
  router, so a hit short-circuits before any routing happens. That asymmetry is
  the point: it is where the trace used to be blind.
- **`origin_correlation_id` closes the loop.** It is the correlation id of the
  request that *wrote* the served entry, stamped into the vector-store metadata
  at write time, so a hit leads back to the routing decision behind the answer.
- **`prompt_hash` is not comparable to `request_log.prompt_hash`.** This one
  covers the classified user text, that one covers every message. Join on the
  correlation id, never on the hash.
- **The conformal columns are null when no calibration applied**, which is not
  the same as an empty set. `conformal_set` null means the decision was taken at
  a fixed threshold; `conformal_set` empty means a calibration applied and
  nothing qualified. `cache_decision.conformal_status` carries the same
  distinction explicitly (`EMPTY_SET` vs `NOT_CALIBRATED` vs
  `STALE_CALIBRATION`), which is what separates a deliberate refusal
  (`AMBIGUOUS`) from a plain miss.
- **`escalated_to` is null for every strategy but the cascade**, which is what
  makes the escalation rate countable from this table alone:
  `count(*) FILTER (WHERE escalated_to = 'LLM') / count(*)` over the rows where
  it is not null. The values are the levels of `CascadeLevel`
  (`DETERMINISTIC` \| `EMBEDDING` \| `LLM`), each one more expensive than the
  last, so the column is also the cost of the decision.
- **A pinned decision has no justification at all.** `justification` is null
  exactly when `decision_reason = 'CLIENT_PINNED'` (v2 batch 4): no classifier
  ran, and `chosen_model_id` / `chosen_tier` already hold the entire
  explanation — the client asked for that model. Every other row has one, which
  is batch 1's invariant.
- **`conversation_fingerprint` is pseudonymous too**, for the same reason:
  whoever can guess a conversation's system prompt, first question *and* first
  answer can confirm it. The answer is the hard part to guess.
- **`cache_scope` is pseudonymous, not anonymous.** It is an unsalted SHA-256,
  like `prompt_hash`: whoever can read the database and guess a system prompt
  (a template plus an order number) can confirm the guess. The same reader can
  already see every cached last turn in clear text in `vector_store`.

`routing_config_version` is a short hash of the live `RoutingConfig` (strategy,
thresholds, keywords, routes and their examples, order included). The rules are
editable in production, so without it an explanation read later would silently
describe today's rules rather than the ones that applied. Every change is logged
with its timestamp by `RoutingConfigVersionTracker`.

Retention is `gatewai.decisions.retention-days` (90 by default); a scheduled
purge drops older rows. Set `gatewai.decisions.enabled=false` to record nothing —
which stops the rows, **not** the metrics: since v2 batch 6 the same decision
objects are also published to Micrometer, from the advisor rather than from the
recorder, so switching the trace off does not blind the dashboards. See
[`observability.md`](observability.md).

## `conversation_affinity` (v4 A.3)

Which model each conversation runs on ([ADR 0015](adr/0015-conversation-sticky-routing.md)),
shared by every node (`V11`):

| Column | Type | Meaning |
|---|---|---|
| `fingerprint` | `varchar(64)` PK | SHA-256 of the opening: system messages before the first user message, first user message, first answer |
| `model_id` | `varchar(255)` | the registry model id the conversation runs on |
| `tier` | `varchar(32)` | its tier, the floor no later turn goes below |
| `created_at` | `timestamptz` | first written |
| `last_seen_at` | `timestamptz` | last turn that read or wrote it; the retention clock (indexed) |

**Hashes and ids only**: no prompt or answer text. Written by
`JdbcConversationAffinityStore` with one `INSERT … ON CONFLICT DO UPDATE` that
never downgrades. A tier at or above the recorded one keeps the recorded model and
only moves `last_seen_at`; a row past the TTL is replaced as if absent. Lookups
ignore rows older than `gatewai.routing.conversation-ttl` (24 h); an hourly
purge under `LeaderLock` deletes them.

The one write that changes the model at an unchanged tier is the failover's
(v4 B.5): an `UPDATE` that moves a live row to the model that actually answered,
only while the row is still on that tier, and never creates one.

## `would_hit_assessment` (v4 D.2)

One row per shadow would-hit: how the answer the cache would have served compares
with the one the client received. Written off the request path by
`AsyncDecisionRecorder`, purged with the decision tables, joined on `correlation_id`
to the shadow request's `cache_decision` and `request_log` rows.

| Column | Type | Notes |
|---|---|---|
| `answer_similarity` | `float8` | cosine of the two answers under the in-process embedding model; null when it could not be computed |
| `beyond_window` | `boolean` | an answer is longer than the embedding window (128 tokens for the default model): the similarity covers its opening only |
| `embedding_model` | `varchar(255)` | the model behind the similarity |
| `judge_outcome` | `varchar(16)` | `NOT_SAMPLED` · `JUDGED` · `FAILED` |
| `judge_verdict` | `varchar(16)` | `YES` · `NO` · `UNSURE` when judged, else null |
| `judge_model_id` / `rubric_version` | `varchar` | who judged and under which rubric; null when not sampled |
| `judge_correlation_id` | `varchar(64)` | the judge call's own `request_log` row (client `gatewai:shadow-judge`) |

**No answer text.** Both answers are compared in memory and discarded; the table has
no text column, and `WouldHitAssessmentSchemaTest` fails if one is added.

## `shadow_counterfactual` (v4 D.4)

One row per evaluated shadow request: what it would have cost had gatewAI enforced
its decision ([ADR 0020](adr/0020-price-the-shadow-counterfactual-at-replay.md)).
Priced by the replay when it decided, by the same accounting code as `request_log`,
and self-describing like it, so a report of a past period re-derives from these rows
and never from today's prices or regions. Written off the request path by
`AsyncDecisionRecorder`, purged with the decision tables, joined on `correlation_id`
to the request's `request_log` row (what was paid) and its `SHADOW` decisions.

| Column | Type | Notes |
|---|---|---|
| `outcome` | `varchar(16)` | `WOULD_HIT` (from the cache: no inference) · `ROUTED` (the model the router chose) · `PASSED_THROUGH` (the chain cannot honour it: the actual) |
| `model` | `varchar(255)` | the model that would have answered; null exactly on a `WOULD_HIT` |
| `prompt_tokens` … `cached_prompt_tokens` | `integer` | the usage it was priced with: the answer received's, since the routed model never ran (**modelled**) |
| `cost`, `pricing_basis`, `currency` | | as in `request_log` (v4 B.6); zero on a `WOULD_HIT` |
| `energy_kwh`, `grams_co2` | `float8` | as in `request_log`; zero on a `WOULD_HIT` |
| `provider` … `pue` | | the provenance it was priced under (v3 C.5) |

No avoided figures: those compare a served request with the premium baseline. CHECK
constraints hold the outcome to its three values, a model on every outcome but
`WOULD_HIT`, and a `WOULD_HIT` to zero cost, energy and CO2.

Written by `ShadowCounterfactuals`:

- **`WOULD_HIT`**: no model, `pricing_basis = NONE`, no provenance.
- **`ROUTED`**: a miss, or a cache bypass, that the chain would have sent to a model.
  It is priced at the registry id the router stamped, or at the registered model the
  request pins, which the router honours without stamping one.
- **`PASSED_THROUGH`**: a copy of the request's own `request_log` row.

A shadow request gets **no row**, and a report counts it as *not evaluated*, when:

- its evaluation was dropped or failed;
- the upstream reported no usage, so there is nothing to price;
- or it was a miss for which the chain named no registry model.

## `failover_event` (v4 B.5)

One row per failed attempt of a request that was allowed to fail over inside its
tier ([ADR 0017](adr/0017-ordered-failover-inside-a-tier.md)), on either path (`V12`):

| Column | Type | Meaning |
|---|---|---|
| `id` | `uuid` PK | |
| `correlation_id` | `varchar(64)` | joins the request's `routing_decision`, `cache_decision` and `request_log` (indexed) |
| `created_at` | `timestamptz` | when the attempt failed; the retention clock (indexed) |
| `path` | `varchar(16)` | `CHAIN` \| `PASS_THROUGH` |
| `tier` | `varchar(32)` | the tier of the whole chain |
| `from_model_id` | `varchar(255)` | the registry model id that failed |
| `to_model_id` | `varchar(255)` | the next one tried; **null** when nothing was left and the client received this failure |
| `cause` | `varchar(32)` | `CONNECTION_FAILED` \| `TIMEOUT` \| `RATE_LIMITED` \| `SERVER_ERROR` |
| `upstream_status` | `integer` | the provider's HTTP status; null when it never answered |

Written off the request path by `AsyncDecisionRecorder` like the other decision
tables, and purged with them (`gatewai.decisions.retention-days`). A request that failed
over leaves three rows that tell its story together: `routing_decision` names where it
was sent first, these rows each move, and `request_log` the model that answered.

## `conformal_calibration` (v2 batch 3; per client since v4 D.3)

One row per target (`CACHE`, `ROUTING`) **and client**: the primary key is
`(target, client_id)` since `V16`, because exactly one threshold is in force per
scope at a time ([ADR 0019](adr/0019-calibrate-the-cache-on-shadow-labels.md)).
`guarantee` (what α promises) · `alpha` · `q_hat` · `sample_size` ·
`embedding_model` · `routing_config_version` (null for the cache, which does not
depend on routes) · `calibrated_at` · `client_id` · `source` · `judge_model` ·
`rubric_version` · `label_floor` · `fit_summary`.

- **`client_id` is `''` on the global row**, the one every client without its own
  falls back to (a primary-key column cannot be NULL; the domain reads it as "no
  client"). Only the cache has client rows, and only from a fit on that client's
  shadow labels.
- **`source`** ∈ `LABELLED_SET` (the hand-labelled cases; every row before `V16`) ·
  `SHADOW` (judge-labelled would-hits, v4 D.2). `judge_model`, `rubric_version`
  and `label_floor` are set exactly on a `SHADOW` row: the one judge and one rubric
  it was fitted on, and the threshold in force for the scope at the time, above
  which every counted label scored.
- **`fit_summary`** (JSONB) records what the fit read, what it excluded and why,
  and the counts behind the threshold. It outlives the labels, which are purged
  with the decision tables. It is null on rows fitted before `V16`.
- **The ADR's rules are CHECK constraints too**: routing only global and from the
  labelled set; a client row only from shadow labels; shadow provenance present
  exactly on shadow rows.

No history table. A decision that needs explaining carries its own `alpha` and
prediction set on its own row, so replaying it never depends on what the store
happens to hold today — the same reasoning that put `routing_config_version` on
`routing_decision`. The provenance columns are what make a calibration
detectably stale; see
[`conformal-calibration.md`](conformal-calibration.md).

## `routing_config` (v3 lot B.1)

The live routing rules, **one row, `id = 1`** — a check constraint says so at the
database level, so no code path can create a second live configuration.

| Column | Type | Notes |
|---|---|---|
| `id` | integer | PK, always `1` (`routing_config_single_row` check) |
| `revision` | bigint | bumped on **every** write; the propagation signal |
| `strategy` | varchar(32) | `heuristic` \| `embedding` \| `llm` \| `cascade` |
| `entry_length_threshold` | integer | heuristic |
| `premium_length_threshold` | integer | heuristic |
| `premium_keywords` | jsonb | array of strings |
| `route_similarity_threshold` | float8 | embedding |
| `routes` | jsonb | ordered array of `{name, tier, examples}` |
| `cascade_margin_band` | float8 | written **independently** of the rules |
| `updated_at` | instant | last write |

Two design points that are easy to get wrong:

- **`revision` is not the identity of the rules.** `routing_config_version` is —
  a hash of the content, and the thing a `routing_decision` row carries.
  `revision` only answers "have I already read this?", which is why it moves even
  when a write stores identical values.
- **The band and the rules are written by separate statements.** A node's copy
  can be a poll interval stale, so writing the whole row from that copy would let
  a rules edit on one replica silently revert a band edit made on another. Each
  write touches only its own columns, under `SELECT … FOR UPDATE`.

No history table, for the reason `conformal_calibration` has none: a decision
that needs explaining already carries the version it was taken under. Ordering
inside `routes` is preserved on the round trip because route order decides ties
and `RoutingConfigVersion` hashes it.

The row is **not** seeded by the migration. The defaults live in
`ClassifierProperties` / `application.properties`, and duplicating them in SQL
would let the two drift; the first node to start inserts them with
`ON CONFLICT (id) DO NOTHING`, so whoever loses a concurrent first start adopts
the winner's configuration instead of overwriting it. See
[`clustering.md`](clustering.md).

## `deferred_job` (v3 lot B.2)

The carbon-aware queue. One row per submitted async request, from `QUEUED` to
`COMPLETED`/`FAILED`.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | PK; also the job's **correlation id** in `request_log` |
| `status` | varchar(32) | `QUEUED` \| `RUNNING` \| `COMPLETED` \| `FAILED` |
| `client_id` | varchar(255) | tenant captured at submission (the worker has no scope) |
| `request` | jsonb | the LLM request — **prompt in clear text** |
| `result` | jsonb | the response once completed |
| `chosen_zone` | varchar(32) | grid zone selected at claim time; cleared on requeue |
| `error_message` | text | set when `FAILED` |
| `claimed_by` | varchar(255) | which node holds the job (`gatewai.instance-id`, else `host:pid`) |
| `lease_expires_at` | instant | when another node may take it back; cleared on a terminal status |
| `submitted_at` | instant | queue order |
| `completed_at` | instant | terminal timestamp |

One index, `(status, submitted_at)`, serving both queries that matter on its
leading column: the claim (`status = 'QUEUED'`, oldest first) and the lease sweep
(`status = 'RUNNING'`).

`claimed_by` and `lease_expires_at` are **not** in the domain `DeferredJob`: they
describe running the queue, not the job. That is also why a completion is written
column-scoped — writing the whole row from the domain record would erase which
node ran the job on the very write that finishes it.

Prompt retention: this is the second place the gateway persists prompt text (the
first is the vector cache). There is **no purge worker for it yet** — see
[`carbon-aware-dispatch.md`](carbon-aware-dispatch.md).

## `rate_limit_bucket` (v3 lot B.3)

One Bucket4j token bucket per API client, so the rate limit is the cluster's
rather than each process's. Used only when
`gatewai.ratelimit.store=postgres`; the table is created either way, so switching
a running deployment is a property change and not a migration.

| Column | Type | Notes |
|---|---|---|
| `client_id` | varchar(255) | PK — the bucket's key, the client id as-is |
| `state` | bytea | Bucket4j's serialized bucket; **deliberately opaque** |

Read with `SELECT state … WHERE client_id = ? FOR UPDATE` inside the transaction
that writes it back. No `SKIP LOCKED` here, unlike the deferred-job claim in `V7`:
two requests from one client *must* queue on the same counter — that is what makes
it one counter. Different clients take different rows and never wait on each other.

`state` is not parsed by this project. Its layout belongs to the library, and
reading those bytes from SQL would couple the schema to a Bucket4j version. One row
per client, so the table is bounded by the client count and needs no purge.

## `api_client` (auth/admin)

`ApiClientEntity` ⇄ domain `ApiClient` ⇄ `JpaApiClientAdapter`.

| Column | Type | Notes |
|---|---|---|
| `id` | UUID | PK |
| `name` | text | client name |
| `api_key_hash` | char(64) | **unique** SHA-256 of the key; raw key never stored |
| `enabled` | boolean | revoked = `false` |
| `created_at` | instant | |
| `admin` | boolean | grants `ROLE_ADMIN` |
| `mode` | varchar(16) | `ENFORCE` (default) or `SHADOW` (v4 D.1, `V14`) |
| `mode_changed_at` | instant | last change of `mode`; null if never changed |
| `mode_changed_by` | varchar(64) | id of the admin client that made it; null if never changed |

Lookups: by `api_key_hash` (auth), plus an `adminExists()` check used by the
bootstrap seeding. See [`security.md`](security.md).

## Vector cache (pgvector)

Managed by the Spring AI pgvector `VectorStore`. Each cached answer is a
`Document(question_text, metadata)` with a **384**-dim embedding (in-process
ONNX, `paraphrase-multilingual-MiniLM-L12-v2`, v3 lot A; 768-dim
`nomic-embed-text` before it). Metadata keys (`cached_response`, `cached_model`,
`cached_*_tokens`, `created_at`, `client_id`, since v4 A.2 `cache_scope` and
`turn_hash`, and since v4 A.3 `routed_model`) are documented in
[`semantic-cache.md`](semantic-cache.md).

**Upgrading to v4 A.2.** Every lookup now filters on `cache_scope`, so an entry
written before it has none and never matches again — nothing to migrate, and
nothing wrong is served. To reclaim the space:

```sql
DELETE FROM vector_store WHERE NOT (metadata::jsonb ? 'cache_scope');
```

**Metadata index (v4 A.2).** At startup `PgVectorMetadataIndex` creates
`vector_store_metadata_path_idx`, a GIN `jsonb_path_ops` index on
`metadata::jsonb` — the expression `PgVectorStore`'s filters use — so a lookup
in a small conversation scope is read through it and computed exactly, rather
than through HNSW, which filters after searching. Flyway cannot own it because
Spring AI creates `vector_store` after Flyway has run; it is created only when
`initialize-schema=true`. An operator who manages the schema should run:

```sql
CREATE INDEX IF NOT EXISTS vector_store_metadata_path_idx
    ON public.vector_store USING gin ((metadata::jsonb) jsonb_path_ops);
```

On a large existing store the build takes a lock that blocks writes to
`vector_store` (not reads) for its duration, once.

Config (`application.properties`): `initialize-schema=true`, `dimensions=384`,
`index-type=hnsw`, `distance-type=cosine_distance`. The `vector` extension is
created by `docker/postgres/init.sql`. The index's distance must be the one the
advisor compares with — cosine, whether the threshold in force is the fixed
`0.92` or a calibrated quantile; without an index the search scans the whole
table.

## Schema management

**Flyway owns the JPA tables** (v2 batch 0.1). Migrations live in
`src/main/resources/db/migration`; Hibernate runs with
`spring.jpa.hibernate.ddl-auto=validate` and therefore only checks that the
entities match the migrated schema — it never writes DDL. A mismatch fails
startup instead of silently altering a table.

| Migration | Content |
|---|---|
| `V1__baseline.sql` | `request_log` + `api_client`, byte-for-byte what `ddl-auto=update` used to create |
| `V2__request_log_correlation_id.sql` | `request_log.correlation_id` + its index |
| `V3__decision_tables.sql` | `routing_decision` + `cache_decision` and their indexes |
| `V4__conformal_calibration.sql` | `conformal_calibration`, plus `routing_decision.conformal_set` / `conformal_alpha` and `cache_decision.conformal_status` |
| `V5__cascade_routing.sql` | `routing_decision.escalated_to` |
| `V6__routing_config.sql` | `routing_config`, the single-row live routing rules |
| `V7__deferred_job.sql` | `deferred_job`, the carbon-aware queue + its claim index |
| `V8__rate_limit_bucket.sql` | `rate_limit_bucket`, the shared Bucket4j buckets |
| `V9__green_provenance.sql` | eight provenance columns on `request_log` + indexes on `grid_zone` and `provider` |
| `V10__cache_scope.sql` | `cache_decision.reason` and `cache_scope` (v4 A.2) |
| `V11__conversation_affinity.sql` | `conversation_affinity`, plus `routing_decision.conversation_routing` / `classified_tier` / `conversation_fingerprint` (v4 A.3) |
| `V12__failover_event.sql` | `failover_event` and its indexes (v4 B.5) |
| `V13__split_pricing.sql` | `request_log.cost_eur`/`cost_avoided_eur` renamed `cost`/`cost_avoided`, plus `cached_prompt_tokens`, `pricing_basis`, `currency` (v4 B.6) |
| `V14__shadow_mode.sql` | `api_client.mode` / `mode_changed_at` / `mode_changed_by`, plus `mode` on `cache_decision` and `routing_decision` (v4 D.1) |
| `V15__would_hit_assessment.sql` | `would_hit_assessment` and its indexes (v4 D.2) |
| `V16__calibration_per_client.sql` | `conformal_calibration` keyed by `(target, client_id)`, plus `source`, the shadow provenance, `fit_summary` and four CHECK constraints; `cache_decision.calibration_scope` (v4 D.3) |
| `V17__shadow_counterfactual.sql` | `request_log.mode` (+ check and an index on `mode, client_id, timestamp`), and `shadow_counterfactual` with its indexes and CHECK constraints (v4 D.4) |

The `vector_store` table and the `vector` extension are **not** managed by
Flyway: Spring AI initializes them
(`spring.ai.vectorstore.pgvector.initialize-schema=true`,
`docker/postgres/init.sql`), which keeps the gateway depending on the
`VectorStore` interface rather than on pgvector DDL
([ADR 0005](adr/0005-depend-on-vectorstore-interface.md)).

Upgrading an existing deployment needs no manual step. Flyway is configured with
`baseline-on-migrate=true` and `baseline-version=0`, and `V1` is written with
`CREATE TABLE IF NOT EXISTS`, so a database created by the old `ddl-auto=update`
is baselined and replays `V1` as a no-op, keeping its rows.

### Upgrading to v3: the vector cache must be dropped (v3 lot A)

The embedding model changed width, 768 → 384. `vector_store` is **not** a Flyway
table, so no migration can widen it and none should: the cache is a cache. The
whole procedure is one statement, run **before** starting the new version:

```sql
DROP TABLE IF EXISTS vector_store;   -- Spring AI recreates it at 384 on boot
```

Nothing else is lost. `request_log`, the decision tables, `conformal_calibration`
and `api_client` are Flyway-owned and untouched — the history, the metrics and
the traces all survive. Only the cached answers go, and they refill.

**What it looks like if you skip it** (verified, not assumed):

- Startup **succeeds**. Spring AI issues `CREATE TABLE IF NOT EXISTS`, so the
  old 768-wide table stays exactly as it is and nothing complains.
- Every request still returns `200`, but the cache is **dead**: each lookup
  raises `ERROR: different vector dimensions 768 and 384`, `SemanticCacheAdvisor`
  catches it, logs a `WARN` and treats it as a miss. On that path the advisor
  returns before `cacheStore`, so nothing is written either — the table does not
  even grow.
- The symptom is visible where v2 batch 2 put it: the decision is traced with
  `outcome = ERROR`, so `gatewai_cache_decisions_total{outcome="error"}` climbs
  and the hit rate sits at zero. That is the difference between a silent failure
  and a quiet one.

**A one-shot diagnostic, not a setting to leave on.**
`spring.ai.vectorstore.pgvector.schema-validation=true` turns the mismatch into a
startup failure naming both widths:

```
IllegalStateException: Actual vector dimensions is 768, required vector dimensions is 384
```

It is genuinely useful for a *pre-flight* check on an existing database. It
cannot be the default: validation runs **instead of** creation, so on a fresh
database — or right after the `DROP` above — the same flag fails startup with
`Table vector_store does not exist in schema public`. Turn it on to check, turn
it off to run.

The calibrations stale themselves on the same change (`embedding_model` on
`conformal_calibration`) and the evaluation fixtures refuse to replay, which is
[`conformal-calibration.md`](conformal-calibration.md) and
[`evaluation.md`](evaluation.md) doing their jobs rather than three separate
problems.
