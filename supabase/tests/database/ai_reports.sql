begin;
create extension if not exists pgtap with schema extensions;
set local search_path = public, extensions, pg_temp;
select no_plan();

create function pg_temp.rid(n integer) returns uuid language sql immutable strict as $$
    select ('a1ee0000-0000-4000-8000-' || lpad(n::text, 12, '0'))::uuid
$$;

insert into auth.users(id, email_confirmed_at)
select pg_temp.rid(n), now() from generate_series(1, 3) n;
insert into family_private.profiles(user_id, display_name)
select pg_temp.rid(n), '보호자' || n from generate_series(1, 3) n;

create function pg_temp.report_event(
    action text, req integer, actor integer default 1, category text default null,
    attempt integer default 100, seconds integer default 0
) returns jsonb language sql as $$
    select ai_private.delivery_event(
        pg_temp.rid(actor), action, 'version-1', 2, pg_temp.rid(req), pg_temp.rid(attempt),
        category, 1, 1000, 900, '2097-07-15 12:00:00Z'::timestamptz + seconds * interval '1 second'
    )
$$;

select is(pg_temp.report_event('consent', null)->>'code', 'OK', 'owner consented');
select is(pg_temp.report_event('report', null, category => 'privacy')->>'code', 'INVALID_REQUEST', 'request required');
select is(pg_temp.report_event('report', 10, category => 'privacy')->>'code', 'NOT_FOUND', 'no invented results');
select is(pg_temp.report_event('start', 10)->>'code', 'OK', 'provider attempt reserved');
select is(pg_temp.report_event('report', 10, category => 'privacy')->>'code', 'NOT_FOUND', 'no result yet');
select is(pg_temp.report_event('deliver', 10, attempt => 101)->>'code', 'CANCELLED', 'wrong attempt cannot deliver');
select is(pg_temp.report_event('fail', 10)->>'code', 'OK', 'provider failed before a result');
select is(pg_temp.report_event('report', 10, category => 'privacy')->>'code', 'NOT_FOUND', 'no failed input reports');
select is(pg_temp.report_event('cancel', 11)->>'code', 'OK', 'cancellation arrived first');
select is(pg_temp.report_event('report', 11, category => 'privacy')->>'code', 'NOT_FOUND', 'never delivered');
select is(pg_temp.report_event('start', 12)->>'code', 'OK', 'new request started');
select is(pg_temp.report_event('deliver', 12)->>'code', 'OK', 'result delivered without ACK');
select is(pg_temp.report_event('report', 12, 2, 'privacy')->>'code', 'NOT_FOUND', 'cannot report another account');
select is(pg_temp.report_event('report', 12)->>'code', 'INVALID_REQUEST', 'reason is mandatory');
select is(pg_temp.report_event('report', 12, category => 'free text')->>'code', 'INVALID_REQUEST', 'no free text');
select is((select count(*) from ai_private.reports where user_id = pg_temp.rid(1)), 0::bigint, 'no invalid reports stored');

select is(pg_temp.report_event('report', 12, 1, 'privacy', null)->>'remaining', '2', 'report needs no receipt or quota');
select is(pg_temp.report_event('report', 12, 1, 'other', seconds => 1)->>'code', 'OK', 'report retry is safe');
select is((select count(*) from ai_private.reports where user_id = pg_temp.rid(1)), 1::bigint, 'one case per owner and request');
select is((select reason from ai_private.reports where user_id = pg_temp.rid(1)), 'privacy', 'first category retained');
select is((select reported_at from ai_private.reports where user_id = pg_temp.rid(1)),
    '2097-07-15 12:00:00Z'::timestamptz, 'first timestamp retained');
select is(pg_temp.report_event('ack', 12, seconds => 2)->>'remaining', '1', 'only a matching ACK charges');
select is(pg_temp.report_event('report', 12, 1, 'privacy', seconds => 3)->>'remaining', '1', 'lost ACK response is harmless');
select is(pg_temp.report_event('ack', 12, seconds => 4)->>'remaining', '1', 'repeated ACK cannot charge twice');

