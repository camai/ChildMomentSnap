begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
select no_plan();

create function pg_temp.did(n integer) returns uuid language sql immutable strict as $$
    select ('a1de0000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
insert into auth.users(id, email_confirmed_at)
select pg_temp.did(n), now() from generate_series(1, 5) n;
insert into family_private.profiles(user_id, display_name)
select pg_temp.did(n), '보호자' || n from generate_series(1, 5) n;
insert into family_private.families(id) values (pg_temp.did(99));
insert into family_private.members(user_id, family_id, role) values
    (pg_temp.did(3), pg_temp.did(99), 'guardian');

-- Second 60 is exactly midnight in Korea. No production endpoint accepts this clock.
create function pg_temp.event(
    action text, actor integer, seconds integer, receipt integer default 100,
    request integer default 10, policy text default 'version-1'
) returns jsonb language sql as $$
    select ai_private.delivery_event(
        pg_temp.did(actor), action, policy, 1, pg_temp.did(request), pg_temp.did(receipt),
        null, 1, 1000, 900, '2091-12-31 14:59:00Z'::timestamptz + seconds * interval '1 second'
    )
$$;
do $$
begin
    for n in 1..5 loop
        perform pg_temp.event('consent', n, 0);
    end loop;
end;
$$;

select is(public.ai_draft_event(pg_temp.did(1), 'succeed', 'version-1', 1, pg_temp.did(10),
    pg_temp.did(100), null, 1, 1000, 900)->>'code', 'INVALID_REQUEST', 'service cannot directly charge');
select ok(not has_function_privilege('service_role',
    'ai_private.delivery_event(uuid,text,text,integer,uuid,uuid,text,bigint,bigint,bigint,timestamptz)',
    'execute'), 'no service access to the test clock');
select is(pg_temp.event('start',1,0)->>'code', 'OK', 'first provider call reserved');
select is(pg_temp.event('ack',1,1)->>'code', 'CANCELLED', 'ACK cannot precede delivery');
select is(pg_temp.event('deliver',1,2)->>'remaining', '1', 'delivery alone spends nothing');
select is(pg_temp.event('start',1,3)->>'code', 'IN_PROGRESS', 'retry cannot dispatch while awaiting receipt');
select is(pg_temp.event('start',1,4,101,11)->>'code', 'IN_PROGRESS', 'outstanding receipt holds a quota slot');
select is(pg_temp.event('ack',1,5,101)->>'code', 'CANCELLED', 'wrong receipt denied');
select is(pg_temp.event('ack',1,6,100,11)->>'code', 'CANCELLED', 'receipt cannot confirm a different request');
select is(pg_temp.event('ack',2,7)->>'code', 'CANCELLED', 'receipt cannot confirm a different account');
select is(pg_temp.event('status',1,59)->>'remaining', '1', 'previous month unaffected by in-flight work');
select is(pg_temp.event('ack',1,60)->>'remaining', '0', 'successful ACK uses the new KST month');
select is(pg_temp.event('ack',1,61)->>'code', 'OK', 'lost ACK response can be obtained again');
select is(pg_temp.event('ack',1,300)->>'remaining', '0', 'repeat ACK after the initial deadline still costs nothing');
select is(pg_temp.event('ack',1,301,101)->>'code', 'CANCELLED', 'an unrelated receipt cannot replay success');
select is(pg_temp.event('start',1,302)->>'code', 'ALREADY_COMPLETED', 'completed generation cannot be repeated');
select is(pg_temp.event('cancel',1,303)->>'code', 'ALREADY_COMPLETED', 'late cancel cannot uncharge an acknowledged delivery');
select is((select succeeded_at from ai_private.requests where user_id = pg_temp.did(1)),
    '2091-12-31 15:00:00Z'::timestamptz, 'replay has not modified the success timestamp');
select is((select attempts from ai_private.monthly_cost where month_kst = '2091-12-01'), 1::bigint,
    'a single provider attempt was budgeted in the dispatch month');

select is(pg_temp.event('start',2,0)->>'code', 'OK', 'second account has a separate slot');
select is(pg_temp.event('deliver',2,1)->>'code', 'OK', 'second account received a draft');
select is(pg_temp.event('cancel',2,2)->>'remaining', '1', 'cancel before ACK leaves one use');
select is(pg_temp.event('ack',2,3)->>'code', 'CANCELLED', 'late ACK cannot charge a cancelled draft');
select is(pg_temp.event('start',2,4,102,12)->>'code', 'OK', 'new request can use the released slot');
select is(pg_temp.event('deliver',2,5,102,12)->>'code', 'OK', 'new request delivered');
select is(pg_temp.event('revoke',2,6)->>'consented', 'false', 'withdraw consent between delivery and ACK');
select is(pg_temp.event('ack',2,7,102,12)->>'code', 'CANCELLED', 'withdrawal invalidates delivery');
select is(pg_temp.event('consent',2,8)->>'remaining', '1', 'neither cancellation spent a use');

select is(pg_temp.event('start',3,0)->>'code', 'OK', 'guardian can reserve');
select is(pg_temp.event('deliver',3,1)->>'code', 'OK', 'guardian received a draft');
update family_private.members set role = 'viewer' where user_id = pg_temp.did(3);
select is(pg_temp.event('ack',3,2)->>'code', 'FORBIDDEN', 'changed role blocks ACK');
update family_private.members set role = 'guardian' where user_id = pg_temp.did(3);
select is(pg_temp.event('ack',3,3)->>'code', 'CANCELLED', 'restoring the role cannot restore the cancelled delivery');
select is(pg_temp.event('status',3,4)->>'remaining', '1', 'denied ACK never spent quota');

select is(pg_temp.event('start',4,0)->>'code', 'OK', 'lost response attempt started');
select is(pg_temp.event('deliver',4,1)->>'code', 'OK', 'delivery starts the 120-second timer');
select is(pg_temp.event('deliver',4,90)->>'code', 'OK', 'repeating dispatch finalization is idempotent');
select is(pg_temp.event('start',4,120,102)->>'code', 'IN_PROGRESS', 'slot held just before expiry');
select is(pg_temp.event('ack',4,121)->>'code', 'CANCELLED', 'deadline is exclusive and cannot be renewed by retries');
select is(pg_temp.event('start',4,122,102)->>'code', 'OK', 'same logical request may retry after losing the response');
select is(pg_temp.event('ack',4,123)->>'code', 'CANCELLED', 'old receipt cannot acknowledge replacement attempt');
select is(pg_temp.event('deliver',4,124,102)->>'remaining', '1', 'replacement delivery not yet charged');
select is(pg_temp.event('ack',4,125,102)->>'remaining', '0', 'replacement receipt charged once');
select is((select attempts from ai_private.monthly_cost where month_kst = '2092-01-01'), 1::bigint,
    'new dispatch consumes budget, ACKs do not');

select is(pg_temp.event('start',5,0)->>'code', 'OK', 'policy change test started');
select is(pg_temp.event('deliver',5,1)->>'code', 'OK', 'policy change test delivered');
select is(pg_temp.event('ack',5,2,policy => 'version-2')->>'code', 'CONSENT_REQUIRED', 'new disclosure not covered');
select is(pg_temp.event('consent',5,3,policy => 'version-2')->>'remaining', '1', 'changing consent cancels old receipt');
select is(pg_temp.event('ack',5,4)->>'code', 'CANCELLED', 'previous delivery cannot be revived after policy change');
select is((select count(*) from ai_private.requests where state = 'succeeded'
    and user_id in (select pg_temp.did(n) from generate_series(1,5) n)), 2::bigint, 'only acknowledged results count');
select * from finish();
rollback;
