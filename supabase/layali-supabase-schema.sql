-- =====================================================================
-- Layali TV — Supabase schema (sync + TV pairing + devices)
-- =====================================================================
-- WHY THIS FILE EXISTS
--   The APK ships the project URL and the anon key, and that anon key is
--   the only thing standing between the internet and these tables. The
--   schema was never in the repo, so row-level security could not be
--   reviewed, and the tables the client calls (layali_sync_records,
--   layali_pairing_sessions, layali_devices + four RPCs) were created by
--   hand in the dashboard. Every statement below is idempotent: paste the
--   whole file into the Supabase SQL editor and re-run it after any
--   change.
--
-- SECURITY MODEL
--   * RLS is ON for every table, with no "allow all" policy anywhere.
--   * Clients never UPDATE the pairing table: the two SECURITY DEFINER
--     RPCs own every state change (single-use, expiry, attempts).
--   * Column-level grants make the pairing payload unreadable from the
--     table API: the TV may read (id, status) only and insert
--     (id, code_hash) only. The encrypted payload is reachable ONLY
--     through exchange_layali_pairing(), after the code matches.
--   * The pairing payload is encrypted client-side under the 6-digit
--     code (SbCrypto), so even a database dump yields ciphertext.
--
-- PAIRING FLOW
--   TV (anon):  insert {id, code_hash}           -> phone shows 6 digits
--   phone (authenticated): rpc confirm_layali_pairing(code, payload_enc)
--   TV (anon):  rpc exchange_layali_pairing(id, code) -> payload_enc
--   Expiry is anchored server-side (now() + 10 min), never by the TV
--   clock, because cheap boxes boot with a wrong wall clock.
-- =====================================================================

create extension if not exists pgcrypto;

-- ---------------------------------------------------------------------
-- 1. Sync records: one row per (user, profile). Newest updated_at wins.
-- ---------------------------------------------------------------------
create table if not exists public.layali_sync_records (
    user_id    uuid        not null default auth.uid()
                           references auth.users (id) on delete cascade,
    profile_id text        not null,
    updated_at bigint      not null,
    device_id  text,
    payload    jsonb       not null,
    primary key (user_id, profile_id)
);

alter table public.layali_sync_records enable row level security;

drop policy if exists sync_own_select on public.layali_sync_records;
create policy sync_own_select on public.layali_sync_records
    for select to authenticated using (user_id = auth.uid());

drop policy if exists sync_own_insert on public.layali_sync_records;
create policy sync_own_insert on public.layali_sync_records
    for insert to authenticated with check (user_id = auth.uid());

drop policy if exists sync_own_update on public.layali_sync_records;
create policy sync_own_update on public.layali_sync_records
    for update to authenticated using (user_id = auth.uid())
    with check (user_id = auth.uid());

drop policy if exists sync_own_delete on public.layali_sync_records;
create policy sync_own_delete on public.layali_sync_records
    for delete to authenticated using (user_id = auth.uid());

revoke all on public.layali_sync_records from anon;
grant select, insert, update, delete on public.layali_sync_records to authenticated;

-- ---------------------------------------------------------------------
-- 2. Devices: what the account page lists and can revoke.
-- ---------------------------------------------------------------------
create table if not exists public.layali_devices (
    user_id     uuid        not null default auth.uid()
                            references auth.users (id) on delete cascade,
    device_id   text        not null,
    name        text,
    device_kind text,
    app_version text,
    last_seen   timestamptz not null default now(),
    revoked_at  timestamptz,
    primary key (user_id, device_id)
);

alter table public.layali_devices enable row level security;

drop policy if exists devices_own_select on public.layali_devices;
create policy devices_own_select on public.layali_devices
    for select to authenticated using (user_id = auth.uid());

revoke all on public.layali_devices from anon;
-- Writes go through the RPCs below only (no direct insert/update grant).
grant select on public.layali_devices to authenticated;

create or replace function public.layali_register_device(
    p_device_id   text,
    p_name        text,
    p_kind        text,
    p_app_version text
) returns jsonb
language plpgsql
security definer
set search_path = public
as $$
begin
    if auth.uid() is null then
        return jsonb_build_object('ok', false, 'error', 'not_authenticated');
    end if;
    insert into public.layali_devices as d
        (user_id, device_id, name, device_kind, app_version, last_seen, revoked_at)
    values
        (auth.uid(), p_device_id, p_name, p_kind, p_app_version, now(), null)
    on conflict (user_id, device_id) do update
        set name        = excluded.name,
            device_kind = excluded.device_kind,
            app_version = excluded.app_version,
            last_seen   = now(),
            revoked_at  = null;   -- re-pairing an old device clears the revoke
    return jsonb_build_object('ok', true);
end;
$$;

create or replace function public.layali_revoke_device(p_device_id text)
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
declare
    v_n int;
begin
    if auth.uid() is null then
        return jsonb_build_object('ok', false, 'error', 'not_authenticated');
    end if;
    update public.layali_devices
       set revoked_at = now()
     where user_id = auth.uid() and device_id = p_device_id;
    get diagnostics v_n = row_count;
    return jsonb_build_object('ok', v_n > 0);
