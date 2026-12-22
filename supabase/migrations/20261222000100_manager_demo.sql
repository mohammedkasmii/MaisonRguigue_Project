-- Manager demo: article catalogue, production completion, order collection, and the order history
-- (PROJECT_PLAN.md §3.1-3.4, §5).
--
-- Decisions for this milestone (see README "Manager demo"):
-- - Catalogue edits, work completion, and collection need a connection: the tablet sends the
--   command at once and shows the server's answer. Only new orders and passage requests are
--   created offline. Each command is still idempotent (command ID + payload hash).
-- - A catalogue price is a suggestion. An order line keeps its own name and agreed price; a later
--   catalogue change never rewrites it. Manual articles stay manual: no catalogue row is created.
-- - Production tablets never receive the catalogue, because it contains prices.

----------------------------------------------------------------------------------------------------
-- Permissions. "To confirm" entries in PROJECT_PLAN.md §4 stay denied (for example collection by
-- the caissier) until the bakery decides.
----------------------------------------------------------------------------------------------------

create or replace function app.staff_has_permission(p_staff_id uuid, p_permission text)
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
          when 'catalogue.manage' then array['admin', 'manager']::app.staff_role[]
          when 'work.complete' then array['admin', 'manager']::app.staff_role[]
          when 'order.collect' then array['admin', 'manager']::app.staff_role[]
          when 'audit.view' then array['admin', 'manager']::app.staff_role[]
          else array[]::app.staff_role[]
        end
      )
  );
$$;

----------------------------------------------------------------------------------------------------
-- Tables
----------------------------------------------------------------------------------------------------

create table app.catalogue_items (
  id uuid primary key,
  name text not null check (char_length(btrim(name)) between 1 and 200),
  category text check (category is null or char_length(btrim(category)) between 1 and 80),
  unit text not null check (char_length(btrim(unit)) between 1 and 30),
  -- A suggestion shown when taking an order; the agreed price is entered on each order line.
  suggested_unit_price_centimes bigint not null check (suggested_unit_price_centimes >= 0),
  default_team_id uuid references app.teams (id) on delete restrict,
  active boolean not null default true,
  revision integer not null default 1 check (revision >= 1),
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now(),
  server_seq bigint not null default nextval('app.change_seq')
);
-- One article per name, active or not, so a deactivated article is reactivated rather than duplicated.
create unique index catalogue_items_name_key on app.catalogue_items (lower(btrim(name)));
create index catalogue_items_server_seq_idx on app.catalogue_items (server_seq);

-- Which catalogue article a line came from, if any. The line's own name and price are the agreement.
alter table app.order_items
  add column catalogue_item_id uuid references app.catalogue_items (id) on delete restrict;

alter table app.orders
  add column collected_at timestamptz,
  add column collected_by_staff_id uuid references app.staff (id) on delete restrict,
  add column collection_override_reason text check (char_length(collection_override_reason) <= 500),
  add constraint orders_collection_consistent check (
    (lifecycle_state = 'recuperee') = (collected_at is not null)
    and (collected_at is null) = (collected_by_staff_id is null)
  );

alter table app.work_items
  add column completed_at timestamptz,
  add column completed_by_staff_id uuid references app.staff (id) on delete restrict,
  add constraint work_items_completion_consistent check (
    (status = 'termine') = (completed_at is not null)
    and (completed_at is null) = (completed_by_staff_id is null)
  );

-- Events written in one transaction share their times; this number keeps the order they were
-- written in, so the history reads "created, then assigned" rather than in random order.
alter table app.audit_events add column recorded_seq bigint generated always as identity;
create index audit_events_order_history_idx on app.audit_events (order_id, local_action_at, recorded_seq);

comment on column app.orders.collected_by_staff_id is
  'Person reported by the authenticated tablet as having handed the order over; not independently verified by the server.';
comment on column app.work_items.completed_by_staff_id is
  'Person reported by the authenticated tablet as having recorded the completion; not independently verified by the server.';

----------------------------------------------------------------------------------------------------
-- Helpers
----------------------------------------------------------------------------------------------------

create function app.req_bool(p jsonb, p_key text)
returns boolean
language plpgsql
set search_path = ''
as $$
begin
  if jsonb_typeof(p -> p_key) is distinct from 'boolean' then
    perform app.reject('INVALID_FIELD', format('Champ %s : vrai ou faux attendu.', p_key));
  end if;
  return (p ->> p_key)::boolean;
