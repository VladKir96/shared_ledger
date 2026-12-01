-- Keep the planning records, push event queue, per-device leases and existing FCM worker.
alter table public.planning_records add column reminder_ready_at timestamptz not null default now();
alter table ledger_private.push_events add column reminder_offset integer check (reminder_offset between 0 and 365);
alter table ledger_private.push_events add column reminder_at timestamptz;
create unique index payment_reminder_schedule on ledger_private.push_events(plan_id,plan_day,reminder_offset,reminder_at)
  where kind='payment_reminder' and reminder_at is not null;
create index payment_reminder_plan_index on ledger_private.push_events(plan_id,plan_day) where kind='payment_reminder';
create index payment_reminder_scan_index on public.planning_records(id) where kind='payment' and deleted_at is null;

create table ledger_private.payment_push_preferences (
  budget_id uuid references public.budgets(id) on delete cascade,
  user_id uuid references public.profiles(id) on delete cascade,
  enabled boolean not null,
  primary key (budget_id,user_id)
);
insert into ledger_private.payment_push_preferences(budget_id,user_id,enabled)
  select budget_id,user_id,enabled from ledger_private.planning_push_preferences;
alter table ledger_private.payment_push_preferences enable row level security;
revoke all on ledger_private.payment_push_preferences from public,anon,authenticated;

create function public.ledger_payment_push_settings(p_budget uuid,p_enabled boolean default null) returns boolean
language plpgsql security definer set search_path='' as $$
begin
  if auth.uid() is null or ledger_private.role_for(p_budget) is null then
    raise exception 'Budget access denied' using errcode='42501';
  end if;
  if p_enabled is not null then
    insert into ledger_private.payment_push_preferences(budget_id,user_id,enabled) values(p_budget,auth.uid(),p_enabled)
      on conflict(budget_id,user_id) do update set enabled=excluded.enabled;
  end if;
  return coalesce((select enabled from ledger_private.payment_push_preferences where budget_id=p_budget and user_id=auth.uid()),false);
end $$;

create function ledger_private.payment_reminder(p jsonb) returns jsonb
language sql immutable set search_path='' as $$
  select case when jsonb_typeof(p->'reminder')='object' then p->'reminder'
    when coalesce(p->>'reminderDays','') ~ '^[0-9]{1,3}$' then
      case when (p->>'reminderDays')::int between 0 and 365 then
        jsonb_build_object('enabled',true,'offsets',jsonb_build_array((p->>'reminderDays')::int),
          'localTime','09:00','zone','UTC','mode','ASSIGNED','members','[]'::jsonb)
      else '{}'::jsonb end
    else '{}'::jsonb end
$$;

alter function ledger_private.has_payment_date(jsonb,date) rename to payment_recurrence_matches;
create function ledger_private.has_payment_date(p jsonb,d date) returns boolean
language sql stable set search_path='' as $$
  select d is not null and not coalesce((p->>'retired')::boolean,false)
    and (p->>'deletedFrom' is null or d<(p->>'deletedFrom')::date)
    and ledger_private.payment_recurrence_matches(p,d)
$$;

create function ledger_private.payment_schedule_time(c jsonb,d date,days_before int) returns timestamptz
language sql stable set search_path='' as $$
  select ((d-days_before)+(c->>'localTime')::time) at time zone (c->>'zone')
$$;

create function ledger_private.payment_schedule_key(p jsonb) returns jsonb
language sql immutable set search_path='' as $$
  select jsonb_build_array(p->'start',p->'end',p->'frequency',p->'interval',p->'retired',p->'deletedFrom',
    case when (ledger_private.payment_reminder(p)->>'mode')='ASSIGNED' then p->'assignee' end,
    ledger_private.payment_reminder(p))
$$;

create function ledger_private.validate_payment_reminder() returns trigger
language plpgsql security definer set search_path='' as $$
declare
  c jsonb;
  n jsonb;
  member_id uuid;
  prior jsonb := '{}'::jsonb;
  recipient_mode text;
  id_pattern constant text := '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$';
