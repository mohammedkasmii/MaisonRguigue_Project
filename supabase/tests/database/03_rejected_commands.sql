-- Commands the server refuses: each refusal is recorded, replays return it unchanged, nothing is
-- written, and unrelated commands still succeed.
begin;
\ir helpers/fixtures.psql
select * from no_plan();

select tests.make_tablet('X', 'counter') as tablet_x \gset
select tests.make_tablet('Z', 'production', array['TPAT']) as tablet_z \gset
select tests.make_staff('Caissier Fictif', array['caissier']) as caissier \gset
select tests.make_staff('Production Fictive', array['production'], array['TPAT']) as baker \gset
select tests.make_staff('Partant Fictif', array['caissier']) as leaver \gset

-- Valid template; each case below changes one thing.
select tests.order_payload('X', 'X-0001', :'caissier', jsonb_build_array(
  tests.line(1, 'Gâteau (fictif)', 1000, 25000, 'TPAT')
)) as base \gset

create function tests.rejection_code(p_payload jsonb, p_type text default 'CREATE_ORDER')
returns text
language sql
as $$
  select public.submit_command(gen_random_uuid(), p_type, p_payload) ->> 'code';
$$;
grant execute on function tests.rejection_code(jsonb, text) to authenticated;

-- The leaver's order was queued offline; the admin deactivates them before the tablet reconnects.
select tests.order_payload('X', 'X-0002', :'leaver', jsonb_build_array(
  tests.line(1, 'Tarte (fictive)', 1000, 9000, null)
)) as leaver_payload \gset
select public.admin_upsert_staff(:'leaver', 'Partant Fictif', false, array['caissier']) as ignored \gset

select tests.act_as(:'tablet_x');

select gen_random_uuid() as leaver_cmd \gset
select public.submit_command(:'leaver_cmd', 'CREATE_ORDER', :'leaver_payload'::jsonb) as leaver_result \gset
select is(:'leaver_result'::jsonb ->> 'status', 'rejected', 'a deactivated person''s queued order is rejected');
select is(:'leaver_result'::jsonb ->> 'code', 'ACTOR_INACTIVE', '... with ACTOR_INACTIVE');
select ok(length(:'leaver_result'::jsonb ->> 'message') > 0, '... and a French message for the tablet');
select is(
  public.submit_command(:'leaver_cmd', 'CREATE_ORDER', :'leaver_payload'::jsonb) - 'replayed',
  :'leaver_result'::jsonb - 'replayed',
  'replaying a rejected command returns the same rejection'
);

-- Identity and permission
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{actorStaffId}', to_jsonb(:'baker'::text))), 'ACTOR_NOT_PERMITTED', 'production staff cannot take orders');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{actorStaffId}', to_jsonb(gen_random_uuid()))), 'ACTOR_UNKNOWN', 'an unknown actor is refused');
select is(tests.rejection_code(:'base'::jsonb - 'actorStaffId'), 'INVALID_FIELD', 'a command without an actor is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{tabletCode}', '"Y"')), 'TABLET_CODE_MISMATCH', 'a payload naming another tablet is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{reference}', '"Y-0001"')), 'INVALID_REFERENCE', 'a reference from another tablet''s range is refused');
select is(
  tests.rejection_code(tests.passage_payload('X', 'X-P0001', :'caissier', 'TPAT'), 'CREATE_PASSAGE_REQUEST'),
  'ACTOR_NOT_PERMITTED',
  'the caissier cannot create passage requests until the bakery confirms it'
);

-- Content
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{schemaVersion}', '1')), 'UNSUPPORTED_SCHEMA_VERSION', 'an old payload version is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{customerName}', '"  "')), 'MISSING_FIELD', 'a blank customer name is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{customerName}', to_jsonb(repeat('a', 201)))), 'FIELD_TOO_LONG', 'an over-long customer name is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{pickupLocalTime}', '"24:00"')), 'INVALID_FIELD', 'pickup time 24:00 is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{pickupLocalDate}', '"2026-02-30"')), 'INVALID_PAYLOAD', 'an impossible pickup date is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{pickupTimeZone}', '"Europe/Paris"')), 'INVALID_FIELD', 'another time zone is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{lines}', '[]')), 'INVALID_FIELD', 'an order without articles is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{lines,0,teamCode}', '"NOPE"')), 'UNKNOWN_TEAM', 'an unknown team is refused');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{lines,0,quantityMilli}', '1.5')), 'INVALID_FIELD', 'a fractional quantity value is refused');
select is(
  tests.rejection_code(jsonb_set(jsonb_set(:'base'::jsonb, '{lines,0,quantityMilli}', '0'), '{lines,0,lineTotalCentimes}', '0')),
  'INVALID_FIELD',
  'a zero quantity is refused'
);
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{lines,0,lineTotalCentimes}', '25001')), 'LINE_TOTAL_MISMATCH', 'a wrong line total is refused, not corrected');
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{totalCentimes}', '25001')), 'ORDER_TOTAL_MISMATCH', 'a wrong order total is refused, not corrected');
select is(
  tests.rejection_code(jsonb_set(jsonb_set(:'base'::jsonb, '{lines,0,unitPriceCentimes}', '9223372036854775807'), '{lines,0,quantityMilli}', '2000')),
  'VALUE_TOO_LARGE',
  'a line total beyond the largest amount is refused without an error'
);
select is(tests.rejection_code(jsonb_set(:'base'::jsonb, '{totalCentimes}', '99999999999999999999')), 'VALUE_TOO_LARGE', 'a number beyond bigint is refused');
select is(tests.rejection_code(:'base'::jsonb, 'DELETE_EVERYTHING'), 'UNKNOWN_COMMAND_TYPE', 'an unknown command type is refused');

-- A production tablet cannot create orders, even for a permitted person.
select tests.act_as(:'tablet_z');
select is(tests.rejection_code(:'base'::jsonb), 'TABLET_CODE_MISMATCH', 'a production tablet cannot send another tablet''s payload');
select is(
  tests.rejection_code(jsonb_set(jsonb_set(:'base'::jsonb, '{tabletCode}', '"Z"'), '{reference}', '"Z-0001"')),
  'TABLET_NOT_PERMITTED',
  'a production tablet cannot create orders'
);

-- Nothing was written, and an unrelated valid order still goes through.
select tests.act_as_owner();
select is((select count(*)::int from app.orders), 0, 'no refused command wrote an order');
select is((select count(*)::int from app.audit_events), 0, 'no refused command wrote an audit event');
select is(
  (select count(*)::int from app.processed_commands where status = 'rejected'),
  (select count(*)::int from app.processed_commands),
  'every refusal is recorded as rejected'
);

select tests.act_as(:'tablet_x');
select is(
  public.submit_command(gen_random_uuid(), 'CREATE_ORDER', :'base'::jsonb) ->> 'status',
  'accepted',
  'an unrelated valid order is accepted after the refusals'
);

select * from finish();
rollback;