end;
$$;

create function app.catalogue_snapshot(p_item app.catalogue_items)
returns jsonb
language sql
stable
set search_path = ''
as $$
  select jsonb_build_object(
    'name', p_item.name,
    'category', p_item.category,
    'unit', p_item.unit,
    'suggestedUnitPriceCentimes', p_item.suggested_unit_price_centimes,
    'defaultTeamCode', (select t.code from app.teams t where t.id = p_item.default_team_id),
    'active', p_item.active,
    'revision', p_item.revision
  );
$$;

----------------------------------------------------------------------------------------------------
-- CREATE_ORDER again, now recording the catalogue article of each line. Everything else is
-- unchanged: the line keeps its own name and agreed price.
----------------------------------------------------------------------------------------------------

create or replace function app.apply_create_order(p_tablet app.tablets, p_command_id uuid, p jsonb)
returns jsonb
language plpgsql
set search_path = ''
as $$
declare
  v_actor app.staff;
  v_roles app.staff_role[];
  v_order app.orders;
  v_line jsonb;
  v_position bigint;
  v_line_count integer;
  v_quantity bigint;
  v_unit_price bigint;
  v_expected_total numeric;
  v_sum numeric := 0;
  v_team_id uuid;
  v_item_id uuid;
  v_catalogue_id uuid;
