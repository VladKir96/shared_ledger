-- Shopping records use the existing planning table, membership policy and transactional outbox.
alter table public.planning_records drop constraint planning_records_kind_check;
alter table public.planning_records add constraint planning_records_kind_check check (kind in
  ('template','limit','goal','contribution','allocation','payment','occurrence','shopping_list','shopping_item'));
create index planning_shopping_parent on public.planning_records(budget_id,(payload->>'listId')) where kind='shopping_item';

alter function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) set schema ledger_private;
alter function ledger_private.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) rename to apply_before_shopping;
revoke all on function ledger_private.apply_before_shopping(text,uuid,uuid,bigint,uuid,jsonb) from public,anon,authenticated;

create function public.ledger_apply(p_kind text,p_budget uuid,p_id uuid,p_base bigint,p_operation uuid,p_body jsonb)
returns jsonb language plpgsql security definer set search_path='' as $$
declare
  actor uuid := auth.uid();
  record_kind text := p_body->>'kind';
  prior public.planning_records;
  parent public.planning_records;
  saved public.planning_records;
  item jsonb;
  stamp bigint := floor(extract(epoch from clock_timestamp())*1000)::bigint;
  visible_to_budget boolean;
begin
  if p_kind is distinct from 'planning' or coalesce(record_kind,'') not in ('shopping_list','shopping_item') then
    return ledger_private.apply_before_shopping(p_kind,p_budget,p_id,p_base,p_operation,p_body);
  end if;
  if p_budget is null or p_id is null or p_base is null or p_base<0 or p_operation is null
    or jsonb_typeof(p_body) is distinct from 'object' or pg_column_size(p_body)>16000 then
    raise exception 'Invalid shopping change' using errcode='22023';
  end if;
  perform pg_advisory_xact_lock(hashtextextended(p_budget::text,63));
  if actor is null or coalesce(ledger_private.role_for(p_budget),'VIEWER')='VIEWER' then
    raise exception 'Writable budget access required' using errcode='42501';
  end if;
  select r.* into prior from public.planning_records r where r.id=p_id;
  if prior.id is not null and (prior.budget_id<>p_budget or prior.kind<>record_kind or not prior.shared and prior.creator<>actor) then
    raise exception 'Shopping record unavailable' using errcode='42501';
  end if;
  if prior.id is not null and (prior.last_operation=p_operation or prior.deleted_at is not null) then
    return jsonb_build_object('status','ok','version',prior.version,'body',ledger_private.planning_client(prior));
  end if;
  if p_body->>'deletedAt' is not null then
    if prior.id is null then return jsonb_build_object('status','ok','version',0,'body',null); end if;
    update public.planning_records r set deleted_at=stamp,updated_at=stamp,version=r.version+1,last_operation=p_operation
      where r.id=p_id returning * into saved;
    if record_kind='shopping_list' then
      update public.planning_records r set deleted_at=stamp,updated_at=stamp,version=r.version+1,last_operation=p_operation
        where r.budget_id=p_budget and r.kind='shopping_item' and r.payload->>'listId'=p_id::text and r.deleted_at is null;
    end if;
  else
    if coalesce(prior.version,0)<>p_base then
      return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
        case when prior.id is not null then ledger_private.planning_client(prior) end);
    end if;
    item := (p_body->>'payload')::jsonb;
    visible_to_budget := (p_body->>'shared')::boolean;
    if jsonb_typeof(item) is distinct from 'object' or visible_to_budget is null
      or coalesce(length(trim(item->>'name')),0) not between 1 and 80
      or prior.id is not null and prior.shared<>visible_to_budget then
      raise exception 'Invalid shopping record' using errcode='22023';
    end if;
    if record_kind='shopping_list' then
      if visible_to_budget and not exists (select from public.budgets b where b.id=p_budget and b.type='SHARED')
        or jsonb_typeof(item->'archived') is distinct from 'boolean'
        or coalesce(length(item->>'icon'),0)>64 then
        raise exception 'Invalid shopping list' using errcode='22023';
      end if;
      item := jsonb_build_object('name',trim(item->>'name'),'icon',coalesce(item->>'icon','basket'),'archived',item->'archived');
    else
      select r.* into parent from public.planning_records r where r.id=(item->>'listId')::uuid
        and r.budget_id=p_budget and r.kind='shopping_list' and (r.shared or r.creator=actor);
      if parent.id is null or parent.shared<>visible_to_budget then
        raise exception 'Shopping list unavailable' using errcode='42501';
      end if;
      if parent.deleted_at is not null then
        return jsonb_build_object('status','conflict','version',coalesce(prior.version,0),'body',
          case when prior.id is not null then ledger_private.planning_client(prior) end);
      end if;
      if jsonb_typeof(item->'checked') is distinct from 'boolean'
        or coalesce(item->>'order','') !~ '^[0-9]{1,18}$'
        or coalesce(length(item->>'quantity'),0)>40 or coalesce(length(item->>'unit'),0)>40
        or coalesce(length(item->>'note'),0)>2000
        or prior.id is not null and prior.payload->>'listId' is distinct from parent.id::text then
        raise exception 'Invalid shopping item' using errcode='22023';
      end if;
      item := jsonb_build_object('listId',parent.id,'name',trim(item->>'name'),'checked',item->'checked','order',(item->>'order')::bigint,
        'quantity',coalesce(item->>'quantity',''),'unit',coalesce(item->>'unit',''),'note',coalesce(item->>'note',''));
    end if;
    insert into public.planning_records as r(id,budget_id,kind,payload,creator,shared,created_at,updated_at,version,last_operation)
      values(p_id,p_budget,record_kind,item,coalesce(prior.creator,actor),visible_to_budget,
        coalesce(prior.created_at,stamp),stamp,p_base+1,p_operation)
      on conflict(id) do update set payload=excluded.payload,updated_at=stamp,version=p_base+1,last_operation=p_operation
      where r.budget_id=p_budget and r.kind=record_kind and r.version=p_base returning * into saved;
    if not found then raise exception 'Shopping record unavailable' using errcode='42501'; end if;
  end if;
  update public.budgets set sync_seq=sync_seq+1 where id=p_budget;
  return jsonb_build_object('status','ok','version',saved.version,'body',ledger_private.planning_client(saved));
end $$;
revoke all on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) from public,anon,authenticated;
grant execute on function public.ledger_apply(text,uuid,uuid,bigint,uuid,jsonb) to authenticated;