select is(pg_temp.report_event('start', 13, attempt => 103, seconds => 5)->>'code', 'OK', 'second request started');
select is(pg_temp.report_event('deliver', 13, attempt => 103, seconds => 6)->>'code', 'OK', 'second result delivered');
select is(pg_temp.report_event('revoke', null, seconds => 7)->>'consented', 'false', 'revoked before receipt');
select is(pg_temp.report_event('ack', 13, attempt => 103, seconds => 8)->>'code', 'CANCELLED', 'revoked receipt rejected');
select is(public.ai_draft_event(pg_temp.rid(1), 'report', null, null, pg_temp.rid(13),
    null, 'inappropriate', null, null, null)->>'code', 'OK', 'RPC accepts reports after withdrawal with AI disabled');
select is(pg_temp.report_event('status', null, seconds => 9)->>'consented', 'false', 'report cannot grant consent');
select is(pg_temp.report_event('status', null, seconds => 9)->>'remaining', '1', 'report after withdrawal spends nothing');

select is(pg_temp.report_event('consent', null, 2)->>'code', 'OK', 'second account consented');
select is(pg_temp.report_event('start', 12, 2)->>'code', 'OK', 'same UUID in a separate account');
select is(pg_temp.report_event('report', 12, 2, 'other')->>'code', 'NOT_FOUND', 'delivery marker is owner specific');
select is(pg_temp.report_event('deliver', 12, 2)->>'code', 'OK', 'second owner received a result');
select is(pg_temp.report_event('start', 12, 2, attempt => 102, seconds => 121)->>'code', 'OK', 'expired receipt replaced');
select is(pg_temp.report_event('report', 12, 2, 'inaccurate', seconds => 122)->>'code', 'OK', 'old result remains reportable');
select is(pg_temp.report_event('ack', 12, 2, seconds => 123)->>'code', 'CANCELLED', 'old receipt still invalid');
select is(pg_temp.report_event('ack', 12, 2, attempt => 102, seconds => 124)->>'code', 'CANCELLED', 'report cannot deliver a retry');
select is(pg_temp.report_event('status', null, 2, seconds => 125)->>'remaining', '2', 'no charge without an ACK');

select is(pg_temp.report_event('consent', null, 3)->>'code', 'OK', 'third account consented');
select is(pg_temp.report_event('start', 14, 3)->>'code', 'OK', 'third account started');
select is(pg_temp.report_event('deliver', 14, 3)->>'code', 'OK', 'third account received a result');
insert into family_private.families(id) values (pg_temp.rid(88));
insert into family_private.members(user_id, family_id, role) values (pg_temp.rid(3), pg_temp.rid(88), 'viewer');
select is(pg_temp.report_event('ack', 14, 3)->>'code', 'FORBIDDEN', 'viewer cannot charge a receipt');
select is(pg_temp.report_event('report', 14, 3, 'other')->>'code', 'OK', 'former writer can report their own result');
update auth.users set banned_until = now() + interval '1 hour' where id = pg_temp.rid(3);
select is(pg_temp.report_event('report', 14, 3, 'other')->>'code', 'FORBIDDEN', 'disabled account rejected');
insert into family_private.deletion_requests(user_id) values (pg_temp.rid(1));
select is(pg_temp.report_event('report', 12, 1, 'privacy')->>'code', 'FORBIDDEN', 'deletion request blocks further reports');
select is((select attempts from ai_private.monthly_cost where month_kst = '2097-07-01'), 6::bigint,
    'only six provider attempts were budgeted');
select is((select count(*) from ai_private.reports where user_id = pg_temp.rid(1)), 2::bigint, 'both deliveries reported');
delete from family_private.profiles where user_id = pg_temp.rid(1);
select is((select count(*) from ai_private.reports where user_id = pg_temp.rid(1)), 0::bigint, 'account erasure removes reports');
select is(pg_temp.report_event('report', 12, 1, 'privacy')->>'code', 'FORBIDDEN', 'deleted account rejected');
select is((select count(*) from ai_private.reports where user_id = pg_temp.rid(2)), 1::bigint, 'other owner retains their case');
select * from finish();
rollback;
