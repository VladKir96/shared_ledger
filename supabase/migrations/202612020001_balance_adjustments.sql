create table public.balance_adjustments (
  id uuid primary key,
  budget_id uuid not null references public.budgets(id) on delete cascade,
  account_id uuid not null,
  currency text not null check (currency ~ '^[A-Z]{3}$'),
  amount numeric(30,10) not null check (amount <> 0),
  balance_before numeric(40,10) not null,
  date date not null,
  effective_at bigint not null,
  zone text not null check (length(zone) between 1 and 100),
  note text not null check (length(note) <= 2000),
  creator uuid references public.profiles(id) on delete set null,
  created_at bigint not null,
  updated_at bigint not null,
  deleted_at bigint,
  version bigint not null default 1,
  last_operation uuid not null,
  foreign key (budget_id,account_id) references public.accounts(budget_id,id)
);
create index balance_adjustments_budget_date on public.balance_adjustments(budget_id,date);
create index balance_adjustments_account_date on public.balance_adjustments(budget_id,account_id,date,effective_at) where deleted_at is null;
alter table public.balance_adjustments enable row level security;
revoke all on public.balance_adjustments from public,anon,authenticated;
grant select on public.balance_adjustments to authenticated;
create policy adjustment_member_read on public.balance_adjustments for select to authenticated
  using (ledger_private.role_for(budget_id) is not null);

create function ledger_private.keep_adjustment_account_currency() returns trigger
language plpgsql security definer set search_path='' as $$
begin
  if new.currency<>old.currency and exists (
    select 1 from public.balance_adjustments where budget_id=old.budget_id and account_id=old.id
  ) then raise exception 'Account currency is locked by balance adjustments' using errcode='22023'; end if;
  return new;
end $$;
create trigger lock_adjustment_account_currency before update of currency on public.accounts
  for each row execute function ledger_private.keep_adjustment_account_currency();

create function ledger_private.adjustment_client(r public.balance_adjustments) returns jsonb
language sql stable set search_path='' as $$
  select ledger_private.to_client(to_jsonb(r)) || jsonb_build_object(
    'amount',trim_scale(r.amount)::text,'balanceBefore',trim_scale(r.balance_before)::text)
$$;

alter function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) set schema ledger_private;
alter function ledger_private.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) rename to apply_with_payment_reminders;
revoke all on function ledger_private.apply_with_payment_reminders(text,uuid,uuid,bigint,uuid,jsonb)
  from public,anon,authenticated;

create function public.ledger_apply(p_kind text,p_budget uuid,p_id uuid,p_base bigint,p_operation uuid,p_body jsonb)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  actor uuid := auth.uid();
  prior public.balance_adjustments;
  saved public.balance_adjustments;
  account public.accounts;
  account_key uuid;
  day date;
  moment bigint;
  zone_name text;
  recorded bigint := floor(extract(epoch from clock_timestamp())*1000)::bigint;
  ordinary numeric;
  unconverted bigint;
  earlier numeric;
  day_end numeric;
  replay boolean;
  before_value numeric;
  delta numeric;
