-- The shadow report's golden dataset (v4 D.4, ADR 0020), loaded by
-- ShadowReportGoldenTest. April 2001, correlation ids 'golden-…': no other test
-- writes there, and the script first removes what a previous run left.
--
-- Client golden-a (all EUR, gpt-5 serves every shadow request, split-priced):
--   a1..a3  would-hits; a1 judged YES, a2 judged NO, a3 not sampled
--   a4      a miss the router sends to the entry model 'small'
--   a5      a miss it sends to a local model whose energy is not accounted
--   a6      a tool call: passed through, its counterfactual is what it paid
--   a7      decided, but the upstream reported no usage: not evaluated
--   a8      dropped under load: no decision, no counterfactual
--   a9      enforced, and a10 at the period's exclusive end: not observed
-- Client golden-b: b1 blended-priced miss to 'small', b2 a would-hit judged NO.

DELETE FROM shadow_counterfactual WHERE correlation_id LIKE 'golden-%';
DELETE FROM cache_decision WHERE correlation_id LIKE 'golden-%';
DELETE FROM routing_decision WHERE correlation_id LIKE 'golden-%';
DELETE FROM would_hit_assessment WHERE correlation_id LIKE 'golden-%';
DELETE FROM request_log WHERE correlation_id LIKE 'golden-%';

-- What was paid.
INSERT INTO request_log (id, correlation_id, timestamp, model, prompt_hash, prompt_tokens,
    completion_tokens, total_tokens, latency_ms, client_id, cost, energy_kwh, grams_co2,
    cost_avoided, grams_co2_avoided, cache_hit, cached_prompt_tokens, pricing_basis,
    currency, provider, grid_zone, grid_intensity_g_per_kwh, grid_zone_source,
    region_provenance, energy_source, pue, mode)
SELECT gen_random_uuid(), v.cid, v.at::timestamptz, 'gpt-5', 'h', v.tokens, v.tokens / 5,
       v.tokens + v.tokens / 5, 300, v.client, v.cost, v.kwh, v.co2, 0, 0, false, v.cached,
       v.basis, 'EUR', 'openai', 'US-CAL-CISO', 250.0, 'PROVIDER_REGION', 'ASSUMED',
       'MODELLED', 1.1, v.mode
  FROM (VALUES
    ('golden-a1',  'golden-a', '2001-04-02T10:00:00Z', 100, 10, 0.05, 0.0020, 0.50, 'SPLIT', 'SHADOW'),
    ('golden-a2',  'golden-a', '2001-04-02T10:01:00Z', 100, 10, 0.04, 0.0016, 0.40, 'SPLIT', 'SHADOW'),
    ('golden-a3',  'golden-a', '2001-04-02T10:02:00Z', 100, 10, 0.03, 0.0012, 0.30, 'SPLIT', 'SHADOW'),
    ('golden-a4',  'golden-a', '2001-04-03T10:00:00Z', 100, 10, 0.06, 0.0024, 0.60, 'SPLIT', 'SHADOW'),
    ('golden-a5',  'golden-a', '2001-04-03T10:01:00Z', 100, 10, 0.02, 0.0008, 0.20, 'SPLIT', 'SHADOW'),
    ('golden-a6',  'golden-a', '2001-04-04T10:00:00Z', 100, 10, 0.08, 0.0032, 0.80, 'SPLIT', 'SHADOW'),
    ('golden-a7',  'golden-a', '2001-04-05T10:00:00Z',   0, NULL, 0.00, 0.0000, 0.00, 'NONE', 'SHADOW'),
    ('golden-a8',  'golden-a', '2001-04-06T10:00:00Z', 100, 10, 0.01, 0.0004, 0.10, 'SPLIT', 'SHADOW'),
    ('golden-a9',  'golden-a', '2001-04-07T10:00:00Z', 100, 10, 0.50, 0.0200, 5.00, 'SPLIT', 'ENFORCE'),
    ('golden-a10', 'golden-a', '2001-05-01T00:00:00Z', 100, 10, 0.50, 0.0200, 5.00, 'SPLIT', 'SHADOW'),
    ('golden-b1',  'golden-b', '2001-04-08T10:00:00Z', 100, NULL, 0.02, 0.0008, 0.20, 'BLENDED', 'SHADOW'),
    ('golden-b2',  'golden-b', '2001-04-08T10:01:00Z', 100, 10, 0.03, 0.0012, 0.30, 'SPLIT', 'SHADOW')
  ) AS v(cid, client, at, tokens, cached, cost, kwh, co2, basis, mode);

-- What would have been paid, priced at replay.
INSERT INTO shadow_counterfactual (id, correlation_id, client_id, created_at, outcome, model,
    prompt_tokens, completion_tokens, total_tokens, cached_prompt_tokens, cost, pricing_basis,
    currency, energy_kwh, grams_co2, provider, grid_zone, grid_intensity_g_per_kwh,
    grid_zone_source, region_provenance, energy_source, pue)
