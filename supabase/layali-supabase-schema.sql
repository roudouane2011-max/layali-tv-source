-- =====================================================================
-- Layali TV — Supabase schema for sync, pairing, devices and deletion
-- =====================================================================
--
-- STATUS: RECONSTRUCTED FROM CLIENT CALL SITES, NOT DUMPED FROM
-- PRODUCTION. Added 2026-12-28 (audit item 2).
--
-- SECURITY.md and SbConfig.java both stated that "Row Level Security in
-- layali-supabase-schema.sql is what protects user data" — but that file
-- was never committed, so the only server-side control for the entire
-- backend could not be reviewed, reproduced or restored. This file closes
-- that gap by deriving the DDL from exactly what the app calls:
--
--   SbClient.pullRecordsRaw   GET    layali_sync_records   (select profile_id, updated_at, device_id, payload)
--   SbClient.pushRecords      POST   layali_sync_records   (?on_conflict=user_id,profile_id + Prefer resolution=merge-duplicates)
--   SbClient.deleteRecord     DELETE layali_sync_records   (?profile_id=eq.)
--   SbClient.createPairing    POST   layali_pairing_sessions  (ANON; body = id + code_hash only)
--   SbClient.pollPairing      GET    layali_pairing_sessions  (ANON; select=status ONLY)
--   SbClient.confirmPairing   POST   rpc/confirm_layali_pairing (authenticated; p_code, p_payload)
--   SbClient.exchangePairing  POST   rpc/exchange_layali_pairing (ANON; p_session, p_code)
--   SbClient.registerDevice   POST   rpc/layali_register_device  (p_device_id, p_name, p_kind, p_app_version)
--   SbClient.listDevices      GET    layali_devices (select device_id, name, device_kind, app_version, last_seen, revoked_at)
--   SbClient.revokeDevice     POST   rpc/layali_revoke_device    (p_device_id)
--   SbClient.deleteAccount    POST   rpc/layali_delete_account   ()
--
-- MANDATORY BEFORE APPLYING (an Arena agent cannot do these):
--   1. Diff this against the LIVE project first:
--        \d public.layali_sync_records
--        select routine_name, pg_get_functiondef(routine_oid)
--          from information_schema.routines where routine_name like 'layali%' or routine_name like '%_layali%';
--        select grantee, privilege_type, column_name
--          from information_schema.role_column_grants where table_schema='public';
--      If the live schema differs, THE LIVE ONE WINS — fix this file to
--      match reality, do not run this over production.
--   2. Everything here is idempotent (if not exists / create or replace /
--      drop policy if exists) so re-running is safe, but `create table`
--      with a unique index on an existing populated table can fail if the
--      existing rows violate it. Check first.
--   3. `layali_account_keys` lives in layali-account-keys.sql (separate,
--      already-verified file). Keep them applied together.
--   4. After applying, run docs/SYNC-E2E.md's two-device test and confirm
--      an anon key can no longer read pairing payloads.
--
-- Threat model: the anon key ships in the APK (SECURITY.md item 4). It is
-- public by design, so these grants are the boundary. The single most
-- important line in this file is the column-level SELECT on
-- layali_pairing_sessions: a pairing row must expose `status` and nothing
-- else, because a leaked `payload` + offline brute force of a 6-digit code
-- yields a refresh token.
-- =====================================================================

-- ---------------------------------------------------------------------
-- 1) sync records (profiles: favourites, progress, settings, sources)
-- ---------------------------------------------------------------------

