-- All preferences, registration IDs and financial fixtures are synthetic.
begin;
insert into auth.users(id,email,email_confirmed_at,raw_user_meta_data) values
 ('18000000-0000-0000-0000-000000000001','payment-owner@example.test',now(),'{}'),
 ('18000000-0000-0000-0000-000000000002','payment-editor@example.test',now(),'{}'),
 ('18000000-0000-0000-0000-000000000003','payment-viewer@example.test',now(),'{}'),
 ('18000000-0000-0000-0000-000000000004','payment-outsider@example.test',now(),'{}');

do $$
declare
  owner_id uuid := '18000000-0000-0000-0000-000000000001';
  editor_id uuid := '18000000-0000-0000-0000-000000000002';
  viewer_id uuid := '18000000-0000-0000-0000-000000000003';
  outsider_id uuid := '18000000-0000-0000-0000-000000000004';
  b uuid := gen_random_uuid();
  cat uuid := gen_random_uuid();
  acct uuid := gen_random_uuid();
  plan uuid := gen_random_uuid();
  tx uuid := gen_random_uuid();
  dev_owner uuid := gen_random_uuid();
  dev_owner2 uuid := gen_random_uuid();
  dev_editor uuid := gen_random_uuid();
  dev_viewer uuid := gen_random_uuid();
  due date := current_date+10;
  occurrence uuid;
  setup jsonb;
  body jsonb;
  event uuid;
  delivery uuid;
  details jsonb;
  scheduled timestamptz;
  old_stamp timestamptz;
