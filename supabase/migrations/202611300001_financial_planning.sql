create table public.planning_records (
  id uuid primary key,
  budget_id uuid not null references public.budgets(id) on delete cascade,
  kind text not null check (kind in ('template','limit','goal','contribution','payment','occurrence')),
  payload jsonb not null check (jsonb_typeof(payload) = 'object' and pg_column_size(payload) <= 12000),
  creator uuid not null,
  shared boolean not null,
  created_at bigint not null,
  updated_at bigint not null,
  deleted_at bigint,
  version bigint not null check (version > 0),
  last_operation uuid not null
);
create index planning_records_budget_kind on public.planning_records(budget_id, kind);
create unique index planning_linked_transfer on public.planning_records (budget_id, (payload->>'entryId'))
  where kind='contribution' and deleted_at is null and payload->>'entryId' is not null;
create unique index planning_linked_payment on public.planning_records (budget_id, (payload->>'entryId'))
  where kind='occurrence' and deleted_at is null and payload->>'entryId' is not null;
alter table public.planning_records enable row level security;
revoke all on public.planning_records from public, anon, authenticated;
grant select on public.planning_records to authenticated;
create policy planning_members_read on public.planning_records for select to authenticated
  using (ledger_private.role_for(budget_id) is not null and (shared or creator=auth.uid()));

create function ledger_private.planning_client(r public.planning_records) returns jsonb
language sql immutable set search_path = '' as $$
  select jsonb_build_object('id',r.id,'budgetId',r.budget_id,'kind',r.kind,'payload',r.payload::text,
    'creator',r.creator,'shared',r.shared,'createdAt',r.created_at,'updatedAt',r.updated_at,'deletedAt',r.deleted_at)
$$;

create function ledger_private.plan_numeric(p_value text, p_positive boolean default true) returns numeric
language plpgsql immutable set search_path = '' as $$
declare n numeric;
begin
  if p_value is null or p_value !~ '^-?[0-9]{1,16}(\.[0-9]{1,12})?$' then
    raise exception 'Invalid planning amount' using errcode='22023';
  end if;
  n := p_value::numeric;
  if n=0 or p_positive and n<0 then raise exception 'Invalid planning amount' using errcode='22023'; end if;
  return n;
end $$;

create function ledger_private.planning_limit_end(p jsonb) returns date
language sql stable set search_path = '' as $$
  select least(coalesce((p->>'end')::date, 'infinity'::date), case
    when p->>'period'='CUSTOM' or (p->>'repeats')::boolean then 'infinity'::date
    when p->>'period'='WEEKLY' then date_trunc('week',(p->>'start')::date)::date+6
    when p->>'period'='MONTHLY' then (date_trunc('month',(p->>'start')::date)+interval '1 month - 1 day')::date
    when p->>'period'='YEARLY' then (date_trunc('year',(p->>'start')::date)+interval '1 year - 1 day')::date
    else (p->>'start')::date end)
$$;

create function ledger_private.planning_occurrence_id(p_id uuid, p_day date) returns uuid
language sql stable set search_path = '' as $$
  select (substr(h,1,12)||'3'||substr(h,14,3)||
    substr('89ab',(strpos('0123456789abcdef',substr(h,17,1))-1)%4+1,1)||substr(h,18))::uuid
  from (select md5('sharedledger:occurrence:'||p_id||':'||to_char(p_day,'YYYY-MM-DD')) h) digested
$$;

create function ledger_private.has_payment_date(p jsonb, d date) returns boolean
language plpgsql stable set search_path = '' as $$
declare
  first_day date := (p->>'start')::date;
  n int := (p->>'interval')::int;
  months int;
begin
  if d<first_day or d>coalesce((p->>'end')::date, 'infinity'::date) then return false; end if;
  case p->>'frequency'
    when 'DAILY' then return (d-first_day)%n=0;
    when 'CUSTOM' then return (d-first_day)%n=0;
    when 'WEEKLY' then return (d-first_day)%(n*7)=0;
    when 'MONTHLY' then null;
    when 'YEARLY' then n:=n*12;
    else return d=first_day;
  end case;
  months := extract(year from d)::int*12 + extract(month from d)::int -
    extract(year from first_day)::int*12 - extract(month from first_day)::int;
  return months%n=0 and (first_day + make_interval(months => months))::date=d;
end $$;

alter function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) set schema ledger_private;
alter function ledger_private.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) rename to apply_ledger_existing;
revoke all on function ledger_private.apply_ledger_existing(text,uuid,uuid,bigint,uuid,jsonb) from public, anon, authenticated;