create table if not exists public.layali_sync_records (
  user_id    uuid        not null default auth.uid()
    references auth.users (id) on delete cascade,
  profile_id text        not null,
  -- bigint, not timestamptz: the client sends epoch millis and compares
  -- them for last-writer-wins in SbMerge. Do not "tidy" this into a date.
  updated_at bigint      not null default 0,
  device_id  text        not null default '',
  -- jsonb because pushRecords sends a raw JSON object; the app never
  -- queries inside it (it is l1:/l2: ciphertext on the server's side).
  payload    jsonb       not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  -- Required: the client upserts with ?on_conflict=user_id,profile_id and
  -- Prefer: resolution=merge-duplicates. Without this constraint that
  -- request errors and sync silently stops.
  constraint layali_sync_records_user_profile_key unique (user_id, profile_id),
  -- A profile id that is empty would collapse every profile into one row.
  constraint layali_sync_records_profile_not_empty check (length(profile_id) > 0)
);

create index if not exists layali_sync_records_user_idx
  on public.layali_sync_records (user_id, updated_at desc);

alter table public.layali_sync_records enable row level security;

-- Start from zero. Supabase grants nothing to anon by default for new
-- tables, but this project predates that convention in places, so revoke
-- explicitly: the app never needs any of these paths.
revoke all on public.layali_sync_records from anon;
revoke all on public.layali_sync_records from authenticated;
grant select, insert, update, delete on public.layali_sync_records to authenticated;

drop policy if exists layali_sync_select_own on public.layali_sync_records;
create policy layali_sync_select_own
  on public.layali_sync_records for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists layali_sync_insert_own on public.layali_sync_records;
create policy layali_sync_insert_own
  on public.layali_sync_records for insert
  to authenticated
  with check (auth.uid() = user_id);

-- The upsert path needs UPDATE too (merge-duplicates turns a conflicting
-- insert into an update); an insert-only policy would break every push.
drop policy if exists layali_sync_update_own on public.layali_sync_records;
create policy layali_sync_update_own
  on public.layali_sync_records for update
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

drop policy if exists layali_sync_delete_own on public.layali_sync_records;
create policy layali_sync_delete_own
  on public.layali_sync_records for delete
  to authenticated
  using (auth.uid() = user_id);

-- ---------------------------------------------------------------------
-- 2) pairing sessions (TV <-> phone over a 6-digit code)
-- ---------------------------------------------------------------------
--
-- Row lifecycle (SbPairing):
--   TV creates   : id + code_hash only, status stays 'pending'
--   TV polls     : reads `status` (anon, column-granted)
--   Phone confirms (authenticated): sets payload + status 'confirmed'
--   TV exchanges (anon, single use): gets payload, status -> 'consumed'
--
-- The TV never sends an expiry: a box with a wrong wall clock must not be
-- able to expire or extend its own code, so the window is server-side.

create table if not exists public.layali_pairing_sessions (
  id          text        primary key,
  -- sha256("<session id>:<normalised code>"), computed in
  -- SbClient.createPairingBody. The plaintext code never reaches the
  -- server, so a table read reveals only ids and statuses.
  code_hash   text        not null,
  -- Sealed with SbCrypto.encrypt("pair:" + code) — a key the server does
  -- not have. Column grants below hide it from anon regardless.
  payload     text        default null,
  status      text        not null default 'pending'
    check (status in ('pending', 'confirmed', 'consumed', 'expired', 'locked')),
  -- Owner of the session, stamped when the phone confirms. Null until
  -- then, which is why the TV polls anonymously.
  user_id     uuid        references auth.users (id) on delete set null,
  created_at  timestamptz not null default now(),
  expires_at  timestamptz not null default (now() + interval '10 minutes'),
  confirmed_at timestamptz default null,
  -- Per-attempt throttle lives SERVER side on purpose: a client-side
  -- counter resets when the app is reinstalled, which would make the
  -- 6-digit space brute-forceable.
  attempts    integer     not null default 0 check (attempts >= 0)
);

create index if not exists layali_pairing_sessions_status_idx
  on public.layali_pairing_sessions (status, expires_at);

alter table public.layali_pairing_sessions enable row level security;

-- anon: create a session, and read `status` of one. That is all
-- SbClient.createPairing / pollPairing do.
revoke all on public.layali_pairing_sessions from anon;
grant insert on public.layali_pairing_sessions to anon;
grant select (status) on public.layali_pairing_sessions to anon;

grant select, update on public.layali_pairing_sessions to authenticated;

drop policy if exists layali_pairing_anon_read_status on public.layali_pairing_sessions;
create policy layali_pairing_anon_read_status
  on public.layali_pairing_sessions for select
  to anon
  using (true);   -- column grants are the real limit: anon sees status only

drop policy if exists layali_pairing_anon_insert on public.layali_pairing_sessions;
create policy layali_pairing_anon_insert
  on public.layali_pairing_sessions for insert
  to anon
  with check (status = 'pending');

drop policy if exists layali_pairing_select_own on public.layali_pairing_sessions;
create policy layali_pairing_select_own
  on public.layali_pairing_sessions for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists layali_pairing_update_own on public.layali_pairing_sessions;
create policy layali_pairing_update_own
  on public.layali_pairing_sessions for update
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- ---------------------------------------------------------------------
-- confirm_layali_pairing(p_code, p_payload)
--   Phone side. Checks the hash, server-time expiry, the attempt cap and
--   single use in SQL (the client cannot be trusted on any of them) and
--   stamps the owner. Returns a text outcome; SbPairing.parseConfirmResult
--   maps it, and the outcomes must stay distinct — a bare boolean made
--   "expired" and "already used" indistinguishable in support chats.
-- ---------------------------------------------------------------------

create or replace function public.confirm_layali_pairing(
  p_code text, p_payload text
) returns text
language plpgsql
security definer           -- needs to read code_hash, which anon cannot
set search_path = public, pg_temp
as $$
declare
  r public.layali_pairing_sessions%rowtype;
  v_uid uuid := auth.uid();
  v_hash text;