end;
$$;

-- Account deletion. Must be created by the dashboard SQL editor so the
-- function owner is a role allowed to touch auth.users; every table
-- above references auth.users with ON DELETE CASCADE.
create or replace function public.layali_delete_account()
returns jsonb
language plpgsql
security definer
set search_path = public
as $$
begin
    if auth.uid() is null then
        return jsonb_build_object('ok', false, 'error', 'not_authenticated');
    end if;
    delete from auth.users where id = auth.uid();
    return jsonb_build_object('ok', true);
end;
$$;

revoke all on function public.layali_register_device(text, text, text, text) from anon;
revoke all on function public.layali_revoke_device(text) from anon;
revoke all on function public.layali_delete_account() from anon;
grant execute on function public.layali_register_device(text, text, text, text) to authenticated;
grant execute on function public.layali_revoke_device(text) to authenticated;
grant execute on function public.layali_delete_account() to authenticated;

-- ---------------------------------------------------------------------
-- 3. Pairing sessions (TV <-> phone hand-off).
-- ---------------------------------------------------------------------
create table if not exists public.layali_pairing_sessions (
    id           uuid        primary key,
    code_hash    text        not null,
    status       text        not null default 'pending'
                             check (status in ('pending', 'confirmed', 'used', 'expired')),
    payload_enc  text,
    user_id      uuid        references auth.users (id) on delete cascade,
    attempts     int         not null default 0,
    created_at   timestamptz not null default now(),
    expires_at   timestamptz not null default now() + interval '10 minutes',
    confirmed_at timestamptz,
    consumed_at  timestamptz
);

create index if not exists pairing_live_idx
    on public.layali_pairing_sessions (status, expires_at);
create index if not exists pairing_user_idx
    on public.layali_pairing_sessions (user_id, created_at desc);

alter table public.layali_pairing_sessions enable row level security;

-- TV inserts the row (id + code_hash only; everything else defaults).
drop policy if exists pairing_tv_insert on public.layali_pairing_sessions;
create policy pairing_tv_insert on public.layali_pairing_sessions
    for insert to anon
    with check (status = 'pending'
                and payload_enc is null
                and user_id is null
                and attempts = 0
                and expires_at > now());

-- TV polls status by id. The column grants below limit the readable
-- surface to (id, status) — the payload is never exposed by the table.
drop policy if exists pairing_tv_poll on public.layali_pairing_sessions;
create policy pairing_tv_poll on public.layali_pairing_sessions
    for select to anon using (true);

drop policy if exists pairing_owner_select on public.layali_pairing_sessions;
create policy pairing_owner_select on public.layali_pairing_sessions
    for select to authenticated using (user_id = auth.uid());

revoke all on public.layali_pairing_sessions from anon, authenticated;
grant insert (id, code_hash) on public.layali_pairing_sessions to anon;
grant select (id, status)     on public.layali_pairing_sessions to anon;
grant select                  on public.layali_pairing_sessions to authenticated;

-- Failed-attempt ledger: the phone only knows the 6-digit code, so a
-- wrong code cannot be attributed to one session row. Rate limit per
-- account instead (10 failures / 10 minutes -> 'locked').
create table if not exists public.layali_pairing_attempts (
    user_id uuid        not null references auth.users (id) on delete cascade,
    at      timestamptz not null default now()
);
create index if not exists pairing_attempts_idx
    on public.layali_pairing_attempts (user_id, at desc);
alter table public.layali_pairing_attempts enable row level security;
revoke all on public.layali_pairing_attempts from anon, authenticated;

create or replace function public.confirm_layali_pairing(
    p_code    text,
    p_payload text
) returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    v_fails  int;
    v_row    public.layali_pairing_sessions;
begin
    if auth.uid() is null then
        return 'auth';
    end if;
    if p_code is null or p_code !~ '^[0-9]{6}$' or p_payload is null then
        return 'wrong';
    end if;

    select count(*) into v_fails
      from public.layali_pairing_attempts
     where user_id = auth.uid() and at > now() - interval '10 minutes';
    if v_fails >= 10 then
        return 'locked';
    end if;

    -- Match by recomputing sha256(id || ':' || code) for the handful of
    -- live sessions (10-minute window, indexed).
    select * into v_row
      from public.layali_pairing_sessions s
     where s.status = 'pending'
       and s.expires_at > now() - interval '1 hour'
       and encode(digest(s.id::text || ':' || p_code, 'sha256'), 'hex') = s.code_hash
     order by s.created_at desc
     limit 1
       for update;

    if v_row.id is null then
        insert into public.layali_pairing_attempts (user_id) values (auth.uid());
        return 'wrong';
    end if;

    if v_row.expires_at <= now() then
        update public.layali_pairing_sessions
           set status = 'expired'
         where id = v_row.id;
        return 'expired';
    end if;

    if v_row.status = 'confirmed' or v_row.status = 'used' then
        return 'used';
    end if;

    update public.layali_pairing_sessions
       set status       = 'confirmed',
           payload_enc  = p_payload,
           user_id      = auth.uid(),
           confirmed_at = now(),
           attempts     = attempts + 1
     where id = v_row.id;

    return 'confirmed';
