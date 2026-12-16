begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
set local plpgsql.check_asserts = on;
select no_plan();

create function pg_temp.review_id(n integer) returns uuid language sql immutable strict as $$
    select ('a1ec0000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;
create function pg_temp.review_event(
    action text, actor integer, req integer, seconds integer, category text default null
) returns jsonb language sql as $$
    select ai_private.delivery_event(
        pg_temp.review_id(actor), action, 'version-1', 2, pg_temp.review_id(req),
        pg_temp.review_id(req + 100), category, 1, 1000, 900,
        '2098-02-10 03:00:00Z'::timestamptz + seconds * interval '1 second'
    )
$$;

select ok(not has_function_privilege('anon', 'public.ai_pending_reports(integer)', 'execute')
    and not has_function_privilege('anon', 'public.ai_reviewed(uuid)', 'execute'),
    'anonymous callers cannot read or resolve reports');
select ok(not has_function_privilege('authenticated', 'public.ai_pending_reports(integer)', 'execute')
    and not has_function_privilege('authenticated', 'public.ai_reviewed(uuid)', 'execute'),
    'signed-in app users cannot read or resolve reports');
select ok(has_function_privilege('service_role', 'public.ai_pending_reports(integer)', 'execute')
    and has_function_privilege('service_role', 'public.ai_reviewed(uuid)', 'execute'),
    'the service can use both RPCs');
select ok(not has_schema_privilege('service_role', 'ai_private', 'usage')
    and not has_table_privilege('service_role', 'ai_private.reports', 'select'),
    'the service receives no direct access to identifying columns');
select is(public.ai_pending_reports(), '[]'::jsonb, 'an empty queue is an empty array');

insert into auth.users(id, email_confirmed_at) select pg_temp.review_id(n), now() from generate_series(1, 2) n;
insert into family_private.profiles(user_id, display_name)
    select pg_temp.review_id(n), '보호자' || n from generate_series(1, 2) n;

-- The same request UUID may belong to two accounts. The operator must not
-- receive a reusable user or request identifier. Insert in reverse time order.
do $$
begin
    for n in 1..2 loop
        assert pg_temp.review_event('consent', n, null, 0)->>'code' = 'OK';
        assert pg_temp.review_event('start', n, 10, 1)->>'code' = 'OK';
        assert pg_temp.review_event('deliver', n, 10, 2)->>'code' = 'OK';
    end loop;
    assert pg_temp.review_event('start', 1, 11, 3)->>'code' = 'OK';
    assert pg_temp.review_event('deliver', 1, 11, 4)->>'code' = 'OK';
    assert pg_temp.review_event('ack', 1, 11, 5)->>'remaining' = '1';
    assert pg_temp.review_event('report', 1, 11, 8, 'inappropriate')->>'code' = 'OK';
    assert pg_temp.review_event('report', 2, 10, 7, 'inaccurate')->>'code' = 'OK';
    assert pg_temp.review_event('report', 1, 10, 6, 'privacy')->>'code' = 'OK';
end;
$$;
select is((select count(distinct report_id) from ai_private.reports), 3::bigint, 'each case has its own opaque ID');
select ok((select bool_and(report_id <> request_id and report_id <> user_id
    and report_id::text ~ '^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab]') from ai_private.reports),
    'case IDs are independent UUIDv4 values');
select is(public.ai_pending_reports(), (
    select jsonb_agg(jsonb_build_object('report_id', report_id, 'reason', reason,
        'reported_at', reported_at) order by reported_at, report_id)
    from ai_private.reports
), 'exactly the three allowed fields, oldest first');
select is(jsonb_array_length(public.ai_pending_reports(2)), 2, 'requested batch size respected');
select is(public.ai_pending_reports(1)#>>'{0,reason}', 'privacy', 'oldest delivery comes first');
select is(public.ai_pending_reports()#>>'{2,reason}', 'inappropriate', 'newest case comes last');

set local role service_role;
do $$
declare
    target uuid := (public.ai_pending_reports(1)#>>'{0,report_id}')::uuid;
begin
    assert target is not null;
    perform set_config('review.closed_case', target::text, true);
    perform public.ai_reviewed(target);
    assert jsonb_array_length(public.ai_pending_reports()) = 2;
end;
$$;
reset role;

create temporary table closed_case as
    select * from ai_private.reports where report_id = current_setting('review.closed_case')::uuid;
select ok((select resolved_at is not null from closed_case), 'service can close a case before ACK');
select is(public.ai_pending_reports(1)#>>'{0,reason}', 'inaccurate', 'same request in the other account still pending');
do $$
begin
    perform public.ai_reviewed(current_setting('review.closed_case')::uuid);
    perform public.ai_reviewed(pg_temp.review_id(10));
    perform public.ai_reviewed(null);
end;
$$;
select is(pg_temp.review_event('report', 1, 10, 9, 'other')->>'code', 'OK', 'duplicate report is still safe');
select is((select to_jsonb(r) from ai_private.reports r where r.report_id = current_setting('review.closed_case')::uuid),
    (select to_jsonb(c) from closed_case c), 'retries preserve the first closure and original category');
select is(jsonb_array_length(public.ai_pending_reports()), 2, 'unknown IDs and repeats cannot close another case');
select is(pg_temp.review_event('report', 2, 11, 10, 'other')->>'code', 'NOT_FOUND', 'ownership rule unchanged');
select is(pg_temp.review_event('status', 1, null, 11)->>'remaining', '1', 'review does not charge the outstanding delivery');
select is(pg_temp.review_event('ack', 1, 10, 12)->>'remaining', '0', 'the original receipt still works');
select is(pg_temp.review_event('ack', 1, 10, 13)->>'remaining', '0', 'repeated ACK does not charge twice');
select is(pg_temp.review_event('status', 2, null, 14)->>'remaining', '2', 'other account balance unchanged');
select is((select attempts from ai_private.monthly_cost where month_kst = '2098-02-01'), 3::bigint,
    'review did not incur another provider attempt');

set local role authenticated;
do $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.review_id(1)::text, true);
    assert public.family_delete_account(null, 0, true, false)->>'status' = 'requested';
end;
$$;
reset role;
select is((select count(*) from ai_private.reports where user_id = pg_temp.review_id(1)), 0::bigint,
    'account erasure removes both pending and reviewed reports');
select is(jsonb_array_length(public.ai_pending_reports()), 1, 'one pending report remains');
select is(public.ai_pending_reports()#>>'{0,reason}', 'inaccurate', 'the unrelated case survives');
do $$ begin perform public.ai_reviewed((public.ai_pending_reports()#>>'{0,report_id}')::uuid); end $$;
select is(public.ai_pending_reports(), '[]'::jsonb, 'reviewed cases no longer appear');

-- Synthetic cancelled deliveries have no receipt, content or owner information
-- in the queue. Equal timestamps use the opaque ID as a stable tie-breaker.
insert into ai_private.requests(user_id, request_id, state, delivered)
    select pg_temp.review_id(2), pg_temp.review_id(n), 'cancelled', true from generate_series(1000, 1500) n;
insert into ai_private.reports(user_id, request_id, reason, reported_at)
    select pg_temp.review_id(2), pg_temp.review_id(n), 'other', now() from generate_series(1000, 1500) n;
select is(jsonb_array_length(public.ai_pending_reports()), 100, 'default page contains at most 100 cases');
select is(jsonb_array_length(public.ai_pending_reports(null)), 100, 'explicit null cannot request the entire queue');
select is(jsonb_array_length(public.ai_pending_reports(0)), 1, 'a zero limit is bounded like family reports');
select is(jsonb_array_length(public.ai_pending_reports(-42)), 1, 'negative limit is bounded');
select is(jsonb_array_length(public.ai_pending_reports(100000)), 500, 'oversized limit capped at 500');
select is(public.ai_pending_reports(1)#>>'{0,report_id}', (select report_id::text from ai_private.reports
    where resolved_at is null order by report_id limit 1), 'ties have a deterministic first case');
select * from finish();
rollback;
