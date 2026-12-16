-- A confirmation on one device must not close a different family on another device.
-- Only the scoped signatures remain exposed by PostgREST.
drop function public.family_leave(boolean);
drop function public.family_delete_account(boolean, boolean);

create function public.family_leave(p_family_id uuid, p_scope_version bigint, p_close boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(expected_id => p_family_id);
begin
    if p_family_id is distinct from fid then raise exception 'scope_changed'; end if;
    perform family_private.check_scope(fid, p_scope_version);
    perform family_private.leave_space(fid, family_private.actor(), p_close);
    return public.family_state();
end;
$$;

create function public.family_delete_account(
    p_family_id uuid, p_scope_version bigint, p_confirm boolean, p_close boolean default false
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
    fid uuid;
begin
    if me is null then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_confirm is not true then raise exception 'confirmation_required'; end if;
    select family_id into fid from family_private.members where user_id = me;
    if fid is distinct from p_family_id then raise exception 'scope_changed'; end if;
    if fid is not null then
        perform family_private.lock_family(expected_id => p_family_id);
        perform family_private.check_scope(fid, p_scope_version);
    elsif p_scope_version is distinct from 0 or p_close is not false then
        raise exception 'scope_changed';
    end if;
    perform 1 from family_private.profiles where user_id = me for update;
    if fid is distinct from (select family_id from family_private.members where user_id = me) then
        raise exception 'scope_changed';
    end if;
    if fid is not null then perform family_private.leave_space(fid, me, p_close); end if;
    insert into family_private.deletion_requests(user_id) values (me);
    delete from family_private.profiles where user_id = me;
    return jsonb_build_object('status', 'requested');
end;
$$;

-- A stale device must not invite into or change the membership of a new family with the same version.
alter function public.family_invite(bigint,text) set schema family_private;
alter function public.family_add_child(text) set schema family_private;
alter function public.family_member(uuid,text) set schema family_private;
alter function public.family_transfer(uuid) set schema family_private;
alter function public.family_accept_transfer() set schema family_private;
revoke all on function family_private.family_invite, family_private.family_add_child,
    family_private.family_member, family_private.family_transfer, family_private.family_accept_transfer
    from public, anon, authenticated, service_role;

create function family_private.confirm_membership(fid uuid, expected bigint, roles text[])
returns void language plpgsql set search_path = '' as $$
begin
    if fid is null then raise exception 'scope_changed'; end if;
    perform family_private.lock_family(roles, fid);
    perform family_private.check_scope(fid, expected);
end;
$$;
revoke all on function family_private.confirm_membership from public, anon, authenticated, service_role;

create function public.family_invite(p_family_id uuid, p_scope_version bigint, p_role text default 'viewer')
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    perform family_private.confirm_membership(p_family_id,p_scope_version,array['admin']);
    return family_private.family_invite(p_scope_version,p_role);
end;
$$;
create function public.family_add_child(p_family_id uuid, p_scope_version bigint, p_nickname text)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    perform family_private.confirm_membership(p_family_id,p_scope_version,array['admin']);
    return family_private.family_add_child(p_nickname);
end;
$$;
create function public.family_member(p_family_id uuid, p_scope_version bigint, p_user_id uuid, p_role text)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    perform family_private.confirm_membership(p_family_id,p_scope_version,array['admin']);
    return family_private.family_member(p_user_id,p_role);
end;
$$;
create function public.family_transfer(p_family_id uuid, p_scope_version bigint, p_user_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    perform family_private.confirm_membership(p_family_id,p_scope_version,array['admin']);
    return family_private.family_transfer(p_user_id);
end;
$$;
create function public.family_accept_transfer(p_family_id uuid, p_scope_version bigint)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    perform family_private.confirm_membership(p_family_id,p_scope_version,array['guardian']);
    return family_private.family_accept_transfer();
end;
$$;
revoke all on function public.family_leave, public.family_delete_account, public.family_invite,
    public.family_add_child, public.family_member, public.family_transfer, public.family_accept_transfer
    from public, anon, authenticated, service_role;
grant execute on function public.family_leave, public.family_delete_account, public.family_invite,
    public.family_add_child, public.family_member, public.family_transfer, public.family_accept_transfer
    to authenticated;
