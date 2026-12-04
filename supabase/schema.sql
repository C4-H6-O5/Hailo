-- Hailo Supabase Schema (run in Supabase SQL Editor)
-- Privacy-by-design: only event metadata and anonymized connection telemetry are stored in the cloud.
-- Full business card PII (bio, links, profile details) stays encrypted on-device in SQLCipher.

create table if not exists public.events (
    code text primary key,
    name text not null,
    secret_key text not null,
    created_at timestamptz not null default now()
);

create table if not exists public.connection_logs (
    id bigint generated always as identity primary key,
    user_short_id bigint not null,
    peer_short_id bigint not null,
    event_hash integer not null,
    method text not null check (method in ('BLE+NEARBY', 'NFC')),
    timestamp bigint not null,
    synced_at timestamptz not null default now(),
    constraint connection_logs_unique_pair unique (user_short_id, peer_short_id, event_hash)
);

alter table public.events enable row level security;
alter table public.connection_logs enable row level security;

grant usage on schema public to anon, authenticated;
grant select, insert, update on public.events to anon, authenticated;
grant select, insert, update on public.connection_logs to anon, authenticated;
grant usage, select on all sequences in schema public to anon, authenticated;

-- Attendees can verify event codes and organizers can register created events.
drop policy if exists "events_read_anon" on public.events;
create policy "events_read_anon"
    on public.events
    for select
    to anon, authenticated
    using (true);

drop policy if exists "events_insert_anon" on public.events;
create policy "events_insert_anon"
    on public.events
    for insert
    to anon, authenticated
    with check (true);

drop policy if exists "events_update_anon" on public.events;
create policy "events_update_anon"
    on public.events
    for update
    to anon, authenticated
    using (true)
    with check (true);

-- Opt-in clients can upsert their own anonymized connection logs.
drop policy if exists "connection_logs_insert_anon" on public.connection_logs;
create policy "connection_logs_insert_anon"
    on public.connection_logs
    for insert
    to anon, authenticated
    with check (true);

drop policy if exists "connection_logs_update_anon" on public.connection_logs;
create policy "connection_logs_update_anon"
    on public.connection_logs
    for update
    to anon, authenticated
    using (true)
    with check (true);

-- Seed default campus event (update secret_key before production deployment).
insert into public.events (code, name, secret_key)
values ('CICS-2026', 'CICS Tech Summit', 'CICS-2026')
on conflict (code) do nothing;
