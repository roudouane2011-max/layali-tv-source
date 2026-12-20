-- =====================================================================
-- Layali TV — optional diagnostics (telemetry) schema
-- =====================================================================
-- SENDING IS OPT-IN. The app ships with telemetry OFF (Settings -> send
-- diagnostics defaults to "off" and nothing is sent until the viewer
-- explicitly allows it in the consent dialog). This table only exists so
-- that the code path in Telemetry.send() has somewhere to land when a
-- viewer does allow it.
--
-- The report payload is a redacted JSON summary produced by
-- guard/Redactor + guard/Diagnosis. Never add a column that could turn
-- this into a tracking table (no IP column, no device fingerprint).
--
-- Insert-only by design: nothing but the service role can read it, so a
-- leaked anon key cannot be used to enumerate other viewers' reports.
-- =====================================================================

create table if not exists public.layali_diagnostics_reports (
    id          bigserial   primary key,
    created_at  timestamptz not null default now(),
    app_version text,
    device_kind text,
    payload     jsonb       not null,
    constraint diagnostics_payload_size check (pg_column_size(payload) < 256 * 1024)
);

alter table public.layali_diagnostics_reports enable row level security;

-- Anon may only INSERT. No select policy exists, so the table API
-- returns zero rows for anon/authenticated even with a valid key.
drop policy if exists diagnostics_insert_only on public.layali_diagnostics_reports;
create policy diagnostics_insert_only on public.layali_diagnostics_reports
    for insert to anon, authenticated with check (true);

revoke all on public.layali_diagnostics_reports from anon, authenticated;
grant insert on public.layali_diagnostics_reports to anon, authenticated;
grant usage on sequence public.layali_diagnostics_reports_id_seq to anon, authenticated;

-- Retention: keep 30 days. Schedule with pg_cron when available.
create or replace function public.layali_purge_diagnostics()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
    v_n int;
begin
    delete from public.layali_diagnostics_reports
     where created_at < now() - interval '30 days';
    get diagnostics v_n = row_count;
    return v_n;
end;
$$;
revoke all on function public.layali_purge_diagnostics() from anon, authenticated;

-- Verification: anon insert must work, anon select must return nothing.
-- insert into public.layali_diagnostics_reports (payload) values ('{"t":"ping"}'::jsonb);
-- select count(*) from public.layali_diagnostics_reports;  -- as anon: 0 rows
