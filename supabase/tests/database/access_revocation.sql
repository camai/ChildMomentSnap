begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
set local plpgsql.check_asserts = on;
select no_plan();

create function pg_temp.rid(n integer) returns uuid language sql immutable strict as $$
    select ('d0410000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
create function pg_temp.login(n integer) returns void language plpgsql as $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.rid(n)::text, true);
    perform set_config('request.jwt.claims', jsonb_build_object(
        'sub', pg_temp.rid(n), 'role', 'authenticated'
    )::text, true);
end;
$$;
create function pg_temp.scope() returns bigint language sql as $$
    select (public.family_state()->>'scope_version')::bigint
$$;
create function pg_temp.accept_new(n integer) returns uuid language plpgsql as $$
declare
    invitation jsonb;
    pending jsonb;
begin
    perform pg_temp.login(1);
    invitation := public.family_invite(pg_temp.rid(10), pg_temp.scope(), 'guardian');
    perform pg_temp.login(n);
    pending := public.family_accept(invitation->>'code');
    assert pending->>'join_status' = 'accepted' and pending->>'family_id' is null;
    assert pending->>'join_reference' = left(invitation->>'id', 8);
    assert pending->'children' = '[]' and pending->'members' = '[]' and pending->'invites' = '[]';
    return (invitation->>'id')::uuid;
end;
$$;

insert into auth.users(id, email_confirmed_at)
    select pg_temp.rid(n), now() from generate_series(1, 7) n;
insert into family_private.profiles(user_id, display_name)
    select pg_temp.rid(n), '보호자' || case when n = 4 then 3 else n end from generate_series(1, 7) n;
insert into family_private.families(id) values (pg_temp.rid(10));
insert into family_private.members(user_id, family_id, role)
    select pg_temp.rid(n), pg_temp.rid(10), case when n = 1 then 'admin' else 'guardian' end
    from generate_series(1, 6) n;
insert into family_private.children(id, family_id, nickname) values (pg_temp.rid(20), pg_temp.rid(10), '첫째');

select is(has_function_privilege(r, 'public.family_state()', 'execute'), r = 'authenticated',
    r || ' public state permissions') from unnest(array['anon','authenticated','service_role']) r;
select ok(not has_function_privilege(r, 'family_private.family_member(uuid,text)', 'execute')
    and not has_function_privilege(r, 'family_private.ensure_free_account(uuid)', 'execute')
    and not has_column_privilege(r, 'family_private.profiles', 'access_revoked', 'SELECT,UPDATE'),
    r || ' cannot inspect or edit the private notice') from unnest(array['anon','authenticated','service_role']) r;

set local role authenticated;
do $$
begin
    perform pg_temp.login(1);
    perform public.family_member(pg_temp.rid(10), pg_temp.scope(), pg_temp.rid(3), 'viewer');
    perform pg_temp.login(3);
    assert public.family_state()->>'role' = 'viewer';
end;
$$;
reset role;
select is(public.family_state()->>'join_status', null::text, 'a role change is not a removal');
select throws_ok($q$select public.family_member(pg_temp.rid(10), pg_temp.scope(), pg_temp.rid(4), 'remove')$q$,
    '42501', 'forbidden', 'a viewer cannot remove another family member');
select is((select count(*) from family_private.profiles where access_revoked), 0::bigint,
    'failed removal and role changes leave all notices unset');

set local role authenticated;
do $$
begin
    perform pg_temp.login(1);
    for n in 3..5 loop
        perform public.family_member(pg_temp.rid(10), pg_temp.scope(), pg_temp.rid(n), 'remove');
    end loop;
    assert public.family_state()->>'join_status' is null;
    perform pg_temp.login(7);
    assert public.family_state()->>'join_status' is null;
    perform pg_temp.login(3);
    assert public.family_state()->>'join_status' = 'revoked';
