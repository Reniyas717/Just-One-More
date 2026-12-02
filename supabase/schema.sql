-- Just One More: Groups & Reels Leaderboard schema with strict Row-Level Security (RLS)
-- Run this in your Supabase project's SQL Editor.
-- Also enable: Authentication -> Providers -> Anonymous Sign-Ins -> Allow anonymous sign-ins.

create table if not exists public.profiles (
    id uuid primary key references auth.users(id) on delete cascade,
    display_name text not null check (char_length(trim(display_name)) between 1 and 24),
    updated_at timestamptz not null default now()
);

create table if not exists public.groups (
    id uuid primary key default gen_random_uuid(),
    name text not null check (char_length(trim(name)) between 1 and 32),
    invite_code text unique not null check (invite_code ~ '^[A-Z0-9]{6}$'),
    created_by uuid not null references auth.users(id) on delete cascade,
    created_at timestamptz not null default now()
);

create table if not exists public.group_members (
    group_id uuid not null references public.groups(id) on delete cascade,
    user_id uuid not null references auth.users(id) on delete cascade,
    role text not null check (role in ('owner', 'member')),
    joined_at timestamptz not null default now(),
    primary key (group_id, user_id)
);

create table if not exists public.daily_stats (
    user_id uuid not null references auth.users(id) on delete cascade,
    day date not null check (day between date '2024-01-01' and (current_date + 1)),
    app text not null check (
        app in ('INSTAGRAM', 'X', 'YOUTUBE', 'TIKTOK', 'SNAPCHAT', 'REDDIT', 'FACEBOOK', 'THREADS')
    ),
    reels_seen bigint not null default 0 check (reels_seen between 0 and 20000),
    time_ms bigint not null default 0 check (time_ms between 0 and 86400000),
    updated_at timestamptz not null default now(),
    primary key (user_id, day, app)
);

create index if not exists idx_group_members_user on public.group_members (user_id);
create index if not exists idx_daily_stats_day_user on public.daily_stats (day, user_id);

