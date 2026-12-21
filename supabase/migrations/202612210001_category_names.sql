-- The existing record RPCs translate these columns to camelCase automatically.
alter table public.categories
  add column default_category_key text,
  add column original_language text check (original_language in ('en','ru','sr')),
  add column localized_names jsonb,
  add constraint category_default_key_type check (
    default_category_key is null or default_category_key ~ ('^' || lower(type) || '_[a-z][a-z0-9_]{0,47}$')
  );

-- Match the pre-localization seed signature across a budget. IDs were random.
-- This list describes old storage metadata only. Display translations ship with Android.
with legacy_seed(type,key,name,icon,color,position) as (
  values
    ('EXPENSE','expense_groceries','Groceries','basket',4282547042::bigint,0),
    ('EXPENSE','expense_restaurants','Restaurants','dining',4294028916::bigint,1),
    ('EXPENSE','expense_coffee','Coffee','coffee',4287787180::bigint,2),
    ('EXPENSE','expense_food_delivery','Food Delivery','delivery',4283929518::bigint,3),
    ('EXPENSE','expense_rent','Rent','home',4292377975::bigint,4),
    ('EXPENSE','expense_mortgage','Mortgage','home',4292193366::bigint,5),
    ('EXPENSE','expense_utilities','Utilities','bill',4285105845::bigint,6),
    ('EXPENSE','expense_internet','Internet','wifi',4286097297::bigint,7),
    ('EXPENSE','expense_mobile_phone','Mobile Phone','phone',4282547042::bigint,8),
    ('EXPENSE','expense_public_transport','Public Transport','train',4294028916::bigint,9),
    ('EXPENSE','expense_taxi','Taxi','car',4287787180::bigint,10),
    ('EXPENSE','expense_fuel','Fuel','fuel',4283929518::bigint,11),
    ('EXPENSE','expense_car_maintenance','Car Maintenance','car',4292377975::bigint,12),
    ('EXPENSE','expense_parking','Parking','parking',4292193366::bigint,13),
    ('EXPENSE','expense_healthcare','Healthcare','health',4285105845::bigint,14),
    ('EXPENSE','expense_pharmacy','Pharmacy','pharmacy',4286097297::bigint,15),
    ('EXPENSE','expense_fitness_sports','Fitness & Sports','sports',4282547042::bigint,16),
    ('EXPENSE','expense_clothing','Clothing','clothes',4294028916::bigint,17),
    ('EXPENSE','expense_beauty_personal_care','Beauty & Personal Care','beauty',4287787180::bigint,18),
    ('EXPENSE','expense_household','Household','home',4283929518::bigint,19),
    ('EXPENSE','expense_furniture','Furniture','sofa',4292377975::bigint,20),
    ('EXPENSE','expense_electronics','Electronics','devices',4292193366::bigint,21),
    ('EXPENSE','expense_entertainment','Entertainment','film',4285105845::bigint,22),
    ('EXPENSE','expense_subscriptions','Subscriptions','bill',4286097297::bigint,23),
    ('EXPENSE','expense_education','Education','book',4282547042::bigint,24),
    ('EXPENSE','expense_travel','Travel','travel',4294028916::bigint,25),
    ('EXPENSE','expense_gifts','Gifts','gift',4287787180::bigint,26),
    ('EXPENSE','expense_pets','Pets','pets',4283929518::bigint,27),
    ('EXPENSE','expense_children','Children','child',4292377975::bigint,28),
    ('EXPENSE','expense_insurance','Insurance','shield',4292193366::bigint,29),
    ('EXPENSE','expense_taxes_fees','Taxes & Fees','bill',4285105845::bigint,30),
    ('EXPENSE','expense_charity','Charity','heart',4286097297::bigint,31),
    ('EXPENSE','expense_other','Other','more',4282547042::bigint,32),
    ('INCOME','income_salary','Salary','work',4282547042::bigint,0),
    ('INCOME','income_bonus','Bonus','gift',4294028916::bigint,1),
    ('INCOME','income_freelance','Freelance','devices',4287787180::bigint,2),
    ('INCOME','income_business','Business Income','work',4283929518::bigint,3),
    ('INCOME','income_investments','Investments','chart',4292377975::bigint,4),
    ('INCOME','income_dividends_interest','Dividends & Interest','chart',4292193366::bigint,5),
    ('INCOME','income_gifts_received','Gifts Received','gift',4285105845::bigint,6),
    ('INCOME','income_refunds','Refunds','wallet',4286097297::bigint,7),
    ('INCOME','income_cashback','Cashback','wallet',4282547042::bigint,8),
    ('INCOME','income_reimbursements','Reimbursements','wallet',4294028916::bigint,9),
    ('INCOME','income_selling_items','Selling Items','basket',4287787180::bigint,10),
    ('INCOME','income_other','Other Income','more',4283929518::bigint,11)
), matched as (
  select c.budget_id,s.key,array_agg(c.id) as category_ids
  from public.categories c join legacy_seed s
    on s.type=c.type and s.name=c.name and s.icon=c.icon and s.color=c.color and s.position=c."order"
  group by c.budget_id,s.key
), cohorts as (
  select budget_id from matched group by budget_id having count(*) >= 8
), annotated as (
  update public.categories c set default_category_key=m.key
  from matched m join cohorts b using(budget_id)
  where cardinality(m.category_ids)=1 and c.id=m.category_ids[1]
  returning c.budget_id
)
update public.budgets b set sync_seq=b.sync_seq+1
where b.id in (select budget_id from annotated);