begin
  if p_kind is distinct from 'adjustment' then
    return ledger_private.apply_with_payment_reminders(p_kind,p_budget,p_id,p_base,p_operation,p_body);
  end if;
  if p_budget is null or p_id is null or p_operation is null or p_base is null or p_base<0
    or jsonb_typeof(p_body) is distinct from 'object' or pg_column_size(p_body)>16000 then
    raise exception 'Invalid balance adjustment' using errcode='22023';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
  if actor is null or coalesce(ledger_private.role_for(p_budget),'VIEWER')='VIEWER' then
    raise exception 'Writable budget access required' using errcode='42501';
  end if;
  select a.* into prior from public.balance_adjustments a where a.id=p_id and a.budget_id=p_budget;
  if prior.last_operation=p_operation then
    return jsonb_build_object('status','ok','version',prior.version,'body',ledger_private.adjustment_client(prior));
  end if;
  if coalesce(prior.version,0)<>p_base or prior.deleted_at is not null then
    return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
      case when prior.id is not null then ledger_private.adjustment_client(prior) end);
  end if;
  if p_body->>'deletedAt' is not null then
    if prior.id is null then return jsonb_build_object('status','ok','version',0,'body',null); end if;
    update public.balance_adjustments a set deleted_at=recorded,updated_at=recorded,version=p_base+1,last_operation=p_operation
      where a.id=p_id and a.budget_id=p_budget returning * into saved;
  else
    account_key := (p_body->>'accountId')::uuid;
    day := (p_body->>'date')::date;
    moment := (p_body->>'effectiveAt')::bigint;
    zone_name := p_body->>'zone';
    replay := prior.id is null and p_body->'replay'='true'::jsonb;
    select a.* into account from public.accounts a where a.id=account_key and a.budget_id=p_budget and a.deleted_at is null;
    if not found or account.currency is distinct from p_body->>'currency'
      or account.archived and prior.id is null and not coalesce(replay,false)
      or prior.id is not null and prior.account_id<>account_key then
      raise exception 'Adjustment account unavailable' using errcode='22023';
    end if;
    if moment is null or moment<0 or moment>recorded+300000 or day is null or length(zone_name)>100
      or not exists (select from pg_catalog.pg_timezone_names z where z.name=zone_name)
      or (to_timestamp(moment/1000.0) at time zone zone_name)::date is distinct from day
      or coalesce(p_body->>'amount','') !~ '^-?[0-9]{1,20}(\.[0-9]{1,10})?$'
      or coalesce(p_body->>'balanceBefore','') !~ '^-?[0-9]{1,30}(\.[0-9]{1,10})?$'
      or coalesce(length(p_body->>'note'),0)>2000 then
      raise exception 'Invalid balance adjustment' using errcode='22023';
    end if;
    delta := (p_body->>'amount')::numeric;
    before_value := (p_body->>'balanceBefore')::numeric;
    if not coalesce(replay,false) then
      if coalesce(p_body->>'expectedDayEnd','') !~ '^-?[0-9]{1,30}(\.[0-9]{1,10})?$' then
        raise exception 'Expected account balance required' using errcode='22023';
      end if;
      select coalesce(sum(m.movement),0),count(*) filter (where m.movement is null) into ordinary,unconverted
      from (
        select case when t.type='INCOME' then t.account_amount else -t.account_amount end as movement
        from public.transactions t where t.budget_id=p_budget and t.account_id=account_key and t.date<=day and t.deleted_at is null
        union all
        select t.destination_amount
        from public.transactions t where t.budget_id=p_budget and t.destination_id=account_key and t.date<=day and t.deleted_at is null
      ) m;
      select coalesce(sum(a.amount) filter (where a.date<day or a.effective_at<=moment),0),coalesce(sum(a.amount),0)
        into earlier,day_end from public.balance_adjustments a
        where a.budget_id=p_budget and a.account_id=account_key and a.deleted_at is null and a.date<=day and a.id<>p_id;
      if unconverted<>0 or account.opening+ordinary+earlier<>before_value
        or account.opening+ordinary+day_end<>(p_body->>'expectedDayEnd')::numeric then
        return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
          case when prior.id is not null then ledger_private.adjustment_client(prior) end);
      end if;
    end if;
    insert into public.balance_adjustments as a
      (id,budget_id,account_id,currency,amount,balance_before,date,effective_at,zone,note,creator,created_at,updated_at,version,last_operation)
    values(p_id,p_budget,account_key,account.currency,delta,before_value,day,moment,zone_name,
      coalesce(p_body->>'note',''),case when prior.id is null then actor else prior.creator end,
      coalesce(prior.created_at,recorded),recorded,p_base+1,p_operation)
    on conflict(id) do update set amount=excluded.amount,balance_before=excluded.balance_before,date=excluded.date,
      effective_at=excluded.effective_at,zone=excluded.zone,note=excluded.note,updated_at=recorded,
      version=p_base+1,last_operation=p_operation where a.budget_id=p_budget and a.version=p_base
    returning * into saved;
    if not found then raise exception 'Adjustment record scope mismatch' using errcode='42501'; end if;
  end if;
  update public.budgets b set sync_seq=b.sync_seq+1 where b.id=p_budget;
  return jsonb_build_object('status','ok','version',saved.version,'body',ledger_private.adjustment_client(saved));
end $$;

alter function public.ledger_snapshot(uuid) set schema ledger_private;
alter function ledger_private.ledger_snapshot(uuid) rename to snapshot_with_planning;
revoke all on function ledger_private.snapshot_with_planning(uuid) from public,anon,authenticated;
create function public.ledger_snapshot(p_budget uuid) returns jsonb
language sql stable security definer set search_path='' as $$
  select ledger_private.snapshot_with_planning(p_budget) || jsonb_build_object('adjustments', (
    select coalesce(jsonb_agg(jsonb_build_object('kind','adjustment','version',a.version,
      'operation',a.last_operation,'body',ledger_private.adjustment_client(a)) order by a.date,a.effective_at,a.id),'[]'::jsonb)
    from public.balance_adjustments a where a.budget_id=p_budget
  )) where ledger_private.role_for(p_budget) is not null
$$;

revoke all on function ledger_private.adjustment_client(public.balance_adjustments),
  ledger_private.keep_adjustment_account_currency() from public,anon,authenticated;
revoke all on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb),public.ledger_snapshot(uuid) from public,anon,authenticated;
grant execute on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb),public.ledger_snapshot(uuid) to authenticated;
