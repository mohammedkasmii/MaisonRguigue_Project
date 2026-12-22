-- Manager demo: catalogue permissions and price snapshots, production completion, collection with
-- and without an override, the order history, and what each tablet kind downloads.
begin;
\ir helpers/fixtures.psql
select * from no_plan();

select tests.make_tablet('M', 'counter') as tablet_m \gset
select tests.make_tablet('N', 'production', array['TPAT']) as tablet_n \gset
select tests.make_staff('Manager Fictif', array['manager']) as manager \gset
select tests.make_staff('Caissier Fictif', array['caissier']) as caissier \gset

create function tests.submit(p_type text, p_payload jsonb)
returns jsonb
language sql
as $$
  select public.submit_command(gen_random_uuid(), p_type, p_payload);
$$;

create function tests.catalogue_payload(
  p_actor uuid, p_item uuid, p_base integer, p_name text, p_price bigint, p_team text,
  p_active boolean default true, p_tablet text default 'M'
)
returns jsonb
language sql
as $$
  select jsonb_build_object(
    'schemaVersion', 2, 'tabletCode', p_tablet, 'actorStaffId', p_actor, 'itemId', p_item,
    'baseRevision', p_base, 'name', p_name, 'category', 'Test', 'unit', 'pièce',
    'suggestedUnitPriceCentimes', p_price, 'defaultTeamCode', p_team, 'active', p_active,
    'actionAtEpochMs', 1797000000000
  );
$$;

create function tests.work_payload(p_actor uuid, p_source uuid, p_type text default 'order_item')
returns jsonb
language sql
as $$
  select jsonb_build_object(
    'schemaVersion', 2, 'tabletCode', 'M', 'actorStaffId', p_actor, 'sourceType', p_type,
    'sourceId', p_source, 'actionAtEpochMs', 1797000050000
  );
$$;

create function tests.collect_payload(p_actor uuid, p_order uuid, p_reason text default null)
returns jsonb
language sql
as $$
  select jsonb_build_object(
    'schemaVersion', 2, 'tabletCode', 'M', 'actorStaffId', p_actor, 'orderId', p_order,
    'overrideReason', p_reason, 'actionAtEpochMs', 1797000100000
  );
$$;

grant execute on all functions in schema tests to authenticated;

----------------------------------------------------------------------------------------------------
-- Catalogue
----------------------------------------------------------------------------------------------------

select gen_random_uuid() as item \gset
select tests.act_as(:'tablet_m');

select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'caissier', :'item', 0, 'Gâteau test', 20000, 'TPAT')) ->> 'code',
  'ACTOR_NOT_PERMITTED', 'a caissier cannot manage the catalogue'
);
select tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', :'item', 0, 'Gâteau test', 20000, 'TPAT')) as created \gset
select is(:'created'::jsonb ->> 'status', 'accepted', 'a manager adds a catalogue article');
select is((:'created'::jsonb ->> 'revision')::int, 1, '... at revision 1');
select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', gen_random_uuid(), 0, '  gâteau TEST ', 1000, null)) ->> 'code',
  'CATALOGUE_NAME_TAKEN', 'a second article with the same name is refused'
);
select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', gen_random_uuid(), 3, 'Inconnu test', 100, null)) ->> 'code',
  'UNKNOWN_CATALOGUE_ITEM', 'changing an unknown article is refused'
);
select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', gen_random_uuid(), 0, 'Équipe test', 100, 'NOPE')) ->> 'code',
  'UNKNOWN_TEAM', 'an unknown default team is refused'
);

-- An order taken offline with the article at its suggested price, plus a manual article.
select jsonb_set(tests.line(1, 'Gâteau test', 1000, 20000, 'TPAT'), '{catalogueItemId}', to_jsonb(:'item'::text)) as cat_line \gset
select tests.order_payload('M', 'M-0001', :'manager', jsonb_build_array(
  :'cat_line'::jsonb, tests.line(2, 'Article manuel test', 2000, 500, null)
)) as order1 \gset
select is(tests.submit('CREATE_ORDER', :'order1'::jsonb) ->> 'status', 'accepted', 'an order with a catalogue line and a manual line is accepted');

