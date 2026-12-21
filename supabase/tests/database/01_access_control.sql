-- Who can call what: anonymous users nothing, tablets only the three tablet functions, admin
-- functions only the service role. Tables are never reachable directly.
begin;
\ir helpers/fixtures.psql
select * from no_plan();

-- Declared privileges ------------------------------------------------------------------------------

select ok(not has_function_privilege('anon', 'public.submit_command(uuid,text,jsonb)', 'execute'), 'anon cannot submit commands');
select ok(not has_function_privilege('anon', 'public.pull_changes(bigint,integer)', 'execute'), 'anon cannot pull changes');
select ok(not has_function_privilege('anon', 'public.pull_directory()', 'execute'), 'anon cannot pull the staff directory');
select ok(not has_function_privilege('anon', 'public.order_history(uuid,uuid)', 'execute'), 'anon cannot read an order history');

select ok(has_function_privilege('authenticated', 'public.submit_command(uuid,text,jsonb)', 'execute'), 'tablets can submit commands');
select ok(has_function_privilege('authenticated', 'public.pull_changes(bigint,integer)', 'execute'), 'tablets can pull changes');
select ok(has_function_privilege('authenticated', 'public.pull_directory()', 'execute'), 'tablets can pull the staff directory');

select ok(not has_function_privilege('authenticated', 'public.admin_upsert_staff(uuid,text,boolean,text[],text[],text)', 'execute'), 'tablets cannot manage staff');
select ok(not has_function_privilege('authenticated', 'public.admin_upsert_team(text,text,boolean)', 'execute'), 'tablets cannot manage teams');
select ok(not has_function_privilege('authenticated', 'public.admin_enroll_tablet(uuid,text,text,text,text[])', 'execute'), 'tablets cannot enroll tablets');
select ok(not has_function_privilege('authenticated', 'public.admin_retire_tablet(text)', 'execute'), 'tablets cannot retire tablets');
select ok(has_function_privilege('service_role', 'public.admin_upsert_staff(uuid,text,boolean,text[],text[],text)', 'execute'), 'the service role can manage staff');
select ok(not has_function_privilege('service_role', 'public.submit_command(uuid,text,jsonb)', 'execute'), 'the service role cannot submit tablet commands');

select is(
  array(
    select p.proname::text
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and has_function_privilege('anon', p.oid, 'execute')
      and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e')
    order by 1
  ),
  array[]::text[],
  'anon can execute no application function in public'
);

select is(
  array(
    select p.proname::text
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname = 'public'
      and has_function_privilege('authenticated', p.oid, 'execute')
      and not exists (select 1 from pg_depend d where d.objid = p.oid and d.deptype = 'e')
    order by 1
  ),
  array['order_history', 'pull_changes', 'pull_directory', 'submit_command'],
  'tablets can execute exactly the four tablet functions'
);

select ok(not has_schema_privilege('anon', 'app', 'usage'), 'anon cannot use the private schema');
select ok(not has_schema_privilege('authenticated', 'app', 'usage'), 'tablets cannot use the private schema');

select is(
  (select count(*)::int from information_schema.role_table_grants
   where table_schema = 'app' and grantee in ('PUBLIC', 'anon', 'authenticated')),
  0,
  'no direct table grants in the private schema'
);

select is(
  array(
    select p.proname::text
    from pg_proc p
    join pg_namespace n on n.oid = p.pronamespace
    where n.nspname in ('public', 'app')
      and p.prosecdef
      and not coalesce(p.proconfig @> array['search_path=""'], false)
    order by 1
  ),
  array[]::text[],
  'every security definer function fixes an empty search_path'
);

-- Behaviour ---------------------------------------------------------------------------------------

select tests.make_tablet('X', 'counter') as tablet_x \gset
select tests.make_tablet('R', 'counter') as tablet_r \gset
select public.admin_retire_tablet('R');

insert into auth.users (id, email, aud, role)
values ('20000000-0000-4000-8000-000000000099', 'not-a-tablet@maisonrguig.test', 'authenticated', 'authenticated');