begin
  perform app.require_common_fields(p_tablet, p);
  v_actor := app.require_actor(p, 'order.create', p_tablet);
  v_roles := app.staff_roles_of(v_actor.id);

  v_order.reference := app.req_text(p, 'reference', 16, true);
  if v_order.reference !~ ('^' || p_tablet.code || '-[0-9]{4,9}$') then
    perform app.reject('INVALID_REFERENCE', 'Référence de commande invalide pour cette tablette.');
  end if;
  if app.req_text(p, 'pickupTimeZone', 64, true) <> 'Africa/Casablanca' then
    perform app.reject('INVALID_FIELD', 'Fuseau horaire de retrait inattendu.');
  end if;
  if app.req_text(p, 'pickupLocalDate', 10, true) !~ '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'
     or app.req_text(p, 'pickupLocalTime', 5, true) !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$' then
    perform app.reject('INVALID_FIELD', 'Date ou heure de retrait invalide.');
  end if;

  if jsonb_typeof(p -> 'lines') is distinct from 'array' then
    perform app.reject('INVALID_FIELD', 'Champ lines : liste attendue.');
  end if;
  v_line_count := jsonb_array_length(p -> 'lines');
  if v_line_count not between 1 and 200 then
    perform app.reject('INVALID_FIELD', 'Une commande contient entre 1 et 200 articles.');
  end if;

  insert into app.orders (
    id, reference, tablet_id, taken_by_staff_id, customer_name, customer_phone,
    pickup_local_date, pickup_local_time, pickup_time_zone, description, total_centimes,
    local_created_at, created_command_id
  ) values (
    app.req_uuid(p, 'orderId'),
    v_order.reference,
    p_tablet.id,
    v_actor.id,
    app.req_text(p, 'customerName', 200, true),
    app.req_text(p, 'customerPhone', 40, true),
    (p ->> 'pickupLocalDate')::date,
    (p ->> 'pickupLocalTime')::time,
    'Africa/Casablanca',
    app.req_text(p, 'description', 2000, false),
    app.req_bigint(p, 'totalCentimes'),
    app.req_epoch_ms(p, 'createdAtEpochMs'),
    p_command_id
  )
  returning * into v_order;

  -- Written first so the history starts with the order; a total mismatch below still rolls it back.
  insert into app.audit_events (
    event_type, entity_type, entity_id, order_id, actor_staff_id, actor_roles, tablet_id,
    command_id, local_action_at, details
  ) values (
    'order_created', 'order', v_order.id, v_order.id, v_actor.id, v_roles, p_tablet.id,
    p_command_id, v_order.local_created_at,
    jsonb_build_object('reference', v_order.reference, 'totalCentimes', v_order.total_centimes, 'lineCount', v_line_count)
  );

  for v_line, v_position in
    select value, ordinality from jsonb_array_elements(p -> 'lines') with ordinality
  loop
    if jsonb_typeof(v_line) is distinct from 'object' then
      perform app.reject('INVALID_FIELD', format('Ligne %s : contenu invalide.', v_position));
    end if;
    if app.req_bigint(v_line, 'lineNumber') <> v_position then
      perform app.reject('INVALID_FIELD', format('Ligne %s : numéro de ligne inattendu.', v_position));
    end if;
    v_quantity := app.req_bigint(v_line, 'quantityMilli');
    v_unit_price := app.req_bigint(v_line, 'unitPriceCentimes');
    if v_quantity <= 0 or v_unit_price < 0 then
      perform app.reject('INVALID_FIELD', format('Ligne %s : quantité ou prix invalide.', v_position));
    end if;
    -- Recomputed, never silently changed: a disagreement refuses the whole order.
    v_expected_total := app.line_total_centimes(v_unit_price, v_quantity);
    if v_expected_total > 9223372036854775807 then
      perform app.reject('VALUE_TOO_LARGE', format('Ligne %s : montant trop élevé.', v_position));
    end if;
    if app.req_bigint(v_line, 'lineTotalCentimes') <> v_expected_total then
      perform app.reject('LINE_TOTAL_MISMATCH', format('Ligne %s : le montant ne correspond pas au prix × quantité.', v_position));
    end if;
    v_sum := v_sum + v_expected_total;
    v_team_id := app.resolve_team(app.req_text(v_line, 'teamCode', 20, false));

    -- A known article, even one deactivated since the order was taken offline, is accepted.
    v_catalogue_id := null;
    if jsonb_typeof(v_line -> 'catalogueItemId') is not distinct from 'string' then
      v_catalogue_id := app.req_uuid(v_line, 'catalogueItemId');
      if not exists (select 1 from app.catalogue_items c where c.id = v_catalogue_id) then
        perform app.reject('UNKNOWN_CATALOGUE_ITEM', format('Ligne %s : article du catalogue inconnu.', v_position));
      end if;
    end if;

    insert into app.order_items (
      id, order_id, line_number, article_name, quantity_milli, unit, unit_price_centimes,
      line_total_centimes, instructions, team_id, assigned_by_staff_id, assigned_at, catalogue_item_id
    ) values (
      app.req_uuid(v_line, 'lineId'),
      v_order.id,
      v_position,
      app.req_text(v_line, 'articleName', 200, true),
      v_quantity,
      app.req_text(v_line, 'unit', 30, true),
      v_unit_price,
      v_expected_total,
      app.req_text(v_line, 'instructions', 2000, false),
      v_team_id,
      case when v_team_id is not null then v_actor.id end,
      case when v_team_id is not null then v_order.local_created_at end,
      v_catalogue_id
    )
    returning id into v_item_id;

    if v_team_id is not null then
      insert into app.work_items (
        source_type, order_item_id, source_reference, team_id, article_name, quantity_milli,
        unit, instructions, due_local_date, due_local_time
      )
      select 'order_item', i.id, v_order.reference, i.team_id, i.article_name, i.quantity_milli,
             i.unit, i.instructions, v_order.pickup_local_date, v_order.pickup_local_time
      from app.order_items i
      where i.id = v_item_id;

      insert into app.audit_events (
        event_type, entity_type, entity_id, order_id, actor_staff_id, actor_roles, tablet_id,
        command_id, local_action_at, details
      ) values (
        'order_item_assigned', 'order_item', v_item_id, v_order.id, v_actor.id, v_roles, p_tablet.id,
        p_command_id, v_order.local_created_at,
        jsonb_build_object(
          'lineNumber', v_position,
          'articleName', v_line ->> 'articleName',
          'newTeamCode', upper(btrim(v_line ->> 'teamCode'))
        )
      );
    end if;
  end loop;

  if v_sum <> v_order.total_centimes then
    perform app.reject('ORDER_TOTAL_MISMATCH', 'Le total de la commande ne correspond pas à la somme des articles.');
  end if;

  return jsonb_build_object('aggregateId', v_order.id, 'reference', v_order.reference);
end;
$$;

----------------------------------------------------------------------------------------------------
-- New command handlers
----------------------------------------------------------------------------------------------------

