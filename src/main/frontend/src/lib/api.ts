// Thin client for the gatewAI API.
// The API key is sent as a Bearer token (entered by the user, kept in the browser).

export interface GreenReport {
  from: string;
  to: string;
  total_requests: number;
  cache_hits: number;
  cache_hit_rate: number;
  // Costs (v4 B.6): always with their ISO 4217 currency and pricing basis. A
  // period that spans a change of currency has no grand total: total_cost and
  // currency are null, and cost_by_currency holds one figure per currency.
  total_cost: number | null;
  total_cost_avoided: number | null;
  currency: string | null;
  cost_by_currency: Record<string, number>;
  cost_avoided_by_currency: Record<string, number>;
  pricing_basis: 'SPLIT' | 'BLENDED' | 'NONE' | 'MIXED';
  requests_by_pricing_basis: Record<string, number>;
  pricing_note: string;
  /** @deprecated copy of total_cost, whatever the currency; removed next release. */
  total_cost_eur: number | null;
  /** @deprecated copy of total_cost_avoided; removed next release. */
  total_cost_avoided_eur: number | null;
  total_energy_kwh: number;
  total_grams_co2: number;
  total_grams_co2_avoided: number;
  model_mix: Record<string, number>;
  // Scope boundary (v3 lot C.1): a zero CO2 total may mean "excluded from
  // scope" rather than "measured zero", and the API says which.
  emissions_scope: 'NO_ACTIVITY' | 'ALL_ACCOUNTED' | 'PARTIALLY_EXCLUDED' | 'ALL_EXCLUDED';
  emissions_scope_note: string;
  accounted_requests: number;
  excluded_requests: number;
  excluded_model_mix: Record<string, number>;
  excluded_models: string[];
  avoided_basis_note: string | null;
  // Attribution (v3 lot C.5): read off what each row stored, so a report of an old
  // period still describes that period rather than today's configuration.
  scope_basis: string;
  grams_co2_by_region: Record<string, number>;
  grams_co2_by_provider: Record<string, number>;
  assumed_regions: string[];
  assumed_region_note: string | null;
}

export interface ApiClientView {
  id: string;
  name: string;
  enabled: boolean;
  admin: boolean;
  created_at: string;
  /** ENFORCE, or SHADOW: served by the model it names, decisions only recorded (v4 D.1). */
  mode: ClientMode;
  mode_changed_at: string | null;
  mode_changed_by: string | null;
}

export type ClientMode = 'ENFORCE' | 'SHADOW';

export interface CreatedClient {
  client: ApiClientView;
  api_key: string;
}

function authHeaders(apiKey: string): HeadersInit {
  return { Authorization: `Bearer ${apiKey}` };
}

async function ensureOk(response: Response): Promise<Response> {
  if (!response.ok) {
    throw new Error(`API responded with ${response.status}`);
  }
  return response;
}

