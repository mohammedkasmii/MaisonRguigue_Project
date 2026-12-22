-- An order created on tablet X reaches tablet Y exactly once, keeping its reference and the
-- identity of the person who took it and assigned its articles. Retries are idempotent.
begin;
\ir helpers/fixtures.psql
select * from no_plan();

select tests.make_tablet('X', 'counter') as tablet_x \gset
select tests.make_tablet('Y', 'counter') as tablet_y \gset
select tests.make_tablet('Z', 'production', array['TPAT']) as tablet_z \gset
select tests.make_staff('Caissier Fictif', array['caissier']) as caissier \gset

select tests.order_payload('X', 'X-0001', :'caissier', jsonb_build_array(
  tests.line(1, 'Gâteau (fictif)', 1000, 25000, 'TPAT'),
  tests.line(2, 'Croissants (fictif)', 12000, 250, 'tvie'),
  tests.line(3, 'Bougies (fictif)', 2000, 500, null)
)) as payload \gset
select gen_random_uuid() as cmd \gset

-- Tablet X uploads, loses the response, and uploads again ------------------------------------------

select tests.act_as(:'tablet_x');
select public.submit_command(:'cmd', 'CREATE_ORDER', :'payload'::jsonb) as first_result \gset
select is(:'first_result'::jsonb ->> 'status', 'accepted', 'the order is accepted');
select is(:'first_result'::jsonb ->> 'reference', 'X-0001', 'the result carries the permanent reference');
select is(:'first_result'::jsonb ->> 'replayed', 'false', 'the first upload is not a replay');

select public.submit_command(:'cmd', 'CREATE_ORDER', :'payload'::jsonb) as second_result \gset
select is(:'second_result'::jsonb ->> 'replayed', 'true', 'the repeated upload is recognised as a replay');
select is(
  :'second_result'::jsonb - 'replayed',
  :'first_result'::jsonb - 'replayed',
  'the replay returns the original result'
);

select is(
  public.submit_command(:'cmd', 'CREATE_ORDER', jsonb_set(:'payload'::jsonb, '{customerName}', '"Autre Client"')) ->> 'code',
  'COMMAND_ID_REUSED',
  'the same command ID with changed content is refused'
);
select is(
  public.submit_command(gen_random_uuid(), 'CREATE_ORDER', :'payload'::jsonb) ->> 'code',
  'DUPLICATE_RECORD',
  'the same order under a new command ID is refused, not duplicated'
);

-- Another tablet cannot replay tablet X's command ----------------------------------------------------

select tests.act_as(:'tablet_y');
select is(
  public.submit_command(:'cmd', 'CREATE_ORDER', :'payload'::jsonb) ->> 'code',
  'COMMAND_ID_REUSED',
  'another tablet cannot replay or read the result of tablet X''s command'
);

-- Tablet Y receives the order once --------------------------------------------------------------

