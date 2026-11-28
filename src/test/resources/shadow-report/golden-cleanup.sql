-- Removes the golden dataset (ShadowReportGoldenTest).
DELETE FROM shadow_counterfactual WHERE correlation_id LIKE 'golden-%';
DELETE FROM cache_decision WHERE correlation_id LIKE 'golden-%';
DELETE FROM routing_decision WHERE correlation_id LIKE 'golden-%';
DELETE FROM would_hit_assessment WHERE correlation_id LIKE 'golden-%';
DELETE FROM request_log WHERE correlation_id LIKE 'golden-%';
