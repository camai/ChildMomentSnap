-- Only metadata is inserted into Storage for this transaction. No external files.
begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
set local plpgsql.check_asserts = on;
select no_plan();

create function pg_temp.wid(n integer) returns uuid language sql immutable strict as $$
    select ('a1c30000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
create function pg_temp.login(n integer) returns void language plpgsql as $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.wid(n)::text, true);
    perform set_config('request.jwt.claims', jsonb_build_object(
        'sub', pg_temp.wid(n), 'role', 'authenticated'
    )::text, true);
end;
$$;
create function pg_temp.object_path(item integer, req integer, filename text)
returns text language sql immutable as $$
    select pg_temp.wid(10)::text || '/' || pg_temp.wid(1)::text || '/' ||
        pg_temp.wid(item)::text || '/' || pg_temp.wid(req)::text || '/' || filename
$$;
create function pg_temp.withdraw(item integer, req integer, family integer default 10)
returns jsonb language sql as $$
    select public.family_withdraw(pg_temp.wid(family), pg_temp.wid(item), pg_temp.wid(req))
$$;
create function pg_temp.save_entry(item integer, req integer, rev bigint, photos boolean default false)
returns jsonb language sql as $$
    select public.family_save(
        pg_temp.wid(10), (public.family_state()->>'scope_version')::bigint,
        pg_temp.wid(item), pg_temp.wid(req), rev, '2024-02-29', 1711000000000,
        case when rev = 0 then '처음 글' else '다른 기기의 수정본' end,
        array[pg_temp.wid(20)],
        case when photos then pg_temp.object_path(item, req, 'photo.jpg') end,
        case when photos then pg_temp.object_path(item, req, 'thumb.jpg') end
    )
$$;

insert into auth.users(id, email_confirmed_at)
select pg_temp.wid(n), now() from generate_series(1, 4) n;
insert into family_private.profiles(user_id, display_name)
select pg_temp.wid(n), '가족' || n from generate_series(1, 4) n;
insert into family_private.families(id) values (pg_temp.wid(10)), (pg_temp.wid(11));
insert into family_private.members(user_id, family_id, role) values
    (pg_temp.wid(1), pg_temp.wid(10), 'guardian'),
    (pg_temp.wid(2), pg_temp.wid(10), 'admin'),
    (pg_temp.wid(3), pg_temp.wid(10), 'viewer'),
    (pg_temp.wid(4), pg_temp.wid(11), 'admin');
insert into family_private.children(id, family_id, nickname) values (pg_temp.wid(20), pg_temp.wid(10), '별이');
insert into storage.objects(bucket_id, name, owner_id) values
    ('family-photos', pg_temp.object_path(30, 101, 'photo.jpg'), pg_temp.wid(1)::text),
    ('family-photos', pg_temp.object_path(31, 201, 'photo.jpg'), pg_temp.wid(1)::text),
    ('family-photos', pg_temp.object_path(31, 201, 'thumb.jpg'), pg_temp.wid(1)::text);

select ok(not has_function_privilege('anon', 'public.family_withdraw(uuid,uuid,uuid)', 'execute'),
    'anonymous callers cannot withdraw');
select ok(not has_function_privilege('service_role', 'public.family_withdraw(uuid,uuid,uuid)', 'execute'),
    'withdrawal requires a user session');
select ok(has_function_privilege('authenticated', 'public.family_withdraw(uuid,uuid,uuid)', 'execute'),
    'authenticated callers can reach the RPC');

do $$ begin perform pg_temp.login(1); end $$;
select throws_ok('select pg_temp.withdraw(null,102)', 'P0001', 'invalid_request', 'null ID never retires all diaries');
select throws_ok('select pg_temp.withdraw(30,null)', 'P0001', 'invalid_request', 'request ID is mandatory');
select throws_ok('select pg_temp.withdraw(30,102,null)', 'P0001', 'invalid_request', 'family ID is mandatory');

-- Withdrawal reached the server first. The late create must fail even on retry.
set local role authenticated;
do $$
declare
    response jsonb := pg_temp.withdraw(30, 102);
begin
    assert response = jsonb_build_object('id', pg_temp.wid(30), 'revision', 1, 'deleted', true);
    assert response = pg_temp.withdraw(30, 102);
    assert response = pg_temp.withdraw(30, 103);
end;
$$;
reset role;
select is(public.family_state()->>'scope_version', '1', 'no visible change to the family');
select is(public.family_diaries(pg_temp.wid(10)), '[]'::jsonb, 'tombstone never enters the album');
select is((select count(*) from family_private.diaries where id = pg_temp.wid(30) and
    author_id = pg_temp.wid(1) and deleted_at is not null and revision = 1), 1::bigint,
    'replayed withdrawal created only one tombstone');
