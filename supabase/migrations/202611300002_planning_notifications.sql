-- Reuse the existing push event queue, dispatcher, and device authorization.
alter table ledger_private.push_devices add column planning_capable boolean not null default false;
alter table ledger_private.push_events alter column transaction_id drop not null;
alter table ledger_private.push_events add column plan_id uuid references public.planning_records(id) on delete cascade;
alter table ledger_private.push_events add column plan_day date;
alter table ledger_private.push_events drop constraint push_events_kind_check;
alter table ledger_private.push_events add constraint push_events_kind_check check (
  (transaction_id is not null and plan_id is null and kind in ('expense','income','edit','delete')) or
  (transaction_id is null and plan_id is not null and kind in
    ('limit_threshold','goal_contribution','goal_milestone','goal_due','payment_reminder'))
);

create table ledger_private.planning_push_preferences (
  budget_id uuid references public.budgets(id) on delete cascade,
  user_id uuid references public.profiles(id) on delete cascade,
  enabled boolean not null,
  primary key (budget_id,user_id)
);
create table ledger_private.planning_notice_keys (
  plan_id uuid references public.planning_records(id) on delete cascade,
  notice_key text,
  primary key(plan_id,notice_key)
);
alter table ledger_private.planning_push_preferences enable row level security;
alter table ledger_private.planning_notice_keys enable row level security;
revoke all on ledger_private.planning_push_preferences, ledger_private.planning_notice_keys from public, anon, authenticated;

create function public.ledger_planning_push_bind(p_device uuid,p_registration text) returns void
language plpgsql security definer set search_path='' as $$
begin
  perform public.ledger_push_bind(p_device,p_registration);
  update ledger_private.push_devices set planning_capable=true where id=p_device and user_id=auth.uid();
end $$;

create function public.ledger_planning_push_settings(p_budget uuid,p_enabled boolean default null) returns boolean
language plpgsql security definer set search_path='' as $$
begin
  if auth.uid() is null or ledger_private.role_for(p_budget) is null then
    raise exception 'Budget access denied' using errcode='42501';
  end if;
  if p_enabled is not null then
    insert into ledger_private.planning_push_preferences(budget_id,user_id,enabled) values(p_budget,auth.uid(),p_enabled)
    on conflict(budget_id,user_id) do update set enabled=excluded.enabled;
  end if;
  return coalesce((select p.enabled from ledger_private.planning_push_preferences p
    where p.budget_id=p_budget and p.user_id=auth.uid()),false);
end $$;

alter function ledger_private.push_allowed(ledger_private.push_events,uuid) rename to transaction_push_allowed;
create function ledger_private.push_allowed(e ledger_private.push_events, recipient uuid) returns boolean
language sql stable set search_path='' as $$
  select case when e.plan_id is null then ledger_private.transaction_push_allowed(e,recipient)
  else exists (
    select from public.planning_records r
    join public.budgets b on b.id=r.budget_id and b.deleted_at is null
    join public.budget_memberships m on m.budget_id=b.id and m.user_id=recipient and m.active
    join ledger_private.planning_push_preferences p on p.budget_id=b.id and p.user_id=recipient and p.enabled
    where r.id=e.plan_id and r.deleted_at is null and (r.shared or r.creator=recipient)
      and m.joined_at<=e.happened_at and recipient is distinct from e.actor
      and case e.kind
        when 'payment_reminder' then r.payload->>'reminderDays' is not null
          and (r.payload->>'assignee' is null or (r.payload->>'assignee')::uuid=recipient)
          and ledger_private.has_payment_date(r.payload,e.plan_day)
          and not exists (select from public.planning_records o
            where o.id=ledger_private.planning_occurrence_id(r.id,e.plan_day) and o.deleted_at is null)
        when 'limit_threshold' then not coalesce((r.payload->>'archived')::boolean,false)
        when 'goal_due' then r.payload->>'status'='ACTIVE' and (r.payload->>'targetDate')::date=e.plan_day
          and coalesce((r.payload->>'notify')::boolean,false)
        else r.payload->>'status'<>'ARCHIVED' and coalesce((r.payload->>'notify')::boolean,false)
      end
  ) end
$$;