select tests.act_as_anon();
select throws_ok('select public.pull_directory()', '42501', null, 'anon is refused by the database');
select throws_ok('select * from app.orders', '42501', null, 'anon cannot read orders');

select tests.act_as('20000000-0000-4000-8000-000000000099');
select throws_ok('select public.pull_changes(0)', '42501', 'TABLET_NOT_ENROLLED', 'a signed-in account that is not an enrolled tablet is refused');

select tests.act_as(:'tablet_r');
select throws_ok(
  $$select public.submit_command(gen_random_uuid(), 'CREATE_ORDER', '{}'::jsonb)$$,
  '42501', 'TABLET_NOT_ACTIVE', 'a retired tablet cannot submit'
);

select tests.act_as(:'tablet_x');
select throws_ok('select * from app.orders', '42501', null, 'a tablet cannot read the orders table directly');
select throws_ok('select * from app.staff', '42501', null, 'a tablet cannot read the staff table directly');
select throws_ok(
  $$select public.admin_upsert_team('HACK', 'Équipe pirate')$$,
  '42501', null, 'a tablet cannot call an admin function'
);
select lives_ok('select public.pull_directory()', 'an enrolled tablet can pull the directory');

-- PIN hashes reach only tablets where that person may sign in -----------------------------------

select tests.act_as_owner();
select tests.make_tablet('P', 'production', array['TPAT']) as tablet_p \gset
select public.admin_upsert_staff(null, 'Caissier PIN', true, array['caissier'], '{}',
  'pbkdf2-sha256$100000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=') as pin_caissier \gset
select public.admin_upsert_staff(null, 'Pâtissier PIN', true, array['production'], array['TPAT'],
  'pbkdf2-sha256$100000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=') as pin_baker \gset
select public.admin_upsert_staff(null, 'Viennois PIN', true, array['production'], array['TVIE'],
  'pbkdf2-sha256$100000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=') as pin_other_team \gset
select public.admin_upsert_staff(null, 'Parti PIN', false, array['manager'], '{}',
  'pbkdf2-sha256$100000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=') as pin_inactive \gset

create function tests.pin_hash_sent(p_directory jsonb, p_staff_id uuid)
returns boolean
language sql
as $$
  select exists (
    select 1 from jsonb_array_elements(p_directory -> 'staff') s
    where s ->> 'id' = p_staff_id::text and jsonb_typeof(s -> 'pinHash') = 'string'
  );
$$;
grant execute on function tests.pin_hash_sent(jsonb, uuid) to authenticated;

select tests.act_as(:'tablet_x');
select public.pull_directory() as counter_dir \gset
select ok(tests.pin_hash_sent(:'counter_dir'::jsonb, :'pin_caissier'), 'a counter tablet gets the caissier''s PIN hash');
select ok(not tests.pin_hash_sent(:'counter_dir'::jsonb, :'pin_baker'), 'a counter tablet does not get production PIN hashes');
select ok(not tests.pin_hash_sent(:'counter_dir'::jsonb, :'pin_inactive'), 'no tablet gets a deactivated person''s PIN hash');

select tests.act_as(:'tablet_p');
select public.pull_directory() as production_dir \gset
select ok(tests.pin_hash_sent(:'production_dir'::jsonb, :'pin_baker'), 'a production tablet gets its team member''s PIN hash');
select ok(not tests.pin_hash_sent(:'production_dir'::jsonb, :'pin_other_team'), 'it does not get other teams'' PIN hashes');
select ok(not tests.pin_hash_sent(:'production_dir'::jsonb, :'pin_caissier'), 'it does not get the caissier''s PIN hash');
select is(
  jsonb_array_length(:'production_dir'::jsonb -> 'staff'),
  jsonb_array_length(:'counter_dir'::jsonb -> 'staff'),
  'every tablet still lists every name, for attribution'
);

select tests.act_as_owner();
select is(
  (select count(*)::int from app.processed_commands),
  0,
  'refused callers leave no processed-command record'
);

select * from finish();
rollback;
