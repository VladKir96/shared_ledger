alter table public.planning_records drop constraint planning_records_kind_check;
alter table public.planning_records add constraint planning_records_kind_check
  check (kind in ('template','limit','goal','contribution','allocation','payment','occurrence'));
create index planning_allocation_account on public.planning_records (budget_id, (payload->>'accountId'))
  where kind='allocation' and deleted_at is null;

-- Preserve original history in the converted record. Withdrawals are kept for manual review.
update public.planning_records c set kind='allocation', version=c.version+1, last_operation=gen_random_uuid(),
  payload=jsonb_build_object('goalId',c.payload->>'goalId','accountId',a.id,'currency',a.currency,
    'amount',c.payload->>'amount','legacy',c.payload)
from public.accounts a, public.planning_records g
where c.kind='contribution' and c.deleted_at is null and (c.payload->>'amount')::numeric>0
  and g.id::text=c.payload->>'goalId' and g.budget_id=c.budget_id and g.kind='goal' and g.deleted_at is null
  and a.id::text=c.payload->>'accountId' and a.budget_id=c.budget_id and a.deleted_at is null and a.currency=c.payload->>'currency'
  and not exists (select 1 from public.planning_records w where w.budget_id=c.budget_id and w.kind='contribution'
    and w.deleted_at is null and w.payload->>'goalId'=c.payload->>'goalId' and (w.payload->>'amount')::numeric<0);
update public.budgets set sync_seq=sync_seq+1 where deleted_at is null;

create function ledger_private.goal_account_allocations(p_budget uuid)
returns table(id uuid, account_id uuid, native_amount numeric, shared boolean, creator uuid)
language sql stable set search_path='' as $$
  select r.id,a.id,(r.payload->>'amount')::numeric,r.shared,r.creator
  from public.planning_records r
  join public.planning_records g on g.id::text=r.payload->>'goalId' and g.budget_id=r.budget_id
    and g.kind='goal' and g.deleted_at is null
  join public.accounts a on a.id::text=r.payload->>'accountId' and a.budget_id=r.budget_id
    and a.currency=r.payload->>'currency' and a.deleted_at is null
  where r.budget_id=p_budget and r.kind='allocation' and r.deleted_at is null
    and (r.shared or exists(select from public.budget_memberships m
      where m.budget_id=r.budget_id and m.user_id=r.creator and m.active))
$$;

alter function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) set schema ledger_private;
alter function ledger_private.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) rename to apply_before_goal_allocations;
revoke all on function ledger_private.apply_before_goal_allocations(text,uuid,uuid,bigint,uuid,jsonb) from public,anon,authenticated;

create function public.ledger_apply(p_kind text,p_budget uuid,p_id uuid,p_base bigint,p_operation uuid,p_body jsonb)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  actor uuid := auth.uid();
  prior public.planning_records;
  saved public.planning_records;
  goal public.planning_records;
  account public.accounts;
  allocation_payload jsonb;
  stored_legacy jsonb;
  needed numeric;
  reserved numeric;
  movements numeric;
  adjustments numeric;
  unfinished bigint;
  can_reduce boolean;
  today date := (now() at time zone 'UTC')::date;
  stamp bigint := floor(extract(epoch from clock_timestamp())*1000)::bigint;