create function ledger_private.queue_planning_notice(p_plan uuid,p_budget uuid,p_key text,p_kind text,
  p_day date default null,p_actor uuid default null) returns void
language plpgsql set search_path='' as $$
begin
  insert into ledger_private.planning_notice_keys(plan_id,notice_key) values(p_plan,p_key) on conflict do nothing;
  if found then
    insert into ledger_private.push_events(budget_id,plan_id,plan_day,actor,kind,operation,transaction_version)
    values(p_budget,p_plan,p_day,p_actor,p_kind,gen_random_uuid(),0);
  end if;
end $$;

create function ledger_private.queue_goal_contribution() returns trigger
language plpgsql security definer set search_path='' as $$
declare parent public.planning_records;
begin
  if new.kind<>'contribution' or not new.shared or new.deleted_at is not null then return new; end if;
  select * into parent from public.planning_records r where r.id=(new.payload->>'goalId')::uuid
    and r.budget_id=new.budget_id and r.kind='goal' and r.deleted_at is null;
  if found and coalesce((parent.payload->>'notify')::boolean,false) then
    perform ledger_private.queue_planning_notice(parent.id,new.budget_id,'contribution:'||new.id,'goal_contribution',null,new.creator);
  end if;
  return new;
end $$;
create trigger queue_goal_contribution after insert on public.planning_records
for each row execute function ledger_private.queue_goal_contribution();

create function ledger_private.scan_planning_notices(today date) returns void
language plpgsql set search_path='' as $$
declare
  r public.planning_records;
  p jsonb;
  first_day date;
  last_day date;
  target_day date;
  anchor date;
  period_start date;
  spent numeric;
  amount numeric;
  crossed int[];
  key_prefix text;
begin
  -- Only one dispatcher computes thresholds at a time. The persisted keys survive queue pruning.
  if not pg_try_advisory_xact_lock(hashtextextended('planning_notices',52)) then return; end if;
  for r in select records.* from public.planning_records records
    join public.budgets b on b.id=records.budget_id and b.deleted_at is null
    where records.deleted_at is null and records.kind in ('limit','goal','payment')
      and exists (select from ledger_private.planning_push_preferences pref
        join public.budget_memberships m on m.budget_id=pref.budget_id and m.user_id=pref.user_id and m.active
        join ledger_private.push_devices d on d.user_id=pref.user_id and d.active and d.planning_capable
        where pref.budget_id=b.id and pref.enabled and (records.shared or records.creator=pref.user_id)) loop
    p:=r.payload;
    if r.kind='payment' and p->>'reminderDays' is not null then
      target_day:=today+(p->>'reminderDays')::int;
      if ledger_private.has_payment_date(p,target_day) and not exists (
        select from public.planning_records o where o.id=ledger_private.planning_occurrence_id(r.id,target_day) and o.deleted_at is null) then
        perform ledger_private.queue_planning_notice(r.id,r.budget_id,'reminder:'||target_day,'payment_reminder',target_day);
      end if;
    elsif r.kind='goal' and p->>'status'<>'ARCHIVED' and coalesce((p->>'notify')::boolean,false) then
      amount:=(p->>'amount')::numeric;
      select coalesce(sum((c.payload->>'goalAmount')::numeric),0) into spent
      from public.planning_records c where c.budget_id=r.budget_id and c.kind='contribution'
        and c.deleted_at is null and c.payload->>'goalId'=r.id::text;
      select array_agg(n order by n desc) into crossed from unnest(array[50,75,100]) n
        where spent*100>=n*amount and not exists (select from ledger_private.planning_notice_keys k
          where k.plan_id=r.id and k.notice_key='milestone:'||n);
      if crossed is not null then
        perform ledger_private.queue_planning_notice(r.id,r.budget_id,'milestone:'||crossed[1],'goal_milestone');
        insert into ledger_private.planning_notice_keys select r.id,'milestone:'||n from unnest(crossed) n on conflict do nothing;
      end if;
      target_day:=(p->>'targetDate')::date;
      if p->>'status'='ACTIVE' and spent<amount and today between target_day-7 and target_day then
        perform ledger_private.queue_planning_notice(r.id,r.budget_id,'due:'||target_day,'goal_due',target_day);
      end if;
    elsif r.kind='limit' and not coalesce((p->>'archived')::boolean,false)
      and coalesce(jsonb_array_length(p->'thresholds'),0)>0 then
      first_day:=(p->>'start')::date;
      last_day:=ledger_private.planning_limit_end(p);
      if today<first_day or today>last_day then continue; end if;
      anchor:=case when coalesce((p->>'repeats')::boolean,false) then today else first_day end;
      period_start:=greatest(first_day,case p->>'period'
        when 'WEEKLY' then date_trunc('week',anchor)::date
        when 'MONTHLY' then date_trunc('month',anchor)::date
        when 'YEARLY' then date_trunc('year',anchor)::date else first_day end);
      amount:=(p->>'amount')::numeric;
      select coalesce(sum(t.budget_amount),0) into spent
      from public.transactions t where t.budget_id=r.budget_id and t.category_id=(p->>'categoryId')::uuid
        and t.type='EXPENSE' and t.deleted_at is null and t.budget_currency=p->>'currency' and t.date between period_start and today;
      key_prefix:='limit:'||period_start||':';
      select array_agg(n order by n desc) into crossed
        from (select distinct v::int n from jsonb_array_elements_text(p->'thresholds') v) nums
        where n in (80,90,100) and spent*100>=n*amount and not exists (
          select from ledger_private.planning_notice_keys k where k.plan_id=r.id and k.notice_key=key_prefix||n);
      if crossed is not null then
        perform ledger_private.queue_planning_notice(r.id,r.budget_id,key_prefix||crossed[1],'limit_threshold',period_start);
        insert into ledger_private.planning_notice_keys select r.id,key_prefix||n from unnest(crossed) n on conflict do nothing;
      end if;
    end if;
  end loop;