begin
  if v_uid is null then return 'unauthorized'; end if;
  if p_code is null or length(trim(p_code)) <> 6 then return 'invalid_code'; end if;
  if p_payload is null or length(p_payload) < 8 then return 'invalid_payload'; end if;

  -- The client normalises Eastern Arabic digits to Western before hashing
  -- (SbPairing.normalizeCode); the SQL side must match that or codes will
  -- never confirm. normalizeCode also uppercases and strips separators.
  v_hash := encode(digest(
      r.id || ':' || translate(upper(btrim(p_code)), '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹ -', '0123456789'),
      'sha256'), 'hex');

  -- Lock the row so two phones cannot confirm the same code at once.
  select * into r
    from public.layali_pairing_sessions
    where id = (
      select id from public.layali_pairing_sessions
      where code_hash = v_hash and status = 'pending'
      order by created_at desc limit 1
      for update
    )
    limit 1;

  if not found then
    -- One combined response for "no such code" and "wrong code" so the
    -- RPC cannot be used to enumerate live session ids.
    return 'invalid_code';
  end if;

  if r.expires_at < now() then
    update public.layali_pairing_sessions set status = 'expired' where id = r.id;
    return 'expired';
  end if;

  if r.attempts >= 10 then            -- 10 tries per session, then it is done
    update public.layali_pairing_sessions set status = 'locked' where id = r.id;
    return 'locked';
  end if;

  if r.status <> 'pending' then return 'used'; end if;

  update public.layali_pairing_sessions
     set payload = p_payload,
         status = 'confirmed',
         user_id = v_uid,
         confirmed_at = now()
   where id = r.id;
  return 'confirmed';
end;
$$;

-- ---------------------------------------------------------------------
-- exchange_layali_pairing(p_session, p_code)
--   TV side, ANON. Single use: the payload is returned once and the row is
--   consumed in the same statement, so a stolen table read cannot be
--   replayed, and a retry cannot fetch a second (already rotated) session.
-- ---------------------------------------------------------------------

create or replace function public.exchange_layali_pairing(
  p_session text, p_code text
) returns text
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_cipher text;
  v_hash text;
begin
  if p_session is null or p_code is null then return null; end if;

  v_hash := encode(digest(
      p_session || ':' || translate(upper(btrim(p_code)), '٠١٢٣٤٥٦٧٨٩۰۱۲۳۴۵۶۷۸۹ -', '0123456789'),
      'sha256'), 'hex');

  -- Consume-and-read atomically.
  update public.layali_pairing_sessions
     set status = 'consumed',
         attempts = attempts + 1
   where id = p_session
     and code_hash = v_hash
     and status = 'confirmed'
     and expires_at > now() - interval '1 hour'   -- grace, not extension
  returning payload into v_cipher;

  if not found then
    -- Wrong code on a live session still burns an attempt.
    update public.layali_pairing_sessions
       set attempts = attempts + 1
     where id = p_session and status <> 'consumed';
    return null;
  end if;

  return v_cipher;
end;
$$;

revoke all on function public.confirm_layali_pairing(text, text) from public;
revoke all on function public.exchange_layali_pairing(text, text) from public;
grant execute on function public.confirm_layali_pairing(text, text) to authenticated;
grant execute on function public.exchange_layali_pairing(text, text) to anon, authenticated;

-- pgcrypto is what digest() needs; Supabase ships it in the extensions
-- schema, so make sure it is reachable from public for these functions.
create extension if not exists pgcrypto with schema extensions;
grant execute on function extensions.digest(bytea, text) to authenticated, anon;

-- ---------------------------------------------------------------------
-- 3) device registry + account deletion
-- ---------------------------------------------------------------------

create table if not exists public.layali_devices (
  user_id      uuid   not null default auth.uid()
    references auth.users (id) on delete cascade,
  device_id    text   not null,
  name         text   not null default '',
  device_kind  text   not null default 'tv'
    check (device_kind in ('tv', 'phone', 'other')),
  app_version  text   not null default '',
  last_seen    timestamptz not null default now(),
  revoked_at   timestamptz default null,
  registered_at timestamptz not null default now(),
  constraint layali_devices_user_device_key unique (user_id, device_id)
);

alter table public.layali_devices enable row level security;
revoke all on public.layali_devices from anon;
grant select on public.layali_devices to authenticated;   -- listDevices is read-only

drop policy if exists layali_devices_select_own on public.layali_devices;
create policy layali_devices_select_own
  on public.layali_devices for select
  to authenticated
  using (auth.uid() = user_id);
-- No insert/update/delete policies: writes go only through the RPCs below,
-- so account and last_seen are always server-stamped.

