alter table public.categories add column localized_descriptions jsonb;

create function ledger_private.preserve_category_descriptions() returns trigger
language plpgsql set search_path='' as $$
begin
  if tg_op = 'UPDATE' then
    -- Older clients omit this column. An empty object is a deliberate removal.
    new.localized_descriptions := coalesce(new.localized_descriptions,old.localized_descriptions);
  end if;
  if new.localized_descriptions is not null then
    if jsonb_typeof(new.localized_descriptions) <> 'object' then
      raise exception 'Category descriptions must be an object' using errcode='22023';
    end if;
    if exists (
      select 1 from jsonb_each(new.localized_descriptions) as description(language, text)
      where language not in ('en','ru','sr') or jsonb_typeof(text) <> 'string'
        or length(btrim(text #>> '{}')) > 500 or (text #>> '{}') !~ '[^[:space:]]'
    ) then
      raise exception 'Invalid category description' using errcode='22023';
    end if;
  end if;
  return new;
end $$;

create trigger preserve_category_descriptions before insert or update on public.categories
  for each row execute function ledger_private.preserve_category_descriptions();
revoke all on function ledger_private.preserve_category_descriptions() from public,anon,authenticated;
