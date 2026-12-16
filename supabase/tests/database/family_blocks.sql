begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
set local plpgsql.check_asserts = on;
select no_plan();

create function pg_temp.bid(n integer) returns uuid language sql immutable strict as $$
    select ('b10c0000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
create function pg_temp.login(n integer) returns void language plpgsql as $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.bid(n)::text, true);
    perform set_config('request.jwt.claims', jsonb_build_object(
        'sub', pg_temp.bid(n), 'role', 'authenticated'
    )::text, true);
end;
$$;
create function pg_temp.scope() returns bigint language sql as $$
    select (public.family_state()->>'scope_version')::bigint
$$;
create function pg_temp.rejoin(n integer) returns void language plpgsql as $$
declare
    invitation jsonb;
    pending jsonb;
begin
    perform pg_temp.login(1);
    invitation := public.family_invite(pg_temp.bid(10), pg_temp.scope(), 'guardian');
    perform pg_temp.login(n);
    pending := public.family_accept(invitation->>'code');
    assert pending->>'join_status' = 'accepted' and pending->>'family_id' is null;
    perform pg_temp.login(1);
    perform public.family_approve((invitation->>'id')::uuid, pg_temp.scope());
    perform pg_temp.login(n);
    assert public.family_state()->>'role' = 'guardian';
end;
$$;

-- Storage fixtures contain only object metadata and roll back with the test.
create function pg_temp.path(n integer, filename text) returns text language sql immutable as $$
    select concat_ws('/', pg_temp.bid(10), pg_temp.bid(n), pg_temp.bid(n + 100), pg_temp.bid(n + 200), filename)
$$;
create function pg_temp.publish(n integer) returns void language plpgsql as $$
begin
    perform set_config('storage.operation', 'storage.object.upload', true);
    insert into storage.objects(bucket_id, name, owner_id) values
        ('family-photos', pg_temp.path(n, 'photo.jpg'), auth.uid()::text),
        ('family-photos', pg_temp.path(n, 'thumb.jpg'), auth.uid()::text);
    perform public.family_save(pg_temp.bid(10), pg_temp.scope(), pg_temp.bid(n + 100),
        pg_temp.bid(n + 200), 0, '2026-12-14', 1234, '기존 일기 ' || n, array[pg_temp.bid(20)],
        pg_temp.path(n, 'photo.jpg'), pg_temp.path(n, 'thumb.jpg'));
    perform set_config('storage.operation', 'storage.object.get_authenticated', true);
end;
$$;
create function pg_temp.photos(n integer) returns bigint language sql as $$
    select count(*) from storage.objects where bucket_id = 'family-photos'
        and name in (pg_temp.path(n, 'photo.jpg'), pg_temp.path(n, 'thumb.jpg'))
$$;
create function pg_temp.own_block(n integer) returns boolean language sql as $$
    select (member->>'blocked')::boolean from jsonb_array_elements(public.family_state()->'members') member
        where member->>'id' = pg_temp.bid(n)::text
$$;

insert into auth.users(id, email_confirmed_at) select pg_temp.bid(n), now() from generate_series(1, 3) n;
insert into family_private.profiles(user_id, display_name)
    select pg_temp.bid(n), '가족' || n from generate_series(1, 3) n;
insert into family_private.families(id) values (pg_temp.bid(10));
insert into family_private.members(user_id, family_id, role) values
    (pg_temp.bid(1), pg_temp.bid(10), 'admin'),
    (pg_temp.bid(2), pg_temp.bid(10), 'guardian'),
    (pg_temp.bid(3), pg_temp.bid(10), 'guardian');
insert into family_private.children(id, family_id, nickname) values (pg_temp.bid(20), pg_temp.bid(10), '별이');

-- Guardian 2 blocks guardian 3. Leaving and accepting another invitation
-- must not restore access to the existing diary or to known photo paths.
set local role authenticated;
do $$
begin
    perform pg_temp.login(2);
    perform pg_temp.publish(2);
    perform pg_temp.login(3);
    assert pg_temp.photos(2) = 2 and public.family_diaries(pg_temp.bid(10))#>>'{0,content}' = '기존 일기 2';
    perform pg_temp.login(2);
    perform public.family_block(pg_temp.bid(3), true);
    perform pg_temp.login(3);
    assert pg_temp.photos(2) = 0;
    perform public.family_leave(pg_temp.bid(10), pg_temp.scope(), false);