end;
$$;
reset role;
select is(public.family_state(), jsonb_build_object(
    'user_id', pg_temp.rid(3), 'profile', jsonb_build_object('display_name','보호자3'),
    'family_id', null, 'role', null, 'join_status', 'revoked', 'scope_version', 0,
    'pending_transfer_to', null, 'diary_count', 0, 'children', '[]'::jsonb,
    'members', '[]'::jsonb, 'invites', '[]'::jsonb
), 'only the removed account sees its own notice with no former family or child data');
select throws_ok('select public.family_diaries(pg_temp.rid(10))', '42501', 'forbidden',
    'the notice does not restore read access');
select throws_ok($q$select public.family_accept('invalid')$q$, 'P0001', 'invite_invalid',
    'invalid invitation rejected');
select throws_ok('select public.family_create(array[]::text[])', 'P0001', 'child_required',
    'incomplete family creation rejected');
select is(public.family_state()->>'join_status', 'revoked', 'failed attempts preserve the notice');

-- Two applicants share a display name. Fixed invitation IDs make the prefixes
-- deterministic. The first cancelled invitation will outlast a later rejoin.
insert into family_private.invites(id, family_id, code_hash, role, expires_at) values
    ('00b1cef3-0000-4000-8000-000000000001', pg_temp.rid(10),
        sha256(convert_to(repeat('a', 32), 'UTF8')), 'guardian', now() + interval '48 hours'),
    ('bcde4123-0000-4000-8000-000000000002', pg_temp.rid(10),
        sha256(convert_to(repeat('b', 32), 'UTF8')), 'guardian', now() + interval '24 hours');
set local role authenticated;
do $$
begin
    perform pg_temp.login(3);
    perform public.family_accept(repeat('a', 32));
end;
$$;
reset role;
select is(public.family_state(), jsonb_build_object(
    'user_id', pg_temp.rid(3), 'profile', jsonb_build_object('display_name','보호자3'),
    'family_id', null, 'role', null, 'join_status', 'accepted', 'join_reference', '00b1cef3',
    'scope_version', 0, 'pending_transfer_to', null, 'diary_count', 0,
    'children', '[]'::jsonb, 'members', '[]'::jsonb, 'invites', '[]'::jsonb
), 'first applicant sees their own eight characters, including leading zeros, without family details');
set local role authenticated;
do $$
begin
    perform pg_temp.login(4);
    perform public.family_accept(repeat('b', 32));
end;
$$;
reset role;
select is(public.family_state(), jsonb_build_object(
    'user_id', pg_temp.rid(4), 'profile', jsonb_build_object('display_name','보호자3'),
    'family_id', null, 'role', null, 'join_status', 'accepted', 'join_reference', 'bcde4123',
    'scope_version', 0, 'pending_transfer_to', null, 'diary_count', 0,
    'children', '[]'::jsonb, 'members', '[]'::jsonb, 'invites', '[]'::jsonb
), 'second applicant with the same name sees only their own reference');
do $$ begin perform pg_temp.login(7); end $$;
select ok(not (public.family_state() ? 'join_reference'), 'unrelated accounts see no reference');
do $$ begin perform pg_temp.login(1); end $$;
select is((select jsonb_agg(jsonb_build_array(i->>'display_name', left(i->>'id', 8)) order by i->>'id')
    from jsonb_array_elements(public.family_state()->'invites') i),
    '[["보호자3","00b1cef3"],["보호자3","bcde4123"]]'::jsonb,
    'the admin can match both applicants using the existing invitation IDs');
select ok(not (public.family_state() ? 'join_reference'), 'admin has no extra top-level reference');
set local role authenticated;
do $$
begin
    perform pg_temp.login(1);
    perform public.family_cancel('00b1cef3-0000-4000-8000-000000000001');
    perform pg_temp.login(3);
end;
$$;
reset role;
select is(public.family_state()->>'join_status', 'cancelled', 'a new pending invitation supersedes the removal');
select ok(not (public.family_state() ? 'join_reference'), 'cancellation removes the reference');
set local role authenticated;
do $$ begin perform pg_temp.login(4); end $$;
reset role;
select is(public.family_state()->>'join_reference', 'bcde4123', 'the other applicant still sees their reference');
update family_private.invites set expires_at = now() - interval '1 second' where accepted_by = pg_temp.rid(4);
select is(public.family_state()->>'join_status', 'expired', 'a new expired invitation supersedes the removal');
select ok(not (public.family_state() ? 'join_reference'), 'expiry removes the reference');

