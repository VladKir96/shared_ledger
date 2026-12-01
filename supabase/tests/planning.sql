-- Synthetic fixtures. The queue is inspected locally, without calling FCM.
begin;
insert into auth.users(id,email,email_confirmed_at,raw_user_meta_data) values
 ('17000000-0000-0000-0000-000000000001','planning-owner@example.test',now(),'{}'),
 ('17000000-0000-0000-0000-000000000002','planning-editor@example.test',now(),'{}'),
 ('17000000-0000-0000-0000-000000000003','planning-viewer@example.test',now(),'{}');

do $$
declare
  owner_id uuid := '17000000-0000-0000-0000-000000000001';
  editor uuid := '17000000-0000-0000-0000-000000000002';
  viewer uuid := '17000000-0000-0000-0000-000000000003';
  b uuid := gen_random_uuid();
  account uuid := gen_random_uuid();
  category uuid := gen_random_uuid();
  template uuid := gen_random_uuid();
  limit_id uuid := gen_random_uuid();
  goal_id uuid := gen_random_uuid();
  schedule uuid := gen_random_uuid();
  recurring uuid := gen_random_uuid();
  editor_device uuid := gen_random_uuid();
  legacy_device uuid := gen_random_uuid();
  occurrence uuid;
  entry_id uuid;
  existing_entry uuid := gen_random_uuid();
  selected uuid;
  result jsonb;
  limit_payload jsonb;
  entry_payload jsonb;
  payment_payload jsonb;
  completion jsonb;
  lease jsonb;
  op uuid := gen_random_uuid();