select public.pull_changes(0) as pulled_y \gset
select is(jsonb_array_length(:'pulled_y'::jsonb -> 'orders'), 1, 'tablet Y receives the order exactly once');
select is(:'pulled_y'::jsonb #>> '{orders,0,reference}', 'X-0001', 'tablet Y sees the permanent reference');
select is(:'pulled_y'::jsonb #>> '{orders,0,tabletCode}', 'X', 'tablet Y sees which tablet created it');
select is(:'pulled_y'::jsonb #>> '{orders,0,takenByStaffId}', :'caissier', 'tablet Y sees who took the order');
select is(:'pulled_y'::jsonb #>> '{orders,0,totalCentimes}', '29000', 'the total is unchanged');
select is(jsonb_array_length(:'pulled_y'::jsonb #> '{orders,0,lines}'), 3, 'all three articles arrive');
select is(:'pulled_y'::jsonb #>> '{orders,0,lines,0,assignedByStaffId}', :'caissier', 'tablet Y sees who assigned article 1');
select is(:'pulled_y'::jsonb #>> '{orders,0,lines,1,teamCode}', 'TVIE', 'team codes are normalised');
select is(:'pulled_y'::jsonb #>> '{orders,0,lines,2,assignedByStaffId}', null, 'an article without a team has no assignment');
select is(:'pulled_y'::jsonb #>> '{orders,0,pickupLocalTime}', '17:30', 'the pickup wall-clock time is kept');
select is(:'pulled_y'::jsonb #>> '{orders,0,createdAtEpochMs}', '1797000000000', 'the local creation time is kept');
select is(jsonb_array_length(:'pulled_y'::jsonb -> 'workItems'), 2, 'one work item per assigned article');
select is(
  jsonb_array_length(public.pull_changes((:'pulled_y'::jsonb ->> 'lastSeq')::bigint) -> 'orders'),
  0,
  'pulling again from lastSeq returns nothing new'
);
select is(
  -- Every kind of change counts toward the limit (the seeded catalogue comes first on a counter tablet).
  (select jsonb_array_length(c -> 'orders') + jsonb_array_length(c -> 'passageRequests')
          + jsonb_array_length(c -> 'workItems') + jsonb_array_length(c -> 'catalogueItems')
     from public.pull_changes(0, 1) as c),
  1,
  'p_limit bounds the number of changes returned'
);

-- A production tablet sees only its team's work, without customer or price data -----------------

select tests.act_as(:'tablet_z');
select public.pull_changes(0) as pulled_z \gset
select is(jsonb_array_length(:'pulled_z'::jsonb -> 'orders'), 0, 'a production tablet receives no orders');
select is(jsonb_array_length(:'pulled_z'::jsonb -> 'workItems'), 1, 'it receives only its team''s work item');
select is(:'pulled_z'::jsonb #>> '{workItems,0,teamCode}', 'TPAT', 'the work item belongs to its team');
select is(:'pulled_z'::jsonb #>> '{workItems,0,sourceReference}', 'X-0001', 'the work item names the order reference');
select ok(
  :'pulled_z'::jsonb::text !~ '(Client Fictif|0600000000|Centimes|customer)',
  'the production payload contains no customer, phone, or price'
);

-- Stored rows and the audit trail ---------------------------------------------------------------------

select tests.act_as_owner();
select is((select count(*)::int from app.orders where reference = 'X-0001'), 1, 'one order row');
select is(
  (select count(*)::int from app.order_items i join app.orders o on o.id = i.order_id where o.reference = 'X-0001'),
  3,
  'three order lines'
);
select is((select count(*)::int from app.processed_commands where command_id = :'cmd'), 1, 'one processed-command record');

select results_eq(
  $$select event_type from app.audit_events
    where order_id = (select id from app.orders where reference = 'X-0001')
    order by event_type$$,
  $$values ('order_created'), ('order_item_assigned'), ('order_item_assigned')$$,
  'creation and both assignments are audited'
);
select is(
  (select count(*)::int from app.audit_events e
   where e.actor_staff_id = :'caissier' and e.tablet_id = (select id from app.tablets where code = 'X')),
  3,
  'every audit event names the caissier and tablet X'
);
select is(
  (select array_agg(distinct actor_attribution) from app.audit_events),
  array['tablet_reported'],
  'every audit actor is marked as reported by the tablet, not verified by the server'
);
select throws_ok(
  $$insert into app.audit_events (event_type, entity_type, entity_id, actor_staff_id, actor_roles,
      actor_attribution, tablet_id, command_id, local_action_at)
    select 'test', 'order', gen_random_uuid(), e.actor_staff_id, e.actor_roles, 'server_verified',
      e.tablet_id, gen_random_uuid(), now() from app.audit_events e limit 1$$,
  '23514', null,
  'no event can claim server-verified attribution yet'
);
select is(
  (select actor_roles from app.audit_events where event_type = 'order_created'),
  array['caissier']::app.staff_role[],
  'the actor''s role at the time is recorded'
);
select is(
  (select local_action_at from app.audit_events where event_type = 'order_created'),
  to_timestamp(1797000000),
  'the tablet''s local action time is recorded'
);

select throws_ok($$update app.audit_events set details = '{}'$$, '42501', null, 'audit events cannot be changed');
select throws_ok($$delete from app.audit_events$$, '42501', null, 'audit events cannot be deleted');
select throws_ok($$delete from app.processed_commands$$, '42501', null, 'processed commands cannot be deleted');

select * from finish();
rollback;
