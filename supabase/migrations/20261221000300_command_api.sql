-- Tablet entry points: one idempotent command function and two read functions. Admin functions
-- for teams, staff, and tablets are callable only with the service role (admin tooling).
--
-- Rules for every exposed function (PROJECT_PLAN.md §6 "Sync safeguards"):
-- - security definer with an empty search_path and schema-qualified names;
-- - EXECUTE revoked from PUBLIC/anon and granted only to the intended role;
-- - the caller's tablet and the acting staff member are checked against current server records.

-- Functions created by migrations must not become callable by tablets or anonymous users by default.
alter default privileges in schema public revoke execute on functions from public;
alter default privileges in schema public revoke execute on functions from anon, authenticated;

----------------------------------------------------------------------------------------------------
-- Payload helpers (private). A refused command raises SQLSTATE MR001 with the code in DETAIL;
-- public.submit_command records it as a rejection.
----------------------------------------------------------------------------------------------------

create function app.reject(p_code text, p_message text)
returns void
language plpgsql
set search_path = ''
as $$
begin
  raise exception using errcode = 'MR001', message = p_message, detail = p_code;
end;
$$;

create function app.req_text(p jsonb, p_key text, p_max_length integer, p_required boolean)
returns text
language plpgsql
set search_path = ''
as $$
declare
  v_type text := jsonb_typeof(p -> p_key);
  v_value text;
begin
  if v_type is null or v_type = 'null' then
    if p_required then
      perform app.reject('MISSING_FIELD', format('Champ obligatoire manquant : %s.', p_key));
    end if;
    return null;
  end if;
  if v_type <> 'string' then
    perform app.reject('INVALID_FIELD', format('Champ %s : texte attendu.', p_key));
  end if;
  v_value := p ->> p_key;
  if p_required and btrim(v_value) = '' then
    perform app.reject('MISSING_FIELD', format('Champ obligatoire manquant : %s.', p_key));
  end if;
  if char_length(v_value) > p_max_length then
    perform app.reject('FIELD_TOO_LONG', format('Champ %s : %s caractères au plus.', p_key, p_max_length));
  end if;
  return v_value;
end;
$$;

-- A JSON integer that fits in bigint.
create function app.req_bigint(p jsonb, p_key text)
returns bigint
language plpgsql
set search_path = ''
as $$
declare
  v_raw text := p ->> p_key;
begin
  if jsonb_typeof(p -> p_key) is distinct from 'number' or v_raw !~ '^-?[0-9]{1,30}$' then
    perform app.reject('INVALID_FIELD', format('Champ %s : nombre entier attendu.', p_key));
  end if;
  if v_raw::numeric not between -9223372036854775808 and 9223372036854775807 then
    perform app.reject('VALUE_TOO_LARGE', format('Champ %s : valeur trop grande.', p_key));
  end if;
  return v_raw::bigint;
end;
$$;

create function app.req_uuid(p jsonb, p_key text)
returns uuid
language plpgsql
set search_path = ''
as $$
declare
  v_raw text := p ->> p_key;
begin
  if jsonb_typeof(p -> p_key) is distinct from 'string'
     or v_raw !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then
    perform app.reject('INVALID_FIELD', format('Champ %s : identifiant attendu.', p_key));
  end if;
  return v_raw::uuid;
end;
$$;

-- The tablet's local action time. A wrong tablet clock must not lose an order, so only values
-- outside 2020-2100 are refused.
create function app.req_epoch_ms(p jsonb, p_key text)
returns timestamptz
language plpgsql
set search_path = ''
as $$
declare
  v_ms bigint := app.req_bigint(p, p_key);
begin
  if v_ms not between 1577836800000 and 4102444800000 then
    perform app.reject('INVALID_FIELD', format('Champ %s : date hors limites.', p_key));
  end if;
  return to_timestamp(v_ms / 1000.0);
end;
$$;

create function app.uuid_or_null(p_raw text)
returns uuid
language sql
immutable
set search_path = ''
as $$
  select case
    when p_raw ~* '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' then p_raw::uuid
  end;
$$;

-- Same rule as the tablet (domain/Amounts.kt): unit price × quantity / 1000, rounded half up.
create function app.line_total_centimes(p_unit_price_centimes bigint, p_quantity_milli bigint)
returns numeric
language sql
immutable
set search_path = ''
as $$
  select round((p_unit_price_centimes::numeric * p_quantity_milli) / 1000);
