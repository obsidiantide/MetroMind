-- Mean trains in service per line over each minute, as a JSON object {lineId: trains}; '{}' for minutes aggregated
-- before the telemetry carried a per-line count.
ALTER TABLE minute_kpi ADD COLUMN trains_by_line JSONB NOT NULL DEFAULT '{}'::jsonb;