-- Creates (baseRevision 0) or changes one catalogue article. A change names the revision it was
-- based on; if another tablet changed the article since, the command is refused, never merged.
create function app.apply_upsert_catalogue_item(p_tablet app.tablets, p_command_id uuid, p jsonb)
returns jsonb
language plpgsql
set search_path = ''
as $$
declare
  v_actor app.staff;
  v_id uuid;
  v_base integer;
  v_before app.catalogue_items;
  v_after app.catalogue_items;
  v_name text;
  v_category text;
  v_unit text;
  v_price bigint;
  v_team_id uuid;
  v_active boolean;
  v_action_at timestamptz;
begin
  perform app.require_common_fields(p_tablet, p);
  v_actor := app.require_actor(p, 'catalogue.manage', p_tablet);

  v_id := app.req_uuid(p, 'itemId');
  v_base := app.req_bigint(p, 'baseRevision');
  if v_base < 0 then
    perform app.reject('INVALID_FIELD', 'Révision de base invalide.');
  end if;
  v_name := btrim(app.req_text(p, 'name', 200, true));
  v_category := nullif(btrim(coalesce(app.req_text(p, 'category', 80, false), '')), '');
  v_unit := btrim(app.req_text(p, 'unit', 30, true));
  v_price := app.req_bigint(p, 'suggestedUnitPriceCentimes');
  if v_price < 0 then
    perform app.reject('INVALID_FIELD', 'Prix suggéré invalide.');
  end if;
  v_team_id := app.resolve_team(app.req_text(p, 'defaultTeamCode', 20, false));
  v_active := app.req_bool(p, 'active');
  v_action_at := app.req_epoch_ms(p, 'actionAtEpochMs');

  if exists (
    select 1 from app.catalogue_items c
    where lower(btrim(c.name)) = lower(v_name) and c.id <> v_id
  ) then
    perform app.reject('CATALOGUE_NAME_TAKEN', format('Un article du catalogue s''appelle déjà « %s ».', v_name));
  end if;

  select c.* into v_before from app.catalogue_items c where c.id = v_id for update;

  if v_base = 0 then
    if found then
      perform app.reject('CATALOGUE_CONFLICT', 'Cet article existe déjà : rouvrez le catalogue.');
    end if;
    insert into app.catalogue_items (
      id, name, category, unit, suggested_unit_price_centimes, default_team_id, active
    ) values (v_id, v_name, v_category, v_unit, v_price, v_team_id, v_active)
    returning * into v_after;
  else
    if not found then
      perform app.reject('UNKNOWN_CATALOGUE_ITEM', 'Article du catalogue inconnu.');
    end if;
    if v_before.revision <> v_base then
      perform app.reject(
        'CATALOGUE_CONFLICT',
        'Cet article a été modifié entre-temps sur une autre tablette : rouvrez-le et recommencez.'
      );
    end if;
    update app.catalogue_items c set
      name = v_name,
      category = v_category,
      unit = v_unit,
      suggested_unit_price_centimes = v_price,
      default_team_id = v_team_id,
      active = v_active,
      revision = c.revision + 1,
      updated_at = now(),
      server_seq = nextval('app.change_seq')
    where c.id = v_id
    returning * into v_after;
  end if;

  insert into app.audit_events (
    event_type, entity_type, entity_id, actor_staff_id, actor_roles, tablet_id, command_id,
    local_action_at, details
  ) values (
    case when v_base = 0 then 'catalogue_item_created' else 'catalogue_item_updated' end,
    'catalogue_item', v_id, v_actor.id, app.staff_roles_of(v_actor.id), p_tablet.id, p_command_id,
    v_action_at,
    jsonb_build_object(
      'before', case when v_base = 0 then null else app.catalogue_snapshot(v_before) end,
      'after', app.catalogue_snapshot(v_after)
    )
  );

  return jsonb_build_object('aggregateId', v_id, 'revision', v_after.revision);
end;
$$;

-- Records that a team finished the work for one order article or passage request. During the
-- first-tablet stage the team tells the manager, who records it here.
create function app.apply_complete_work(p_tablet app.tablets, p_command_id uuid, p jsonb)
returns jsonb
language plpgsql
set search_path = ''
as $$
declare
  v_actor app.staff;
  v_source_type text;
  v_source_id uuid;
  v_work app.work_items;
  v_order_id uuid;
  v_line_number integer;
  v_action_at timestamptz;
