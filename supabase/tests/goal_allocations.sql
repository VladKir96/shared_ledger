begin;
insert into auth.users(id,raw_user_meta_data) values
('d2000000-0000-0000-0000-000000000001','{"display_name":"Owner"}'),
('d2000000-0000-0000-0000-000000000002','{"display_name":"Editor"}'),
('d2000000-0000-0000-0000-000000000003','{"display_name":"Viewer"}');

do $$
declare
  owner_id constant uuid := 'd2000000-0000-0000-0000-000000000001';
  editor_id constant uuid := 'd2000000-0000-0000-0000-000000000002';
  viewer_id constant uuid := 'd2000000-0000-0000-0000-000000000003';
  budget constant uuid := gen_random_uuid();
  account constant uuid := gen_random_uuid();
  category constant uuid := gen_random_uuid();
  expense constant uuid := gen_random_uuid();
  private_goal constant uuid := gen_random_uuid();
  shared_goal constant uuid := gen_random_uuid();
  private_allocation constant uuid := gen_random_uuid();
  shared_allocation constant uuid := gen_random_uuid();
  op constant uuid := gen_random_uuid();
  response jsonb;
  body jsonb;
  saved jsonb;
  snapshot jsonb;
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',budget,budget,0,gen_random_uuid(),
    '{"name":"Household","type":"SHARED","currency":"RSD","icon":"wallet","color":1}');
  insert into public.budget_memberships(budget_id,user_id,role) values(budget,editor_id,'EDITOR'),(budget,viewer_id,'VIEWER');
  perform public.ledger_apply('account',budget,account,0,gen_random_uuid(),
    '{"name":"Wallet","type":"CASH","opening":"100","icon":"wallet","color":1,"order":0,"archived":false,"currency":"USD"}');
  perform public.ledger_apply('category',budget,category,0,gen_random_uuid(),
    '{"name":"Food","type":"EXPENSE","icon":"wallet","color":1,"order":0,"archived":false}');
  perform public.ledger_apply('planning',budget,private_goal,0,gen_random_uuid(),
    '{"kind":"goal","shared":false,"payload":"{\"name\":\"Private goal\",\"currency\":\"EUR\",\"amount\":\"200\",\"status\":\"ACTIVE\"}"}');
  perform public.ledger_apply('planning',budget,shared_goal,0,gen_random_uuid(),
    '{"kind":"goal","shared":true,"payload":"{\"name\":\"Together\",\"currency\":\"EUR\",\"amount\":\"200\",\"status\":\"ACTIVE\"}"}');

  set local role authenticated;
  body := jsonb_build_object('kind','allocation','payload',
    jsonb_build_object('goalId',private_goal,'accountId',account,'currency','USD','amount','70')::text);
  saved := public.ledger_apply('planning',budget,private_allocation,0,op,body);
  if saved->>'status' is distinct from 'ok' or
    public.ledger_apply('planning',budget,private_allocation,0,op,body) is distinct from saved then
    raise exception 'Allocation was not an idempotent write';
  end if;

  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  snapshot := public.ledger_snapshot(budget);
  if snapshot->'privateGoalReservations'->>account::text is distinct from '70'
    or snapshot::text like '%Private goal%' or snapshot::text like '%'||private_allocation::text||'%'
    or exists(select from public.planning_records where id in (private_goal,private_allocation)) then
    raise exception 'Private allocation data leaked or capacity was lost';
  end if;
  begin
    perform public.ledger_apply('planning',budget,gen_random_uuid(),0,gen_random_uuid(),body);
    raise exception 'Editor wrote to a private goal';
  exception when insufficient_privilege then null;
  end;
  body := jsonb_build_object('kind','allocation','payload',
    jsonb_build_object('goalId',shared_goal,'accountId',account,'currency','USD','amount','40')::text);
  response := public.ledger_apply('planning',budget,shared_allocation,0,gen_random_uuid(),body);
  if response->>'status' is distinct from 'conflict' or response->>'version' is distinct from '0'
    or response->'body' is distinct from 'null'::jsonb then raise exception 'Oversubscription was accepted or leaked private data'; end if;
  body := jsonb_build_object('kind','allocation','payload',
    jsonb_build_object('goalId',shared_goal,'accountId',account,'currency','USD','amount','30')::text);
  response := public.ledger_apply('planning',budget,shared_allocation,0,gen_random_uuid(),body);
  if response->>'status' is distinct from 'ok' or response->'body'->>'creator' is distinct from editor_id::text then
    raise exception 'Shared allocation failed';
  end if;

  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  begin
    perform public.ledger_apply('planning',budget,shared_allocation,1,gen_random_uuid(),'{"kind":"allocation","deletedAt":1}');
    raise exception 'Viewer removed the allocation';
  exception when insufficient_privilege then null;
  end;
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('entry',budget,expense,0,gen_random_uuid(),jsonb_build_object('type','EXPENSE',
    'accountId',account,'categoryId',category,'amount','25','currency','USD','accountCurrency','USD','budgetCurrency','RSD',
    'date',current_date,'accountAmount','25','accountRate','1','accountRateDate',current_date,'accountRateSource','Same currency','note','Existing expense'));
  if (select opening from public.accounts where id=account)<>100
    or (select count(*) from public.transactions where budget_id=budget)<>1 then raise exception 'Allocations affected the actual ledger'; end if;
  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  body := jsonb_build_object('kind','allocation','payload',
    jsonb_build_object('goalId',shared_goal,'accountId',account,'currency','USD','amount','20')::text);
  response := public.ledger_apply('planning',budget,shared_allocation,1,gen_random_uuid(),body);
  if response->>'status' is distinct from 'ok' then raise exception 'Correcting an underfunded allocation failed'; end if;
  response := public.ledger_apply('planning',budget,shared_allocation,2,gen_random_uuid(),'{"kind":"allocation","deletedAt":1}');
  if response->>'status' is distinct from 'ok' or response->'body'->>'deletedAt' is null then
    raise exception 'Removing an allocation failed';
  end if;
end $$;
rollback;