create function public.ledger_apply(p_kind text, p_budget uuid, p_id uuid, p_base bigint, p_operation uuid, p_body jsonb)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
  actor uuid := auth.uid();
  access_role text;
  existing public.planning_records%rowtype;
  parent public.planning_records%rowtype;
  p jsonb;
  plan_kind text := p_body->>'kind';
  share boolean;
  n bigint := (extract(epoch from now())*1000)::bigint;
  linked public.transactions%rowtype;
  amount_goal numeric;
  goal_total numeric;
  completion jsonb := p_body->'paymentOccurrence';
  completion_day date;
  completion_id uuid;
  completion_result jsonb;
  saved_entry jsonb;
begin
  -- Atomically reserve a planned occurrence and create its real transaction. This also
  -- prevents a concurrently linked existing transaction from leaving a second actual entry.
  if p_kind='entry' and completion is not null then
    perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
    if actor is null or coalesce(ledger_private.role_for(p_budget),'VIEWER')='VIEWER' then
      raise exception 'Writable budget access required' using errcode='42501';
    end if;
    completion_day := (completion->>'date')::date;
    completion_id := ledger_private.planning_occurrence_id((completion->>'paymentId')::uuid,completion_day);
    select * into parent from public.planning_records r where r.id=(completion->>'paymentId')::uuid and
      r.budget_id=p_budget and r.kind='payment' and r.deleted_at is null and (r.shared or r.creator=actor);
    if not found or completion_id is null or p_id is distinct from ledger_private.planning_occurrence_id(completion_id,completion_day)
      or not ledger_private.has_payment_date(parent.payload,completion_day) or completion->>'status' is distinct from 'COMPLETED'
      or (completion->>'entryId')::uuid is distinct from p_id then
      raise exception 'Invalid payment completion' using errcode='22023';
    end if;
    select * into existing from public.planning_records r where r.id=completion_id and r.budget_id=p_budget;
    if found and (existing.deleted_at is not null or existing.payload->>'status' is distinct from 'COMPLETED'
      or existing.payload->>'entryId' is distinct from p_id::text) then
      raise exception 'duplicate key value violates unique constraint "planning_occurrence_closed"'
        using errcode='23505', constraint='planning_occurrence_closed';
    end if;
    saved_entry:=ledger_private.apply_ledger_existing(p_kind,p_budget,p_id,p_base,p_operation,p_body-'paymentOccurrence');
    if existing.id is null and saved_entry->>'status'='ok' then
      completion_result := public.ledger_apply('planning',p_budget,completion_id,0,p_operation,
        jsonb_build_object('kind','occurrence','payload',completion::text,'shared',parent.shared));
      if completion_result->>'status' is distinct from 'ok' then
        raise exception 'Payment completion changed concurrently' using errcode='40001';
      end if;
    end if;
    return saved_entry;
  end if;
  if p_kind is distinct from 'planning' then
    return ledger_private.apply_ledger_existing(p_kind,p_budget,p_id,p_base,p_operation,p_body);
  end if;
  if actor is null or p_id is null or p_budget is null or p_operation is null or p_base is null or p_base<0
    or p_body is null or jsonb_typeof(p_body) is distinct from 'object' or pg_column_size(p_body)>16000 then
    raise exception 'Invalid planning write' using errcode='22023';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
  access_role := ledger_private.role_for(p_budget);
  if access_role is null or access_role='VIEWER' then raise exception 'Writable budget access required' using errcode='42501'; end if;
  select * into existing from public.planning_records r where r.id=p_id;
  if found and (existing.budget_id<>p_budget or not existing.shared and existing.creator<>actor) then
    raise exception 'Planning record unavailable' using errcode='42501';
  end if;
  if existing.last_operation=p_operation or existing.kind='occurrence' and existing.deleted_at is null
    and p_body->>'deletedAt' is null and existing.payload=(p_body->>'payload')::jsonb then
    return jsonb_build_object('status','ok','version',existing.version,'body',ledger_private.planning_client(existing));
  end if;
  if coalesce(existing.version,0)<>p_base or existing.deleted_at is not null then
    return jsonb_build_object('status','conflict','version',coalesce(existing.version,0),
      'body',case when existing.id is not null then ledger_private.planning_client(existing) end);
  end if;
  if p_body->>'deletedAt' is not null then
    if existing.id is null then return jsonb_build_object('status','ok','version',0,'body',null); end if;
    if existing.kind='contribution' and
      (select coalesce(sum((r.payload->>'goalAmount')::numeric),0) from public.planning_records r
        where r.budget_id=p_budget and r.kind='contribution' and r.deleted_at is null and r.id<>p_id
          and r.payload->>'goalId'=existing.payload->>'goalId')<0 then
      raise exception 'The remaining goal amount would be negative' using errcode='22023';
    end if;
    update public.planning_records r set deleted_at=n,updated_at=n,version=p_base+1,last_operation=p_operation
      where r.id=p_id returning * into existing;
  else
    p := (p_body->>'payload')::jsonb;
    share := (p_body->>'shared')::boolean;
    if plan_kind='contribution' then p:=p-'originalContributor'; end if;
    if plan_kind is null or plan_kind not in ('template','limit','goal','contribution','payment','occurrence')
      or share is null or jsonb_typeof(p) is distinct from 'object'
      or existing.id is not null and (plan_kind<>existing.kind or share<>existing.shared and existing.creator<>actor) then
      raise exception 'Invalid planning record' using errcode='22023';
    end if;
    if plan_kind in ('template','goal','payment') and (p->>'name' is null or length(trim(p->>'name')) not between 1 and 80) then
      raise exception 'Invalid planning name' using errcode='22023';
    end if;
    if plan_kind <> 'occurrence' and coalesce(p->>'currency','') !~ '^[A-Z]{3}$' then
      raise exception 'Invalid currency' using errcode='22023';
    end if;
    if plan_kind in ('goal','payment','limit') or plan_kind='template' and p->>'amount' is not null then
      perform ledger_private.plan_numeric(p->>'amount');
    end if;
    if p->>'accountId' is not null and not exists (select from public.accounts a where a.id=(p->>'accountId')::uuid and a.budget_id=p_budget and a.deleted_at is null) then
      raise exception 'Invalid planning account' using errcode='23503';
    end if;
    if plan_kind in ('template','limit','payment') and not exists (select from public.categories c
      where c.id=(p->>'categoryId')::uuid and c.budget_id=p_budget and c.deleted_at is null
        and c.type=case when plan_kind='limit' then 'EXPENSE' else p->>'type' end) then
      raise exception 'Invalid planning category' using errcode='23503';
    end if;
    if plan_kind='template' and p->>'accountId' is null then raise exception 'Template account required' using errcode='22023'; end if;
    if plan_kind in ('limit','payment') and ((p->>'start')::date is null or (p->>'end')::date < (p->>'start')::date) then
      raise exception 'Invalid planning dates' using errcode='22023';
    end if;
    if plan_kind='limit' then
      if not share or coalesce(p->>'period','') not in ('WEEKLY','MONTHLY','YEARLY','CUSTOM')
        or coalesce(jsonb_typeof(p->'thresholds'),'array')<>'array'
        or exists (select from jsonb_array_elements_text(coalesce(p->'thresholds','[]'::jsonb)) as threshold(value) where threshold.value not in ('80','90','100'))
        or p->>'period'='CUSTOM' and p->>'end' is null or not exists(select from public.budgets b where b.id=p_budget and b.currency=p->>'currency') then
        raise exception 'Invalid spending limit' using errcode='22023';
      end if;
      if not coalesce((p->>'archived')::boolean,false) and exists (select from public.planning_records r
        where r.budget_id=p_budget and r.id<>p_id and r.kind='limit' and r.deleted_at is null
          and not coalesce((r.payload->>'archived')::boolean,false) and r.payload->>'categoryId'=p->>'categoryId'
          and r.payload->>'period'=p->>'period'
          and (p->>'start')::date<=ledger_private.planning_limit_end(r.payload)
          and (r.payload->>'start')::date<=ledger_private.planning_limit_end(p)) then
        raise exception 'Overlapping spending limit' using errcode='23505';
      end if;
    end if;
    if plan_kind='goal' then
      perform (p->>'targetDate')::date;
      if coalesce(p->>'status','') not in ('ACTIVE','COMPLETED','ARCHIVED') then
        raise exception 'Invalid goal status' using errcode='22023';
      end if;
    end if;
    if plan_kind='payment' then
      if coalesce((p->>'interval')::int,0) not between 1 and 366
        or p->>'frequency' is not null and p->>'frequency' not in ('DAILY','WEEKLY','MONTHLY','YEARLY','CUSTOM')
        or (p->>'reminderDays')::int not between 0 and 365 then
        raise exception 'Invalid payment schedule' using errcode='22023';
      end if;
      if p->>'assignee' is not null and (not share or not exists (select from public.budget_memberships m
        where m.budget_id=p_budget and m.user_id=(p->>'assignee')::uuid and m.active)) then
        raise exception 'Choose an active budget member' using errcode='42501';
      end if;
    end if;
    if existing.id is not null and plan_kind in ('payment','goal')
      and (share<>existing.shared or plan_kind='goal' and p->>'currency'<>existing.payload->>'currency'
           or plan_kind='payment' and (p->>'start',p->>'frequency',p->>'interval',p->>'type') is distinct from
                                 (existing.payload->>'start',existing.payload->>'frequency',existing.payload->>'interval',existing.payload->>'type'))
      and exists (select from public.planning_records r where r.budget_id=p_budget and r.deleted_at is null
        and coalesce(r.payload->>'goalId',r.payload->>'paymentId')=p_id::text) then
      raise exception 'Preserve the existing goal or schedule' using errcode='22023';
    end if;
    if plan_kind in ('contribution','occurrence') then
      select * into parent from public.planning_records r where r.budget_id=p_budget and r.deleted_at is null
        and r.id=(case when plan_kind='contribution' then p->>'goalId' else p->>'paymentId' end)::uuid
        and r.kind=case when plan_kind='contribution' then 'goal' else 'payment' end;
      if not found or parent.shared<>share or not parent.shared and parent.creator<>actor then
        raise exception 'Planning parent unavailable' using errcode='42501';
      end if;
      if p->>'entryId' is not null then
        select * into linked from public.transactions t where t.id=(p->>'entryId')::uuid and t.budget_id=p_budget and t.deleted_at is null;
        if not found or linked.type<>(case when plan_kind='contribution' then 'TRANSFER' else parent.payload->>'type' end) then
          raise exception 'Invalid linked transaction' using errcode='23503';
        end if;
      end if;
      if plan_kind='contribution' then
        if (p->>'date')::date is null or parent.payload->>'status'='ARCHIVED'
          or coalesce(p->>'rate','') !~ '^[0-9]{1,24}(\.[0-9]{1,60})?$' or (p->>'rate')::numeric<=0 then
          raise exception 'Invalid contribution' using errcode='22023';
        end if;
        amount_goal := ledger_private.plan_numeric(p->>'goalAmount',false);
        if sign(amount_goal)<>sign(ledger_private.plan_numeric(p->>'amount',false)) or
          p->>'entryId' is not null and (amount_goal<=0 or parent.payload->>'accountId' is not null
            and linked.destination_id is distinct from (parent.payload->>'accountId')::uuid) then
          raise exception 'Invalid contribution allocation' using errcode='22023';
        end if;
        select coalesce(sum((r.payload->>'goalAmount')::numeric),0) into goal_total from public.planning_records r
          where r.budget_id=p_budget and r.kind='contribution' and r.deleted_at is null and r.id<>p_id
            and r.payload->>'goalId'=parent.id::text;
        if goal_total+amount_goal<0 then raise exception 'Withdrawal exceeds allocated funds' using errcode='22023'; end if;
      else
        if p_id is distinct from ledger_private.planning_occurrence_id(parent.id,(p->>'date')::date)
          or not ledger_private.has_payment_date(parent.payload,(p->>'date')::date)
          or coalesce(p->>'status','') not in ('COMPLETED','SKIPPED','CANCELLED')
          or (p->>'status'='COMPLETED') <> (p->>'entryId' is not null)
          or existing.id is not null and existing.payload->>'status'='COMPLETED' and existing.payload <> p then
          raise exception 'Invalid or closed occurrence' using errcode='22023';
        end if;
      end if;
    end if;
    insert into public.planning_records as r (id,budget_id,kind,payload,creator,shared,created_at,updated_at,version,last_operation)
      values (p_id,p_budget,plan_kind,p,coalesce(existing.creator,actor),share,coalesce(existing.created_at,n),n,p_base+1,p_operation)
      on conflict (id) do update set payload=excluded.payload,shared=excluded.shared,updated_at=n,version=p_base+1,last_operation=p_operation
      where r.budget_id=p_budget and r.version=p_base returning * into existing;
    if not found then raise exception 'Planning record unavailable' using errcode='42501'; end if;
  end if;
  update public.budgets b set sync_seq=b.sync_seq+1 where b.id=p_budget;
  return jsonb_build_object('status','ok','version',existing.version,'body',ledger_private.planning_client(existing));
end $$;

revoke all on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) from public, anon, authenticated;
grant execute on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) to authenticated;

-- Older clients ignore extra envelope properties. Preserve their existing records array.
alter function public.ledger_snapshot(uuid) set schema ledger_private;
alter function ledger_private.ledger_snapshot(uuid) rename to snapshot_ledger_existing;
revoke all on function ledger_private.snapshot_ledger_existing(uuid) from public, anon, authenticated;
create function public.ledger_snapshot(p_budget uuid) returns jsonb
language sql stable security definer set search_path = '' as $$
  select ledger_private.snapshot_ledger_existing(p_budget) || jsonb_build_object('planning', (
    select coalesce(jsonb_agg(jsonb_build_object('kind','planning','version',r.version,
      'operation',r.last_operation,'body',ledger_private.planning_client(r)) order by r.created_at,r.id),'[]'::jsonb)
    from public.planning_records r where r.budget_id=p_budget and (r.shared or r.creator=auth.uid())
  ))
  where ledger_private.role_for(p_budget) is not null
$$;
revoke all on function public.ledger_snapshot(uuid) from public, anon, authenticated;
grant execute on function public.ledger_snapshot(uuid) to authenticated;