begin
  perform app.require_common_fields(p_tablet, p);
  v_actor := app.require_actor(p, 'work.complete', p_tablet);
  v_source_type := app.req_text(p, 'sourceType', 20, true);
  v_source_id := app.req_uuid(p, 'sourceId');
  v_action_at := app.req_epoch_ms(p, 'actionAtEpochMs');

  if v_source_type = 'order_item' then
    select w.* into v_work from app.work_items w where w.order_item_id = v_source_id for update;
  elsif v_source_type = 'passage' then
    select w.* into v_work from app.work_items w where w.passage_request_id = v_source_id for update;
  else
    perform app.reject('INVALID_FIELD', 'Type de travail inconnu.');
  end if;
  if v_work.id is null then
    perform app.reject('WORK_NOT_FOUND', 'Aucun travail de production pour cet article : aucune équipe ne lui est assignée.');
  end if;
  if v_work.status = 'termine' then
    perform app.reject('WORK_ALREADY_DONE', 'Ce travail est déjà marqué terminé.');
  end if;

  update app.work_items w set
    status = 'termine',
    completed_at = v_action_at,
    completed_by_staff_id = v_actor.id,
    server_seq = nextval('app.change_seq')
  where w.id = v_work.id;

  select i.order_id, i.line_number into v_order_id, v_line_number
  from app.order_items i where i.id = v_work.order_item_id;

  insert into app.audit_events (
    event_type, entity_type, entity_id, order_id, passage_request_id, actor_staff_id, actor_roles,
    tablet_id, command_id, local_action_at, details
  ) values (
    'work_completed', 'work_item', v_work.id, v_order_id, v_work.passage_request_id, v_actor.id,
    app.staff_roles_of(v_actor.id), p_tablet.id, p_command_id, v_action_at,
    jsonb_build_object(
      'lineNumber', v_line_number,
      'articleName', v_work.article_name,
      'teamCode', (select t.code from app.teams t where t.id = v_work.team_id),
      'previousStatus', v_work.status
    )
  );

  return jsonb_build_object('aggregateId', v_source_id, 'workItemId', v_work.id);
end;
$$;

-- Marks an order collected by the customer. Production progress stays separate: unfinished work
-- refuses the collection unless the manager gives a reason, which is recorded.
create function app.apply_collect_order(p_tablet app.tablets, p_command_id uuid, p jsonb)
returns jsonb
language plpgsql
set search_path = ''
as $$
declare
  v_actor app.staff;
  v_order app.orders;
  v_reason text;
  v_unfinished integer[];
  v_action_at timestamptz;
begin
  perform app.require_common_fields(p_tablet, p);
  v_actor := app.require_actor(p, 'order.collect', p_tablet);
  v_reason := nullif(btrim(coalesce(app.req_text(p, 'overrideReason', 500, false), '')), '');
  v_action_at := app.req_epoch_ms(p, 'actionAtEpochMs');

  select o.* into v_order from app.orders o where o.id = app.req_uuid(p, 'orderId') for update;
  if not found then
    perform app.reject('ORDER_NOT_FOUND', 'Commande inconnue sur le serveur : synchronisez la tablette.');
  end if;
  if v_order.lifecycle_state = 'recuperee' then
    perform app.reject('ORDER_ALREADY_COLLECTED', 'Cette commande est déjà marquée récupérée.');
  end if;
  if v_order.lifecycle_state <> 'confirmee' then
    perform app.reject('ORDER_NOT_OPEN', 'Cette commande ne peut plus être récupérée.');
  end if;

  select coalesce(array_agg(i.line_number order by i.line_number), array[]::integer[]) into v_unfinished
  from app.work_items w join app.order_items i on i.id = w.order_item_id
  where i.order_id = v_order.id and w.status <> 'termine';

  if cardinality(v_unfinished) > 0 and v_reason is null then
    perform app.reject(
      'WORK_NOT_COMPLETE',
      format(
        '%s article(s) pas encore terminé(s) en production : marquez-les terminés ou indiquez la raison de la remise.',
        cardinality(v_unfinished)
      )
    );
  end if;

  update app.orders o set
    lifecycle_state = 'recuperee',
    collected_at = v_action_at,
    collected_by_staff_id = v_actor.id,
    collection_override_reason = case when cardinality(v_unfinished) > 0 then v_reason end,
    revision = o.revision + 1,
    server_seq = nextval('app.change_seq')
  where o.id = v_order.id;

  insert into app.audit_events (
    event_type, entity_type, entity_id, order_id, actor_staff_id, actor_roles, tablet_id,
    command_id, local_action_at, details
  ) values (
    'order_collected', 'order', v_order.id, v_order.id, v_actor.id, app.staff_roles_of(v_actor.id),
    p_tablet.id, p_command_id, v_action_at,
    jsonb_build_object(
      'reference', v_order.reference,
      'overrideReason', case when cardinality(v_unfinished) > 0 then v_reason end,
      'unfinishedLineNumbers', to_jsonb(v_unfinished)
    )
  );

  return jsonb_build_object('aggregateId', v_order.id, 'reference', v_order.reference);