-- Include archived and soft-deleted rows so restoring defaults cannot silently revive one.
create unique index categories_unique_default_key
  on public.categories(budget_id,type,default_category_key) where default_category_key is not null;

create function ledger_private.preserve_category_names() returns trigger
language plpgsql set search_path='' as $$
begin
  if tg_op = 'UPDATE' then
    -- Older name/icon/order changes omit these fields. An empty object is an explicit reset.
    new.default_category_key := coalesce(new.default_category_key,old.default_category_key);
    new.original_language := coalesce(new.original_language,old.original_language);
    new.localized_names := coalesce(new.localized_names,old.localized_names);
    if old.default_category_key is not null and new.default_category_key is distinct from old.default_category_key then
      raise exception 'Default category identity is immutable' using errcode='22023';
    end if;
  end if;
  if new.localized_names is not null then
    if jsonb_typeof(new.localized_names) <> 'object' then
      raise exception 'Category translations must be an object' using errcode='22023';
    end if;
    if exists (
      select 1 from jsonb_each(new.localized_names) as translation(language, name)
      where language not in ('en','ru','sr') or jsonb_typeof(name) <> 'string'
        or length(btrim(name #>> '{}')) not between 1 and 80
    ) then
      raise exception 'Invalid category translation' using errcode='22023';
    end if;
  end if;
  return new;
end $$;

create trigger preserve_category_names before insert or update on public.categories
  for each row execute function ledger_private.preserve_category_names();
revoke all on function ledger_private.preserve_category_names() from public,anon,authenticated;

-- Keep the existing delivery and recipient checks. The Edge Function still sends only an event ID.
create or replace function ledger_private.transaction_push_details(p_event uuid,p_device uuid) returns jsonb
language sql stable security definer set search_path='' as $$
  select jsonb_build_object('event_id',e.id,'budget_id',b.id,'transaction_id',e.transaction_id,
    'kind',e.kind,'budget',b.name,'category',case when current_event.details_match then c.name end,
    'category_id',case when current_event.details_match then c.id end,
    'category_default_key',case when current_event.details_match then c.default_category_key end,
    'category_localized_names',case when current_event.details_match then c.localized_names end,
    'entry_exists',t.deleted_at is null,
    'amount',case when current_event.details_match and coalesce(p.show_amounts,true)
      then trim_scale(coalesce(t.budget_amount,t.amount))::text end,
    'currency',case when t.budget_amount is null then t.currency else t.budget_currency end,
    'pending_conversion',t.budget_amount is null and t.currency<>t.budget_currency,
    'lock_screen_details',coalesce(p.lock_screen_details,false))
  from ledger_private.push_deliveries q join ledger_private.push_events e on e.id=q.event_id
  join ledger_private.push_devices d on d.id=q.device_id and d.user_id=q.user_id
  join public.budgets b on b.id=e.budget_id
  join public.transactions t on t.id=e.transaction_id
  cross join lateral (
    select t.version=e.transaction_version or not exists (
      select 1 from ledger_private.push_events later where later.transaction_id=t.id
        and later.transaction_version>e.transaction_version
    ) as details_match
  ) current_event
  left join public.categories c on c.id=t.category_id and c.budget_id=b.id
  left join public.push_preferences p on p.user_id=q.user_id
  where e.id=p_event and q.device_id=p_device and q.user_id=auth.uid()
    and d.active and q.state in ('pending','sent') and q.attempts>0 and ledger_private.push_allowed(e,q.user_id)
$$;
