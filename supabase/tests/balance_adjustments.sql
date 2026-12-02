begin;
insert into auth.users(id,raw_user_meta_data) values
('b1000000-0000-0000-0000-000000000001','{"display_name":"Owner"}'),
('b1000000-0000-0000-0000-000000000002','{"display_name":"Editor"}'),
('b1000000-0000-0000-0000-000000000003','{"display_name":"Viewer"}'),
('b1000000-0000-0000-0000-000000000004','{"display_name":"Outsider"}');

set local role authenticated;
do $$
declare
  owner_id constant uuid := 'b1000000-0000-0000-0000-000000000001';
  editor_id constant uuid := 'b1000000-0000-0000-0000-000000000002';
  viewer_id constant uuid := 'b1000000-0000-0000-0000-000000000003';
  outsider_id constant uuid := 'b1000000-0000-0000-0000-000000000004';
  budget constant uuid := gen_random_uuid();
  account_id constant uuid := gen_random_uuid();
  adjustment_id constant uuid := gen_random_uuid();
  editor_adjustment constant uuid := gen_random_uuid();
  expense_id constant uuid := gen_random_uuid();
  category constant uuid := gen_random_uuid();
  op constant uuid := gen_random_uuid();
  deletion constant uuid := gen_random_uuid();
  day constant text := '2026-01-10';
  noon constant bigint := 1768046400000;
  body jsonb := jsonb_build_object('accountId',account_id,'currency','USD','date',day,'effectiveAt',noon,
    'zone','UTC','amount','-18.50','balanceBefore','1258.50','expectedDayEnd','1258.50','note','Bank check');
  account_body constant jsonb := '{"name":"Wallet","currency":"USD","type":"CASH","icon":"wallet","color":1,"opening":"1260.50","order":0,"archived":false}';
  response jsonb;
  server_record jsonb;
  snapshot jsonb;
  editor_code text;
  viewer_code text;
  revision bigint;
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',budget,budget,0,gen_random_uuid(),
    '{"name":"Household","currency":"RSD","type":"SHARED","icon":"wallet","color":1}');
  perform public.ledger_apply('account',budget,account_id,0,gen_random_uuid(),account_body);
  perform public.ledger_apply('category',budget,category,0,gen_random_uuid(),
    '{"name":"Example","type":"EXPENSE","icon":"wallet","color":1,"order":0,"archived":false}');
  editor_code := public.ledger_invite(budget,'EDITOR')->>'token';
  viewer_code := public.ledger_invite(budget,'VIEWER')->>'token';

  -- A previously downloaded baseline goes stale when a transaction is synced.
  if public.ledger_apply('adjustment',budget,adjustment_id,0,gen_random_uuid(),body)->>'status' <> 'conflict' then
    raise exception 'A stale baseline was accepted';
  end if;
  perform public.ledger_apply('entry',budget,expense_id,0,gen_random_uuid(),jsonb_build_object(
    'accountId',account_id,'categoryId',category,'type','EXPENSE','currency','USD','accountCurrency','USD',
    'budgetCurrency','RSD','accountAmount','2','accountRate','1','accountRateDate',day,'accountRateSource','Same currency',
    'amount','2','date',day,'note','Existing expense'));
  response := public.ledger_apply('adjustment',budget,adjustment_id,0,op,body);
  server_record := response->'body';
  if response->>'status' is distinct from 'ok' or server_record->>'creator' is distinct from owner_id::text
    or server_record->>'amount' is distinct from '-18.5' then raise exception 'Correction write failed: %',response; end if;
  select sync_seq into revision from public.budgets where id=budget;
  if public.ledger_apply('adjustment',budget,adjustment_id,0,op,body) is distinct from response
    or (select sync_seq from public.budgets where id=budget)<>revision then raise exception 'Retry changed data'; end if;

  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  perform public.ledger_redeem(editor_code);
  response := public.ledger_apply('adjustment',budget,editor_adjustment,0,gen_random_uuid(),
    body || jsonb_build_object('effectiveAt',noon-3600000));
  if response->>'status' is distinct from 'conflict' or response->>'version' is distinct from '0'
    or (select count(*) from public.balance_adjustments where budget_id=budget)<>1 then
    raise exception 'An offline adjustment ignored a same-day correction';
  end if;
  response := public.ledger_apply('adjustment',budget,editor_adjustment,0,gen_random_uuid(),
    body || jsonb_build_object('effectiveAt',noon+3600000,'balanceBefore','1240','expectedDayEnd','1240','amount','0.01'));
  if response->>'status' is distinct from 'ok' or response->'body'->>'creator' is distinct from editor_id::text then
    raise exception 'Editor cannot add a correction: %',response;
  end if;

  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  response := public.ledger_apply('adjustment',budget,adjustment_id,1,gen_random_uuid(),
    body || '{"expectedDayEnd":"1258.51","amount":"-1258.50"}');
  if response->>'status' is distinct from 'ok' or response->>'version' is distinct from '2' then
    raise exception 'Owner cannot edit: %',response;
  end if;
  response := public.ledger_apply('adjustment',budget,adjustment_id,2,deletion,'{"deletedAt":1}');
  if response->'body'->>'deletedAt' is null or response is distinct from
    public.ledger_apply('adjustment',budget,adjustment_id,2,deletion,'{"deletedAt":1}') then
    raise exception 'Correction deletion was not idempotent';
  end if;
  begin
    perform public.ledger_apply('account',budget,account_id,1,gen_random_uuid(),account_body || '{"currency":"EUR"}');
    raise exception 'Account currency changed despite historical native-currency movements';
  exception when invalid_parameter_value then null;
  end;

  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  perform public.ledger_redeem(viewer_code);
  snapshot := public.ledger_snapshot(budget);
  if jsonb_array_length(snapshot->'adjustments') is distinct from 2
    or not exists (select 1 from jsonb_array_elements(snapshot->'records') row where row->'body'->>'id'=expense_id::text)
    or exists (select 1 from jsonb_array_elements(snapshot->'records') row where row->>'kind'='adjustment') then
    raise exception 'Snapshot lost records or broke older clients';
  end if;
  begin
    perform public.ledger_apply('adjustment',budget,editor_adjustment,1,gen_random_uuid(),'{"deletedAt":1}');
    raise exception 'Viewer was allowed to delete';
  exception when insufficient_privilege then null;
  end;
  perform set_config('request.jwt.claim.sub',outsider_id::text,true);
  if public.ledger_snapshot(budget) is not null or exists (select 1 from public.balance_adjustments where budget_id=budget) then
    raise exception 'Outsider read adjustments';
  end if;
end $$;
rollback;