end;
$$;

----------------------------------------------------------------------------------------------------
-- Tablet API
----------------------------------------------------------------------------------------------------

-- Same envelope as before; three more command types.
create or replace function public.submit_command(p_command_id uuid, p_command_type text, p_payload jsonb)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_tablet app.tablets := app.require_calling_tablet();
  v_hash text;
  v_existing app.processed_commands;
  v_status text;
  v_result jsonb;
  v_code text;
  v_message text;
begin
  if p_command_id is null or p_command_type is null or p_payload is null then
    raise exception using errcode = 'null_value_not_allowed', message = 'command id, type and payload are required';
  end if;

  -- Serialize writes: change numbers then follow commit order, and concurrent retries of one
  -- command cannot both apply it.
  perform pg_advisory_xact_lock(hashtext('maison-rguig.submit_command'));

  v_hash := encode(sha256(convert_to(p_payload::text, 'UTF8')), 'hex');

  select c.* into v_existing from app.processed_commands c where c.command_id = p_command_id;
  if found then
    if v_existing.tablet_id = v_tablet.id
       and v_existing.command_type = p_command_type
       and v_existing.payload_sha256 = v_hash then
      return v_existing.result || jsonb_build_object('replayed', true);
    end if;
    return jsonb_build_object(
      'status', 'rejected',
      'code', 'COMMAND_ID_REUSED',
      'message', 'Cet identifiant de commande a déjà été utilisé avec un autre contenu.',
      'replayed', false
    );
  end if;

  begin
    case p_command_type
      when 'CREATE_ORDER' then
        v_result := app.apply_create_order(v_tablet, p_command_id, p_payload);
      when 'CREATE_PASSAGE_REQUEST' then
        v_result := app.apply_create_passage(v_tablet, p_command_id, p_payload);
      when 'UPSERT_CATALOGUE_ITEM' then
        v_result := app.apply_upsert_catalogue_item(v_tablet, p_command_id, p_payload);
      when 'COMPLETE_WORK' then
        v_result := app.apply_complete_work(v_tablet, p_command_id, p_payload);
      when 'COLLECT_ORDER' then
        v_result := app.apply_collect_order(v_tablet, p_command_id, p_payload);
      else
        perform app.reject('UNKNOWN_COMMAND_TYPE', 'Type de commande inconnu.');
    end case;
    v_status := 'accepted';
  exception
    when sqlstate 'MR001' then
      get stacked diagnostics v_message = message_text, v_code = pg_exception_detail;
      v_status := 'rejected';
      v_result := jsonb_build_object('code', v_code, 'message', v_message);
    when unique_violation then
      v_status := 'rejected';
      v_result := jsonb_build_object(
        'code', 'DUPLICATE_RECORD',
        'message', 'Cet enregistrement ou sa référence existe déjà sur le serveur.'
      );
    when invalid_text_representation or invalid_datetime_format or datetime_field_overflow
      or numeric_value_out_of_range or check_violation or not_null_violation
      or foreign_key_violation or string_data_right_truncation then
      v_status := 'rejected';
      v_result := jsonb_build_object('code', 'INVALID_PAYLOAD', 'message', 'Contenu de la commande invalide.');
  end;

  v_result := jsonb_build_object('status', v_status) || v_result;
  insert into app.processed_commands (
    command_id, tablet_id, command_type, payload_sha256, status, result, claimed_actor_staff_id
  ) values (
    p_command_id, v_tablet.id, p_command_type, v_hash, v_status, v_result,
    app.uuid_or_null(p_payload ->> 'actorStaffId')
  );
  return v_result || jsonb_build_object('replayed', false);