end;
$$;

create or replace function public.exchange_layali_pairing(
    p_session uuid,
    p_code    text
) returns text
language plpgsql
security definer
set search_path = public
as $$
declare
    v_row public.layali_pairing_sessions;
begin
    if p_code is null or p_code !~ '^[0-9]{6}$' then
        return null;
    end if;

    select * into v_row
      from public.layali_pairing_sessions
     where id = p_session
       for update;

    if v_row.id is null then
        return null;
    end if;
    if encode(digest(v_row.id::text || ':' || p_code, 'sha256'), 'hex') <> v_row.code_hash then
        return null;
    end if;
    if v_row.expires_at <= now() then
        update public.layali_pairing_sessions set status = 'expired' where id = v_row.id;
        return null;
    end if;
    if v_row.status <> 'confirmed' then
        return null;
    end if;

    -- Single use: the payload is handed out exactly once.
    update public.layali_pairing_sessions
       set status = 'used', consumed_at = now()
     where id = v_row.id;

    return v_row.payload_enc;
end;
$$;

revoke all on function public.confirm_layali_pairing(text, text) from anon;
grant execute on function public.confirm_layali_pairing(text, text) to authenticated;
revoke all on function public.exchange_layali_pairing(uuid, text) from authenticated;
grant execute on function public.exchange_layali_pairing(uuid, text) to anon;

-- Housekeeping: drop dead sessions. Run from pg_cron if available;
-- harmless to run by hand.
create or replace function public.layali_purge_pairing()
returns int
language plpgsql
security definer
set search_path = public
as $$
declare
    v_n int;
begin
    delete from public.layali_pairing_sessions
     where expires_at < now() - interval '1 day';
    get diagnostics v_n = row_count;
    delete from public.layali_pairing_attempts where at < now() - interval '1 day';
    return v_n;
end;
$$;
revoke all on function public.layali_purge_pairing() from anon, authenticated;

-- ---------------------------------------------------------------------
-- 4. Account key (end-to-end sync).  See docs/SYNC-E2E.md.
-- ---------------------------------------------------------------------
-- ONE row per account holding the user's data key (DEK) wrapped under a
-- key derived from the 24-character recovery code the user keeps:
--
--     wrapped_dek = "ek2|" + b64(salt) + "|" + b64(iv + AES-256-GCM(KEK, DEK))
--     KEK         = PBKDF2-HMAC-SHA256(code, salt, 310000, 32 bytes)
--
-- The server can therefore store and serve the row, and still cannot
-- decrypt anything written as "l2:". Losing every device AND the code
-- means the data is unrecoverable — that is the point, and the app says
-- so twice before showing the code.
--
-- The row is only ever read/written by the owning account: RLS + column
-- grants keep it to (wrapped_dek, kdf, updated_at). No SECURITY DEFINER
-- function is needed because there is no cross-user read at all.
create table if not exists public.layali_account_keys (
    user_id     uuid        primary key default auth.uid()
                            references auth.users (id) on delete cascade,
    wrapped_dek text        not null,
    kdf         text        not null default 'pbkdf2-sha256-310000',
    updated_at  timestamptz not null default now(),
    -- A wrapped key is 16-byte salt + 32-byte DEK + 16-byte tag +
    -- 12-byte IV ~= 120 bytes; 40..400 base64 chars is the sane band.
    constraint account_keys_shape check (
        length(wrapped_dek) between 40 and 400
        and wrapped_dek like 'ek2|%'
    )
);

alter table public.layali_account_keys enable row level security;

drop policy if exists account_keys_own_select on public.layali_account_keys;
create policy account_keys_own_select on public.layali_account_keys
    for select to authenticated using (user_id = auth.uid());

drop policy if exists account_keys_own_insert on public.layali_account_keys;
create policy account_keys_own_insert on public.layali_account_keys
    for insert to authenticated with check (user_id = auth.uid());

drop policy if exists account_keys_own_update on public.layali_account_keys;
create policy account_keys_own_update on public.layali_account_keys
    for update to authenticated using (user_id = auth.uid())
    with check (user_id = auth.uid());

-- A wrapped key must never be overwritten by a client that merely
-- guesses: the update above needs the row anyway, and the "ek2|" guard
-- plus the length check keep junk out. Roles get no DELETE.
revoke all on public.layali_account_keys from anon, authenticated;
grant select, insert, update on public.layali_account_keys to authenticated;

-- Deleting the account removes the key row through the cascade, so a
-- later sign-up cannot inherit an old wrapped key.

-- ---------------------------------------------------------------------
-- 5. Self-check after pasting
-- ---------------------------------------------------------------------
-- select tablename, rowsecurity from pg_tables
--  where schemaname = 'public' and tablename like 'layali%';
-- select proname, proacl from pg_proc
--  where proname in ('confirm_layali_pairing','exchange_layali_pairing',
--                    'layali_register_device','layali_revoke_device');
-- -- account key: one row per account, RLS on, no anon access
-- select user_id, kdf, updated_at, length(wrapped_dek) as len
--   from public.layali_account_keys;