select jsonb_set(tests.line(1, 'Inconnu', 1000, 100, null), '{catalogueItemId}', to_jsonb(gen_random_uuid()::text)) as bad_line \gset
select is(
  tests.submit('CREATE_ORDER', tests.order_payload('M', 'M-0002', :'manager', jsonb_build_array(:'bad_line'::jsonb))) ->> 'code',
  'UNKNOWN_CATALOGUE_ITEM', 'an order line naming an unknown catalogue article is refused'
);

select tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', :'item', 1, 'Gâteau test', 26000, 'TPAT')) as updated \gset
select is(:'updated'::jsonb ->> 'status', 'accepted', 'the manager raises the suggested price');
select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', :'item', 1, 'Gâteau test', 30000, 'TPAT')) ->> 'code',
  'CATALOGUE_CONFLICT', 'an edit based on an old revision is refused, not merged'
);

select public.pull_changes(0, 500) as counter_changes \gset
select ok(
  exists (
    select 1 from jsonb_array_elements(:'counter_changes'::jsonb -> 'catalogueItems') c
    where c ->> 'itemId' = :'item' and (c ->> 'suggestedUnitPriceCentimes')::bigint = 26000 and (c ->> 'revision')::int = 2
  ),
  'a counter tablet downloads the article with its new price'
);

select tests.act_as(:'tablet_n');
select is(
  tests.submit('UPSERT_CATALOGUE_ITEM', tests.catalogue_payload(:'manager', gen_random_uuid(), 0, 'Production test', 100, null, true, 'N')) ->> 'code',
  'TABLET_NOT_PERMITTED', 'a production tablet cannot change the catalogue'
);
select public.pull_changes(0, 500) as production_changes \gset
select is(jsonb_array_length(:'production_changes'::jsonb -> 'catalogueItems'), 0, 'a production tablet receives no catalogue');
select is(strpos(:'production_changes', 'Centimes'), 0, 'nothing a production tablet downloads carries a price');
select is(strpos(:'production_changes', 'Client Fictif'), 0, '... or a customer name');

select tests.act_as_owner();
select is(
  (select unit_price_centimes from app.order_items where catalogue_item_id = :'item'),
  20000::bigint, 'the order line keeps its agreed price after the catalogue price changes'
);
select is((select total_centimes from app.orders where reference = 'M-0001'), 21000::bigint, 'the order total is unchanged');
select is(
  (select i.catalogue_item_id from app.order_items i join app.orders o on o.id = i.order_id where o.reference = 'M-0001' and i.line_number = 2),
  null, 'a manual line has no catalogue article'
);
select is((select count(*)::int from app.catalogue_items where name = 'Article manuel test'), 0, 'a manual article is not added to the catalogue');
select is(
  (select details -> 'before' ->> 'suggestedUnitPriceCentimes' from app.audit_events where entity_id = :'item' and event_type = 'catalogue_item_updated'),
  '20000', 'the catalogue change is audited with the old price'
);
select is(
  (select details -> 'after' ->> 'suggestedUnitPriceCentimes' from app.audit_events where entity_id = :'item' and event_type = 'catalogue_item_updated'),
  '26000', '... and the new one'
);
select is(
  (select count(*)::int from app.audit_events where entity_id = :'item' and event_type = 'catalogue_item_created' and actor_staff_id = :'manager'),
  1, 'the creation is audited with the manager'
);

----------------------------------------------------------------------------------------------------
-- Production completion and collection
----------------------------------------------------------------------------------------------------

select o.id as order1_id, o.server_seq as seq_before from app.orders o where o.reference = 'M-0001' \gset
select i.id as line1_id from app.order_items i where i.order_id = :'order1_id' and i.line_number = 1 \gset
select i.id as line2_id from app.order_items i where i.order_id = :'order1_id' and i.line_number = 2 \gset