end;
$$;
reset role;
select ok(family_private.blocked(pg_temp.bid(2), pg_temp.bid(3)), 'target departure preserves the block');
select throws_ok('select public.family_diaries(pg_temp.bid(10))', '42501', 'forbidden', 'no access after leaving');
set local role authenticated;
do $$
begin
    perform pg_temp.rejoin(3);
    assert pg_temp.photos(2) = 0;
    perform public.family_block(pg_temp.bid(2), false);
    assert pg_temp.photos(2) = 0;
end;
$$;
reset role;
select is(public.family_diaries(pg_temp.bid(10)), '[]'::jsonb, 'reapproved target cannot read the original diary');
select is(public.family_state()->>'diary_count', '0', 'blocked diaries excluded from the guardian count');
select is(pg_temp.own_block(2), false, 'the target is not shown a block they did not create');
select throws_ok('select public.family_hide(pg_temp.bid(102),true)', '42501', 'forbidden', 'known ID cannot bypass block');
select ok(family_private.blocked(pg_temp.bid(2), pg_temp.bid(3)), 'target cannot remove the other direction');

-- Guardian 3 publishes while blocked. Guardian 2 now leaves and rejoins.
set local role authenticated;
do $$
begin
    perform pg_temp.publish(3);
    perform pg_temp.login(1);
    assert jsonb_array_length(public.family_diaries(pg_temp.bid(10))) = 2;
    assert pg_temp.photos(2) = 2 and pg_temp.photos(3) = 2;
    perform pg_temp.login(2);
    assert pg_temp.photos(3) = 0 and pg_temp.own_block(3);
    perform public.family_leave(pg_temp.bid(10), pg_temp.scope(), false);
end;
$$;
reset role;
select ok(family_private.blocked(pg_temp.bid(3), pg_temp.bid(2)), 'blocker departure also preserves the block');
set local role authenticated;
do $$
begin
    perform pg_temp.rejoin(2);
    assert pg_temp.photos(3) = 0;
end;
$$;
reset role;
select is(pg_temp.own_block(3), true, 'blocker can still see and manage the block after reapproval');
select is(public.family_diaries(pg_temp.bid(10)), '[]'::jsonb, 'reapproved blocker cannot see the other diary');
set local role authenticated;
do $$
begin
    perform public.family_block(pg_temp.bid(3), false);
    assert pg_temp.photos(3) = 2 and pg_temp.photos(2) = 0;
end;
$$;
reset role;
select is(pg_temp.own_block(3), false, 'explicit unblock clears the preference');
select is(public.family_diaries(pg_temp.bid(10))#>>'{0,content}', '기존 일기 3', 'existing diary accessible after unblock');
select is(jsonb_array_length(public.family_diaries(pg_temp.bid(10))), 1, 'departed author copy remains retired');
select ok(not family_private.blocked(pg_temp.bid(2), pg_temp.bid(3)), 'both directions accessible after release');

-- Removal by an admin is another way to leave. Deleting a profile, in
-- contrast, must erase both its incoming and outgoing blocks.
set local role authenticated;
do $$
begin
    perform public.family_block(pg_temp.bid(3), true);
    perform public.family_block(pg_temp.bid(1), true);
    perform pg_temp.login(3);
    perform public.family_block(pg_temp.bid(2), true);
    perform pg_temp.login(1);
    perform public.family_member(pg_temp.bid(10), pg_temp.scope(), pg_temp.bid(3), 'remove');
end;
$$;
reset role;
select is((select count(*) from family_private.blocks where user_id = pg_temp.bid(3)
    or other_id = pg_temp.bid(3)), 2::bigint, 'admin removal preserves both independent preferences');
do $$ begin perform pg_temp.login(3); end $$;
select is(public.family_delete_account(null, 0, true, false)->>'status', 'requested', 'detached account deleted');
select is((select count(*) from family_private.blocks where user_id = pg_temp.bid(3)
    or other_id = pg_temp.bid(3)), 0::bigint, 'deleting either endpoint removes the block');
select ok(family_private.blocked(pg_temp.bid(2), pg_temp.bid(1)), 'unrelated block retained');
do $$ begin perform pg_temp.login(2); end $$;
select is(public.family_delete_account(pg_temp.bid(10), pg_temp.scope(), true, false)->>'status',
    'requested', 'current member account deleted');
select ok(not family_private.blocked(pg_temp.bid(1), pg_temp.bid(2)), 'blocker account deletion clears the remaining pair');
select * from finish();
rollback;