begin
  if tg_op='UPDATE' and old.kind='occurrence' and old.payload->>'status'='COMPLETED'
    and new.deleted_at is distinct from old.deleted_at then
    raise exception 'Completed occurrences retain their history' using errcode='22023';
  end if;
  if tg_op='UPDATE' and old.kind='occurrence' and coalesce((old.payload->>'hidden')::boolean,false)
    and (new.deleted_at is distinct from old.deleted_at or new.payload is distinct from old.payload) then
    raise exception 'Deleted payment occurrences cannot be restored' using errcode='22023';
  end if;
  if new.kind<>'payment' or new.deleted_at is not null then return new; end if;
  if tg_op='INSERT' then
    -- INSERT ... ON CONFLICT first executes the insert trigger for the proposed row.
    select ledger_private.payment_reminder(r.payload) into prior from public.planning_records r
      where r.id=new.id and r.budget_id=new.budget_id;
  else
    prior:=ledger_private.payment_reminder(old.payload);
    -- An older editor can update ordinary fields without discarding an upgraded schedule.
    if jsonb_typeof(old.payload->'reminder')='object'
      and jsonb_typeof(new.payload->'reminder') is distinct from 'object' then
      new.payload:=jsonb_set(new.payload,'{reminder}',old.payload->'reminder');
    end if;
    if coalesce((old.payload->>'retired')::boolean,false) and not coalesce((new.payload->>'retired')::boolean,false)
      or old.payload->>'deletedFrom' is not null
        and coalesce((new.payload->>'deletedFrom')::date,'infinity'::date)>(old.payload->>'deletedFrom')::date then
      raise exception 'Deleted payment occurrences cannot be restored' using errcode='22023';
    end if;
  end if;
  if new.payload->>'deletedFrom' is not null then perform (new.payload->>'deletedFrom')::date; end if;
  if jsonb_typeof(new.payload->'reminder')='object' then
    c:=new.payload->'reminder';
    recipient_mode:=c->>'mode';
    if jsonb_typeof(c->'enabled') is distinct from 'boolean' or
      jsonb_typeof(c->'offsets') is distinct from 'array' or jsonb_typeof(c->'members') is distinct from 'array'
      or coalesce(c->>'localTime','') !~ '^([01][0-9]|2[0-3]):[0-5][0-9]$'
      or not exists (select from pg_catalog.pg_timezone_names z where z.name=c->>'zone')
      or length(c->>'zone')>100 or coalesce(recipient_mode,'') not in ('ASSIGNED','CREATOR','SELECTED','ALL') then
      raise exception 'Invalid reminder configuration' using errcode='22023';
    end if;
    if jsonb_array_length(c->'offsets')>16 or jsonb_array_length(c->'members')>100
      or (c->>'enabled')::boolean and (jsonb_array_length(c->'offsets')=0 or coalesce((c->>'reviewRequired')::boolean,false))
      or (c->>'enabled')::boolean and recipient_mode='SELECTED' and jsonb_array_length(c->'members')=0
      or exists (select from jsonb_array_elements(c->'offsets') d(value) where jsonb_typeof(d.value)<>'number'
        or d.value::text !~ '^(0|[1-9][0-9]{0,2})$' or (d.value #>> '{}')::numeric>365)
      or (select count(distinct d.value) from jsonb_array_elements(c->'offsets') d(value))<>jsonb_array_length(c->'offsets') then
      raise exception 'Invalid reminder offsets or recipients' using errcode='22023';
    end if;
    if recipient_mode='SELECTED' then
      for n in select value from jsonb_array_elements(c->'members') loop
        if jsonb_typeof(n)<>'string' or (n #>> '{}') !~ id_pattern then
          raise exception 'Invalid reminder recipient' using errcode='22023';
        end if;
        member_id:=(n #>> '{}')::uuid;
        if not coalesce((prior->'members') ? member_id::text,false) and not exists (
          select from public.budget_memberships m where m.budget_id=new.budget_id and m.user_id=member_id and m.active) then
          raise exception 'Reminder recipient is not an active budget member' using errcode='42501';
        end if;
      end loop;
    end if;
    if recipient_mode='CREATOR' then
      if c->>'onlyUser' is not null and c->>'onlyUser' is distinct from auth.uid()::text
        and c->>'onlyUser' is distinct from prior->>'onlyUser' then
        raise exception 'Only me must target the authenticated member' using errcode='42501';
      end if;
    end if;
  end if;
  if tg_op='INSERT' or ledger_private.payment_schedule_key(new.payload) is distinct from ledger_private.payment_schedule_key(old.payload)
    or new.shared is distinct from old.shared then
    new.reminder_ready_at:=clock_timestamp();
  end if;
  return new;
end $$;
create trigger validate_payment_reminder before insert or update on public.planning_records
  for each row execute function ledger_private.validate_payment_reminder();

-- Disable the previous date-only enqueue path while preserving all other planning notices.
create or replace function ledger_private.queue_planning_notice(p_plan uuid,p_budget uuid,p_key text,p_kind text,
  p_day date default null,p_actor uuid default null) returns void
language plpgsql set search_path='' as $$
begin
  if p_kind='payment_reminder' then return; end if;
  insert into ledger_private.planning_notice_keys(plan_id,notice_key) values(p_plan,p_key) on conflict do nothing;
  if found then
    insert into ledger_private.push_events(budget_id,plan_id,plan_day,actor,kind,operation,transaction_version)
    values(p_budget,p_plan,p_day,p_actor,p_kind,gen_random_uuid(),0);
  end if;
end $$;

create function ledger_private.payment_reminder_current(e ledger_private.push_events) returns boolean
language sql stable set search_path='' as $$
  select exists (
    select from public.planning_records r
    cross join lateral (select ledger_private.payment_reminder(r.payload) as config) c
    where r.id=e.plan_id and r.kind='payment' and r.deleted_at is null
      and (c.config->>'enabled')::boolean and e.reminder_at>=r.reminder_ready_at
      and (c.config->'offsets') @> jsonb_build_array(e.reminder_offset)
      and ledger_private.payment_schedule_time(c.config,e.plan_day,e.reminder_offset)=e.reminder_at
      and ledger_private.has_payment_date(r.payload,e.plan_day)
      and not exists (select from public.planning_records o
        where o.id=ledger_private.planning_occurrence_id(r.id,e.plan_day) and o.deleted_at is null)
  )
$$;

alter function ledger_private.push_allowed(ledger_private.push_events,uuid) rename to prior_planning_push_allowed;
create function ledger_private.push_allowed(e ledger_private.push_events,recipient uuid) returns boolean
language sql stable set search_path='' as $$
  select case when e.kind<>'payment_reminder' then ledger_private.prior_planning_push_allowed(e,recipient)
  else ledger_private.payment_reminder_current(e) and exists (
    select from public.planning_records r
    join public.budgets b on b.id=r.budget_id and b.deleted_at is null
    join public.budget_memberships m on m.budget_id=b.id and m.user_id=recipient and m.active
    left join public.push_preferences g on g.user_id=recipient
    left join ledger_private.payment_push_preferences p on p.budget_id=b.id and p.user_id=recipient
    cross join lateral (select ledger_private.payment_reminder(r.payload) config) c
    where r.id=e.plan_id and (r.shared or r.creator=recipient)
      and m.joined_at<=e.happened_at and coalesce(g.enabled,true) and coalesce(p.enabled,false)
      and case when b.type='PERSONAL' then b.owner=recipient
        when not r.shared then r.creator=recipient
        when c.config->>'mode'='CREATOR' then recipient=coalesce((c.config->>'onlyUser')::uuid,r.creator)
        when c.config->>'mode'='SELECTED' then (c.config->'members') ? recipient::text
        when c.config->>'mode'='ALL' then true
        else r.payload->>'assignee' is null or (r.payload->>'assignee')::uuid=recipient
      end
  ) end
$$;

create function ledger_private.scan_payment_reminders(as_of timestamptz) returns void
language sql set search_path='' as $$
  insert into ledger_private.push_events(budget_id,plan_id,plan_day,kind,operation,transaction_version,reminder_offset,reminder_at)
  select r.budget_id,r.id,day.due,'payment_reminder',gen_random_uuid(),0,o.offset_days,t.scheduled
  from public.planning_records r
  join public.budgets b on b.id=r.budget_id and b.deleted_at is null
  cross join lateral (select ledger_private.payment_reminder(r.payload) config) c
  cross join lateral jsonb_array_elements_text(coalesce(c.config->'offsets','[]'::jsonb)) as v(value)
  cross join lateral (select v.value::int as offset_days,(as_of at time zone (c.config->>'zone'))::date as local_day) o
  cross join lateral (values (o.local_day+o.offset_days),(o.local_day-1+o.offset_days)) day(due)
  cross join lateral (select ledger_private.payment_schedule_time(c.config,day.due,o.offset_days) as scheduled) t
  where r.kind='payment' and r.deleted_at is null and (c.config->>'enabled')::boolean
    and t.scheduled between greatest(as_of-interval '2 hours',r.reminder_ready_at) and as_of
    and ledger_private.has_payment_date(r.payload,day.due)
    and not exists (select from public.planning_records closed
      where closed.id=ledger_private.planning_occurrence_id(r.id,day.due) and closed.deleted_at is null)
    and not exists (select from ledger_private.planning_notice_keys old
      where old.plan_id=r.id and old.notice_key='reminder:'||day.due and c.config->>'mode'='ASSIGNED'
        and jsonb_typeof(r.payload->'reminder') is distinct from 'object')
  on conflict do nothing
$$;

create function ledger_private.cancel_obsolete_payment_push() returns trigger
language plpgsql security definer set search_path='' as $$
declare
  payment uuid;
  day date;
begin
  if new.kind='occurrence' then
    payment:=(new.payload->>'paymentId')::uuid;
    day:=(new.payload->>'date')::date;
  elsif new.kind='payment' then
    payment:=new.id;
  else return new;
  end if;
  update ledger_private.push_events e set expanded=true
    where e.plan_id=payment and e.kind='payment_reminder' and not e.expanded and (day is null or e.plan_day=day)
      and not ledger_private.payment_reminder_current(e);
  update ledger_private.push_deliveries q set state='skipped',lease=null
    from ledger_private.push_events e where e.id=q.event_id and q.state='pending'
      and e.plan_id=payment and e.kind='payment_reminder' and (day is null or e.plan_day=day)
      and not ledger_private.payment_reminder_current(e);
  return new;
end $$;
create trigger cancel_obsolete_payment_push after insert or update on public.planning_records
  for each row execute function ledger_private.cancel_obsolete_payment_push();

create or replace function public.ledger_push_claim() returns jsonb
language plpgsql security definer set search_path='' as $$
begin
  perform ledger_private.scan_planning_notices(current_date);
  if pg_try_advisory_xact_lock(hashtextextended('payment_reminders',52)) then
    perform ledger_private.scan_payment_reminders(now());
  end if;
  return ledger_private.claim_push_queue();
end $$;

create or replace function public.ledger_push_target(p_event uuid,p_device uuid,p_lease uuid) returns text
language sql stable security definer set search_path='' as $$
  select d.registration_id from ledger_private.push_deliveries q
  join ledger_private.push_devices d on d.id=q.device_id and d.user_id=q.user_id
  join ledger_private.push_events e on e.id=q.event_id
  where q.event_id=p_event and q.device_id=p_device and q.lease=p_lease and q.state='pending'
    and d.active and (e.plan_id is null or d.planning_capable) and e.happened_at>=now()-interval '1 day'
    and ledger_private.push_allowed(e,q.user_id)
    and (e.kind<>'payment_reminder' or not exists (
      select from ledger_private.push_events sent
      join ledger_private.push_deliveries delivery on delivery.event_id=sent.id
      where sent.kind=e.kind and sent.plan_id=e.plan_id and sent.plan_day=e.plan_day and sent.reminder_offset=e.reminder_offset
        and delivery.device_id=q.device_id and delivery.user_id=q.user_id and delivery.state='sent'
    ))
$$;

alter function public.ledger_push_details(uuid,uuid) set schema ledger_private;
alter function ledger_private.ledger_push_details(uuid,uuid) rename to prior_planning_push_details;
revoke all on function ledger_private.prior_planning_push_details(uuid,uuid) from public,anon,authenticated;
create function public.ledger_push_details(p_event uuid,p_device uuid) returns jsonb
language sql stable security definer set search_path='' as $$
  select case when exists (select from ledger_private.push_events e where e.id=p_event and e.kind='payment_reminder') then (
    select jsonb_build_object('event_id',e.id,'budget_id',b.id,'transaction_id',r.id,'kind',e.kind,
      'budget',b.name,'category',null,'amount',case when coalesce(g.show_amounts,true) then r.payload->>'amount' end,
      'currency',r.payload->>'currency','entry_exists',false,'pending_conversion',false,
      'lock_screen_details',coalesce(g.lock_screen_details,false),
      'payment_name',r.payload->>'name','payment_type',r.payload->>'type','payment_day',e.plan_day,
      'payment_offset',e.reminder_offset,'payment_zone',ledger_private.payment_reminder(r.payload)->>'zone',
      'payment_at',floor(extract(epoch from e.reminder_at)*1000)::bigint,
      'can_complete',m.role in ('OWNER','EDITOR'))
    from ledger_private.push_deliveries q
    join ledger_private.push_devices d on d.id=q.device_id and d.user_id=q.user_id and d.active and d.planning_capable
    join ledger_private.push_events e on e.id=q.event_id
    join public.planning_records r on r.id=e.plan_id
    join public.budgets b on b.id=e.budget_id
    join public.budget_memberships m on m.budget_id=b.id and m.user_id=q.user_id and m.active
    left join public.push_preferences g on g.user_id=q.user_id
    where e.id=p_event and q.device_id=p_device and q.user_id=auth.uid() and q.state in ('pending','sent')
      and q.attempts>0 and ledger_private.push_allowed(e,q.user_id)
  ) else ledger_private.prior_planning_push_details(p_event,p_device) end
$$;

revoke all on function ledger_private.has_payment_date(jsonb,date),ledger_private.payment_reminder(jsonb),
  ledger_private.payment_schedule_time(jsonb,date,int),ledger_private.payment_schedule_key(jsonb),
  ledger_private.validate_payment_reminder(),ledger_private.payment_reminder_current(ledger_private.push_events),
  ledger_private.push_allowed(ledger_private.push_events,uuid),ledger_private.scan_payment_reminders(timestamptz),
  ledger_private.cancel_obsolete_payment_push() from public,anon,authenticated;
revoke all on function public.ledger_push_details(uuid,uuid),public.ledger_payment_push_settings(uuid,boolean)
  from public,anon,authenticated;
grant execute on function public.ledger_push_details(uuid,uuid),public.ledger_payment_push_settings(uuid,boolean) to authenticated;

-- Retry an already-committed financial transaction even if the schedule was deleted
-- after the successful commit. Any other stale completion remains ineligible.
alter function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) set schema ledger_private;
alter function ledger_private.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) rename to apply_planning_existing;
revoke all on function ledger_private.apply_planning_existing(text,uuid,uuid,bigint,uuid,jsonb)
  from public,anon,authenticated;
create function public.ledger_apply(p_kind text,p_budget uuid,p_id uuid,p_base bigint,p_operation uuid,p_body jsonb)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  completion jsonb := p_body->'paymentOccurrence';
  schedule public.planning_records;
  due date;
begin
  if p_kind='entry' and completion is not null then
    perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
    if auth.uid() is not null and coalesce(ledger_private.role_for(p_budget),'VIEWER')<>'VIEWER' then
      due:=(completion->>'date')::date;
      select * into schedule from public.planning_records r where r.id=(completion->>'paymentId')::uuid
        and r.budget_id=p_budget and r.kind='payment' and (r.shared or r.creator=auth.uid());
      if found and (schedule.deleted_at is not null or not ledger_private.has_payment_date(schedule.payload,due)) then
        if p_id=ledger_private.planning_occurrence_id(ledger_private.planning_occurrence_id(schedule.id,due),due)
          and exists (select from public.planning_records o
            where o.id=ledger_private.planning_occurrence_id(schedule.id,due) and o.deleted_at is null
              and o.payload->>'status'='COMPLETED' and o.payload->>'entryId'=p_id::text)
          and exists (select from public.transactions t where t.id=p_id and t.budget_id=p_budget) then
          return ledger_private.apply_ledger_existing(p_kind,p_budget,p_id,p_base,p_operation,p_body-'paymentOccurrence');
        end if;
        raise exception 'duplicate key value violates unique constraint "planning_occurrence_closed"'
          using errcode='23505',constraint='planning_occurrence_closed';
      end if;
    end if;
  end if;
  return ledger_private.apply_planning_existing(p_kind,p_budget,p_id,p_base,p_operation,p_body);
end $$;
revoke all on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) from public,anon,authenticated;
grant execute on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) to authenticated;