select tests.act_as(:'tablet_m');
select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'manager', :'order1_id')) ->> 'code',
  'WORK_NOT_COMPLETE', 'an order with unfinished work cannot be collected without a reason'
);
select is(
  tests.submit('COMPLETE_WORK', tests.work_payload(:'caissier', :'line1_id')) ->> 'code',
  'ACTOR_NOT_PERMITTED', 'a caissier cannot record completion'
);
select is(
  tests.submit('COMPLETE_WORK', tests.work_payload(:'manager', :'line2_id')) ->> 'code',
  'WORK_NOT_FOUND', 'an article without a team has no work to complete'
);

select gen_random_uuid() as work_cmd \gset
select public.submit_command(:'work_cmd', 'COMPLETE_WORK', tests.work_payload(:'manager', :'line1_id')) as work_done \gset
select is(:'work_done'::jsonb ->> 'status', 'accepted', 'the manager records the work as finished');
select is(
  public.submit_command(:'work_cmd', 'COMPLETE_WORK', tests.work_payload(:'manager', :'line1_id')) ->> 'replayed',
  'true', 'sending the same completion again is a replay'
);
select is(
  tests.submit('COMPLETE_WORK', tests.work_payload(:'manager', :'line1_id')) ->> 'code',
  'WORK_ALREADY_DONE', 'a second completion with a new command is refused'
);

select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'caissier', :'order1_id')) ->> 'code',
  'ACTOR_NOT_PERMITTED', 'a caissier cannot mark an order collected (to confirm with the bakery)'
);
select gen_random_uuid() as collect_cmd \gset
select public.submit_command(:'collect_cmd', 'COLLECT_ORDER', tests.collect_payload(:'manager', :'order1_id')) as collected \gset
select is(:'collected'::jsonb ->> 'status', 'accepted', 'once its work is finished, the order is collected without a reason');
select is(
  public.submit_command(:'collect_cmd', 'COLLECT_ORDER', tests.collect_payload(:'manager', :'order1_id')) ->> 'replayed',
  'true', 'a retried collection is a replay'
);
select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'manager', :'order1_id')) ->> 'code',
  'ORDER_ALREADY_COLLECTED', 'collecting twice is refused'
);
select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'manager', gen_random_uuid())) ->> 'code',
  'ORDER_NOT_FOUND', 'collecting an unknown order is refused'
);

-- Override: unfinished work, handed over with a reason.
select tests.order_payload('M', 'M-0003', :'manager', jsonb_build_array(tests.line(1, 'Tarte test', 1000, 9000, 'TPAT'))) as order3 \gset
select tests.submit('CREATE_ORDER', :'order3'::jsonb) ->> 'aggregateId' as order3_id \gset
select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'manager', :'order3_id', '   ')) ->> 'code',
  'WORK_NOT_COMPLETE', 'a blank reason is not a reason'
);
select is(
  tests.submit('COLLECT_ORDER', tests.collect_payload(:'manager', :'order3_id', 'Client pressé, tarte remise en l''état')) ->> 'status',
  'accepted', 'with a reason, the manager can hand over an order whose work is unfinished'
);

-- Passage work is completed the same way.
select tests.submit('CREATE_PASSAGE_REQUEST', tests.passage_payload('M', 'M-P0001', :'manager', 'TPAT')) ->> 'aggregateId' as passage_id \gset
select is(
  tests.submit('COMPLETE_WORK', tests.work_payload(:'manager', :'passage_id', 'passage')) ->> 'status',
  'accepted', 'the manager records a passage request as finished'
);

