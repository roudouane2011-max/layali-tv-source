-- =====================================================================
-- Layali TV — diagnostics reports (insert-only, 30-day retention)
-- =====================================================================
--
-- STATUS: RECONSTRUCTED FROM THE CLIENT, NOT DUMPED FROM PRODUCTION.
-- Added 2026-12-28 (audit item 2). docs/PRIVACY.md cited this exact
-- filename for two claims — "the table accepts inserts only" and "reports
-- are kept 30 days" — with no file behind it, so neither could be checked.
--
-- Producer: Telemetry.post() -> POST {PROJECT_URL}/rest/v1/layali_diagnostics_reports
--           body {"payload": <json>}, authenticated with the ANON key only.
--           (There is no user token on this path: a device that is not
--           signed in can still send, which is why this is the one table
--           anon may write to besides pairing sessions.)
--
-- Payload keys come from TelemetryPolicy.buildPayload() and are the ENTIRE
-- allowlist — nothing else can leak, by construction:
--   install_uuid   text    per-install random UUID (Telemetry.installUuid),
--                          NOT a hardware id: it resets with the app data
--   app_version    text    versionName, e.g. "1.137"
--   version_code   integer e.g. 138
--   android_sdk    integer Build.VERSION.SDK_INT
--   crash_class    text    exception class name only, sanitised by
--                          TelemetryPolicy.sanitiseCrashClass() — message,
--                          paths and anything after ':' or a space are cut
--   crash_count    integer
--   by_type        object  per source TYPE: {sources, played, failed, stalls}
--
-- Deliberately absent, and this table must never accept them (SECURITY.md
-- "Redactor must mask credentials in any scheme"): no host, no URL, no
-- channel or title name, no email, no user id, no viewing history, no
-- profile name. Guard.log/DiagLog run every line through guard/Redactor
-- before it reaches a report; the payload above never carries free text at
-- all, which is the stronger guarantee.
-- =====================================================================

create table if not exists public.layali_diagnostics_reports (
  -- Server-stamped: the client cannot influence retention maths or ordering.
  received_at timestamptz not null default now(),
  -- Random per row so a repeated report cannot be upserted/deduped by a
  -- client-chosen key. Supabase's own analytics id is avoided on purpose.
  id          uuid        not null default gen_random_uuid() primary key,
  payload     jsonb       not null,
  -- Cap the row size at the same limit the client enforces
  -- (TelemetryPolicy.MAX_PAYLOAD_BYTES = 64 KiB) so a hostile or buggy
  -- client cannot grow the table with megabyte blobs. octet_length counts
  -- bytes, which is what the client truncates on.
  constraint layali_diagnostics_payload_size
    check (octet_length(payload::text) <= 65536)
);

create index if not exists layali_diagnostics_received_idx
  on public.layali_diagnostics_reports (received_at desc);

-- Handy for the actual question diagnostics exists to answer, without
-- forcing a full JSON scan of the table:
create index if not exists layali_diagnostics_version_idx
  on public.layali_diagnostics_reports ((payload->>'app_version'), received_at desc);

alter table public.layali_diagnostics_reports enable row level security;

-- Least privilege, and this is the whole point of the file:
--   anon         -> INSERT only.   Cannot select, update or delete: a leaked
--                   public key cannot read other users' reports, nor wipe
--                   the table, nor edit a report after the fact.
--   authenticated-> nothing at all. The app never queries this table with a
--                   user token; a user's own reports are not exposed via the
--                   API either (they are read in the Supabase dashboard).
revoke all on public.layali_diagnostics_reports from anon;
revoke all on public.layali_diagnostics_reports from authenticated;
grant insert on public.layali_diagnostics_reports to anon;

drop policy if exists layali_diagnostics_anon_insert on public.layali_diagnostics_reports;
create policy layali_diagnostics_anon_insert
  on public.layali_diagnostics_reports for insert
  to anon
  with check (true);

-- No select/update/delete policy for ANY role: insert-only is enforced by
-- both the grants above and the absence of these policies. If a future
-- feature needs reads, add a service-role path, never an anon one.

-- ---------------------------------------------------------------------
-- 30-day retention
-- ---------------------------------------------------------------------
--
-- docs/PRIVACY.md states reports are kept for 30 days. A policy on paper
-- is not a policy unless something enforces it — Supabase Postgres has no
-- TTL, so this needs pg_cron. Until the owner runs this, the promise in
-- PRIVACY.md is unbacked: say so rather than claim it.
--
-- owner step (Supabase SQL Editor, once):
--   create extension if not exists pg_cron;
--   select cron.schedule(
--     'layali-diagnostics-retention',
--     '17 3 * * *',
--     $$delete from public.layali_diagnostics_reports
--       where received_at < now() - interval '30 days'$$
--   );
--
-- Verify it is actually running:
--   select jobname, schedule, active from cron.job where jobname = 'layali-diagnostics-retention';
--   select * from cron.job_run_details
--     where jobname = 'layali-diagnostics-retention' order by start_time desc limit 3;

-- ---------------------------------------------------------------------
-- verification after applying
-- ---------------------------------------------------------------------
--
-- a) anon can insert:
--      -- with the anon key, the app's own POST must return 201
--      insert into public.layali_diagnostics_reports(payload)
--        values ('{"app_version":"test"}'::jsonb);
--
-- b) anon cannot read:
--      set role anon; select count(*) from public.layali_diagnostics_reports;
--        -> expected: ERROR 42501
--      reset role;
--
-- c) anon cannot delete or update:
--      set role anon; delete from public.layali_diagnostics_reports;
--        -> expected: ERROR 42501
--      reset role;
--
-- d) oversized payloads are refused (client already caps, this is the wall):
--      insert into public.layali_diagnostics_reports(payload)
--        values (('{"x":"' || repeat('a', 70000) || '"}')::jsonb);
--        -> expected: ERROR 23514 (layali_diagnostics_payload_size)
--
-- e) RLS on:
--      select relname, relrowsecurity from pg_class
--        where relname = 'layali_diagnostics_reports';
