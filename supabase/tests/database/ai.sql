begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
select no_plan();

create function pg_temp.uid(n integer) returns uuid language sql immutable strict as $$
    select ('a1b20000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;

insert into auth.users (id, email_confirmed_at)
select pg_temp.uid(n), now() from generate_series(1, 4) n;
insert into family_private.profiles (user_id, display_name)
select pg_temp.uid(n), '보호자' || n from generate_series(1, 4) n;
insert into family_private.families (id) values (pg_temp.uid(50));
insert into family_private.members (user_id, family_id, role) values
    (pg_temp.uid(3), pg_temp.uid(50), 'viewer'),
    (pg_temp.uid(4), pg_temp.uid(50), 'admin');

-- All amounts and times below are synthetic, including the per-call unit cost.
create function pg_temp.event(
    action text, req integer default null, attempt integer default null, actor integer default 1,
    moment timestamptz default '2088-12-31 14:59:50Z', version text default 'v1',
    category text default null, quota integer default 1, budget bigint default 1000, alarm bigint default 5
) returns jsonb language sql as $$
    select ai_private.transition(
        pg_temp.uid(actor), action, version, quota, pg_temp.uid(req), pg_temp.uid(attempt),
        category, 2, budget, alarm, moment
    )
$$;

select ok(not has_schema_privilege('authenticated', 'ai_private', 'usage'), 'no direct user access to quota tables');
select ok(not has_schema_privilege('service_role', 'ai_private', 'usage'), 'no direct service access to test clock');
select ok(
    not has_function_privilege('anon', 'public.ai_draft_event(uuid,text,text,integer,uuid,uuid,text,bigint,bigint,bigint)', 'execute')
    and not has_function_privilege('authenticated', 'public.ai_draft_event(uuid,text,text,integer,uuid,uuid,text,bigint,bigint,bigint)', 'execute'),
    'a client cannot set its own identity, successful count, or limit'
);
select ok(has_function_privilege('service_role', 'public.ai_draft_event(uuid,text,text,integer,uuid,uuid,text,bigint,bigint,bigint)', 'execute'),
    'only the server can call the RPC');
select is(pg_temp.event('start', 10, 100, actor => 99)->>'code', 'FORBIDDEN', 'no adult profile');
select is(pg_temp.event('consent', actor => 3)->>'code', 'FORBIDDEN', 'viewer cannot grant generation privileges');
select is(pg_temp.event('consent', actor => 4)->>'code', 'OK', 'adult family writer can consent');
select is(pg_temp.event('status', quota => null)->>'enabled', 'false', 'no limit disables generation');
select is(pg_temp.event('status', version => null)->>'enabled', 'false', 'no approved policy disables generation');
select is(pg_temp.event('status', alarm => null)->>'enabled', 'false', 'no cost alert configuration disables generation');
select is(pg_temp.event('start', 10, 100)->>'code', 'CONSENT_REQUIRED', 'no generation without consent');
select is(pg_temp.event('consent')->>'consented', 'true', 'grant consent per account');
select is(pg_temp.event('start', 10, 100, version => 'v2')->>'code', 'CONSENT_REQUIRED', 'new terms need new consent');
select is(pg_temp.event('start', 10, 100, actor => 2)->>'code', 'CONSENT_REQUIRED', 'another account cannot reuse consent');

select is(pg_temp.event('start', 10, 100)->>'remaining', '1', 'reservation is not a successful charge');
select is(pg_temp.event('start', 10, 101)->>'code', 'IN_PROGRESS', 'duplicate cannot dispatch twice');
select is(pg_temp.event('start', 11, 102)->>'code', 'IN_PROGRESS', 'overlapping calls cannot claim the last slot twice');
select is(pg_temp.event('fail', 10, 100)->>'remaining', '1', 'failed attempt is not charged');
select is(pg_temp.event('start', 10, 103)->>'code', 'OK', 'same UUID can retry a failure');
select is(pg_temp.event('fail', 10, 100)->>'code', 'OK', 'late failure is harmless');
select is(pg_temp.event('check', 10, 103)->>'code', 'OK', 'new attempt still owns its slot');
select is(pg_temp.event('cancel', 10)->>'remaining', '1', 'cancel releases a slot');
select is(pg_temp.event('succeed', 10, 103)->>'code', 'CANCELLED', 'late success after cancel is discarded');
select is(pg_temp.event('cancel', 12)->>'code', 'OK', 'cancel can arrive first');
select is(pg_temp.event('start', 12, 104)->>'code', 'CANCELLED', 'out-of-order generation stays cancelled');
select is(pg_temp.event('start', 13, 105)->>'code', 'OK', 'new request claims free slot');
select is(pg_temp.event('revoke')->>'consented', 'false', 'withdrawal stops active requests');
select is(pg_temp.event('succeed', 13, 105)->>'code', 'CANCELLED', 'withdrawal blocks in-flight completion');
select is(pg_temp.event('start', 14, 106)->>'code', 'CONSENT_REQUIRED', 'retry after withdrawal requires consent');
select is(pg_temp.event('consent')->>'remaining', '1', 'fresh consent does not charge previous work');
select is(pg_temp.event('start', 14, 106)->>'code', 'OK', 'fresh request accepted');
select is(pg_temp.event('succeed', 14, 106)->>'remaining', '0', 'exactly one charge on success');
select is(pg_temp.event('succeed', 14, 106)->>'code', 'ALREADY_COMPLETED', 'repeated success is idempotent');
select is(pg_temp.event('start', 14, 107)->>'code', 'ALREADY_COMPLETED', 'completed input cannot be resent');
select is(pg_temp.event('cancel', 14)->>'code', 'ALREADY_COMPLETED', 'late cancellation cannot refund delivered work');
select is(pg_temp.event('start', 15, 108)->>'code', 'LIMIT_REACHED', 'successful monthly limit enforced');
select is((pg_temp.event('status')->>'resetAt')::timestamptz, '2088-12-31 15:00:00Z'::timestamptz, 'next midnight is KST');
select is(pg_temp.event('status', moment => '2088-12-31 14:59:59.999Z')->>'remaining', '0', 'last instant before KST midnight');
select is(pg_temp.event('status', moment => '2088-12-31 15:00:00Z')->>'remaining', '1', 'quota renews at KST midnight');
select is(pg_temp.event('start', 14, 109, moment => '2088-12-31 15:00:00Z')->>'code', 'ALREADY_COMPLETED',
    'new month cannot replay a completed UUID');

select is(pg_temp.event('consent', actor => 2)->>'remaining', '1', 'limits are account scoped');
select is(pg_temp.event('start', 14, 201, actor => 2)->>'code', 'OK', 'same UUID can belong to a different account');
select is(pg_temp.event('succeed', 14, 201, actor => 2, moment => '2088-12-31 15:00:00Z')->>'remaining', '0',
    'the month of success is charged if generation spans midnight');
select is(pg_temp.event('status', actor => 2, moment => '2088-12-31 15:00:01Z')->>'remaining', '0', 'new month shows that success');
select is((select count(*) from ai_private.requests where state = 'succeeded'), 2::bigint, 'only two completed generations');
select is((select attempts from ai_private.monthly_cost where month_kst = '2088-12-01'), 5::bigint,
    'operator estimate counts dispatches, not denied or duplicate calls');
select ok((select alert_at is not null from ai_private.monthly_cost where month_kst = '2088-12-01'), 'budget warning recorded');
select is(pg_temp.event('start', 40, 400, actor => 4, budget => 10)->>'code', 'UNAVAILABLE', 'operator ceiling enforced');

select is(pg_temp.event('start', 41, 401, actor => 4, moment => '2089-01-05 01:00:00Z')->>'code', 'OK', 'claim a lease');
select is(pg_temp.event('start', 41, 402, actor => 4, moment => '2089-01-05 01:00:31Z')->>'code', 'OK', 'expired lease is recoverable');
select is(pg_temp.event('succeed', 41, 401, actor => 4, moment => '2089-01-05 01:00:32Z')->>'code', 'CANCELLED',
    'stale completion cannot spend the newer lease');
update family_private.members set role = 'viewer' where user_id = pg_temp.uid(4);
select is(pg_temp.event('succeed', 41, 402, actor => 4, moment => '2089-01-05 01:00:33Z')->>'code', 'FORBIDDEN',
    'permission is rechecked before charging');
select is(pg_temp.event('report', 14, actor => 3, category => 'privacy')->>'code', 'NOT_FOUND', 'no cross-account report access');
select is(pg_temp.event('report', 14, category => 'free text')->>'code', 'INVALID_REQUEST', 'report accepts no raw content');
select is(pg_temp.event('report', 14, category => 'privacy')->>'code', 'OK', 'owner can report a draft');
select is(pg_temp.event('report', 14, category => 'privacy')->>'code', 'OK', 'report retries are idempotent');
select is((select count(*) from ai_private.reports), 1::bigint, 'one minimal report');
delete from family_private.profiles where user_id = pg_temp.uid(1);
select is((select count(*) from ai_private.requests where user_id = pg_temp.uid(1)), 0::bigint, 'account deletion erases request identifiers');
select is((select count(*) from ai_private.consents where user_id = pg_temp.uid(1)), 0::bigint, 'account deletion erases consent');
select is((select count(*) from ai_private.reports), 0::bigint, 'account deletion erases reports');
select * from finish();
rollback;