select public.pull_changes(:seq_before, 500) as after_collect \gset
select is(
  (select o ->> 'lifecycleState' from jsonb_array_elements(:'after_collect'::jsonb -> 'orders') o where o ->> 'orderId' = :'order1_id'),
  'recuperee', 'tablets download the collected state'
);
select is(
  (select o ->> 'collectedByStaffId' from jsonb_array_elements(:'after_collect'::jsonb -> 'orders') o where o ->> 'orderId' = :'order1_id'),
  :'manager', '... with who recorded it'
);
select is(
  (select w ->> 'status' from jsonb_array_elements(:'after_collect'::jsonb -> 'workItems') w where w ->> 'sourceId' = :'line1_id'),
  'termine', '... and the finished work, linked to its order line'
);

select tests.act_as_owner();
select ok((select server_seq from app.orders where id = :'order1_id') > :seq_before, 'the collected order gets a new change number');
select is((select lifecycle_state from app.orders where id = :'order1_id'), 'recuperee', 'the order is collected');
select is((select collection_override_reason from app.orders where id = :'order1_id'), null, 'no override was needed');
select is((select collected_by_staff_id from app.orders where id = :'order1_id'), :'manager'::uuid, 'the collection names the manager');
select is((select completed_by_staff_id from app.work_items where order_item_id = :'line1_id'), :'manager'::uuid, 'the completion names the manager');
select is(
  (select collection_override_reason from app.orders where id = :'order3_id'),
  'Client pressé, tarte remise en l''état', 'the override reason is stored'
);
select is(
  (select details ->> 'overrideReason' from app.audit_events where order_id = :'order3_id' and event_type = 'order_collected'),
  'Client pressé, tarte remise en l''état', 'the collection event records the override reason'
);
select is(
  (select details -> 'unfinishedLineNumbers' from app.audit_events where order_id = :'order3_id' and event_type = 'order_collected'),
  '[1]'::jsonb, '... and which articles were unfinished'
);
select is(
  (select tablet_id from app.audit_events where order_id = :'order1_id' and event_type = 'order_collected'),
  (select id from app.tablets where code = 'M'), 'the collection event records the tablet'
);
select is(
  (select local_action_at from app.audit_events where order_id = :'order1_id' and event_type = 'order_collected'),
  to_timestamp(1797000100), '... and the tablet''s action time'
);
select throws_ok(
  format('update app.audit_events set details = ''{}'' where order_id = %L', :'order1_id'),
  '42501', null, 'collection events cannot be rewritten'
);

----------------------------------------------------------------------------------------------------
-- Order history
----------------------------------------------------------------------------------------------------

select tests.act_as(:'tablet_m');
select public.order_history(:'order1_id', :'manager') as history \gset
select is(:'history'::jsonb ->> 'status', 'ok', 'the manager reads the order history');
select is(
  (select array_agg(e ->> 'eventType' order by n) from jsonb_array_elements(:'history'::jsonb -> 'events') with ordinality as x(e, n)),
  array['order_created', 'order_item_assigned', 'work_completed', 'order_collected'],
  'events are in chronological order, creation first'
);
select is(
  (select count(*)::int from jsonb_array_elements(:'history'::jsonb -> 'events') e where e ->> 'actorAttribution' = 'tablet_reported'),
  4, 'every event says the person was reported by the tablet'
);
select is(:'history'::jsonb -> 'events' -> 3 ->> 'actorName', 'Manager Fictif', 'each event names the person');
select is(:'history'::jsonb -> 'events' -> 3 ->> 'tabletCode', 'M', '... and the tablet');
select is(
  public.order_history(:'order1_id', :'caissier') ->> 'code',
  'ACTOR_NOT_PERMITTED', 'a caissier cannot read the history'
);
select is(
  public.order_history(gen_random_uuid(), :'manager') ->> 'code',
  'ORDER_NOT_FOUND', 'an unknown order has no history'
);

select tests.act_as(:'tablet_n');
select is(
  public.order_history(:'order1_id', :'manager') ->> 'code',
  'TABLET_NOT_PERMITTED', 'a production tablet cannot read an order history'
);

select * from finish();
rollback;