end $$;

alter function public.ledger_push_claim() set schema ledger_private;
alter function ledger_private.ledger_push_claim() rename to claim_push_queue;
revoke all on function ledger_private.claim_push_queue() from public, anon, authenticated, service_role;
create function public.ledger_push_claim() returns jsonb
language plpgsql security definer set search_path='' as $$
begin
  perform ledger_private.scan_planning_notices(current_date);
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
$$;

alter function public.ledger_push_details(uuid,uuid) set schema ledger_private;
alter function ledger_private.ledger_push_details(uuid,uuid) rename to transaction_push_details;
revoke all on function ledger_private.transaction_push_details(uuid,uuid) from public, anon, authenticated;
create function public.ledger_push_details(p_event uuid,p_device uuid) returns jsonb
language sql stable security definer set search_path='' as $$
  select coalesce(ledger_private.transaction_push_details(p_event,p_device), (
    select jsonb_build_object('event_id',e.id,'budget_id',b.id,'transaction_id',e.plan_id,
      'kind',e.kind,'budget',b.name,'category',null,'amount',null,'currency',b.currency,
      'entry_exists',false,'pending_conversion',false,'lock_screen_details',false)
    from ledger_private.push_deliveries q join ledger_private.push_events e on e.id=q.event_id
    join ledger_private.push_devices d on d.id=q.device_id and d.user_id=q.user_id
    join public.budgets b on b.id=e.budget_id
    where e.id=p_event and e.plan_id is not null and q.device_id=p_device and q.user_id=auth.uid()
      and d.active and d.planning_capable and q.state in ('pending','sent') and q.attempts>0
      and ledger_private.push_allowed(e,q.user_id)
  ))
$$;

revoke all on function ledger_private.push_allowed(ledger_private.push_events,uuid),
  ledger_private.scan_planning_notices(date), ledger_private.queue_goal_contribution(),
  ledger_private.queue_planning_notice(uuid,uuid,text,text,date,uuid) from public, anon, authenticated;
revoke all on function public.ledger_push_claim(),public.ledger_push_details(uuid,uuid),
  public.ledger_planning_push_bind(uuid,text),public.ledger_planning_push_settings(uuid,boolean) from public, anon, authenticated;
grant execute on function public.ledger_push_claim() to service_role;
grant execute on function public.ledger_push_details(uuid,uuid),public.ledger_planning_push_bind(uuid,text),
  public.ledger_planning_push_settings(uuid,boolean) to authenticated;
