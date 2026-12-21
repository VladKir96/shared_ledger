begin;
insert into auth.users(id,raw_user_meta_data) values ('14e3f600-0000-0000-0000-000000000001','{"display_name":"Owner"}'),
  ('14e3f600-0000-0000-0000-000000000002','{"display_name":"Viewer"}');
set local role authenticated;
do $$
declare
  owner_id constant uuid := '14e3f600-0000-0000-0000-000000000001';
  viewer_id constant uuid := '14e3f600-0000-0000-0000-000000000002';
  budget constant uuid := '14e3f600-1000-0000-0000-000000000001';
  category constant uuid := '14e3f600-2000-0000-0000-000000000001';
  legacy constant jsonb := '{"name":"Badminton","type":"EXPENSE","icon":"sports","color":1,"order":2,"archived":false}';
  descriptions constant jsonb := '{"en":"Court rental and training","ru":"Аренда корта","sr":"Iznajmljivanje terena"}';
  result jsonb;
  invite text;
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',budget,budget,0,gen_random_uuid(),
    '{"name":"Category help test","currency":"RSD","type":"SHARED","icon":"wallet","color":1}');
  result := public.ledger_apply('category',budget,category,0,gen_random_uuid(),legacy ||
    jsonb_build_object('localizedDescriptions',descriptions));
  if result->'body'->'localizedDescriptions' is distinct from descriptions then
    raise exception 'The category write did not return the saved descriptions';
  end if;
  result := public.ledger_apply('category',budget,category,1,gen_random_uuid(),legacy || '{"archived":true}');
  if result->'body'->'localizedDescriptions' is distinct from descriptions then
    raise exception 'An older category write removed descriptions';
  end if;
  begin
    perform public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy ||
      jsonb_build_object('localizedDescriptions',jsonb_build_object('en',repeat('a',501))));
    raise exception 'An overlong description was accepted';
  exception when invalid_parameter_value then null;
  end;
  invite := public.ledger_invite(budget,'VIEWER')->>'token';
  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  perform public.ledger_redeem(invite);
  if not exists(select from jsonb_array_elements(public.ledger_snapshot(budget)->'records') r
    where r->'body'->>'id'=category::text and r->'body'->'localizedDescriptions'=descriptions) then
    raise exception 'A shared member could not read descriptions';
  end if;
  begin
    perform public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy || '{"localizedDescriptions":{}}');
    raise exception 'A viewer could change descriptions';
  exception when insufficient_privilege then null;
  end;
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  result := public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy || '{"localizedDescriptions":{}}');
  if result->'body'->'localizedDescriptions' is distinct from '{}'::jsonb then
    raise exception 'An explicit description reset was ignored';
  end if;
end $$;
rollback;