export async function fetchGreenReport(
  apiKey: string,
  from: string,
  to: string,
): Promise<GreenReport> {
  const params = new URLSearchParams({ from, to });
  const response = await fetch(`/v1/reports/green?${params.toString()}`, {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as GreenReport;
}

export async function downloadReport(
  apiKey: string,
  from: string,
  to: string,
  format: 'csv' | 'pdf',
): Promise<Blob> {
  const params = new URLSearchParams({ from, to, format });
  const response = await fetch(`/v1/reports/green?${params.toString()}`, {
    headers: authHeaders(apiKey),
  });
  return (await ensureOk(response)).blob();
}

export async function fetchGreenSeries(
  apiKey: string,
  from: string,
  to: string,
): Promise<GreenReport[]> {
  const params = new URLSearchParams({ from, to });
  const response = await fetch(`/v1/reports/green/series?${params.toString()}`, {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as GreenReport[];
}

export async function listClients(apiKey: string): Promise<ApiClientView[]> {
  const response = await fetch('/v1/admin/clients', {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as ApiClientView[];
}

export async function createClient(
  apiKey: string,
  name: string,
  admin: boolean,
): Promise<CreatedClient> {
  const response = await fetch('/v1/admin/clients', {
    method: 'POST',
    headers: { ...authHeaders(apiKey), 'Content-Type': 'application/json' },
    body: JSON.stringify({ name, admin }),
  });
  return (await (await ensureOk(response)).json()) as CreatedClient;
}

export async function revokeClient(apiKey: string, id: string): Promise<void> {
  const response = await fetch(`/v1/admin/clients/${id}/revoke`, {
    method: 'POST',
    headers: authHeaders(apiKey),
  });
  await ensureOk(response);
}

export async function setClientMode(
  apiKey: string,
  id: string,
  mode: ClientMode,
): Promise<ApiClientView> {
  const response = await fetch(`/v1/admin/clients/${id}/mode`, {
    method: 'PUT',
    headers: { ...authHeaders(apiKey), 'Content-Type': 'application/json' },
    body: JSON.stringify({ mode }),
  });
  return (await (await ensureOk(response)).json()) as ApiClientView;
}

/** One shadow client's estimated wrong-hit rate under one judge (v4 D.2). */
export interface WrongHitView {
  client_id: string;
  judge_model: string | null;
  rubric_version: string | null;
  would_hits: number;
  mean_answer_similarity: number | null;
  beyond_window: number;
  /** YES + NO: the sample size of the rate. */
  judged: number;
  yes: number;
  no: number;
  unsure: number;
  failed: number;
  wrong_hit_rate: number | null;
  interval_low: number | null;
  interval_high: number | null;
  confidence: number;
  /** Who judged (never a human), or why there is no rate. Always shown with it. */
  label: string;
}

export async function listWrongHits(
  apiKey: string,
  from: string,
  to: string,
): Promise<WrongHitView[]> {
  const params = new URLSearchParams({ from, to });
  const response = await fetch(`/v1/admin/shadow/wrong-hits?${params.toString()}`, {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as WrongHitView[];
}

// --- Shadow report (v4 D.4, ADR 0020) ---------------------------------------
// Paid against would have paid, re-derived from stored rows. The would-have side is
// modelled: every view shows modelled_basis next to it, and each side's pricing and
// scope notes next to its figures.

/** One side of the shadow report: what was paid, or what would have been. */
export interface ShadowSide {
  requests: number;
  /** Would-hits: no inference, no cost — a genuine zero, kept out of basis and scope. */
  served_from_cache: number;
  inferences: number;
  /** Null when the side holds several currencies: no grand total, see cost_by_currency. */
  currency: string | null;
  total_cost: number | null;
  cost_by_currency: Record<string, number>;
  pricing_basis: 'SPLIT' | 'BLENDED' | 'NONE' | 'MIXED';
  requests_by_pricing_basis: Record<string, number>;
  pricing_note: string;
  energy_kwh: number;
  grams_co2: number;
  emissions_scope: 'NO_ACTIVITY' | 'ALL_ACCOUNTED' | 'PARTIALLY_EXCLUDED' | 'ALL_EXCLUDED';
  emissions_scope_note: string;
  excluded_model_mix: Record<string, number>;
}

/** One routing-mix bucket: a registry model id, 'cache' or 'pass-through'. */
export interface ShadowRoute {
  route: string;
  tier: string | null;
  requests: number;
}

/** The wrong-hit estimate under one judge and rubric; always shown with its label. */
export interface ShadowWrongHits {
  judge_model: string | null;
  rubric_version: string | null;
  would_hits: number;
  mean_answer_similarity: number | null;
  judged: number;
  yes: number;
  no: number;
  unsure: number;
  failed: number;
  wrong_hit_rate: number | null;
  interval_low: number | null;
  interval_high: number | null;
  confidence: number;
  label: string;
}

export interface ShadowReport {
  from: string;
  to: string;
  /** Null when every shadow client is pooled (admin only). */
  client_id: string | null;
  pooled: boolean;
  observed: number;
  evaluated: number;
  not_evaluated: number;
  /** Empty when every observed request was evaluated. */
  not_evaluated_note: string;
  paid: ShadowSide;
  would_have: ShadowSide;
  /** Paid minus would have paid, per currency: positive is what enforcing would save. */
  cost_difference_by_currency: Record<string, number>;
  cache_decided: number;
  would_hits: number;
  /** Null when the cache decided nothing: no rate, never a zero. */
  would_hit_rate: number | null;
  cache_outcomes: Record<string, number>;
  routing_mix: ShadowRoute[];
  routing_undecided: number;
  wrong_hits: ShadowWrongHits[];
  modelled_basis: string;
  not_netted: string;
  routing_verdict: string;
  scope_basis: string;
}

/** Which shadow report: the period [from, to) and the client, null for the default. */
export interface ShadowQuery {
  from: string;
  to: string;
  /** An admin's default is every shadow client pooled; any other key's, its own client. */
  client: string | null;
}

function shadowUrl(query: ShadowQuery, format?: 'csv' | 'pdf'): string {
  const params = new URLSearchParams({ from: query.from, to: query.to });
  if (query.client) {
    params.set('client', query.client);
  }
  if (format) {
    params.set('format', format);
  }
  return `/v1/reports/shadow?${params.toString()}`;
}

/** The shadow report. Naming a client another key owns is a 403 unless the key is admin. */
export async function fetchShadowReport(apiKey: string, query: ShadowQuery): Promise<ShadowReport> {
  const response = await fetch(shadowUrl(query), { headers: authHeaders(apiKey) });
  return (await (await ensureOk(response)).json()) as ShadowReport;
}

export async function downloadShadowReport(
  apiKey: string,
  query: ShadowQuery,
  format: 'csv' | 'pdf',
): Promise<Blob> {
  const response = await fetch(shadowUrl(query, format), { headers: authHeaders(apiKey) });
  return (await ensureOk(response)).blob();
}

export interface SemanticRoute {
  name: string;
  tier: string;
  examples: string[];
}

export interface RoutingConfig {
  strategy: string;
  entry_length_threshold: number;
  premium_length_threshold: number;
  premium_keywords: string[];
  route_similarity_threshold: number;
  cascade_margin_band: number;
  routes: SemanticRoute[];
}

export async function getRoutingConfig(apiKey: string): Promise<RoutingConfig> {
  const response = await fetch('/v1/admin/routing', {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as RoutingConfig;
}

export async function updateRoutingConfig(
  apiKey: string,
  config: RoutingConfig,
): Promise<RoutingConfig> {
  const response = await fetch('/v1/admin/routing', {
    method: 'PUT',
    headers: { ...authHeaders(apiKey), 'Content-Type': 'application/json' },
    body: JSON.stringify(config),
  });
  return (await (await ensureOk(response)).json()) as RoutingConfig;
}

// --- Decision trace and explanations (v2 batch 9) ---------------------------
// These endpoints speak camelCase, matching the persisted decision fields.

export interface CacheDecisionView {
  outcome: string;
  similarityScore: number;
  runnerUpScore: number | null;
  threshold: number;
  conformalStatus: string | null;
  matchedEntryId: string | null;
  matchedEntryAgeSeconds: number | null;
  originCorrelationId: string | null;
  embeddingModel: string | null;
  /** Why it was not a plain lookup (ADR 0014): EMPTY_PROMPT, HISTORY_TOO_LONG, EXACT_MATCH_ONLY, MAX_TOKENS. */
  reason: string | null;
  /** SHA-256 of the conversation scope the lookup ran in; a hit was allowed only there. */
  cacheScope: string | null;
}

export interface ConfidenceView {
  topScore: number | null;
  margin: number | null;
  threshold: number | null;
  conformalSet: string[] | null;
  alpha: number | null;
}

export interface RoutingDecisionView {
  chosenTier: string;
  chosenModelId: string | null;
  decisionReason: string;
  strategy: string;
  effectiveStrategy: string;
  escalatedTo: string | null;
  routingLatencyMs: number;
  confidence: ConfidenceView;
  promptHash: string;
  promptLength: number;
  embeddingModel: string | null;
  routingConfigVersion: string | null;
  /** How the conversation bore on it (ADR 0015): STICKY, UPGRADED, FIRST_TURN_FLOOR; null on a first turn or a pin. */
  conversationRouting: string | null;
  /** What the last user turn alone was worth, before the conversation's floor. */
  classifiedTier: string | null;
  /** SHA-256 of the conversation's opening, the same on every turn. */
  conversationFingerprint: string | null;
}

export interface DecisionView {
  correlationId: string | null;
  at: string;
  cache: CacheDecisionView | null;
  routing: RoutingDecisionView | null;
  /** SHADOW: what the gateway would have done, not what it served (v4 D.1). */
  mode: 'ENFORCE' | 'SHADOW';
}

export interface SegmentView {
  segment: string;
  contribution: number;
  share: number;
  rank: number;
}

export interface AlternativeView {
  tier: string;
  route: string;
  nearestUtterance: string;
  similarity: number;
  delta: number;
  rank: number;
}

export interface ExplanationView {
  decision: DecisionView | null;
  attribution: {
    status: string;
    route: string | null;
    tier: string | null;
    matchedUtterance: string | null;
    similarity: number;
    segments: SegmentView[];
  };
  counterfactuals: {
    status: string;
    chosenRoute: string | null;
    chosenTier: string | null;
    chosenUtterance: string | null;
    chosenSimilarity: number;
    alternatives: AlternativeView[];
  };
  carbon: { correlationId: string } | null;
  provenance: {
    embeddingModelVersion: string | null;
    routingConfigVersion: string | null;
    calibrationDate: string | null;
    status: string | null;
  };
}

export async function listDecisions(apiKey: string, limit = 20): Promise<DecisionView[]> {
  const response = await fetch(`/v1/admin/decisions?limit=${limit}`, {
    headers: authHeaders(apiKey),
  });
  return (await (await ensureOk(response)).json()) as DecisionView[];
}

async function explain(apiKey: string, body: Record<string, string>): Promise<ExplanationView> {
  const response = await fetch('/v1/admin/decisions/explain', {
    method: 'POST',
    headers: { ...authHeaders(apiKey), 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  return (await (await ensureOk(response)).json()) as ExplanationView;
}

export function explainDecision(apiKey: string, correlationId: string): Promise<ExplanationView> {
  return explain(apiKey, { correlationId });
}

export function explainPrompt(apiKey: string, prompt: string): Promise<ExplanationView> {
  return explain(apiKey, { prompt });
}
