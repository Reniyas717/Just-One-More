begin;

create or replace function public.leave_group(p_group_id uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
    actor uuid := auth.uid();
    actor_role text;
    successor uuid;
begin
    if actor is null then
        raise exception 'Authentication required' using errcode = '42501';
    end if;

    perform 1 from public.groups where id = p_group_id for update;
    if not found then
        return;
    end if;

    select role into actor_role
    from public.group_members
    where group_id = p_group_id and user_id = actor;
    if not found then
        return;
    end if;

    if actor_role = 'owner' then
        select user_id into successor
        from public.group_members
        where group_id = p_group_id and user_id <> actor
        order by joined_at, user_id
        limit 1;

        if successor is null then
            raise exception 'Use Delete group to close a group you host alone.'
                using errcode = 'P0001';
        end if;

        update public.group_members set role = 'owner'
        where group_id = p_group_id and user_id = successor;
        update public.groups set created_by = successor where id = p_group_id;
    end if;

    delete from public.group_members
    where group_id = p_group_id and user_id = actor;
end;
$$;

create or replace function public.delete_group(p_group_id uuid)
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

    perform 1 from public.groups where id = p_group_id for update;
    if not found then
        return;
    end if;

    if not exists (
        select 1 from public.group_members
        where group_id = p_group_id and user_id = actor and role = 'owner'
    ) then
        raise exception 'Only the group host can delete this group.'
            using errcode = '42501';
    end if;

    delete from public.groups where id = p_group_id;
end;
$$;

revoke all on function public.leave_group(uuid), public.delete_group(uuid)
from public, anon, authenticated;
grant execute on function public.leave_group(uuid), public.delete_group(uuid)
to authenticated;

notify pgrst, 'reload schema';
commit;