end;
$$;

-- Changes numbered after p_after_seq, oldest first. A counter tablet receives orders (with lines),
-- passage requests, work items, and the catalogue. A production tablet receives only its teams'
-- work items, which carry no customer, price, or payment data; it never receives the catalogue.
-- An updated order or work item gets a new number, so tablets receive the new state.
create or replace function public.pull_changes(p_after_seq bigint, p_limit integer default 200)
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_tablet app.tablets := app.require_calling_tablet();
  v_limit integer := least(greatest(coalesce(p_limit, 200), 1), 500);
  v_after bigint := greatest(coalesce(p_after_seq, 0), 0);
  v_changes jsonb;
begin
  with changes as (
    select 'order' as kind, o.id, o.server_seq
    from app.orders o
    where v_tablet.kind = 'counter' and o.server_seq > v_after
    union all
    select 'passage', pr.id, pr.server_seq
    from app.passage_requests pr
    where v_tablet.kind = 'counter' and pr.server_seq > v_after
    union all
    select 'catalogue', c.id, c.server_seq
    from app.catalogue_items c
    where v_tablet.kind = 'counter' and c.server_seq > v_after
    union all
    select 'work', w.id, w.server_seq
    from app.work_items w
    where w.server_seq > v_after
      and (
        v_tablet.kind = 'counter'
        or w.team_id in (select tt.team_id from app.tablet_teams tt where tt.tablet_id = v_tablet.id)
      )
    order by server_seq
    limit v_limit
  )
  select jsonb_build_object(
    'orders', coalesce((
      select jsonb_agg(jsonb_build_object(
        'orderId', o.id,
        'reference', o.reference,
        'tabletCode', tb.code,
        'takenByStaffId', o.taken_by_staff_id,
        'customerName', o.customer_name,
        'customerPhone', o.customer_phone,
        'pickupLocalDate', to_char(o.pickup_local_date, 'YYYY-MM-DD'),
        'pickupLocalTime', to_char(o.pickup_local_time, 'HH24:MI'),
        'pickupTimeZone', o.pickup_time_zone,
        'description', o.description,
        'lifecycleState', o.lifecycle_state,
        'totalCentimes', o.total_centimes,
        'createdAtEpochMs', app.epoch_ms(o.local_created_at),
        'serverReceivedAtEpochMs', app.epoch_ms(o.server_received_at),
        'collectedAtEpochMs', app.epoch_ms(o.collected_at),
        'collectedByStaffId', o.collected_by_staff_id,
        'collectionOverrideReason', o.collection_override_reason,
        'revision', o.revision,
        'serverSeq', o.server_seq,
        'lines', (
          select jsonb_agg(jsonb_build_object(
            'lineId', i.id,
            'lineNumber', i.line_number,
            'articleName', i.article_name,
            'quantityMilli', i.quantity_milli,
            'unit', i.unit,
            'unitPriceCentimes', i.unit_price_centimes,
            'lineTotalCentimes', i.line_total_centimes,
            'instructions', i.instructions,
            'teamCode', t.code,
            'assignedByStaffId', i.assigned_by_staff_id,
            'assignedAtEpochMs', app.epoch_ms(i.assigned_at),
            'catalogueItemId', i.catalogue_item_id
          ) order by i.line_number)
          from app.order_items i left join app.teams t on t.id = i.team_id
          where i.order_id = o.id
        )
      ) order by o.server_seq)
      from changes c join app.orders o on o.id = c.id join app.tablets tb on tb.id = o.tablet_id
      where c.kind = 'order'
    ), '[]'::jsonb),
    'passageRequests', coalesce((
      select jsonb_agg(jsonb_build_object(
        'requestId', pr.id,
        'reference', pr.reference,
        'tabletCode', tb.code,
        'createdByStaffId', pr.created_by_staff_id,
        'articleName', pr.article_name,
        'quantityMilli', pr.quantity_milli,
        'unit', pr.unit,
        'teamCode', t.code,
        'note', pr.note,
        'createdAtEpochMs', app.epoch_ms(pr.local_created_at),
        'serverSeq', pr.server_seq
      ) order by pr.server_seq)
      from changes c
      join app.passage_requests pr on pr.id = c.id
      join app.tablets tb on tb.id = pr.tablet_id
      left join app.teams t on t.id = pr.team_id
      where c.kind = 'passage'
    ), '[]'::jsonb),
    'catalogueItems', coalesce((
      select jsonb_agg(jsonb_build_object(
        'itemId', ci.id,
        'name', ci.name,
        'category', ci.category,
        'unit', ci.unit,
        'suggestedUnitPriceCentimes', ci.suggested_unit_price_centimes,
        'defaultTeamCode', t.code,
        'active', ci.active,
        'revision', ci.revision,
        'serverSeq', ci.server_seq
      ) order by ci.server_seq)
      from changes c
      join app.catalogue_items ci on ci.id = c.id
      left join app.teams t on t.id = ci.default_team_id
      where c.kind = 'catalogue'
    ), '[]'::jsonb),
    'workItems', coalesce((
      select jsonb_agg(jsonb_build_object(
        'workItemId', w.id,
        'sourceType', w.source_type,
        'sourceId', coalesce(w.order_item_id, w.passage_request_id),
        'sourceReference', w.source_reference,
        'teamCode', t.code,
        'articleName', w.article_name,
        'quantityMilli', w.quantity_milli,
        'unit', w.unit,
        'instructions', w.instructions,
        'dueLocalDate', to_char(w.due_local_date, 'YYYY-MM-DD'),
        'dueLocalTime', to_char(w.due_local_time, 'HH24:MI'),
        'status', w.status,
        'completedAtEpochMs', app.epoch_ms(w.completed_at),
        'completedByStaffId', w.completed_by_staff_id,
        'serverSeq', w.server_seq
      ) order by w.server_seq)
      from changes c join app.work_items w on w.id = c.id join app.teams t on t.id = w.team_id
      where c.kind = 'work'
    ), '[]'::jsonb),
    'lastSeq', coalesce((select max(c.server_seq) from changes c), v_after),
    'hasMore', (select count(*) from changes) = v_limit
  )
  into v_changes;
  return v_changes;
