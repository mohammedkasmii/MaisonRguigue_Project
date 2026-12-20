-- Shared orders, passage requests, production work, processed commands, and the audit trail
-- (PROJECT_PLAN.md §5, §6 "Sync safeguards").
--
-- Money is stored in centimes and quantities in thousandths, as on the tablet. Rows created from a
-- tablet keep the tablet's UUID and permanent reference.

-- One counter for every synchronized row. Writes are serialized (see public.submit_command), so a
-- tablet that has read up to value N has seen every committed change numbered N or lower.
create sequence app.change_seq;

create table app.processed_commands (
  command_id uuid primary key,
  tablet_id uuid not null references app.tablets (id) on delete restrict,
  command_type text not null check (char_length(command_type) <= 64),
  -- SHA-256 of the payload's canonical jsonb text. A reused command ID with other content is refused.
  payload_sha256 text not null check (payload_sha256 ~ '^[0-9a-f]{64}$'),
  status text not null check (status in ('accepted', 'rejected')),
  result jsonb not null,
  -- As claimed in the payload; kept for rejected commands too, so it has no foreign key.
  claimed_actor_staff_id uuid,
  received_at timestamptz not null default now()
);

create table app.orders (
  id uuid primary key,
  reference text not null unique,
  tablet_id uuid not null references app.tablets (id) on delete restrict,
  taken_by_staff_id uuid not null references app.staff (id) on delete restrict,
  customer_name text not null check (char_length(btrim(customer_name)) between 1 and 200),
  customer_phone text not null check (char_length(btrim(customer_phone)) between 1 and 40),
  pickup_local_date date not null,
  pickup_local_time time(0) not null,
  pickup_time_zone text not null check (pickup_time_zone = 'Africa/Casablanca'),
  description text check (char_length(description) <= 2000),
  lifecycle_state text not null default 'confirmee'
    check (lifecycle_state in ('confirmee', 'recuperee', 'annulee', 'non_recuperee')),
  total_centimes bigint not null check (total_centimes >= 0),
  local_created_at timestamptz not null,
  server_received_at timestamptz not null default now(),
  created_command_id uuid not null unique,
  revision integer not null default 1 check (revision >= 1),
  server_seq bigint not null default nextval('app.change_seq')
);
create index orders_server_seq_idx on app.orders (server_seq);
create index orders_pickup_idx on app.orders (pickup_local_date, pickup_local_time);

create table app.order_items (
  id uuid primary key,
  order_id uuid not null references app.orders (id) on delete restrict,
  line_number integer not null check (line_number between 1 and 200),
  article_name text not null check (char_length(btrim(article_name)) between 1 and 200),
  quantity_milli bigint not null check (quantity_milli > 0),
  unit text not null check (char_length(btrim(unit)) between 1 and 30),
  unit_price_centimes bigint not null check (unit_price_centimes >= 0),
  line_total_centimes bigint not null check (line_total_centimes >= 0),
  instructions text check (char_length(instructions) <= 2000),
  team_id uuid references app.teams (id) on delete restrict,
  assigned_by_staff_id uuid references app.staff (id) on delete restrict,
  assigned_at timestamptz,
  unique (order_id, line_number),
  check ((team_id is null) = (assigned_by_staff_id is null)),
  check ((team_id is null) = (assigned_at is null))
);

-- Shop-display production requests: no customer and no price (PROJECT_PLAN.md §3.6).
create table app.passage_requests (
  id uuid primary key,
  reference text not null unique,
  tablet_id uuid not null references app.tablets (id) on delete restrict,
  created_by_staff_id uuid not null references app.staff (id) on delete restrict,
  article_name text not null check (char_length(btrim(article_name)) between 1 and 200),
  quantity_milli bigint not null check (quantity_milli > 0),
  unit text not null check (char_length(btrim(unit)) between 1 and 30),
  team_id uuid references app.teams (id) on delete restrict,
  note text check (char_length(note) <= 2000),
  local_created_at timestamptz not null,
  server_received_at timestamptz not null default now(),
  created_command_id uuid not null unique,
  server_seq bigint not null default nextval('app.change_seq')
);
create index passage_requests_server_seq_idx on app.passage_requests (server_seq);

