begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
set local plpgsql.check_asserts = on;
select no_plan();

create function pg_temp.rid(n integer) returns uuid language sql immutable strict as $$
    select ('a1c80000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
create function pg_temp.login(n integer) returns void language plpgsql as $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.rid(n)::text, true);
    perform set_config('request.jwt.claims', jsonb_build_object(
        'sub', pg_temp.rid(n), 'role', 'authenticated'
    )::text, true);
end;
$$;

insert into auth.users(id, email_confirmed_at)
select pg_temp.rid(n), now() from generate_series(1, 3) n;
insert into family_private.profiles(user_id, display_name)
select pg_temp.rid(n), '보호자' || n from generate_series(1, 3) n;
insert into family_private.families(id) values (pg_temp.rid(10));
insert into family_private.members(user_id, family_id, role) values
    (pg_temp.rid(2), pg_temp.rid(10), 'admin'), (pg_temp.rid(3), pg_temp.rid(10), 'guardian');

select ok((select relrowsecurity from pg_class where oid = 'family_private.deletion_receipts'::regclass),
    'receipt table has RLS');
select is((select array_agg(attname::text order by attnum) from pg_attribute
    where attrelid = 'family_private.deletion_receipts'::regclass and attnum > 0 and not attisdropped),
    array['receipt_hash','received_at'], 'no identity, family, or receipt value columns');
select ok(not has_table_privilege(r, 'family_private.deletion_receipts', 'SELECT,INSERT,UPDATE,DELETE'),
    r || ' has no direct table privileges') from unnest(array['anon','authenticated','service_role']) r;
select is(has_function_privilege(r, 'public.family_request_deletion(uuid,bigint,boolean,boolean,text)', 'execute'),
    r = 'authenticated', r || ' deletion permissions') from unnest(array['anon','authenticated','service_role']) r;
select is(has_function_privilege(r, 'public.family_deletion_received(text)', 'execute'),
    r <> 'service_role', r || ' receipt permissions') from unnest(array['anon','authenticated','service_role']) r;
select is(has_function_privilege(r, 'public.family_pending_accounts(integer)', 'execute'),
    r = 'service_role', r || ' cleanup permissions') from unnest(array['anon','authenticated','service_role']) r;
select ok(not has_function_privilege(r, 'family_private.family_pending_accounts(integer)', 'execute'),
    r || ' cannot bypass cleanup') from unnest(array['anon','authenticated','service_role']) r;

select throws_ok($q$select public.family_request_deletion(null,0,true,false,repeat('0a',32))$q$,
    '42501', 'forbidden', 'missing user cannot register a receipt');
do $$ begin perform pg_temp.login(1); end $$;
select throws_ok(format('select public.family_request_deletion(null,0,true,false,%L)', value),
    'P0001', 'invalid_receipt', 'invalid request token fails before deletion')
    from unnest(array[null,'',repeat('a',63),repeat('a',65),repeat('A',64),repeat('g',64),
        repeat('a',63) || chr(10)]) value;
select throws_ok($q$select public.family_request_deletion(null,0,false,false,repeat('0a',32))$q$,
    'P0001', 'confirmation_required', 'unconfirmed request fails');
select is(public.family_deletion_received(repeat('0a',32)), '{"received":false}'::jsonb,
    'no receipt on rejected request');
select ok(exists(select 1 from family_private.profiles where user_id = pg_temp.rid(1)),
    'rejected request retains the account');

set local role authenticated;
do $$
begin
    assert public.family_request_deletion(null,0,true,false,repeat('0a',32)) = '{"status":"requested"}'::jsonb;
    assert public.family_deletion_received(repeat('0a',32)) = '{"received":true}'::jsonb;
end;
$$;
reset role;
select ok(exists(select 1 from family_private.deletion_receipts
    where receipt_hash = sha256(decode(repeat('0a',32),'hex'))), 'only a hash can match the stored receipt');
select throws_ok($q$select public.family_request_deletion(null,0,true,false,repeat('0b',32))$q$,
    '42501', 'forbidden', 'a pending account cannot issue another receipt');
select ok(public.family_pending_accounts() @> jsonb_build_array(pg_temp.rid(1)),
    'the cleanup worker can still find this account');

do $$ begin perform pg_temp.login(2); end $$;
select throws_ok($q$select public.family_request_deletion(pg_temp.rid(10),2,true,true,repeat('0b',32))$q$,
    'P0001', 'scope_changed', 'stale family version rejected');
select throws_ok($q$select public.family_request_deletion(pg_temp.rid(10),1,true,false,repeat('0b',32))$q$,
    'P0001', 'transfer_or_close_required', 'a separate space closure decision remains necessary');
select is(public.family_deletion_received(repeat('0b',32)), '{"received":false}'::jsonb,
    'no receipt for stale or unconfirmed closure');
select throws_ok($q$select public.family_request_deletion(pg_temp.rid(10),1,true,true,repeat('0a',32))$q$,
    'P0001', 'receipt_reused', 'a second account cannot reuse an accepted receipt');
select ok(exists(select 1 from family_private.profiles where user_id = pg_temp.rid(2)) and
    not exists(select 1 from family_private.deletion_requests where user_id = pg_temp.rid(2)),
    'duplicate rejection rolls back profile deletion and queue insertion');
select is((select count(*) from family_private.members where family_id = pg_temp.rid(10)), 2::bigint,
    'duplicate rejection also rolls back the space closure');
select is(public.family_request_deletion(pg_temp.rid(10),1,true,true,repeat('0b',32)),
    '{"status":"requested"}'::jsonb, 'a valid receipt and confirmed scope succeed');
select ok(not exists(select 1 from family_private.families where id = pg_temp.rid(10)),
    'confirmed closure still takes effect');

delete from auth.users where id = pg_temp.rid(1);
select ok(not exists(select 1 from family_private.deletion_requests where user_id = pg_temp.rid(1)),
    'the queue entry is gone after Auth cleanup');
set local role anon;
do $$
begin
    perform set_config('request.jwt.claim.sub', '', true);
    perform set_config('request.jwt.claims', '{"role":"anon"}', true);
    assert public.family_deletion_received(repeat('0a',32)) = '{"received":true}'::jsonb;
    assert public.family_deletion_received(repeat('0c',32)) = '{"received":false}'::jsonb;
    assert public.family_deletion_received(repeat('0A',32)) = '{"received":false}'::jsonb;
    assert public.family_deletion_received(null) = '{"received":false}'::jsonb;
    begin
        perform public.family_request_deletion(null,0,true,false,repeat('0c',32));
        raise exception 'anonymous deletion was permitted';
    exception when insufficient_privilege then null;
    end;
end;
$$;
reset role;
select pass('anonymous proof works after Auth cleanup, discloses only acceptance and cannot request deletion');

update family_private.deletion_receipts set received_at = now() - interval '720 hours'
    where receipt_hash = sha256(decode(repeat('0a',32),'hex'));
select is(public.family_deletion_received(repeat('0a',32)), '{"received":false}'::jsonb,
    'expired proof fails even before the worker runs');
set local role service_role;
do $$ begin perform public.family_pending_accounts(10); end $$;
reset role;
select ok(not exists(select 1 from family_private.deletion_receipts
    where receipt_hash = sha256(decode(repeat('0a',32),'hex'))), 'worker purges expired proof');
select is(public.family_deletion_received(repeat('0b',32)), '{"received":true}'::jsonb,
    'worker keeps a recent receipt');
select * from finish();
rollback;
