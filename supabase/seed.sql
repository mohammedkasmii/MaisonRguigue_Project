-- Local development fixtures only: fictional teams and staff. `supabase start` and `supabase db reset`
-- load this file into the LOCAL stack; it is never applied to a hosted project.
--
-- Development PINs (fictional, local only): each person's PIN is shown in the comment on their row.
-- Tablet Auth accounts are not seeded: create them with supabase/scripts/enroll-dev-tablet.sh.

select public.admin_upsert_team('PAT', 'Pâtisserie');
select public.admin_upsert_team('VIE', 'Viennoiserie');
select public.admin_upsert_team('BOU', 'Boulangerie');

-- PIN 1000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000001', 'Admin Démo', true, array['admin'], array[]::text[],
  'pbkdf2-sha256$100000$JdAdTpl8rhOe9XtJ6un/+A==$jO7OeJnkvCNWmrEc1265Z3GZPF14x4leIPwA1v/6sCE='
);
-- PIN 2000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000002', 'Nadia Exemple (manager)', true, array['manager'], array[]::text[],
  'pbkdf2-sha256$100000$Lwx6pRgwLRUgbzWoZ/ZWIg==$pYoybWvEA3Jk9zrZbl0gytlYZMolnoP9YSWp5BtQOG4='
);
-- PIN 3000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000003', 'Karim Exemple (caissier)', true, array['caissier'], array[]::text[],
  'pbkdf2-sha256$100000$Y2rgSIfIePv+EYueZwVZjQ==$fCm6mt9uh6nT/v/u7MM3cXjFC31qM8zk70KTCFIL2II='
);
-- PIN 4000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000004', 'Samir Exemple (pâtisserie)', true, array['production'], array['PAT']::text[],
  'pbkdf2-sha256$100000$RfxIqMnLHMZc4OcAKLkJrw==$7YDgNRSCVHFv0NrBZ9ruaGHWTP7rg5ACImUlBcSgxlM='
);
-- PIN 5000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000005', 'Leila Exemple (viennoiserie)', true, array['production'], array['VIE']::text[],
  'pbkdf2-sha256$100000$JjKsN9RzIMOmx6IveB4OHw==$rDhgq6id2dXe9VYcowanxqnT15ISP1R1RJLxdW48QLQ='
);
-- PIN 6000
select public.admin_upsert_staff(
  '10000000-0000-4000-8000-000000000006', 'Ancien Exemple (désactivé)', false, array['caissier'], array[]::text[],
  'pbkdf2-sha256$100000$Cw8zU9kbsl6zuAltzBbPFg==$vUiR7cgG7UFVHov6oUiS0PC7ZgkXMJZa0bcP2ilV/+w='
);