$$;

create function app.epoch_ms(p_time timestamptz)
returns bigint
language sql
immutable
set search_path = ''
as $$
  select round(extract(epoch from p_time) * 1000)::bigint;
$$;

-- Null when the payload names no team. An unknown or inactive team refuses the command.
create function app.resolve_team(p_raw_code text)
returns uuid
language plpgsql
set search_path = ''
as $$
declare
  v_code text := upper(btrim(coalesce(p_raw_code, '')));
  v_team_id uuid;
begin
  if v_code = '' then
    return null;
  end if;
  select t.id into v_team_id from app.teams t where t.code = v_code and t.active;
  if v_team_id is null then
    perform app.reject('UNKNOWN_TEAM', format('Équipe inconnue ou inactive : %s.', v_code));
  end if;
  return v_team_id;
end;
$$;

-- The acting staff member must exist, be active now, hold the permission now, and be someone who
-- may sign in on the calling tablet (the same rule that decides which PIN hashes it receives).
create function app.require_actor(p jsonb, p_permission text, p_tablet app.tablets)
returns app.staff
language plpgsql
set search_path = ''
as $$
declare
  v_staff app.staff;
begin
  select s.* into v_staff from app.staff s where s.id = app.req_uuid(p, 'actorStaffId');
  if not found then
    perform app.reject('ACTOR_UNKNOWN', 'Membre du personnel inconnu.');
  end if;
  if not v_staff.active then
    perform app.reject(
      'ACTOR_INACTIVE',
      'Ce membre du personnel est désactivé : une personne active doit ressaisir l''enregistrement.'
    );
  end if;
  if not app.staff_has_permission(v_staff.id, p_permission) then
    perform app.reject('ACTOR_NOT_PERMITTED', 'Ce membre du personnel n''a pas le droit de faire cette action.');
  end if;
  if not app.may_unlock_tablet(v_staff.id, p_tablet) then
    perform app.reject('ACTOR_NOT_ON_TABLET', 'Ce membre du personnel ne peut pas utiliser cette tablette.');
  end if;
  return v_staff;
end;
$$;

create function app.require_common_fields(p_tablet app.tablets, p jsonb)
returns void
language plpgsql
set search_path = ''
as $$
begin
  if jsonb_typeof(p) is distinct from 'object' then
    perform app.reject('INVALID_PAYLOAD', 'Contenu de la commande invalide.');
  end if;
  if app.req_bigint(p, 'schemaVersion') <> 2 then
    perform app.reject('UNSUPPORTED_SCHEMA_VERSION', 'Version de commande non prise en charge : mettez l''application à jour.');
  end if;
  if app.req_text(p, 'tabletCode', 3, true) <> p_tablet.code then
    perform app.reject('TABLET_CODE_MISMATCH', 'Le code tablette ne correspond pas à la tablette connectée.');
  end if;
  if p_tablet.kind <> 'counter' then
    perform app.reject('TABLET_NOT_PERMITTED', 'Cette tablette de production ne peut pas créer cet enregistrement.');
  end if;
end;
$$;

----------------------------------------------------------------------------------------------------
-- Command handlers (private). Each writes its records, work items, and audit events; the caller
-- runs it inside one transaction with the processed-command record.
----------------------------------------------------------------------------------------------------

create function app.apply_create_order(p_tablet app.tablets, p_command_id uuid, p jsonb)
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

    insert into app.order_items (
      id, order_id, line_number, article_name, quantity_milli, unit, unit_price_centimes,
      line_total_centimes, instructions, team_id, assigned_by_staff_id, assigned_at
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
      case when v_team_id is not null then v_order.local_created_at end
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
        jsonb_build_object('lineNumber', v_position, 'newTeamCode', upper(btrim(v_line ->> 'teamCode')))
      );
    end if;
  end loop;

  if v_sum <> v_order.total_centimes then
    perform app.reject('ORDER_TOTAL_MISMATCH', 'Le total de la commande ne correspond pas à la somme des articles.');
  end if;

  insert into app.audit_events (
    event_type, entity_type, entity_id, order_id, actor_staff_id, actor_roles, tablet_id,
    command_id, local_action_at, details
  ) values (
    'order_created', 'order', v_order.id, v_order.id, v_actor.id, v_roles, p_tablet.id,
    p_command_id, v_order.local_created_at,
    jsonb_build_object('reference', v_order.reference, 'totalCentimes', v_order.total_centimes, 'lineCount', v_line_count)
  );

  return jsonb_build_object('aggregateId', v_order.id, 'reference', v_order.reference);