SELECT gen_random_uuid(), v.cid, v.client, v.at::timestamptz, v.outcome, v.model, 100, 20, 120,
       10, v.cost, v.basis, 'EUR', v.kwh, v.co2, v.provider, v.zone, v.intensity,
       'PROVIDER_REGION', v.region, v.source, v.pue
  FROM (VALUES
    ('golden-a1',  'golden-a', '2001-04-02T10:00:01Z', 'WOULD_HIT', NULL, 0.000, 'NONE', 0.0000, 0.00, NULL, NULL, 0.0, NULL, 'NOT_ACCOUNTED', NULL),
    ('golden-a2',  'golden-a', '2001-04-02T10:01:01Z', 'WOULD_HIT', NULL, 0.000, 'NONE', 0.0000, 0.00, NULL, NULL, 0.0, NULL, 'NOT_ACCOUNTED', NULL),
    ('golden-a3',  'golden-a', '2001-04-02T10:02:01Z', 'WOULD_HIT', NULL, 0.000, 'NONE', 0.0000, 0.00, NULL, NULL, 0.0, NULL, 'NOT_ACCOUNTED', NULL),
    ('golden-a4',  'golden-a', '2001-04-03T10:00:01Z', 'ROUTED', 'small', 0.006, 'SPLIT', 0.0004, 0.08, 'mistral', 'FR', 50.0, 'KNOWN', 'MODELLED', 1.2),
    ('golden-a5',  'golden-a', '2001-04-03T10:01:01Z', 'ROUTED', 'qwen2.5:3b', 0.000, 'NONE', 0.0000, 0.00, 'ollama', NULL, 0.0, NULL, 'NOT_ACCOUNTED', NULL),
    ('golden-a6',  'golden-a', '2001-04-04T10:00:01Z', 'PASSED_THROUGH', 'gpt-5', 0.080, 'SPLIT', 0.0032, 0.80, 'openai', 'US-CAL-CISO', 250.0, 'ASSUMED', 'MODELLED', 1.1),
    ('golden-a10', 'golden-a', '2001-05-01T00:00:01Z', 'ROUTED', 'small', 0.050, 'SPLIT', 0.0040, 0.80, 'mistral', 'FR', 50.0, 'KNOWN', 'MODELLED', 1.2),
    ('golden-b1',  'golden-b', '2001-04-08T10:00:01Z', 'ROUTED', 'small', 0.002, 'BLENDED', 0.0002, 0.04, 'mistral', 'FR', 50.0, 'KNOWN', 'MODELLED', 1.2),
    ('golden-b2',  'golden-b', '2001-04-08T10:01:01Z', 'WOULD_HIT', NULL, 0.000, 'NONE', 0.0000, 0.00, NULL, NULL, 0.0, NULL, 'NOT_ACCOUNTED', NULL)
  ) AS v(cid, client, at, outcome, model, cost, basis, kwh, co2, provider, zone, intensity,
         region, source, pue);

-- The chain's SHADOW verdicts; one ENFORCE row the report must ignore.
INSERT INTO cache_decision (id, correlation_id, created_at, prompt_hash, outcome,
    similarity_score, threshold, mode)
SELECT gen_random_uuid(), v.cid, '2001-04-02T10:00:00Z'::timestamptz, 'h', v.outcome,
       CASE v.outcome WHEN 'HIT' THEN 0.97 WHEN 'MISS' THEN 0.41 ELSE 0 END, 0.92, v.mode
  FROM (VALUES
    ('golden-a1', 'HIT', 'SHADOW'), ('golden-a2', 'HIT', 'SHADOW'),
    ('golden-a3', 'HIT', 'SHADOW'), ('golden-a4', 'MISS', 'SHADOW'),
    ('golden-a5', 'MISS', 'SHADOW'), ('golden-a6', 'BYPASS', 'SHADOW'),
    ('golden-a7', 'MISS', 'SHADOW'), ('golden-a9', 'MISS', 'ENFORCE'),
    ('golden-b1', 'MISS', 'SHADOW'), ('golden-b2', 'HIT', 'SHADOW')
  ) AS v(cid, outcome, mode);

INSERT INTO routing_decision (id, correlation_id, created_at, prompt_hash, prompt_length,
    chosen_tier, chosen_model_id, decision_reason, routing_latency_ms, mode)
SELECT gen_random_uuid(), v.cid, '2001-04-02T10:00:00Z'::timestamptz, 'h', 2, v.tier, v.model,
       v.reason, 3, 'SHADOW'
  FROM (VALUES
    ('golden-a4', 'CLOUD_ENTRY', 'small', 'MATCH'),
    ('golden-a5', 'LOCAL', 'qwen2.5:3b', 'MATCH'),
    ('golden-a6', 'CLOUD_PREMIUM', 'gpt-5', 'PASSTHROUGH_DEFAULT'),
    ('golden-a7', 'CLOUD_ENTRY', 'small', 'MATCH'),
    ('golden-b1', 'CLOUD_ENTRY', 'small', 'MATCH')
  ) AS v(cid, tier, model, reason);

-- Would the cached answers have been right? (v4 D.2)
INSERT INTO would_hit_assessment (id, correlation_id, client_id, created_at,
    answer_similarity, beyond_window, judge_outcome, judge_verdict, judge_model_id,
    rubric_version)
SELECT gen_random_uuid(), v.cid, v.client, v.at::timestamptz, v.similarity, false, v.outcome,
       v.verdict, v.judge, v.rubric
  FROM (VALUES
    ('golden-a1', 'golden-a', '2001-04-02T10:00:02Z', 0.95, 'JUDGED', 'YES', 'gpt-5-mini', 'would-hit-v1'),
    ('golden-a2', 'golden-a', '2001-04-02T10:01:02Z', 0.71, 'JUDGED', 'NO', 'gpt-5-mini', 'would-hit-v1'),
    ('golden-a3', 'golden-a', '2001-04-02T10:02:02Z', 0.90, 'NOT_SAMPLED', NULL, NULL, NULL),
    ('golden-b2', 'golden-b', '2001-04-08T10:01:02Z', 0.62, 'JUDGED', 'NO', 'gpt-5-mini', 'would-hit-v1')
  ) AS v(cid, client, at, similarity, outcome, verdict, judge, rubric);
