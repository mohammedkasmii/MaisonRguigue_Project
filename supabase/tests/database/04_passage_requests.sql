-- A passage request reaches its team's queue, carries no customer or price, and never appears as
-- a customer order (PROJECT_PLAN.md §3.6, acceptance check 11).
begin;
\ir helpers/fixtures.psql
select * from no_plan();

select tests.make_tablet('X', 'counter') as tablet_x \gset
select tests.make_tablet('Y', 'counter') as tablet_y \gset
select tests.make_tablet('V', 'production', array['TVIE']) as tablet_v \gset
select tests.make_tablet('W', 'production', array['TPAT']) as tablet_w \gset
select tests.make_staff('Manager Fictif', array['manager']) as manager \gset

select tests.act_as(:'tablet_x');
select public.submit_command(
  gen_random_uuid(), 'CREATE_PASSAGE_REQUEST', tests.passage_payload('X', 'X-P0001', :'manager', 'TVIE')
) as result \gset
select is(:'result'::jsonb ->> 'status', 'accepted', 'the manager''s passage request is accepted');
select is(:'result'::jsonb ->> 'reference', 'X-P0001', 'it keeps its passage reference');
select is(
  public.submit_command(gen_random_uuid(), 'CREATE_PASSAGE_REQUEST', tests.passage_payload('X', 'X-0009', :'manager', 'TVIE')) ->> 'code',
  'INVALID_REFERENCE',
  'a passage request needs a passage reference'
);

select tests.act_as(:'tablet_y');
select public.pull_changes(0) as pulled_y \gset
select is(jsonb_array_length(:'pulled_y'::jsonb -> 'passageRequests'), 1, 'another counter tablet receives the request once');
select is(:'pulled_y'::jsonb #>> '{passageRequests,0,createdByStaffId}', :'manager', 'it shows who created the request');
select is(jsonb_array_length(:'pulled_y'::jsonb -> 'orders'), 0, 'it is not a customer order');

select tests.act_as(:'tablet_v');
select public.pull_changes(0) as pulled_v \gset
select is(jsonb_array_length(:'pulled_v'::jsonb -> 'workItems'), 1, 'the viennoiserie tablet receives the work');
select is(:'pulled_v'::jsonb #>> '{workItems,0,sourceType}', 'passage', 'the work is labelled passage');
select is(:'pulled_v'::jsonb #>> '{workItems,0,quantityMilli}', '60000', 'with its quantity');

select tests.act_as(:'tablet_w');
select is(jsonb_array_length(public.pull_changes(0) -> 'workItems'), 0, 'the pâtisserie tablet does not receive it');

select tests.act_as_owner();
select is(
  (select event_type from app.audit_events where actor_staff_id = :'manager'),
  'passage_request_created',
  'the creation is audited under the manager'
);

select * from finish();
rollback;