end;
$$;

create function app.apply_create_passage(p_tablet app.tablets, p_command_id uuid, p jsonb)
returns jsonb
language plpgsql
set search_path = ''
as $$
declare
  v_actor app.staff;
  v_request app.passage_requests;
begin
  perform app.require_common_fields(p_tablet, p);
  v_actor := app.require_actor(p, 'passage.create', p_tablet);

  v_request.reference := app.req_text(p, 'reference', 16, true);
  if v_request.reference !~ ('^' || p_tablet.code || '-P[0-9]{4,9}$') then
    perform app.reject('INVALID_REFERENCE', 'Référence de demande invalide pour cette tablette.');
  end if;
  if app.req_bigint(p, 'quantityMilli') <= 0 then
    perform app.reject('INVALID_FIELD', 'Quantité invalide.');
  end if;

  insert into app.passage_requests (
    id, reference, tablet_id, created_by_staff_id, article_name, quantity_milli, unit, team_id,
    note, local_created_at, created_command_id
  ) values (
    app.req_uuid(p, 'requestId'),
    v_request.reference,
    p_tablet.id,
    v_actor.id,
    app.req_text(p, 'articleName', 200, true),
    app.req_bigint(p, 'quantityMilli'),
    app.req_text(p, 'unit', 30, true),
    app.resolve_team(app.req_text(p, 'teamCode', 20, false)),
    app.req_text(p, 'note', 2000, false),
    app.req_epoch_ms(p, 'createdAtEpochMs'),
    p_command_id
  )
  returning * into v_request;

  if v_request.team_id is not null then
    insert into app.work_items (
      source_type, passage_request_id, source_reference, team_id, article_name, quantity_milli,
      unit, instructions
    ) values (
      'passage', v_request.id, v_request.reference, v_request.team_id, v_request.article_name,
      v_request.quantity_milli, v_request.unit, v_request.note
    );
  end if;

  insert into app.audit_events (
    event_type, entity_type, entity_id, passage_request_id, actor_staff_id, actor_roles, tablet_id,
    command_id, local_action_at, details
  ) values (
    'passage_request_created', 'passage_request', v_request.id, v_request.id, v_actor.id,
    app.staff_roles_of(v_actor.id), p_tablet.id, p_command_id, v_request.local_created_at,
    jsonb_build_object(
      'reference', v_request.reference,
      'teamCode', (select t.code from app.teams t where t.id = v_request.team_id)
    )
  );

  return jsonb_build_object('aggregateId', v_request.id, 'reference', v_request.reference);
end;
$$;

-- Whether a staff member may sign in on this tablet, so the tablet needs their PIN hash.
create function app.may_unlock_tablet(p_staff_id uuid, p_tablet app.tablets)
returns boolean
language sql
stable
set search_path = ''
as $$
  select exists (
    select 1 from app.staff_roles r
    where r.staff_id = p_staff_id
      and (
        r.role in ('admin', 'manager')
        or (p_tablet.kind = 'counter' and r.role = 'caissier')
        or (
          p_tablet.kind = 'production'
          and r.role = 'production'
          and exists (
            select 1
            from app.team_memberships m
            join app.tablet_teams tt on tt.team_id = m.team_id
            where m.staff_id = p_staff_id and tt.tablet_id = p_tablet.id
          )
        )
      )
  );
$$;

-- The calling tablet. An unknown or retired tablet gets a permission error, not a recorded result,
-- so its commands stay queued and visible on the tablet.
create function app.require_calling_tablet()
returns app.tablets
language plpgsql
stable
set search_path = ''
as $$
declare
  v_tablet app.tablets;
begin
  select t.* into v_tablet from app.tablets t where t.auth_user_id = auth.uid();
  if not found then
    raise exception using errcode = 'insufficient_privilege', message = 'TABLET_NOT_ENROLLED';
  end if;
  if not v_tablet.active then
    raise exception using errcode = 'insufficient_privilege', message = 'TABLET_NOT_ACTIVE';
  end if;
  return v_tablet;