begin
  if has_function_privilege('authenticated','ledger_private.scan_payment_reminders(timestamptz)','execute')
    or has_function_privilege('authenticated','public.ledger_push_claim()','execute')
    or has_table_privilege('authenticated','ledger_private.payment_push_preferences','select') then
    raise exception 'Private reminder scheduler was exposed';
  end if;
  if ledger_private.payment_schedule_time('{"zone":"Europe/Belgrade","localTime":"02:30"}','2026-03-29',0)
      <> timestamptz '2026-03-29 01:30:00+00'
    or ledger_private.payment_schedule_time('{"zone":"Europe/Belgrade","localTime":"02:30"}','2026-10-25',0)
      <> timestamptz '2026-10-25 01:30:00+00'
    or ledger_private.payment_schedule_time('{"zone":"Europe/Belgrade","localTime":"09:00"}','2026-03-30',1)
      <> timestamptz '2026-03-29 07:00:00+00' then raise exception 'Local time conversion failed'; end if;
  if ledger_private.payment_reminder('{"reminderDays":"2 days"}')->>'enabled' is not null
    or ledger_private.payment_reminder('{"reminderDays":7}')->'offsets' is distinct from '[7]'::jsonb then
    raise exception 'Legacy settings were misinterpreted';
  end if;
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_apply('budget',b,b,0,gen_random_uuid(),
    '{"name":"Reminder fixtures","type":"SHARED","currency":"RSD","icon":"wallet","color":1}');
  perform public.ledger_apply('account',b,acct,0,gen_random_uuid(),
    '{"name":"Card","type":"CASH","opening":"0","icon":"wallet","color":1,"order":0,"archived":false,"currency":"RSD"}');
  perform public.ledger_apply('category',b,cat,0,gen_random_uuid(),
    '{"name":"Bills","type":"EXPENSE","icon":"basket","color":1,"order":0,"archived":false}');
  insert into public.budget_memberships(budget_id,user_id,role) values (b,editor_id,'EDITOR'),(b,viewer_id,'VIEWER');
  perform public.ledger_payment_push_settings(b,true);
  perform public.ledger_planning_push_bind(dev_owner,repeat('owner-reminder',4));
  perform public.ledger_planning_push_bind(dev_owner2,repeat('owner-second-reminder',4));
  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  perform public.ledger_payment_push_settings(b,true);
  perform public.ledger_planning_push_bind(dev_editor,repeat('editor-reminder',4));
  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  perform public.ledger_payment_push_settings(b,true);
  perform public.ledger_planning_push_bind(dev_viewer,repeat('viewer-reminder',4));
  perform set_config('request.jwt.claim.sub',owner_id::text,true);

  setup:=jsonb_build_object('enabled',true,'offsets',jsonb_build_array(0,1,3),
    'zone','Europe/Belgrade','localTime','09:00','mode','SELECTED','members',jsonb_build_array(owner_id,viewer_id));
  body:=jsonb_build_object('name','Rent','type','EXPENSE','categoryId',cat,'currency','RSD','amount','900',
    'start',due,'frequency','MONTHLY','interval',1,'assignee',editor_id,'reminder',setup);
  begin
    perform public.ledger_apply('planning',b,plan,0,gen_random_uuid(),
      jsonb_build_object('kind','payment','shared',true,'payload',
        jsonb_set(body,'{reminder,members}',jsonb_build_array(outsider_id))::text));
    raise exception 'Outsider was accepted as a reminder recipient';
  exception when insufficient_privilege then null;
  end;
  begin
    perform public.ledger_apply('planning',b,plan,0,gen_random_uuid(),
      jsonb_build_object('kind','payment','shared',true,'payload',
        jsonb_set(body,'{reminder,offsets}','[3,3]')::text));
    raise exception 'Duplicate offsets were accepted';
  exception when invalid_parameter_value then null;
  end;
  perform public.ledger_apply('planning',b,plan,0,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',body::text));
  scheduled:=ledger_private.payment_schedule_time(setup,due,3);
  perform ledger_private.scan_payment_reminders(scheduled-interval '1 minute');
  if exists(select from ledger_private.push_events where plan_id=plan) then raise exception 'Early enqueue'; end if;
  perform ledger_private.scan_payment_reminders(scheduled+interval '1 minute');
  perform ledger_private.scan_payment_reminders(scheduled+interval '2 minutes');
  if (select count(*) from ledger_private.push_events where plan_id=plan)<>1 then raise exception 'Schedule was not idempotent'; end if;

  perform public.ledger_push_claim();
  select id into strict event from ledger_private.push_events where plan_id=plan and reminder_offset=3;
  if (select count(*) from ledger_private.push_deliveries where event_id=event)<>3 then
    raise exception 'Selected creator and viewer should get three device deliveries';
  end if;
  if exists (select from ledger_private.push_deliveries where event_id=event and user_id=editor_id) then
    raise exception 'Assignment incorrectly added a recipient';
  end if;
  select lease into delivery from ledger_private.push_deliveries where event_id=event and device_id=dev_owner;
  if public.ledger_push_target(event,dev_owner,delivery) is null then raise exception 'Creator could not receive push'; end if;
  details:=public.ledger_push_details(event,dev_owner);
  if details->>'payment_name' is distinct from 'Rent' or details->>'can_complete' is distinct from 'true'
    or details->>'payment_day' is distinct from due::text then raise exception 'Invalid owner action details'; end if;
  perform set_config('request.jwt.claim.sub',viewer_id::text,true);
  details:=public.ledger_push_details(event,dev_viewer);
  if details->>'can_complete' is distinct from 'false' then raise exception 'Viewer can complete a payment'; end if;
  if public.ledger_push_details(event,dev_owner) is not null then raise exception 'Another device leaked details'; end if;
  perform public.ledger_payment_push_settings(b,false);
  select lease into delivery from ledger_private.push_deliveries where event_id=event and device_id=dev_viewer;
  if public.ledger_push_target(event,dev_viewer,delivery) is not null then raise exception 'Payment mute ignored'; end if;
  perform set_config('request.jwt.claim.sub',owner_id::text,true);
  perform public.ledger_push_settings(null,'enabled',false);
  select lease into delivery from ledger_private.push_deliveries where event_id=event and device_id=dev_owner;
  if public.ledger_push_target(event,dev_owner,delivery) is not null then raise exception 'Global mute ignored'; end if;
  perform public.ledger_push_settings(null,'enabled',true);
  perform public.ledger_push_finish(event,dev_owner,delivery,'sent');

  select reminder_ready_at into old_stamp from public.planning_records where id=plan;
  body:=jsonb_set(body,'{name}','"Monthly rent"');
  perform public.ledger_apply('planning',b,plan,1,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',body::text));
  if (select reminder_ready_at from public.planning_records where id=plan)<>old_stamp then raise exception 'Name edit rescheduled'; end if;
  body:=jsonb_set(body,'{reminder,offsets}','[0,1]');
  perform public.ledger_apply('planning',b,plan,2,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',body::text));
  if exists (select from ledger_private.push_deliveries where event_id=event and state='pending')
    or not exists (select from ledger_private.push_deliveries where event_id=event and device_id=dev_owner and state='sent') then
    raise exception 'Offset deletion must cancel pending deliveries and retain sent history';
  end if;
  scheduled:=ledger_private.payment_schedule_time(setup,due,1);
  perform ledger_private.scan_payment_reminders(scheduled);
  perform public.ledger_push_claim();
  if not exists (select from ledger_private.push_events where plan_id=plan and reminder_offset=1)
    then raise exception 'Later offset missing'; end if;

  -- Complete by linking a real transaction. All subsequent offsets are suppressed.
  perform public.ledger_apply('entry',b,tx,0,gen_random_uuid(),
    jsonb_build_object('type','EXPENSE','accountId',acct,'categoryId',cat,'amount','900','currency','RSD',
      'accountCurrency','RSD','budgetCurrency','RSD','date',current_date,'note',''));
  occurrence:=ledger_private.planning_occurrence_id(plan,due);
  perform public.ledger_apply('planning',b,occurrence,0,gen_random_uuid(),
    jsonb_build_object('kind','occurrence','shared',true,'payload',
      jsonb_build_object('paymentId',plan,'date',due,'status','COMPLETED','entryId',tx)::text));
  if exists (select from ledger_private.push_deliveries d join ledger_private.push_events e on e.id=d.event_id
    where e.plan_id=plan and d.state='pending') then raise exception 'Pending reminders were not canceled'; end if;
  perform ledger_private.scan_payment_reminders(ledger_private.payment_schedule_time(setup,due,0));
  if exists (select from ledger_private.push_events where plan_id=plan and reminder_offset=0)
    or public.ledger_push_details(event,dev_owner) is not null then raise exception 'Completed occurrence still sent or opened an action'; end if;
  perform ledger_private.scan_payment_reminders(ledger_private.payment_schedule_time(setup,(due+interval '1 month')::date,1));
  if not exists (select from ledger_private.push_events where plan_id=plan and plan_day>due)
    then raise exception 'Completing one occurrence canceled future reminders'; end if;

  -- Remove future occurrences while retaining linked history.
  perform set_config('request.jwt.claim.sub',editor_id::text,true);
  update public.budget_memberships set active=false where budget_id=b and user_id=viewer_id;
  perform public.ledger_apply('planning',b,plan,3,gen_random_uuid(),
    jsonb_build_object('kind','payment','shared',true,'payload',(body||jsonb_build_object('deletedFrom',(due+interval '1 month')::date))::text));
  if ledger_private.has_payment_date((select payload from public.planning_records where id=plan),(due+interval '1 month')::date)
    or not exists(select from public.transactions where id=tx and deleted_at is null)
    or (select payload->>'entryId' from public.planning_records where id=occurrence) is distinct from tx::text then
    raise exception 'Deletion resurrected future reminders or removed history';
  end if;
end $$;
rollback;
