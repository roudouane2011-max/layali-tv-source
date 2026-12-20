-- Layali end-to-end sync keys (v1.105, docs/SYNC-E2E.md)
-- ACTIVATION (Ridwan, in Supabase SQL Editor): paste this whole file, run.
-- Verified live 2026-12-20: public.layali_account_keys does NOT exist yet
-- (PostgREST PGRST205). Until this is pasted, E2E activation fails honestly
-- in the app and sync keeps working in l1 mode. E2E is OFF by default for
-- every account even after this table exists.
--
-- The server only ever stores the DEK wrapped under the user's recovery
-- code ("ek2|salt|iv+ct", account-bound AAD). No plaintext key, no code.
-- Creation from the app is INSERT-ONLY (primary key conflict = race loser,
-- nothing overwritten). Rotation is an epoch-conditional UPDATE.

create table if not exists public.layali_account_keys (
  user_id uuid primary key default auth.uid()
    references auth.users (id) on delete cascade,
  wrapped_dek text not null
    check (wrapped_dek like 'ek2|%' and length(wrapped_dek) between 40 and 512),
  epoch integer not null default 1 check (epoch >= 1),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

alter table public.layali_account_keys enable row level security;

-- Least privilege: anon gets nothing; authenticated gets only the three
-- operations the app performs, and RLS narrows each to own rows.
revoke all on public.layali_account_keys from anon;
revoke all on public.layali_account_keys from authenticated;
grant select, insert, update on public.layali_account_keys to authenticated;

drop policy if exists layali_account_keys_select_own on public.layali_account_keys;
create policy layali_account_keys_select_own
  on public.layali_account_keys for select
  to authenticated
  using (auth.uid() = user_id);

drop policy if exists layali_account_keys_insert_own on public.layali_account_keys;
create policy layali_account_keys_insert_own
  on public.layali_account_keys for insert
  to authenticated
  with check (auth.uid() = user_id);

drop policy if exists layali_account_keys_update_own on public.layali_account_keys;
create policy layali_account_keys_update_own
  on public.layali_account_keys for update
  to authenticated
  using (auth.uid() = user_id)
  with check (auth.uid() = user_id);

-- No delete policy: key rows die only with the account (FK cascade),
-- so a compromised session cannot wipe the wrapped key and lock the
-- owner out of l2 records.