end;
$$;

----------------------------------------------------------------------------------------------------
-- Tablet API
----------------------------------------------------------------------------------------------------

-- Applies one command at most once.
-- - Same command ID and same payload again: returns the recorded result with "replayed": true.
-- - Same command ID with another payload or from another tablet: COMMAND_ID_REUSED, nothing changes.
-- - A business refusal is recorded and returned as "rejected"; it never blocks other commands.
-- - Unexpected errors are raised (not recorded), so the tablet retries later.
create function public.submit_command(p_command_id uuid, p_command_type text, p_payload jsonb)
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

-- Staff, teams, and this tablet's own settings, for offline staff switching.
-- Every staff name is listed so tablets can show who did what. A PIN hash is sent only for active
-- staff who may act on this kind of tablet, because the tablet checks PINs without a connection:
-- counter tablets get admin, manager and caissier PINs; production tablets get admin and manager
-- PINs plus those of members of the tablet's teams (see README, "Staff identity").
create function public.pull_directory()
returns jsonb
language plpgsql
stable
security definer
set search_path = ''
as $$
declare
  v_tablet app.tablets := app.require_calling_tablet();
begin
  return jsonb_build_object(
    'tablet', jsonb_build_object(
      'id', v_tablet.id,
      'code', v_tablet.code,
      'kind', v_tablet.kind,
      'teamCodes', (
        select coalesce(jsonb_agg(t.code order by t.code), '[]'::jsonb)
        from app.tablet_teams tt join app.teams t on t.id = tt.team_id
        where tt.tablet_id = v_tablet.id
      )
    ),
    'teams', (
      select coalesce(jsonb_agg(jsonb_build_object('code', t.code, 'name', t.name, 'active', t.active) order by t.code), '[]'::jsonb)
      from app.teams t
    ),
    'staff', (
      select coalesce(jsonb_agg(jsonb_build_object(
        'id', s.id,
        'displayName', s.display_name,
        'active', s.active,
        'pinHash', case when s.active and app.may_unlock_tablet(s.id, v_tablet) then s.pin_hash end,
        'roles', to_jsonb(app.staff_roles_of(s.id)),
        'teamCodes', (
          select coalesce(jsonb_agg(t.code order by t.code), '[]'::jsonb)
          from app.team_memberships m join app.teams t on t.id = m.team_id
          where m.staff_id = s.id
        )
      ) order by s.display_name, s.id), '[]'::jsonb)
      from app.staff s
    )
  );
end;
$$;

