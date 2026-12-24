-- Phone TV accounts: one row per person, holding the setup that follows them
-- (settings, library, history, where they stopped). Add-on links and sign-ins
-- to other services are never sent here.

create table if not exists public.setups (
  user_id uuid primary key references auth.users(id) on delete cascade,
  data jsonb not null default '{}'::jsonb,
  updated_at timestamptz not null default now(),
  constraint setups_small check (pg_column_size(data) < 3000000)
);
alter table public.setups enable row level security;

drop policy if exists "read own setup" on public.setups;
drop policy if exists "add own setup" on public.setups;
drop policy if exists "change own setup" on public.setups;
drop policy if exists "remove own setup" on public.setups;
create policy "read own setup" on public.setups for select to authenticated using ((select auth.uid()) = user_id);
create policy "add own setup" on public.setups for insert to authenticated with check ((select auth.uid()) = user_id);
create policy "change own setup" on public.setups for update to authenticated using ((select auth.uid()) = user_id) with check ((select auth.uid()) = user_id);
create policy "remove own setup" on public.setups for delete to authenticated using ((select auth.uid()) = user_id);
revoke all on public.setups from anon;
grant select, insert, update, delete on public.setups to authenticated;

-- Deleting an account removes the person and, through the reference above, their setup.
create or replace function public.delete_account() returns void
language sql security definer set search_path = ''
as $$ delete from auth.users where id = (select auth.uid()); $$;
revoke all on function public.delete_account() from public, anon;
grant execute on function public.delete_account() to authenticated;

-- Signing a TV in from a phone. The TV makes a code and keeps a secret; the phone,
-- once signed in, hands its sign-in over under that code; the TV collects it with
-- the secret. A code lasts fifteen minutes and is used once. No policies: only the
-- three functions below can touch the table.
create table if not exists public.links (
  code text primary key,
  secret_hash text not null,
  token text,
  created_at timestamptz not null default now()
);
alter table public.links enable row level security;
revoke all on public.links from anon, authenticated;

create or replace function public.link_start(p_code text, p_secret_hash text) returns void
language plpgsql security definer set search_path = ''
as $$
begin
  if p_code !~ '^[A-Z2-9]{8}$' or p_secret_hash !~ '^[0-9a-f]{64}$' then raise exception 'bad code'; end if;
  delete from public.links where created_at < now() - interval '15 minutes';
  if (select count(*) from public.links) > 5000 then raise exception 'busy'; end if;
  insert into public.links (code, secret_hash) values (p_code, p_secret_hash);
end $$;

create or replace function public.link_approve(p_code text, p_token text) returns boolean
language plpgsql security definer set search_path = ''
as $$
declare n int;
begin
  if (select auth.uid()) is null then raise exception 'sign in first'; end if;
  if length(p_token) > 2000 then raise exception 'bad token'; end if;
  update public.links set token = p_token
    where code = upper(p_code) and token is null and created_at > now() - interval '15 minutes';
  get diagnostics n = row_count;
  return n = 1;
end $$;

create or replace function public.link_take(p_code text, p_secret text) returns text
language plpgsql security definer set search_path = ''
as $$
declare t text;
begin
  select token into t from public.links
    where code = p_code and secret_hash = encode(sha256(convert_to(p_secret, 'UTF8')), 'hex')
      and created_at > now() - interval '15 minutes';
  if t is not null then delete from public.links where code = p_code; end if;
  return t;
end $$;

revoke all on function public.link_start(text, text) from public;
revoke all on function public.link_approve(text, text) from public, anon;
revoke all on function public.link_take(text, text) from public;
grant execute on function public.link_start(text, text) to anon, authenticated;
grant execute on function public.link_approve(text, text) to authenticated;
grant execute on function public.link_take(text, text) to anon, authenticated;
