-- Local development fixtures only: fictional teams, staff, and catalogue. `supabase start` and `supabase db reset`
-- load this file into the LOCAL stack; it is never applied to a hosted project.
--
-- Development PINs (fictional, local only): each person's PIN is shown in the comment on their row.
-- PINs have 6 to 12 digits (the app refuses shorter ones). Hashes: dev_tablets.py hash-pin; the
-- salts here are fixed only so this file is reproducible.
-- Tablet Auth accounts are not seeded: create them with supabase/scripts/dev_tablets.py enroll.

select public.admin_upsert_team('PAT', 'Pâtisserie');
select public.admin_upsert_team('VIE', 'Viennoiserie');
select public.admin_upsert_team('BOU', 'Boulangerie');

-- PIN 111111
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000001', 'Admin Démo', true, array['admin'], array[]::text[],
  'pbkdf2-sha256$100000$JdAdTpl8rhOe9XtJ6un/+A==$FsMJu8dxqe89hgYgVcvagURZB6Kz/yfL4ycacwmdMJg='
);
-- PIN 222222
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000002', 'Nadia Exemple (manager)', true, array['manager'], array[]::text[],
  'pbkdf2-sha256$100000$Lwx6pRgwLRUgbzWoZ/ZWIg==$oQD6s4hjyMrpE2gI0rGeAIQgKugT4m6N+kfnChz9Dlo='
);
-- PIN 333333
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000003', 'Karim Exemple (caissier)', true, array['caissier'], array[]::text[],
  'pbkdf2-sha256$100000$Y2rgSIfIePv+EYueZwVZjQ==$qovuihhAI4FnaYLSJE4Be06o30QtSVtlgmTqV3vUj6g='
);
-- PIN 444444
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000004', 'Samir Exemple (pâtisserie)', true, array['production'], array['PAT']::text[],
  'pbkdf2-sha256$100000$RfxIqMnLHMZc4OcAKLkJrw==$Wvzbie21Qo0TDF1odkm1V9zlwPc9OrHn9g/9KmIQmHk='
);
-- PIN 555555
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000005', 'Leila Exemple (viennoiserie)', true, array['production'], array['VIE']::text[],
  'pbkdf2-sha256$100000$JjKsN9RzIMOmx6IveB4OHw==$8WQ47AzsjDGlza/o6RX3uEbrkyF7q8fWCBbdk0K/4FU='
);
-- PIN 666666
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000006', 'Ancien Exemple (désactivé)', false, array['caissier'], array[]::text[],
  'pbkdf2-sha256$100000$Cw8zU9kbsl6zuAltzBbPFg==$Q+dEj0T0mv3ZoMUQC+lNDxC2TU2TS+LBOuKdDoIcYS4='
);

-- Fictional catalogue for the owner demo. Names are generic and prices invented (MAD, in centimes):
-- they are suggestions only, edited per order. The water bottle needs no production team.
insert into app.catalogue_items (id, name, category, unit, suggested_unit_price_centimes, default_team_id) values
  ('20000000-0000-4000-8000-000000000001', 'Gâteau d''anniversaire 8 parts', 'Pâtisserie', 'pièce', 25000, (select id from app.teams where code = 'PAT')),
  ('20000000-0000-4000-8000-000000000002', 'Tarte aux fraises', 'Pâtisserie', 'pièce', 12000, (select id from app.teams where code = 'PAT')),
  ('20000000-0000-4000-8000-000000000003', 'Mille-feuille', 'Pâtisserie', 'pièce', 1500, (select id from app.teams where code = 'PAT')),
  ('20000000-0000-4000-8000-000000000004', 'Cornes de gazelle', 'Pâtisserie marocaine', 'kg', 18000, (select id from app.teams where code = 'PAT')),
  ('20000000-0000-4000-8000-000000000005', 'Croissant', 'Viennoiserie', 'pièce', 300, (select id from app.teams where code = 'VIE')),
  ('20000000-0000-4000-8000-000000000006', 'Pain au chocolat', 'Viennoiserie', 'pièce', 350, (select id from app.teams where code = 'VIE')),
  ('20000000-0000-4000-8000-000000000007', 'Mini-croissants', 'Viennoiserie', 'pièce', 250, (select id from app.teams where code = 'VIE')),
  ('20000000-0000-4000-8000-000000000008', 'Msemen', 'Boulangerie', 'pièce', 200, (select id from app.teams where code = 'BOU')),
  ('20000000-0000-4000-8000-000000000009', 'Pain de campagne', 'Boulangerie', 'pièce', 600, (select id from app.teams where code = 'BOU')),
  ('20000000-0000-4000-8000-000000000010', 'Bouteille d''eau 50 cl', 'Boissons', 'pièce', 500, null);
