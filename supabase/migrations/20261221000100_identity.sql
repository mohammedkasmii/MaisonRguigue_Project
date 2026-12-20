-- Staff identity, roles, production teams, and enrolled tablets (PROJECT_PLAN.md §4, §5, §7).
--
-- Identity model:
-- - Each tablet signs in with its own Supabase Auth account. That account maps to one row in
--   app.tablets; a tablet code is registered once and never reused.
-- - Staff do not have Auth accounts. On a shared tablet they switch with a local PIN, and every
--   command names the acting staff member. The server re-checks that person's current roles and
--   active status for each command, so a deactivated person's queued commands are refused.
--
-- Tables live in the private "app" schema, which the Data API does not expose and tablet roles
-- cannot use. Tablets reach data only through the public functions granted in the API migration.

create schema app;
revoke all on schema app from public;

create type app.staff_role as enum ('admin', 'manager', 'caissier', 'production');
create type app.tablet_kind as enum ('counter', 'production');

create table app.teams (
  id uuid primary key default gen_random_uuid(),
  code text not null unique check (code ~ '^[A-Z0-9]{1,10}$'),
  name text not null check (char_length(btrim(name)) between 1 and 80),
  active boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);

create table app.staff (
  id uuid primary key default gen_random_uuid(),
  display_name text not null check (char_length(btrim(display_name)) between 1 and 80),
  active boolean not null default true,
  -- PBKDF2-HMAC-SHA256, computed by the admin tool. Tablets download it to check the PIN offline.
  pin_hash text check (pin_hash ~ '^pbkdf2-sha256\$[0-9]{5,7}\$[A-Za-z0-9+/]+=*\$[A-Za-z0-9+/]+=*$'),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  deactivated_at timestamptz,
  check (active or deactivated_at is not null)
);

create table app.staff_roles (
  staff_id uuid not null references app.staff (id) on delete restrict,
  role app.staff_role not null,
  granted_at timestamptz not null default now(),
  primary key (staff_id, role)
);

create table app.team_memberships (
  staff_id uuid not null references app.staff (id) on delete restrict,
  team_id uuid not null references app.teams (id) on delete restrict,
  primary key (staff_id, team_id)
);

create table app.tablets (
  id uuid primary key default gen_random_uuid(),
  -- Same format as the tablet's local code (domain/LocalReferences.kt). Unique forever: a
  -- replacement tablet receives a new code so references never collide.
  code text not null unique check (code ~ '^[A-Z][A-Z0-9]{0,2}$'),
  auth_user_id uuid not null unique references auth.users (id) on delete restrict,
  kind app.tablet_kind not null,
  label text check (label is null or char_length(label) <= 80),
  active boolean not null default true,
  enrolled_at timestamptz not null default now(),
  retired_at timestamptz,
  check (active or retired_at is not null)
);

-- Production tablets download work only for these teams.
create table app.tablet_teams (
  tablet_id uuid not null references app.tablets (id) on delete restrict,
  team_id uuid not null references app.teams (id) on delete restrict,
  primary key (tablet_id, team_id)
);

-- Which roles may perform which action. Admin keeps every capability; "to confirm" entries in
-- PROJECT_PLAN.md §4 stay denied until the bakery decides (for example passage requests by caissier).
create function app.staff_has_permission(p_staff_id uuid, p_permission text)
returns boolean
language sql
stable
set search_path = ''
as $$
  select exists (
    select 1
    from app.staff_roles r
    where r.staff_id = p_staff_id
      and r.role = any (
        case p_permission
          when 'order.create' then array['admin', 'manager', 'caissier']::app.staff_role[]
          when 'passage.create' then array['admin', 'manager']::app.staff_role[]
          else array[]::app.staff_role[]
        end
      )
  );
$$;

create function app.staff_roles_of(p_staff_id uuid)
returns app.staff_role[]
language sql
stable
set search_path = ''
as $$
  select coalesce(array_agg(r.role order by r.role), array[]::app.staff_role[])
  from app.staff_roles r
  where r.staff_id = p_staff_id;
$$;