-- One queue for customer-order work and passage work. Holds only what production needs:
-- no customer name or phone, no price, no payment.
create table app.work_items (
  id uuid primary key default gen_random_uuid(),
  source_type text not null check (source_type in ('order_item', 'passage')),
  order_item_id uuid unique references app.order_items (id) on delete restrict,
  passage_request_id uuid unique references app.passage_requests (id) on delete restrict,
  source_reference text not null,
  team_id uuid not null references app.teams (id) on delete restrict,
  article_name text not null,
  quantity_milli bigint not null check (quantity_milli > 0),
  unit text not null,
  instructions text,
  due_local_date date,
  due_local_time time(0),
  status text not null default 'a_faire' check (status in ('a_faire', 'en_preparation', 'termine')),
  created_at timestamptz not null default now(),
  server_seq bigint not null default nextval('app.change_seq'),
  check ((source_type = 'order_item') = (order_item_id is not null)),
  check ((source_type = 'passage') = (passage_request_id is not null))
);
create index work_items_team_seq_idx on app.work_items (team_id, server_seq);
create index work_items_server_seq_idx on app.work_items (server_seq);

-- Append-only activity history. Each event keeps the actor and tablet from the command, the
-- tablet's local action time, and the server receipt time.
--
-- Attribution: the TABLET is authenticated; the PERSON is reported by that tablet (chosen with an
-- offline PIN on the shared tablet) and is not independently verified by the server. The server
-- only checks that the reported person exists, is active, holds the permission, and may use that
-- tablet. actor_attribution records this, so a future per-person credential can add a stronger
-- value without rewriting history.
create table app.audit_events (
  id uuid primary key default gen_random_uuid(),
  event_type text not null,
  entity_type text not null,
  entity_id uuid not null,
  order_id uuid references app.orders (id) on delete restrict,
  passage_request_id uuid references app.passage_requests (id) on delete restrict,
  actor_staff_id uuid not null references app.staff (id) on delete restrict,
  actor_roles app.staff_role[] not null,
  actor_attribution text not null default 'tablet_reported' check (actor_attribution in ('tablet_reported')),
  tablet_id uuid not null references app.tablets (id) on delete restrict,
  command_id uuid not null,
  local_action_at timestamptz not null,
  server_received_at timestamptz not null default now(),
  details jsonb not null default '{}'::jsonb
);
create index audit_events_order_idx on app.audit_events (order_id, local_action_at);
create index audit_events_passage_idx on app.audit_events (passage_request_id, local_action_at);

create function app.forbid_history_change()
returns trigger
language plpgsql
set search_path = ''
as $$
begin
  raise exception using
    errcode = 'insufficient_privilege',
    message = format('%I.%I is append-only', tg_table_schema, tg_table_name);
end;
$$;

create trigger audit_events_append_only
  before update or delete on app.audit_events
  for each row execute function app.forbid_history_change();
create trigger audit_events_no_truncate
  before truncate on app.audit_events
  for each statement execute function app.forbid_history_change();

create trigger processed_commands_append_only
  before update or delete on app.processed_commands
  for each row execute function app.forbid_history_change();
create trigger processed_commands_no_truncate
  before truncate on app.processed_commands
  for each statement execute function app.forbid_history_change();

comment on column app.audit_events.actor_staff_id is
  'Person reported by the authenticated tablet (offline PIN on a shared tablet); not independently verified by the server.';
comment on column app.audit_events.actor_attribution is
  'How the person was established. tablet_reported: named by the authenticated tablet, not verified by the server.';
comment on column app.orders.taken_by_staff_id is
  'Person reported by the authenticated tablet as having taken the order; not independently verified by the server.';
comment on column app.order_items.assigned_by_staff_id is
  'Person reported by the authenticated tablet as having assigned the article; not independently verified by the server.';
comment on column app.passage_requests.created_by_staff_id is
  'Person reported by the authenticated tablet as having created the request; not independently verified by the server.';