end;
$$;

-- The chronological history of one order, for Manager and Admin on a counter tablet. The person
-- is checked like a command's actor (active, permitted, allowed on this tablet). Each event says
-- the person was reported by the authenticated tablet (actorAttribution).
create function public.order_history(p_order_id uuid, p_actor_staff_id uuid)
returns jsonb
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_tablet app.tablets := app.require_calling_tablet();
  v_code text;
  v_message text;
begin
  begin
    if v_tablet.kind <> 'counter' then
      perform app.reject('TABLET_NOT_PERMITTED', 'L''historique des commandes n''est pas disponible sur une tablette de production.');
    end if;
    perform app.require_actor(jsonb_build_object('actorStaffId', p_actor_staff_id), 'audit.view', v_tablet);
    if not exists (select 1 from app.orders o where o.id = p_order_id) then
      perform app.reject('ORDER_NOT_FOUND', 'Commande inconnue sur le serveur : synchronisez la tablette.');
    end if;
  exception
    when sqlstate 'MR001' then
      get stacked diagnostics v_message = message_text, v_code = pg_exception_detail;
      return jsonb_build_object('status', 'rejected', 'code', v_code, 'message', v_message);
  end;

  return jsonb_build_object(
    'status', 'ok',
    'events', coalesce((
      select jsonb_agg(jsonb_build_object(
        'eventId', e.id,
        'eventType', e.event_type,
        'entityType', e.entity_type,
        'actorStaffId', e.actor_staff_id,
        'actorName', s.display_name,
        'actorRoles', to_jsonb(e.actor_roles),
        'actorAttribution', e.actor_attribution,
        'tabletCode', tb.code,
        'localActionAtEpochMs', app.epoch_ms(e.local_action_at),
        'serverReceivedAtEpochMs', app.epoch_ms(e.server_received_at),
        'details', e.details
      ) order by e.local_action_at, e.recorded_seq)
      from app.audit_events e
      join app.staff s on s.id = e.actor_staff_id
      join app.tablets tb on tb.id = e.tablet_id
      where e.order_id = p_order_id
    ), '[]'::jsonb)
  );
end;
$$;

revoke all on function public.order_history(uuid, uuid) from public, anon, authenticated, service_role;
grant execute on function public.order_history(uuid, uuid) to authenticated;
revoke execute on all functions in schema app from public;