-- Changes numbered after p_after_seq, oldest first. A counter tablet receives orders (with lines),
-- passage requests, and work items. A production tablet receives only its teams' work items,
-- which carry no customer, price, or payment data.
create function public.pull_changes(p_after_seq bigint, p_limit integer default 200)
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
            'assignedAtEpochMs', app.epoch_ms(i.assigned_at)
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
    'workItems', coalesce((
      select jsonb_agg(jsonb_build_object(
        'workItemId', w.id,
        'sourceType', w.source_type,
        'sourceReference', w.source_reference,
        'teamCode', t.code,
        'articleName', w.article_name,
        'quantityMilli', w.quantity_milli,
        'unit', w.unit,
        'instructions', w.instructions,
        'dueLocalDate', to_char(w.due_local_date, 'YYYY-MM-DD'),
        'dueLocalTime', to_char(w.due_local_time, 'HH24:MI'),
        'status', w.status,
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

----------------------------------------------------------------------------------------------------
-- Admin API (service role only, for admin tooling; a staff-facing admin screen comes later)
----------------------------------------------------------------------------------------------------

create function public.admin_upsert_team(p_code text, p_name text, p_active boolean default true)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid;
begin
  insert into app.teams (code, name, active)
  values (upper(btrim(p_code)), btrim(p_name), p_active)
  on conflict (code) do update
    set name = excluded.name, active = excluded.active, updated_at = now()
  returning id into v_id;
  return v_id;
end;
$$;

-- Creates or updates one staff member, replacing roles and team memberships.
-- p_pin_hash null keeps the current PIN.
create function public.admin_upsert_staff(
  p_id uuid,
  p_display_name text,
  p_active boolean,
  p_roles text[],
  p_team_codes text[] default '{}',
  p_pin_hash text default null
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid := coalesce(p_id, gen_random_uuid());
  v_missing text;
begin
  select string_agg(c, ', ') into v_missing
  from unnest(coalesce(p_team_codes, '{}')) c
  where not exists (select 1 from app.teams t where t.code = upper(btrim(c)));
  if v_missing is not null then
    raise exception using errcode = 'foreign_key_violation', message = format('Unknown team code(s): %s', v_missing);
  end if;

  insert into app.staff as s (id, display_name, active, pin_hash, deactivated_at)
  values (v_id, btrim(p_display_name), p_active, p_pin_hash, case when not p_active then now() end)
  on conflict (id) do update set
    display_name = excluded.display_name,
    active = excluded.active,
    pin_hash = coalesce(excluded.pin_hash, s.pin_hash),
    deactivated_at = case
      when excluded.active then null
      else coalesce(s.deactivated_at, now())
    end,
    updated_at = now();

  delete from app.staff_roles r where r.staff_id = v_id and r.role::text <> all (coalesce(p_roles, '{}'));
  insert into app.staff_roles (staff_id, role)
  select v_id, r_name::app.staff_role from unnest(coalesce(p_roles, '{}')) r_name
  on conflict do nothing;

  delete from app.team_memberships m where m.staff_id = v_id;
  insert into app.team_memberships (staff_id, team_id)
  select v_id, t.id from app.teams t where t.code = any (
    select upper(btrim(c)) from unnest(coalesce(p_team_codes, '{}')) c
  );
  return v_id;
end;
$$;

-- Registers a tablet's Auth account under a new, never-reused code.
create function public.admin_enroll_tablet(
  p_auth_user_id uuid,
  p_code text,
  p_kind text,
  p_label text default null,
  p_team_codes text[] default '{}'
)
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_id uuid;
begin
  insert into app.tablets (code, auth_user_id, kind, label)
  values (upper(btrim(p_code)), p_auth_user_id, p_kind::app.tablet_kind, p_label)
  returning id into v_id;

  insert into app.tablet_teams (tablet_id, team_id)
  select v_id, t.id from app.teams t where t.code = any (
    select upper(btrim(c)) from unnest(coalesce(p_team_codes, '{}')) c
  );
  return v_id;
end;
$$;

-- Retiring is permanent: the code stays reserved and the tablet can no longer sync.
create function public.admin_retire_tablet(p_code text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  update app.tablets
  set active = false, retired_at = coalesce(retired_at, now())
  where code = upper(btrim(p_code));
  if not found then
    raise exception using errcode = 'no_data_found', message = format('Unknown tablet code: %s', p_code);
  end if;
end;
$$;

----------------------------------------------------------------------------------------------------
-- Grants: tablets (authenticated) get the three tablet functions; admin functions are service-role only.
----------------------------------------------------------------------------------------------------

revoke all on function public.submit_command(uuid, text, jsonb) from public, anon, authenticated, service_role;
revoke all on function public.pull_directory() from public, anon, authenticated, service_role;
revoke all on function public.pull_changes(bigint, integer) from public, anon, authenticated, service_role;
revoke all on function public.admin_upsert_team(text, text, boolean) from public, anon, authenticated, service_role;
revoke all on function public.admin_upsert_staff(uuid, text, boolean, text[], text[], text) from public, anon, authenticated, service_role;
revoke all on function public.admin_enroll_tablet(uuid, text, text, text, text[]) from public, anon, authenticated, service_role;
revoke all on function public.admin_retire_tablet(text) from public, anon, authenticated, service_role;

-- Private helpers are reachable only from the functions above (tablet roles have no USAGE on app).
revoke execute on all functions in schema app from public;

grant execute on function public.submit_command(uuid, text, jsonb) to authenticated;
grant execute on function public.pull_directory() to authenticated;
grant execute on function public.pull_changes(bigint, integer) to authenticated;
grant execute on function public.admin_upsert_team(text, text, boolean) to service_role;
grant execute on function public.admin_upsert_staff(uuid, text, boolean, text[], text[], text) to service_role;
grant execute on function public.admin_enroll_tablet(uuid, text, text, text, text[]) to service_role;
grant execute on function public.admin_retire_tablet(text) to service_role;