-- A cancelled invitation still has the later scheduled expiry. Simulate the
-- active, earlier-issued invitation ending after that cancellation.
set local role authenticated;
do $$ begin perform pg_temp.accept_new(3); end $$;
reset role;
update family_private.invites set cancelled_at = now() - interval '2 minutes'
    where id = '00b1cef3-0000-4000-8000-000000000001';
update family_private.invites set expires_at = now() - interval '1 minute'
    where accepted_by = pg_temp.rid(3) and cancelled_at is null;
select is(public.family_state()->>'join_status', 'expired', 'last actual expiry supersedes an earlier cancellation');
select ok(not (public.family_state() ? 'join_reference'), 'no pending reference after both invitations end');
update family_private.invites set cancelled_at = now()
    where accepted_by = pg_temp.rid(3) and expires_at < now();
select is(public.family_state()->>'join_status', 'expired', 'cancelling an expired invite cannot change its outcome');

set local role authenticated;
do $$
declare
    invitation uuid := pg_temp.accept_new(3);
begin
    perform pg_temp.login(1);
    perform public.family_approve(invitation, pg_temp.scope());
    perform pg_temp.login(3);
end;
$$;
reset role;
select is(public.family_state()->>'role', 'guardian', 'reapproval restores only the newly granted role');
select is(public.family_state()->>'join_status', null::text, 'no removal notice after reapproval');
select ok(not (public.family_state() ? 'join_reference'), 'approval removes the reference');
select is((select access_revoked from family_private.profiles where user_id = pg_temp.rid(3)),
    false, 'the completed rejoin cleared the notice');

set local role authenticated;
do $$ begin perform public.family_leave(pg_temp.rid(10), pg_temp.scope(), false); end $$;
reset role;
select is(public.family_state()->>'join_status', null::text, 'leaving after approval does not revive older invitations');
set local role authenticated;
do $$
declare
    invitation uuid := pg_temp.accept_new(3);
begin
    perform pg_temp.login(1);
    perform public.family_approve(invitation, pg_temp.scope());
end;
$$;
reset role;

set local role authenticated;
do $$
begin
    perform pg_temp.login(5);
    assert public.family_delete_account(null, 0, true, false)->>'status' = 'requested';
end;
$$;
reset role;
select ok(not exists(select 1 from family_private.profiles where user_id = pg_temp.rid(5)),
    'account deletion erases the notice with the profile');
select throws_ok('select public.family_state()', '42501', 'forbidden', 'a deleted account cannot read its old status');

set local role authenticated;
do $$
begin
    perform pg_temp.login(6);
    perform public.family_leave(pg_temp.rid(10), pg_temp.scope(), false);
end;
$$;
reset role;
select is(public.family_state()->>'join_status', null::text, 'voluntary departure is not a removal');

-- The original admin has no invite row. The successor can still remove them.
set local role authenticated;
do $$
begin
    perform pg_temp.login(1);
    perform public.family_transfer(pg_temp.rid(10), pg_temp.scope(), pg_temp.rid(2));
    perform pg_temp.login(2);
    perform public.family_accept_transfer(pg_temp.rid(10), pg_temp.scope());
    perform public.family_member(pg_temp.rid(10), pg_temp.scope(), pg_temp.rid(1), 'remove');
    perform pg_temp.login(1);
end;
$$;
reset role;
select is(public.family_state()->>'join_status', 'revoked', 'removed founder also sees a notice');
set local role authenticated;
do $$
declare
    other uuid := (public.family_create(array['둘째'])->>'family_id')::uuid;
begin
    perform public.family_leave(other, pg_temp.scope(), true);
end;
$$;
reset role;
select is(public.family_state()->>'join_status', null::text, 'creating a new family cleared the previous notice');
set local role authenticated;
do $$
begin
    perform pg_temp.login(2);
    perform public.family_leave(pg_temp.rid(10), pg_temp.scope(), true);
    perform pg_temp.login(3);
end;
$$;
reset role;
select is(public.family_state()->>'join_status', null::text, 'closing the whole family is not a targeted removal');

select * from finish();
rollback;