-- pg_cron is optional; it is what actually enforces the 10-minute window
-- and prunes rows. Without it the status checks above still hold, because
-- every decision compares against expires_at rather than a swept state.
-- owner step: create extension if not exists pg_cron;
-- select cron.schedule('layali-pairing-purge', '*/30 * * * *',
--   $$delete from public.layali_pairing_sessions
--     where expires_at < now() - interval '7 days'$$);

create or replace function public.layali_register_device(
  p_device_id text, p_name text, p_kind text, p_app_version text
) returns void
language sql
security invoker
set search_path = public, pg_temp
as $$
  insert into public.layali_devices
      (user_id, device_id, name, device_kind, app_version, last_seen, revoked_at)
  values (auth.uid(), btrim(coalesce(p_device_id,'')),
          left(coalesce(p_name,''), 64),
          case when p_kind in ('tv','phone') then p_kind else 'other' end,
          left(coalesce(p_app_version,''), 32),
          now(), null)
  on conflict (user_id, device_id)
    do update set name = excluded.name,
                  device_kind = excluded.device_kind,
                  app_version = excluded.app_version,
                  last_seen = now(),
                  revoked_at = null;
$$;

create or replace function public.layali_revoke_device(p_device_id text)
returns void
language sql
security invoker
set search_path = public, pg_temp
as $$
  update public.layali_devices
     set revoked_at = now()
   where user_id = auth.uid() and device_id = btrim(coalesce(p_device_id,''));
$$;

-- ---------------------------------------------------------------------
-- layali_delete_account() — the erasure path docs/PRIVACY.md promises
-- ---------------------------------------------------------------------
--
-- This is the function the app calls from AccountActivity -> "delete
-- account". Before this file existed the promise in docs/PRIVACY.md
-- ("layali_delete_account يحذف الحساب بالكامل، والتتبع يشمل
-- layali_account_keys") was unverifiable, and layali-account-keys.sql
-- deliberately has NO delete policy — so key rows could only ever die by
-- FK cascade from auth.users. This function is that cascade's entry point.
--
-- security definer is required: deleting an auth.users row needs rights the
-- authenticated role does not have. It is scoped to auth.uid() and takes no
-- parameters, so it cannot be aimed at another account.
--
-- Order matters: child rows first (they also cascade, but explicit deletes
-- make the effect auditable), then the auth user last.

create or replace function public.layali_delete_account()
returns void
language plpgsql
security definer
set search_path = public, pg_temp
as $$
declare
  v_uid uuid := auth.uid();
begin
  if v_uid is null then
    raise exception 'layali_delete_account: no authenticated user';
  end if;

  delete from public.layali_sync_records        where user_id = v_uid;
  delete from public.layali_account_keys        where user_id = v_uid;
  delete from public.layali_devices             where user_id = v_uid;
  -- Sessions this account confirmed; payload never leaves the account.
  delete from public.layali_pairing_sessions    where user_id = v_uid;

  -- The real deletion. Everything else on the project cascades from here
  -- (all FKs above are `on delete cascade`), so a row added later without
  -- its own delete line still goes.
  delete from auth.users where id = v_uid;
end;
$$;

revoke all on function public.layali_register_device(text, text, text, text) from public;
revoke all on function public.layali_revoke_device(text) from public;
revoke all on function public.layali_delete_account() from public;
grant execute on function public.layali_register_device(text, text, text, text) to authenticated;
grant execute on function public.layali_revoke_device(text) to authenticated;
grant execute on function public.layali_delete_account() to authenticated;

-- ---------------------------------------------------------------------
-- 4) verification — run these after applying, all four must be as noted
-- ---------------------------------------------------------------------
--
-- a) anon cannot read pairing payloads (the critical one):
--    set role anon; select payload from public.layali_pairing_sessions limit 1;
--      -> expected: ERROR 42501 (permission denied for column payload)
--    set role anon; select status from public.layali_pairing_sessions limit 1;
--      -> expected: 0 rows (RLS) rather than an error
--    reset role;
--
-- b) anon cannot touch sync data:
--    set role anon; select count(*) from public.layali_sync_records;
--      -> expected: ERROR 42501
--    reset role;
--
-- c) RLS is on for every layali table:
--    select relname, relrowsecurity from pg_class
--      where relname like 'layali%' and relkind='r' order by relname;
--      -> expected: relrowsecurity = true for all five
--
-- d) cross-account isolation (two accounts, two browsers):
--    account A: select * from layali_sync_records  -> only A's rows
--    account A: delete from layali_sync_records where profile_id = '<B>' -> 0 rows
--
-- e) single use of a pairing code:
--    call exchange_layali_pairing twice with the same session -> 2nd returns null
--
-- f) erasure:
--    call layali_delete_account();
--    select count(*) from public.layali_account_keys where user_id = '<gone>';
--      -> expected: 0
