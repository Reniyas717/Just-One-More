begin;

create table if not exists public.group_tracking_permissions (
    user_id uuid primary key references auth.users(id) on delete cascade,
    missing text[] not null check (missing <@ array['usage_access', 'accessibility']::text[]),
    updated_at timestamptz not null default now()
);

alter table public.group_tracking_permissions enable row level security;
revoke all on public.group_tracking_permissions from public, anon, authenticated;

create or replace function public.set_group_tracking_permissions(p_missing text[])
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor uuid := auth.uid();
begin
    if actor is null then
        raise exception 'Authentication required' using errcode = '42501';
    end if;
    if p_missing is null then
        delete from public.group_tracking_permissions where user_id = actor;
    elsif exists (select 1 from public.group_members where user_id = actor) then
        insert into public.group_tracking_permissions (user_id, missing)
        values (actor, p_missing)
        on conflict (user_id) do update set missing = excluded.missing, updated_at = now();
    end if;
end;
$$;

create or replace function public.get_group_tracking_permissions(p_group_id uuid)
returns table (user_id uuid, missing text[])
language sql
stable
security definer
set search_path = ''
as $$
    select status.user_id, status.missing
    from public.group_tracking_permissions as status
    join public.group_members as member on member.user_id = status.user_id
    where member.group_id = p_group_id
      and status.updated_at >= now() - interval '1 day'
      and cardinality(status.missing) > 0
      and exists (
          select 1 from public.group_members as viewer
          where viewer.group_id = p_group_id and viewer.user_id = auth.uid()
      );
$$;

revoke all on function public.set_group_tracking_permissions(text[]),
    public.get_group_tracking_permissions(uuid) from public, anon, authenticated;
grant execute on function public.set_group_tracking_permissions(text[]),
    public.get_group_tracking_permissions(uuid) to authenticated;

notify pgrst, 'reload schema';
commit;
