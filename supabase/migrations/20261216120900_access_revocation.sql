-- A former member can learn why access ended without storing a family identifier.
-- Older departures have no reliable cause and must not be labelled as removals.
alter table family_private.profiles
    add column access_revoked boolean not null default false;

-- Project the notice and the pending invitation in the same snapshot as
-- family_state's existing access checks. The public RPC keeps its original grants.
create or replace function public.family_state()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
    fid uuid;
    my_role text;
    profile jsonb;
    revoked boolean;
    pending text;
    pending_reference text;
begin
    if me is null then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    select jsonb_build_object('display_name', display_name), access_revoked
        into profile, revoked from family_private.profiles where user_id = me;
    select family_id, role into fid, my_role from family_private.members where user_id = me;
    if fid is null then
        if revoked then
            pending := 'revoked';
        else
            -- Prefer an active acceptance. Otherwise use the last actual outcome,
            -- including approvals so a voluntary departure cannot revive old notices.
            select case when approved_at is not null then null
                        when cancelled_at < expires_at then 'cancelled'
                        when expires_at <= now() then 'expired' else 'accepted' end,
                   left(id::text, 8)
              into pending, pending_reference from family_private.invites
              where accepted_by = me
              order by (approved_at is null and cancelled_at is null and expires_at > now()) desc,
                       least(approved_at, cancelled_at, expires_at) desc,
                       (approved_at is not null) desc, id
              limit 1;
        end if;
    end if;

    return jsonb_build_object(
        'user_id', me, 'profile', profile,
        'family_id', fid, 'role', my_role, 'join_status', pending,
        'scope_version', coalesce((select scope_version from family_private.families where id = fid), 0),
        'pending_transfer_to', (select pending_transfer_to from family_private.families
            where id = fid and (my_role = 'admin' or pending_transfer_to = me)),
        'diary_count', (select count(*) from family_private.diaries d
            where d.family_id = fid and d.deleted_at is null
              and (my_role = 'admin' or not family_private.blocked(me, d.author_id))),
        'children', coalesce((
            select jsonb_agg(jsonb_build_object('id', id, 'nickname', nickname) order by nickname, id)
            from family_private.children where family_id = fid
        ), '[]'::jsonb),
        'members', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', m.user_id, 'display_name', p.display_name, 'role', m.role,
                'blocked', exists(select 1 from family_private.blocks b
                    where b.user_id = me and b.other_id = m.user_id)
            ) order by m.role, m.joined_at, m.user_id)
            from family_private.members m join family_private.profiles p using (user_id)
            where m.family_id = fid
        ), '[]'::jsonb),
        'invites', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', i.id, 'role', i.role, 'expires_at', i.expires_at,
                'status', case when i.expires_at <= now() then 'expired'
                    when i.accepted_by is null then 'issued' else 'accepted' end,
                'display_name', case when i.expires_at > now() then p.display_name end
            ) order by i.expires_at, i.id)
            from family_private.invites i left join family_private.profiles p on p.user_id = i.accepted_by
            where my_role = 'admin' and i.family_id = fid and i.approved_at is null
              and i.cancelled_at is null and i.expires_at > now() - interval '24 hours'
        ), '[]'::jsonb)
    ) || case when pending = 'accepted' then jsonb_build_object('join_reference', pending_reference)
              else '{}'::jsonb end;
end;
$$;

-- Only an administrator removing another member sets the notice. The shared
-- detach helper is also called for voluntary departures and account deletion.
create or replace function public.family_member(
    p_family_id uuid, p_scope_version bigint, p_user_id uuid, p_role text
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    result jsonb;
begin
    perform family_private.confirm_membership(p_family_id, p_scope_version, array['admin']);
    result := family_private.family_member(p_user_id, p_role);
    if p_role = 'remove' then
        update family_private.profiles set access_revoked = true where user_id = p_user_id;
    end if;
    return result;
end;
$$;

-- Both accepting an invitation and starting a family lock this profile. A
-- failed attempt rolls back the notice change with the rest of the transaction.
create or replace function family_private.ensure_free_account(me uuid)
returns void language plpgsql set search_path = '' as $$
begin
    perform 1 from family_private.profiles where user_id = me for update;
    if not found or exists (select 1 from family_private.members where user_id = me) then
        raise exception 'already_connected';
    end if;
    if exists (select 1 from family_private.invites where accepted_by = me
            and cancelled_at is null and approved_at is null and expires_at > clock_timestamp()) then
        raise exception 'approval_pending';
    end if;
    update family_private.profiles set access_revoked = false where user_id = me and access_revoked;
end;
$$;