begin
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',b,b,0,gen_random_uuid(),
    '{"name":"Family","type":"SHARED","currency":"RSD","icon":"wallet","color":1}');
  perform public.ledger_apply('account',b,account,0,gen_random_uuid(),
    '{"name":"Card","type":"CASH","opening":"0","icon":"wallet","color":1,"order":0,"archived":false,"currency":"RSD"}');
  perform public.ledger_apply('category',b,category,0,gen_random_uuid(),
    '{"name":"Groceries","type":"EXPENSE","icon":"basket","color":1,"order":0,"archived":false}');
  insert into public.budget_memberships(budget_id,user_id,role) values (b,editor,'EDITOR'),(b,viewer,'VIEWER');

  perform public.ledger_apply('planning',b,template,0,gen_random_uuid(),jsonb_build_object('kind','template','shared',false,
    'payload',jsonb_build_object('name','Coffee','type','EXPENSE','accountId',account,'categoryId',category,'currency','RSD')::text));
  limit_payload := jsonb_build_object('categoryId',category,'currency','RSD','amount','1000',
    'period','MONTHLY','start',date_trunc('month',current_date)::date,'repeats',true,'thresholds',jsonb_build_array(80,90,100));
  perform public.ledger_apply('planning',b,limit_id,0,gen_random_uuid(),
    jsonb_build_object('kind','limit','shared',true,'payload',limit_payload::text));
  begin
    perform public.ledger_apply('planning',b,gen_random_uuid(),0,gen_random_uuid(),
      jsonb_build_object('kind','limit','shared',true,'payload',limit_payload::text));
    raise exception 'Overlap was accepted';
  exception when unique_violation then null;
  end;
  perform public.ledger_apply('planning',b,goal_id,0,gen_random_uuid(),jsonb_build_object('kind','goal','shared',true,
    'payload',jsonb_build_object('name','Trip','currency','EUR','amount','100','status','ACTIVE','notify',true)::text));

  payment_payload := jsonb_build_object('name','Rent','type','EXPENSE','categoryId',category,'currency','RSD','amount','1100',
    'start',current_date,'interval',1,'reminderDays',0,'assignee',editor);
  perform public.ledger_apply('planning',b,schedule,0,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',payment_payload::text));
  perform public.ledger_apply('planning',b,recurring,0,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',(payment_payload||'{"start":"2024-01-31","frequency":"MONTHLY"}')::text));
  if not ledger_private.has_payment_date('{"start":"2024-01-31","interval":1,"frequency":"MONTHLY"}','2024-02-29')
    or not ledger_private.has_payment_date('{"start":"2024-01-31","interval":1,"frequency":"MONTHLY"}','2024-03-31') then
    raise exception 'Month-end recurrence drifted';
  end if;
  if ledger_private.planning_occurrence_id('00000000-0000-0000-0000-000000000000','2026-11-30') <>
    'a0a76060-a0eb-3864-8241-2697f40b64f9' then raise exception 'SQL and Android occurrence IDs disagree'; end if;

  perform set_config('request.jwt.claim.sub',viewer::text,true);
  execute 'set local role authenticated';
  if (select count(*) from public.planning_records where id in (template, limit_id))<>1
    or exists(select from jsonb_array_elements(public.ledger_snapshot(b)->'planning') r where r->'body'->>'id'=template::text) then
    raise exception 'Private template leaked to a Viewer';
  end if;
  if jsonb_typeof(public.ledger_snapshot(b)->'records')<>'array' then raise exception 'Legacy snapshot lost'; end if;
  begin
    perform public.ledger_apply('planning',b,schedule,1,gen_random_uuid(),
      jsonb_build_object('kind','payment','shared',true,'payload',payment_payload::text));
    raise exception 'Viewer edited a payment';
  exception when insufficient_privilege then null;
  end;
  execute 'reset role';

  perform set_config('request.jwt.claim.sub',editor::text,true);
  if public.ledger_planning_push_settings(b) then raise exception 'Planning alerts were enabled by default'; end if;
  perform public.ledger_planning_push_settings(b,true);
  perform public.ledger_payment_push_settings(b,true);
  perform public.ledger_push_settings(b,'expense',false);
  perform public.ledger_planning_push_bind(editor_device,repeat('planningeditor',4));
  perform public.ledger_push_bind(legacy_device,repeat('planninglegacy',4));
  perform public.ledger_apply('planning',b,gen_random_uuid(),0,gen_random_uuid(),jsonb_build_object('kind','contribution','shared',true,
    'payload',jsonb_build_object('goalId',goal_id,'currency','RSD','amount','9000','goalAmount','76.92',
      'date',current_date,'rate','0.008547')::text));

  entry_payload := jsonb_build_object('type','EXPENSE','accountId',account,'categoryId',category,'amount','1100',
    'currency','RSD','accountCurrency','RSD','budgetCurrency','RSD','date',current_date,'note','',
    'budgetAmount','1100','budgetRate','1','budgetRateDate',current_date,'budgetRateSource','Same currency');
  perform public.ledger_apply('entry',b,existing_entry,0,gen_random_uuid(),entry_payload);
  update public.planning_records set reminder_ready_at='2000-01-01'::timestamptz where id=schedule;
  perform ledger_private.scan_payment_reminders((current_date+time '09:00') at time zone 'UTC');
  perform public.ledger_push_claim();
  if (select count(*) from ledger_private.push_events where plan_id=limit_id and kind='limit_threshold')<>1
    or (select count(*) from ledger_private.planning_notice_keys where plan_id=limit_id)<>3 then
    raise exception 'Highest limit threshold did not subsume lower thresholds';
  end if;
  if exists (select from ledger_private.push_deliveries d join ledger_private.push_events e on e.id=d.event_id
    where e.plan_id=goal_id and e.kind='goal_contribution' and d.user_id=editor) then
    raise exception 'Contributor received their own contribution alert';
  end if;
  select e.id into selected from ledger_private.push_events e where e.plan_id=schedule and e.kind='payment_reminder';
  select to_jsonb(d) into lease from ledger_private.push_deliveries d where d.event_id=selected and d.device_id=editor_device;
  if lease is null or public.ledger_push_target(selected,editor_device,(lease->>'lease')::uuid) is null
    or public.ledger_push_details(selected,editor_device)->>'kind' is distinct from 'payment_reminder' then
    raise exception 'Assigned reminder did not reach its intended device';
  end if;
  select to_jsonb(d) into lease from ledger_private.push_deliveries d where d.event_id=selected and d.device_id=legacy_device;
  if public.ledger_push_target(selected,legacy_device,(lease->>'lease')::uuid) is not null then
    raise exception 'Old client was sent an unknown planning event';
  end if;

  occurrence := ledger_private.planning_occurrence_id(schedule,current_date);
  entry_id := ledger_private.planning_occurrence_id(occurrence,current_date);
  completion := jsonb_build_object('paymentId',schedule,'date',current_date,'status','COMPLETED','entryId',existing_entry);
  perform public.ledger_apply('planning',b,occurrence,0,gen_random_uuid(),
    jsonb_build_object('kind','occurrence','shared',true,'payload',completion::text));
  begin
    perform public.ledger_apply('entry',b,entry_id,0,gen_random_uuid(),
      entry_payload||jsonb_build_object('paymentOccurrence',completion||jsonb_build_object('entryId',entry_id)));
    raise exception 'A linked occurrence produced a second entry';
  exception when unique_violation then null;
  end;
  if exists (select from public.transactions t where t.id=entry_id) then raise exception 'Duplicate survived'; end if;
  if public.ledger_push_details(selected,editor_device) is not null then raise exception 'Closed payment still returned details'; end if;

  occurrence := ledger_private.planning_occurrence_id(recurring,'2024-02-29');
  entry_id := ledger_private.planning_occurrence_id(occurrence,'2024-02-29');
  completion := jsonb_build_object('paymentId',recurring,'date','2024-02-29','status','COMPLETED','entryId',entry_id);
  entry_payload := entry_payload||jsonb_build_object('paymentOccurrence',completion);
  result := public.ledger_apply('entry',b,entry_id,0,op,entry_payload);
  if result->>'status' is distinct from 'ok' then raise exception 'Atomic payment did not create transaction'; end if;
  result := public.ledger_apply('entry',b,entry_id,0,op,entry_payload);
  if result->>'version' is distinct from '1' then raise exception 'Payment retry was not idempotent'; end if;
  result := public.ledger_apply('planning',b,occurrence,0,gen_random_uuid(),
    jsonb_build_object('kind','occurrence','shared',true,'payload',completion::text));
  if result->>'status' is distinct from 'ok' then raise exception 'Occurrence acknowledgment conflicted'; end if;

  perform public.ledger_apply('planning',b,recurring,1,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',
      ((select payload from public.planning_records where id=recurring)||'{"retired":true}')::text));
  result := public.ledger_apply('entry',b,entry_id,0,op,entry_payload);
  if result->>'version' is distinct from '1' or result->>'status' is distinct from 'ok'
    then raise exception 'Retiring a series lost a committed completion retry'; end if;

  perform public.ledger_push_claim();
  if (select count(*) from ledger_private.push_events where plan_id=limit_id and kind='limit_threshold')<>1 then
    raise exception 'Repeated dispatcher claim created duplicate alert';
  end if;
  update public.budget_memberships set active=false where budget_id=b and user_id=editor;
  if public.ledger_snapshot(b) is not null then raise exception 'Revoked editor could still pull planning'; end if;
end $$;
rollback;
