begin;
insert into auth.users(id,raw_user_meta_data) values
  ('12e3f600-0000-0000-0000-000000000001','{"display_name":"Owner"}'),
  ('12e3f600-0000-0000-0000-000000000002','{"display_name":"Editor"}'),
  ('12e3f600-0000-0000-0000-000000000003','{"display_name":"Viewer"}');

set local role authenticated;
do $$
declare
  budget constant uuid := '12e3f600-1000-0000-0000-000000000001';
  category constant uuid := '12e3f600-2000-0000-0000-000000000001';
  owner_id constant uuid := '12e3f600-0000-0000-0000-000000000001';
  editor_id constant uuid := '12e3f600-0000-0000-0000-000000000002';
  viewer_id constant uuid := '12e3f600-0000-0000-0000-000000000003';
  legacy constant jsonb := '{"name":"Groceries","type":"EXPENSE","icon":"basket","color":1,"order":0,"archived":false}';
  names constant jsonb := '{"en":"Groceries","ru":"Продукты питания","sr":"Hrana"}';
  result jsonb;
  actor uuid;
  editor_invite text;
  viewer_invite text;
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',budget,budget,0,gen_random_uuid(),
    '{"name":"Category test","currency":"RSD","type":"SHARED","icon":"wallet","color":1}');
  result := public.ledger_apply('category',budget,category,0,gen_random_uuid(),legacy ||
    jsonb_build_object('defaultCategoryKey','expense_groceries','originalLanguage','en','localizedNames',names));
  if result->>'status' <> 'ok' then raise exception 'Category creation failed: %',result; end if;

  result := public.ledger_apply('category',budget,category,1,gen_random_uuid(),legacy || '{"archived":true}');
  if result->'body'->'localizedNames' is distinct from names
     or result->'body'->>'defaultCategoryKey' is distinct from 'expense_groceries'
     or result->'body'->>'originalLanguage' is distinct from 'en' then
    raise exception 'Legacy update erased category metadata: %',result;
  end if;

  begin
    perform public.ledger_apply('category',budget,gen_random_uuid(),0,gen_random_uuid(),legacy ||
      '{"defaultCategoryKey":"expense_groceries"}');
    raise exception 'Archived default key was reused';
  exception when unique_violation then null;
  end;
  begin
    perform public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy ||
      '{"localizedNames":{"de":"Einkauf"}}');
    raise exception 'Unsupported language was accepted';
  exception when invalid_parameter_value then null;
  end;

  editor_invite := public.ledger_invite(budget,'EDITOR')->>'token';
  viewer_invite := public.ledger_invite(budget,'VIEWER')->>'token';
  foreach actor in array array[editor_id,viewer_id] loop
    perform set_config('request.jwt.claim.sub',actor::text,true);
    perform public.ledger_redeem(case when actor=editor_id then editor_invite else viewer_invite end);
    if not exists (select from jsonb_array_elements(public.ledger_snapshot(budget)->'records') as row
      where row->>'kind'='category' and row->'body'->>'id'=category::text and row->'body'->'localizedNames'=names) then
      raise exception 'Shared snapshot did not include translations';
    end if;
    begin
      perform public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy || '{"localizedNames":{}}');
      raise exception 'Non-owner modified category names';
    exception when insufficient_privilege then null;
    end;
  end loop;

  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  result := public.ledger_apply('category',budget,category,2,gen_random_uuid(),legacy || '{"localizedNames":{}}');
  if result->'body'->'localizedNames' is distinct from '{}'::jsonb
     or result->'body'->>'defaultCategoryKey' is distinct from 'expense_groceries' then
    raise exception 'Explicit reset failed: %', result;
  end if;
end $$;
rollback;
