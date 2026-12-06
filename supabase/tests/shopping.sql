begin;
insert into auth.users(id,raw_user_meta_data) values
('d3000000-0000-0000-0000-000000000001','{"display_name":"Owner"}'),
('d3000000-0000-0000-0000-000000000002','{"display_name":"Editor"}'),
('d3000000-0000-0000-0000-000000000003','{"display_name":"Viewer"}');

do $$
declare
  owner_id constant uuid := 'd3000000-0000-0000-0000-000000000001';
  editor_id constant uuid := 'd3000000-0000-0000-0000-000000000002';
  viewer_id constant uuid := 'd3000000-0000-0000-0000-000000000003';
  budget constant uuid := gen_random_uuid();
  shared_list constant uuid := gen_random_uuid();
  private_list constant uuid := gen_random_uuid();
  milk constant uuid := gen_random_uuid();
  bread constant uuid := gen_random_uuid();
  private_item constant uuid := gen_random_uuid();
  op constant uuid := gen_random_uuid();
  shared_body jsonb := '{"kind":"shopping_list","shared":true,"payload":"{\"name\":\"Groceries\",\"archived\":false}"}';
  private_body jsonb := '{"kind":"shopping_list","shared":false,"payload":"{\"name\":\"Private list\",\"archived\":false}"}';
  milk_body jsonb := jsonb_build_object('kind','shopping_item','shared',true,'payload',
    jsonb_build_object('listId',shared_list,'name','Milk','checked',false,'order',1)::text);
  checked jsonb := jsonb_set(milk_body,'{payload}',to_jsonb(jsonb_set((milk_body->>'payload')::jsonb,'{checked}','true')::text));
  bread_body jsonb := jsonb_set(milk_body,'{payload}',to_jsonb(jsonb_set((milk_body->>'payload')::jsonb,'{name}','"Bread"')::text));
  personal jsonb := jsonb_build_object('kind','shopping_item','shared',false,'payload',
    jsonb_build_object('listId',private_list,'name','Private product','checked',false,'order',1)::text);
  result jsonb;
  snapshot jsonb;
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',budget,budget,0,gen_random_uuid(),
    '{"name":"Household","type":"SHARED","currency":"RSD","icon":"wallet","color":1}');
  insert into public.budget_memberships(budget_id,user_id,role) values (budget,editor_id,'EDITOR'),(budget,viewer_id,'VIEWER');

  set local role authenticated;
  perform public.ledger_apply('planning',budget,shared_list,0,gen_random_uuid(),shared_body);
  perform public.ledger_apply('planning',budget,private_list,0,gen_random_uuid(),private_body);
  perform public.ledger_apply('planning',budget,private_item,0,gen_random_uuid(),personal);
  result := public.ledger_apply('planning',budget,milk,0,op,milk_body);
  if result->>'status' is distinct from 'ok' or
    public.ledger_apply('planning',budget,milk,0,op,milk_body) is distinct from result then
    raise exception 'Creating an item was not idempotent';
  end if;
  perform public.ledger_apply('planning',budget,bread,0,gen_random_uuid(),bread_body);

  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  snapshot := public.ledger_snapshot(budget);
  if snapshot::text not like '%Milk%' or snapshot::text not like '%Bread%' or snapshot::text like '%Private%'
    or exists(select from public.planning_records where id in (private_list,private_item)) then
    raise exception 'List data was missing or private data was visible';
  end if;
  result := public.ledger_apply('planning',budget,milk,1,gen_random_uuid(),checked);
  if result->>'status' is distinct from 'ok' then raise exception 'Editor could not check milk'; end if;
  begin
    perform public.ledger_apply('planning',budget,gen_random_uuid(),0,gen_random_uuid(),personal);
    raise exception 'Editor wrote to another user''s private list';
  exception when insufficient_privilege then null;
  end;

  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  if (select payload->>'checked' from public.planning_records where id=milk) is distinct from 'true' then
    raise exception 'Owner did not see the editor''s update';
  end if;
  result := public.ledger_apply('planning',budget,milk,1,gen_random_uuid(),milk_body);
  if result->>'status' is distinct from 'conflict' then raise exception 'Stale concurrent edit did not conflict'; end if;

  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  if not exists(select from public.planning_records where id=milk) then raise exception 'Viewer cannot read shared list'; end if;
  begin
    perform public.ledger_apply('planning',budget,milk,1,gen_random_uuid(),'{"kind":"shopping_item","deletedAt":1}');
    raise exception 'Viewer deleted a shared item';
  exception when insufficient_privilege then null;
  end;

  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  result := public.ledger_apply('planning',budget,milk,1,gen_random_uuid(),'{"kind":"shopping_item","deletedAt":1}');
  if result->'body'->>'deletedAt' is null then raise exception 'Offline delete did not win over edit'; end if;
  if public.ledger_apply('planning',budget,milk,2,gen_random_uuid(),checked) is distinct from result then
    raise exception 'Out-of-order edit resurrected the item';
  end if;
  perform public.ledger_apply('planning',budget,shared_list,1,gen_random_uuid(),'{"kind":"shopping_list","deletedAt":1}');
  if (select deleted_at from public.planning_records where id=bread) is null then raise exception 'List deletion left live children'; end if;
  if exists(select from public.transactions where budget_id=budget) then raise exception 'Shopping activity created a transaction'; end if;

  reset role;
  delete from public.budget_memberships where budget_id=budget and user_id=editor_id;
  set local role authenticated;
  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  if exists(select from public.planning_records where budget_id=budget) then raise exception 'Revoked member still has access'; end if;
  begin
    perform public.ledger_apply('planning',budget,gen_random_uuid(),0,gen_random_uuid(),shared_body);
    raise exception 'Revoked member could write';
  exception when insufficient_privilege then null;
  end;
end $$;
rollback;