-- Security-definer membership helpers (prevent recursive RLS evaluation).
create or replace function public.is_group_member(p_group_id uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select exists (
        select 1
        from public.group_members gm
        where gm.group_id = p_group_id
          and gm.user_id = auth.uid()
    );
$$;

create or replace function public.shares_group_with(p_other_user uuid)
returns boolean
language sql
stable
security definer
set search_path = public
as $$
    select auth.uid() = p_other_user
        or exists (
            select 1
            from public.group_members a
            join public.group_members b on a.group_id = b.group_id
            where a.user_id = auth.uid()
              and b.user_id = p_other_user
        );
$$;

-- Enable strict Row-Level Security on every table.
alter table public.profiles enable row level security;
alter table public.groups enable row level security;
alter table public.group_members enable row level security;
alter table public.daily_stats enable row level security;

alter table public.profiles force row level security;
alter table public.groups force row level security;
alter table public.group_members force row level security;
alter table public.daily_stats force row level security;

-- Lock down table grants: no anonymous access, no direct writes to groups/group_members.
revoke all on public.profiles, public.groups, public.group_members, public.daily_stats from public, anon, authenticated;
grant select, insert, update on public.profiles to authenticated;
grant select on public.groups, public.group_members to authenticated;
grant select, insert, update, delete on public.daily_stats to authenticated;

-- RLS policies: profiles
drop policy if exists profiles_select on public.profiles;
create policy profiles_select on public.profiles
    for select to authenticated
    using (public.shares_group_with(id));

drop policy if exists profiles_insert on public.profiles;
create policy profiles_insert on public.profiles
    for insert to authenticated
    with check (auth.uid() = id);

drop policy if exists profiles_update on public.profiles;
create policy profiles_update on public.profiles
    for update to authenticated
    using (auth.uid() = id)
    with check (auth.uid() = id);

-- RLS policies: groups (only members can view their groups & invite codes)
drop policy if exists groups_select on public.groups;
create policy groups_select on public.groups
    for select to authenticated
    using (public.is_group_member(id));

-- RLS policies: group_members (only members can see fellow members of their groups)
drop policy if exists group_members_select on public.group_members;
create policy group_members_select on public.group_members
    for select to authenticated
    using (public.is_group_member(group_id));

-- RLS policies: daily_stats (write own rows only; read self + shared group members only)
drop policy if exists daily_stats_select on public.daily_stats;
create policy daily_stats_select on public.daily_stats
    for select to authenticated
    using (public.shares_group_with(user_id));

drop policy if exists daily_stats_insert on public.daily_stats;
create policy daily_stats_insert on public.daily_stats
    for insert to authenticated
    with check (auth.uid() = user_id);

drop policy if exists daily_stats_update on public.daily_stats;
create policy daily_stats_update on public.daily_stats
    for update to authenticated
    using (auth.uid() = user_id)
    with check (auth.uid() = user_id);

drop policy if exists daily_stats_delete on public.daily_stats;
create policy daily_stats_delete on public.daily_stats
    for delete to authenticated
    using (auth.uid() = user_id);

-- RPCs for safe group lifecycle & leaderboard aggregation.
create or replace function public.create_group(p_name text)
returns table (id uuid, name text, invite_code text, created_at timestamptz)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid uuid := auth.uid();
    v_clean text := trim(coalesce(p_name, ''));
    v_code text;
    v_group public.groups%rowtype;
    v_attempts int := 0;
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;
    if char_length(v_clean) < 1 or char_length(v_clean) > 32 then
        raise exception 'Group name must be 1 to 32 characters';
    end if;
    if (select count(*) from public.groups g where g.created_by = v_uid) >= 10 then
        raise exception 'Group creation limit reached';
    end if;

    loop
        v_attempts := v_attempts + 1;
        v_code := substr(upper(replace(gen_random_uuid()::text, '-', '')), 1, 6);
        begin
            insert into public.groups (name, invite_code, created_by)
            values (v_clean, v_code, v_uid)
            returning * into v_group;
            exit;
        exception when unique_violation then
            if v_attempts >= 8 then
                raise exception 'Could not allocate invite code';
            end if;
        end;
    end loop;

    insert into public.group_members (group_id, user_id, role)
    values (v_group.id, v_uid, 'owner')
    on conflict do nothing;

    return query select v_group.id, v_group.name, v_group.invite_code, v_group.created_at;
end;
$$;

create or replace function public.join_group(p_invite_code text)
returns table (id uuid, name text, invite_code text, created_at timestamptz)
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid uuid := auth.uid();
    v_code text := upper(trim(coalesce(p_invite_code, '')));
    v_group public.groups%rowtype;
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;
    if v_code !~ '^[A-Z0-9]{6}$' then
        raise exception 'Invite code must be 6 letters or digits';
    end if;

    select * into v_group
    from public.groups g
    where g.invite_code = v_code;

    if not found then
        raise exception 'No group matches that invite code';
    end if;

    insert into public.group_members (group_id, user_id, role)
    values (v_group.id, v_uid, 'member')
    on conflict do nothing;

    return query select v_group.id, v_group.name, v_group.invite_code, v_group.created_at;
end;
$$;

create or replace function public.leave_group(p_group_id uuid)
returns void
language plpgsql
security definer
set search_path = public
as $$
declare
    v_uid uuid := auth.uid();
begin
    if v_uid is null then
        raise exception 'Authentication required';
    end if;

    delete from public.group_members gm
    where gm.group_id = p_group_id
      and gm.user_id = v_uid;

    if not exists (select 1 from public.group_members gm where gm.group_id = p_group_id) then
        delete from public.groups g where g.id = p_group_id;
    end if;
end;
$$;

drop function if exists public.get_group_leaderboard(uuid, date, date);

create or replace function public.get_group_leaderboard(
    p_group_id uuid,
    p_from date,
    p_until date
)
returns table (
    user_id uuid,
    display_name text,
    role text,
    ig_reels_seen bigint,
    yt_shorts_seen bigint,
    x_scrolls_seen bigint,
    reddit_scrolls_seen bigint,
    total_videos_seen bigint,
    total_feed_seen bigint,
    ig_time_ms bigint,
    yt_time_ms bigint,
    total_time_ms bigint,
    all_apps_time_ms bigint,
    last_synced_at timestamptz
)
language plpgsql
stable
security definer
set search_path = public
as $$
begin
    if auth.uid() is null or not public.is_group_member(p_group_id) then
        raise exception 'Not a member of this group';
    end if;

    return query
    select
        gm.user_id,
        coalesce(nullif(trim(p.display_name), ''), 'Member') as display_name,
        gm.role,
        coalesce(sum(ds.reels_seen) filter (where ds.app = 'INSTAGRAM'), 0)::bigint as ig_reels_seen,
        coalesce(sum(ds.reels_seen) filter (where ds.app = 'YOUTUBE'), 0)::bigint as yt_shorts_seen,
        coalesce(sum(ds.reels_seen) filter (where ds.app = 'X'), 0)::bigint as x_scrolls_seen,
        coalesce(sum(ds.reels_seen) filter (where ds.app = 'REDDIT'), 0)::bigint as reddit_scrolls_seen,
        coalesce(sum(ds.reels_seen) filter (where ds.app in ('INSTAGRAM', 'YOUTUBE')), 0)::bigint as total_videos_seen,
        coalesce(sum(ds.reels_seen) filter (where ds.app in ('INSTAGRAM', 'YOUTUBE', 'X', 'REDDIT')), 0)::bigint as total_feed_seen,
        coalesce(sum(ds.time_ms) filter (where ds.app = 'INSTAGRAM'), 0)::bigint as ig_time_ms,
        coalesce(sum(ds.time_ms) filter (where ds.app = 'YOUTUBE'), 0)::bigint as yt_time_ms,
        coalesce(sum(ds.time_ms) filter (where ds.app in ('INSTAGRAM', 'YOUTUBE')), 0)::bigint as total_time_ms,
        coalesce(sum(ds.time_ms), 0)::bigint as all_apps_time_ms,
        max(ds.updated_at) as last_synced_at
    from public.group_members gm
    left join public.profiles p on p.id = gm.user_id
    left join public.daily_stats ds
        on ds.user_id = gm.user_id
       and ds.day between p_from and p_until
    where gm.group_id = p_group_id
    group by gm.user_id, p.display_name, gm.role
    order by total_videos_seen desc, total_feed_seen desc, all_apps_time_ms desc, display_name asc;
end;
$$;

revoke all on function public.is_group_member(uuid) from public, anon, authenticated;
revoke all on function public.shares_group_with(uuid) from public, anon, authenticated;
revoke all on function public.create_group(text) from public, anon;
revoke all on function public.join_group(text) from public, anon;
revoke all on function public.leave_group(uuid) from public, anon;
revoke all on function public.get_group_leaderboard(uuid, date, date) from public, anon;

grant execute on function public.is_group_member(uuid) to authenticated;
grant execute on function public.shares_group_with(uuid) to authenticated;
grant execute on function public.create_group(text) to authenticated;
grant execute on function public.join_group(text) to authenticated;
grant execute on function public.leave_group(uuid) to authenticated;
grant execute on function public.get_group_leaderboard(uuid, date, date) to authenticated;