select ok(not family_private.may_upload(pg_temp.object_path(30,101,'thumb.jpg')), 'late upload refused');
select ok(exists (select 1 from family_private.photo_purge where path = pg_temp.object_path(30,101,'photo.jpg')),
    'unpublished upload is queued for cleanup');
select throws_ok('select pg_temp.save_entry(30,101,0)', 'P0001', 'deleted', 'late creation cannot resurrect a cancelled share');
select throws_ok('select pg_temp.withdraw(31,102)', 'P0001', 'request_reused', 'one UUID cannot cancel two diaries');
select throws_ok('select pg_temp.save_entry(31,103,0)', 'P0001', 'request_reused', 'a withdrawal UUID cannot create a diary');
select ok(not exists (select 1 from family_private.diaries where id = pg_temp.wid(31)), 'failed requests made no tombstone');

-- The initial create committed and its response was lost.
select is(pg_temp.save_entry(31,201,0,true)->>'revision', '1', 'the first share is visible');
select throws_ok('select pg_temp.withdraw(31,201)', 'P0001', 'request_reused', 'withdrawal requires a new request UUID');
do $$ begin perform pg_temp.login(2); end $$;
select throws_ok('select pg_temp.withdraw(31,202)', '42501', 'forbidden', 'admin cannot withdraw a guardian diary');
do $$ begin perform pg_temp.login(3); perform public.family_hide(pg_temp.wid(31), true); end $$;
select throws_ok('select pg_temp.withdraw(32,302)', '42501', 'forbidden', 'viewer cannot create a tombstone');
do $$ begin perform pg_temp.login(4); end $$;
select throws_ok('select pg_temp.withdraw(31,202)', '42501', 'forbidden', 'outsider cannot enter the family');
select throws_ok('select pg_temp.withdraw(31,202,11)', '42501', 'forbidden', 'other family cannot claim the same diary ID');

do $$ begin perform pg_temp.login(1); end $$;
select is(pg_temp.withdraw(31,202), jsonb_build_object('id', pg_temp.wid(31), 'revision', 2, 'deleted', true),
    'confirmed first share is retired');
select is(pg_temp.withdraw(31,202), pg_temp.withdraw(31,203), 'repeated cancellation returns the original acknowledgement');
select is(public.family_state()->>'scope_version', '3', 'one create and one withdrawal changed the visible scope twice');
select is(public.family_state()->>'diary_count', '0', 'withdrawn diary is not counted');
select ok(not exists (select 1 from family_private.diary_children where diary_id = pg_temp.wid(31)), 'child links removed');
select ok(not exists (select 1 from family_private.hidden where diary_id = pg_temp.wid(31)), 'private hide rows removed');
select ok(not family_private.may_download(pg_temp.object_path(31,201,'photo.jpg')), 'original photo unreadable');
select ok(not family_private.may_download(pg_temp.object_path(31,201,'thumb.jpg')), 'thumbnail unreadable');
select is((select count(*) from family_private.photo_purge where path in (
    pg_temp.object_path(31,201,'photo.jpg'), pg_temp.object_path(31,201,'thumb.jpg')
)), 2::bigint, 'both files queued exactly once');
select throws_ok('select pg_temp.save_entry(31,201,0,true)', 'P0001', 'deleted', 'delayed first-save retry cannot restore content');

-- A later editor has changed the original. An unversioned cancellation must stop.
select is(pg_temp.save_entry(32,301,0)->>'revision', '1', 'another original created');
select is(pg_temp.save_entry(32,302,1)->>'revision', '2', 'another device edited the entry');
select throws_ok('select pg_temp.withdraw(32,303)', 'P0001', 'revision_conflict', 'newer revision protected');
select is(public.family_diaries(pg_temp.wid(10))#>>'{0,content}', '다른 기기의 수정본', 'newer text retained');
select is(public.family_state()->>'scope_version', '4', 'a rejected withdrawal preserves the scope');
update family_private.members set role = 'viewer' where user_id = pg_temp.wid(1);
select throws_ok('select pg_temp.withdraw(31,202)', '42501', 'forbidden', 'live role checked before replay');
delete from family_private.members where user_id = pg_temp.wid(1);
select throws_ok('select pg_temp.withdraw(31,202)', '42501', 'forbidden', 'former member cannot replay');
select * from finish();
rollback;