begin
  if p_kind is distinct from 'planning' or p_body->>'kind' is distinct from 'allocation' then
    return ledger_private.apply_before_goal_allocations(p_kind,p_budget,p_id,p_base,p_operation,p_body);
  end if;
  if p_budget is null or p_id is null or p_operation is null or p_base is null or p_base<0
    or jsonb_typeof(p_body) is distinct from 'object' or pg_column_size(p_body)>16000 then
    raise exception 'Invalid savings allocation' using errcode='22023';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
  if actor is null or coalesce(ledger_private.role_for(p_budget),'VIEWER')='VIEWER' then
    raise exception 'Writable budget access required' using errcode='42501';
  end if;
  select r.* into prior from public.planning_records r where r.id=p_id;
  if prior.id is not null and (prior.budget_id<>p_budget or not prior.shared and prior.creator<>actor
    or prior.kind not in ('allocation','contribution')) then
    raise exception 'Allocation unavailable' using errcode='42501';
  end if;
  if prior.last_operation=p_operation then
    return jsonb_build_object('status','ok','version',prior.version,'body',ledger_private.planning_client(prior));
  end if;
  if coalesce(prior.version,0)<>p_base or prior.deleted_at is not null then
    return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
      case when prior.id is not null then ledger_private.planning_client(prior) end);
  end if;
  if p_body->>'deletedAt' is not null then
    if prior.id is null then return jsonb_build_object('status','ok','version',0,'body',null); end if;
    if prior.kind<>'allocation' then raise exception 'Allocation unavailable' using errcode='22023'; end if;
    update public.planning_records set deleted_at=stamp,updated_at=stamp,version=p_base+1,last_operation=p_operation
      where id=p_id returning * into saved;
  else
    allocation_payload := (p_body->>'payload')::jsonb;
    if jsonb_typeof(allocation_payload) is distinct from 'object' then raise exception 'Invalid savings allocation' using errcode='22023'; end if;
    needed := ledger_private.plan_numeric(allocation_payload->>'amount');
    select g.* into goal from public.planning_records g where g.id=(allocation_payload->>'goalId')::uuid and g.budget_id=p_budget
      and g.kind='goal' and g.deleted_at is null and (g.shared or g.creator=actor);
    if not found or prior.id is not null and
      (prior.payload->>'goalId' is distinct from goal.id::text or prior.shared<>goal.shared) then
      raise exception 'Savings goal unavailable' using errcode='42501';
    end if;
    select a.* into account from public.accounts a where a.id=(allocation_payload->>'accountId')::uuid and a.budget_id=p_budget and a.deleted_at is null;
    can_reduce := coalesce(prior.kind='allocation' and prior.payload->>'accountId'=account.id::text
      and prior.payload->>'currency'=account.currency and needed<=(prior.payload->>'amount')::numeric,false);
    if account.id is null or allocation_payload->>'currency' is distinct from account.currency
      or not can_reduce and (account.archived or goal.payload->>'status' is distinct from 'ACTIVE') then
      return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
        case when prior.id is not null then ledger_private.planning_client(prior) end);
    end if;
    if not can_reduce then
      select coalesce(sum(a.native_amount),0) into reserved from ledger_private.goal_account_allocations(p_budget) a
        where a.account_id=account.id and a.id<>p_id;
      select coalesce(sum(m.value),0),count(*) filter(where m.value is null) into movements,unfinished from (
        select case when t.type='INCOME' then t.account_amount else -t.account_amount end as value
        from public.transactions t where t.budget_id=p_budget and t.account_id=account.id and t.deleted_at is null and t.date<=today
        union all
        select t.destination_amount from public.transactions t
          where t.budget_id=p_budget and t.destination_id=account.id and t.deleted_at is null and t.date<=today
      ) m;
      select coalesce(sum(a.amount),0) into adjustments from public.balance_adjustments a
        where a.budget_id=p_budget and a.account_id=account.id and a.deleted_at is null and a.date<=today;
      if unfinished>0 or needed+reserved>account.opening+movements+adjustments then
        return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
          case when prior.id is not null then ledger_private.planning_client(prior) end);
      end if;
    end if;
    if prior.kind='contribution' and (prior.payload->>'amount')::numeric<=0 then
      raise exception 'The historical withdrawal is not an allocation' using errcode='22023';
    end if;
    stored_legacy := case when prior.kind='contribution' then prior.payload
      when prior.id is not null then prior.payload->'legacy' else allocation_payload->'legacy' end;
    if prior.id is null and stored_legacy is not null and stored_legacy <> 'null'::jsonb then
      if jsonb_typeof(stored_legacy) is distinct from 'object' or stored_legacy->>'goalId' is distinct from goal.id::text
        or coalesce(stored_legacy->>'currency','') !~ '^[A-Z]{3}$'
        or coalesce(stored_legacy->>'rate','') !~ '^[0-9]{1,24}(\.[0-9]{1,60})?$'
        or (stored_legacy->>'rate')::numeric<=0 or (stored_legacy->>'date')::date is null
        or coalesce(length(stored_legacy->>'note'),0)>2000 then
        raise exception 'Invalid contribution history' using errcode='22023';
      end if;
      perform ledger_private.plan_numeric(stored_legacy->>'amount');
      perform ledger_private.plan_numeric(stored_legacy->>'goalAmount');
    end if;
    allocation_payload := jsonb_build_object('goalId',goal.id,'accountId',account.id,'currency',account.currency,
      'amount',trim_scale(needed)::text,'legacy',stored_legacy);
    insert into public.planning_records as r (id,budget_id,kind,payload,creator,shared,created_at,updated_at,version,last_operation)
      values(p_id,p_budget,'allocation',allocation_payload,coalesce(prior.creator,actor),goal.shared,
        coalesce(prior.created_at,stamp),stamp,p_base+1,p_operation)
      on conflict(id) do update set kind='allocation',payload=excluded.payload,updated_at=stamp,version=p_base+1,last_operation=p_operation
      where r.budget_id=p_budget and r.version=p_base returning * into saved;
    if not found then raise exception 'Allocation unavailable' using errcode='42501'; end if;
  end if;
  update public.budgets set sync_seq=sync_seq+1 where id=p_budget;
  return jsonb_build_object('status','ok','version',saved.version,'body',ledger_private.planning_client(saved));
end $$;

alter function public.ledger_snapshot(uuid) set schema ledger_private;
alter function ledger_private.ledger_snapshot(uuid) rename to snapshot_before_goal_allocations;
revoke all on function ledger_private.snapshot_before_goal_allocations(uuid) from public,anon,authenticated;
create function public.ledger_snapshot(p_budget uuid) returns jsonb
language sql stable security definer set search_path='' as $$
  select ledger_private.snapshot_before_goal_allocations(p_budget) || jsonb_build_object('privateGoalReservations',(
    select coalesce(jsonb_object_agg(t.account_id,trim_scale(t.amount)::text),'{}'::jsonb) from (
      select a.account_id,sum(a.native_amount) as amount
      from ledger_private.goal_account_allocations(p_budget) a
      where not a.shared and a.creator<>auth.uid() group by a.account_id
    ) t
  )) where ledger_private.role_for(p_budget) is not null
$$;

revoke all on function ledger_private.goal_account_allocations(uuid),
  public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb),public.ledger_snapshot(uuid) from public,anon,authenticated;
grant execute on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb),public.ledger_snapshot(uuid) to authenticated;

-- Keep existing goal notices based on the original contribution history after migration.
create or replace function ledger_private.scan_planning_notices(today date) returns void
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
      select coalesce(sum(coalesce(c.payload->>'goalAmount',c.payload->'legacy'->>'goalAmount')::numeric),0) into spent
      from public.planning_records c where c.budget_id=r.budget_id and c.kind in ('contribution','allocation')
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
