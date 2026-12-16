-- Run with a privileged connection to a disposable local Supabase database.
-- All fixture rows and temporary helpers roll back, including on test failure.
begin;
set local plpgsql.check_asserts = on;
select '1..1';

create function pg_temp.fid()
returns uuid language sql as $$ select (public.family_state()->>'family_id')::uuid $$;
create function pg_temp.scope()
returns bigint language sql as $$ select (public.family_state()->>'scope_version')::bigint $$;

create function pg_temp.test_id(n integer)
returns uuid language sql immutable as $$
    select ('fa116000-aaaa-4000-b000-' || lpad(n::text, 12, '0'))::uuid;
$$;
create function pg_temp.sign_in(n integer)
returns void language plpgsql as $$
begin
    perform set_config('request.jwt.claim.sub', pg_temp.test_id(n)::text, true);
    perform set_config('request.jwt.claims', jsonb_build_object(
        'sub', pg_temp.test_id(n), 'role', 'authenticated'
    )::text, true);
end;
$$;
create function pg_temp.expect_error(statement_text text, expected text)
returns void language plpgsql as $$
begin
    begin
        execute statement_text;
    exception when others then
        if sqlstate = expected or sqlerrm = expected then return; end if;
        raise;
    end;
    raise exception 'Expected failure % did not occur', expected;
end;
$$;
insert into auth.users(id, email_confirmed_at)
    select pg_temp.test_id(n), case when n < 7 then now() end from generate_series(1, 7) n;

set local role anon;
do $$
begin
    perform pg_temp.expect_error('select public.family_state()', '42501');
    perform pg_temp.expect_error('select public.family_pending_accounts()', '42501');
end;
$$;
set local role authenticated;

do $$
declare
    s jsonb;
    invite jsonb;
    waitlist jsonb;
    outsider jsonb;
    fid uuid;
    children uuid[];
    entry uuid := pg_temp.test_id(100);
    save_sql text;
    child_set text;
begin
    perform pg_temp.expect_error('select * from family_private.members', '42501');
    perform pg_temp.expect_error('select family_private.can_write(gen_random_uuid())', '42501');
    perform pg_temp.expect_error('select public.family_pending_photos()', '42501');
    perform pg_temp.expect_error('select public.family_pending_reports()', '42501');
    perform pg_temp.expect_error('select public.family_reviewed(gen_random_uuid())', '42501');
    perform pg_temp.sign_in(7);
    perform pg_temp.expect_error($q$select public.family_register('미확인', true, true)$q$, 'forbidden');
    perform pg_temp.sign_in(1);
    assert public.family_state()->>'profile' is null;
    perform pg_temp.expect_error($q$select public.family_create(array['하나'])$q$, 'forbidden');
    perform pg_temp.expect_error($q$select public.family_register('가', false, true)$q$, 'confirmation_required');
    perform pg_temp.expect_error($q$select public.family_register('가', true, null)$q$, 'confirmation_required');
    perform public.family_register('가', true, true);
    perform pg_temp.expect_error($q$select public.family_create(array['하나',' 하나 '])$q$, '23505');
    perform pg_temp.expect_error($q$select public.family_create('{}')$q$, 'child_required');
    s := public.family_create(array['하나','두리']);
    fid := (s->>'family_id')::uuid;
    children := array[(s#>>'{children,0,id}')::uuid,(s#>>'{children,1,id}')::uuid];
    assert s->>'role' = 'admin' and s->>'scope_version' = '1';
    assert jsonb_array_length(s->'children') = 2 and s->>'diary_count' = '0';
    perform set_config('family.test_id', fid::text, true);
    perform pg_temp.expect_error($q$select public.family_invite(pg_temp.fid(),1, 'admin')$q$, 'invalid_role');

    -- One public diary for two children, fresh create retry and stale scope.
    child_set := array_append(children, children[1])::text;
    save_sql := format($q$select public.family_save(%L,1,%L,pg_temp.test_id(101),0,
        '2024-02-29',1711000000000,'둘이 같이',%L)$q$, fid, entry, child_set);
    execute save_sql into s;
    assert s->>'revision' = '1' and s->>'deleted' = 'false';
    execute save_sql into s;
    assert s->>'revision' = '1' and public.family_state()->>'diary_count' = '1';
    assert jsonb_array_length(public.family_diaries(fid)#>'{0,child_ids}') = 2;
    perform pg_temp.expect_error(replace(save_sql, '둘이 같이', '바뀐 내용'), 'request_reused');
    perform pg_temp.expect_error($q$select public.family_invite(pg_temp.fid(),1)$q$, 'scope_changed');
    invite := public.family_invite(pg_temp.fid(),2);
    assert invite->>'role' = 'viewer' and (invite->>'expires_at')::timestamptz > now() + interval '23 hours';
    assert length(invite->>'code') = 32;
    assert (public.family_state()#>'{invites,0}') ? 'code' is false;
    perform pg_temp.expect_error(format('select public.family_approve(%L,2)',invite->>'id'),'not_accepted');

    perform pg_temp.sign_in(2);
    perform public.family_register('나', true, true);
    waitlist := public.family_accept(invite->>'code');
    assert waitlist->>'join_status' = 'accepted' and waitlist->>'family_id' is null;
    assert waitlist->>'role' is null and waitlist->>'diary_count' = '0';
    assert waitlist->'children' = '[]' and waitlist->'members' = '[]' and waitlist->'invites' = '[]';
    perform pg_temp.expect_error(format('select public.family_diaries(%L)', fid), 'forbidden');
    perform pg_temp.expect_error(format('select public.family_accept(%L)', invite->>'code'), 'invite_used');
    perform pg_temp.expect_error($q$select public.family_create(array['별'])$q$, 'approval_pending');
    perform pg_temp.sign_in(3);
    perform public.family_register('다', true, true);
    perform pg_temp.expect_error(format('select public.family_accept(%L)', invite->>'code'), 'invite_used');

    perform pg_temp.sign_in(1);
    s := public.family_state();
    assert s#>>'{invites,0,display_name}' = '나' and jsonb_array_length(s->'members') = 1;
    assert not ((s#>'{invites,0}') ?| array['accepted_by','email','phone']);
    perform public.family_add_child(pg_temp.fid(),pg_temp.scope(),'세리');
    perform pg_temp.expect_error(format('select public.family_approve(%L,2)', invite->>'id'), 'scope_changed');
    s := public.family_approve((invite->>'id')::uuid,3);
    assert jsonb_array_length(s->'members') = 2 and s->>'scope_version' = '4';
    perform pg_temp.expect_error(format('select public.family_approve(%L,4)',invite->>'id'),'invite_used');
    invite := public.family_invite(pg_temp.fid(),4, 'guardian');
    perform pg_temp.sign_in(3);
    perform public.family_accept(invite->>'code');
    perform pg_temp.sign_in(2);
    s := public.family_state();
    assert s->>'role' = 'viewer' and s->'invites' = '[]' and jsonb_array_length(s->'children') = 3;
    assert not ((s#>'{members,0}') ?| array['email','phone']);
    assert public.family_diaries(fid)#>>'{0,content}' = '둘이 같이';
    perform pg_temp.expect_error('select public.family_invite(pg_temp.fid(),4)', 'forbidden');
    perform pg_temp.expect_error($q$select public.family_add_child(pg_temp.fid(),pg_temp.scope(),'다섯')$q$, 'forbidden');
    perform pg_temp.expect_error(save_sql, 'forbidden');
    perform pg_temp.expect_error(format(
        'select public.family_delete(%L,%L,gen_random_uuid(),1)',fid,entry),'forbidden');
    perform public.family_hide(entry,true);
    assert public.family_diaries(fid)#>>'{0,hidden}' = 'true';
    perform public.family_hide(entry,false);
    assert public.family_diaries(fid)#>>'{0,hidden}' = 'false';
    perform public.family_hide(entry,true);
    perform public.family_report(pg_temp.test_id(1), entry, '게시물 확인 요청');
    perform public.family_report(pg_temp.test_id(1), null, '사용자 확인 요청');

    perform pg_temp.sign_in(1);
    assert public.family_diaries(fid)#>>'{0,hidden}' = 'false';
    perform public.family_approve((invite->>'id')::uuid,4);
    perform pg_temp.sign_in(3);
    assert public.family_state()->>'role' = 'guardian';
    perform pg_temp.expect_error(save_sql, 'forbidden');
    perform pg_temp.expect_error(format(
        'select public.family_delete(%L,%L,gen_random_uuid(),1)', fid,entry),'forbidden');
    perform pg_temp.expect_error($q$select public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(2),'guardian')$q$, 'forbidden');
    perform pg_temp.expect_error('select public.family_leave(pg_temp.fid(),pg_temp.scope(),true)', 'forbidden');

    -- A second family with the same names does not give access to this one.
    perform pg_temp.sign_in(4);
    perform public.family_register('가', true, true);
    outsider := public.family_create(array['하나']);
    perform pg_temp.expect_error(format('select public.family_diaries(%L)', fid),'forbidden');
    perform pg_temp.expect_error(format('select public.family_hide(%L,true)',entry),'forbidden');
    perform pg_temp.expect_error(save_sql,'forbidden');
    perform pg_temp.sign_in(3);
    perform pg_temp.expect_error(format($q$select public.family_save(
        %L,5,gen_random_uuid(),gen_random_uuid(),0,'2025-01-01',1,'외부',array[%L::uuid])$q$,
        fid, outsider#>>'{children,0,id}'),'invalid_children');

    entry := pg_temp.test_id(200);
    save_sql := format($q$select public.family_save(%L,5,%L,pg_temp.test_id(201),0,
        '2025-01-01',1234,'새해',%L)$q$,fid,entry,children::text);
    perform pg_temp.expect_error(replace(save_sql,'새해','  '),'invalid_diary');
    execute save_sql;
    perform pg_temp.sign_in(2);
    assert jsonb_array_length(public.family_diaries(fid)) = 2;
    assert public.family_diaries(fid)#>>'{0,content}' = '새해';
    perform public.family_block(pg_temp.test_id(3),true);
    assert jsonb_array_length(public.family_diaries(fid)) = 1 and public.family_state()->>'diary_count' = '1';
    perform public.family_block(pg_temp.test_id(3),false);

    -- The family admin cannot edit or delete a guardian's diary.
    perform pg_temp.sign_in(1);
    perform pg_temp.expect_error(save_sql, 'forbidden');
    perform pg_temp.expect_error(format(
        'select public.family_delete(%L,%L,gen_random_uuid(),1)', fid,entry),'forbidden');
    perform pg_temp.sign_in(3);
    assert public.family_state()->>'scope_version' = '8';
    perform public.family_save(fid,8,entry,pg_temp.test_id(202),1,'2025-01-02',1234,'새해 둘째 날',children);
    perform pg_temp.expect_error(format($q$select public.family_save(
        %L,8,%L,gen_random_uuid(),1,'2025-01-01',1234,'늦은 변경',%L)$q$,fid,entry,children::text),
        'revision_conflict');
    perform pg_temp.expect_error(save_sql,'revision_conflict');
    perform pg_temp.expect_error(format($q$select public.family_save(
        %L,8,%L,gen_random_uuid(),2,'2025-01-01',1235,'시각',%L)$q$,fid,entry,children::text),
        'immutable_creation_time');
    assert public.family_diaries(fid)#>>'{0,content}' = '새해 둘째 날';
    s := public.family_delete(fid,entry,pg_temp.test_id(203),2);
    assert s->>'deleted' = 'true' and s->>'revision' = '3';
    assert public.family_delete(fid,entry,pg_temp.test_id(203),2) = s;
    perform pg_temp.expect_error(save_sql,'deleted');
    assert public.family_state()->>'diary_count' = '1';
    perform set_config('family.test_save', save_sql, true);
end;
$$;

do $$
declare
    i jsonb;
begin
    perform pg_temp.sign_in(1);
    i := public.family_invite(pg_temp.fid(),9);
    perform public.family_cancel((i->>'id')::uuid);
    perform pg_temp.sign_in(5);
    perform public.family_register('마', true, true);
    perform pg_temp.expect_error(format('select public.family_accept(%L)', i->>'code'), 'invite_cancelled');
    perform pg_temp.sign_in(1);
    i := public.family_invite(pg_temp.fid(),9);
    perform set_config('family.expiring', i->>'id', true);
    perform set_config('family.expiring_code', i->>'code', true);
end;
$$;

reset role;
update family_private.invites set expires_at = now() - interval '1 minute'
    where id = current_setting('family.expiring')::uuid;
do $$
begin
    assert not family_private.can_write(pg_temp.test_id(2));
    assert family_private.can_write(pg_temp.test_id(3));
    assert family_private.can_write(pg_temp.test_id(5));
    assert not family_private.can_write(pg_temp.test_id(6));
    assert (select content is null and recorded_on is null and created_at_millis is null
        from family_private.diaries where id = pg_temp.test_id(200));
    assert not exists(select 1 from family_private.diary_children where diary_id = pg_temp.test_id(200));
end;
$$;

set local role authenticated;
do $$
declare
    s jsonb;
    fid uuid := current_setting('family.test_id')::uuid;
begin
    perform pg_temp.sign_in(5);
    perform pg_temp.expect_error(format(
        'select public.family_accept(%L)', current_setting('family.expiring_code')), 'invite_expired');
    perform pg_temp.sign_in(1);
    assert public.family_state()#>>'{invites,0,status}' = 'expired';
    perform pg_temp.expect_error('select public.family_leave(pg_temp.fid(),pg_temp.scope(),false)','transfer_or_close_required');
    perform pg_temp.expect_error('select public.family_delete_account(pg_temp.fid(),pg_temp.scope(),true)','transfer_or_close_required');
    perform pg_temp.expect_error($q$select public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(1),'remove')$q$, 'forbidden');
    perform pg_temp.expect_error('select public.family_transfer(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(2))','guardian_required');
    perform public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(3), 'viewer');
    perform pg_temp.sign_in(3);
    perform pg_temp.expect_error(current_setting('family.test_save'),'forbidden');
    perform pg_temp.sign_in(1);
    perform public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(3), 'guardian');
    perform public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(2), 'remove');
    perform pg_temp.sign_in(2);
    assert public.family_state()->>'family_id' is null;
    perform pg_temp.expect_error(format('select public.family_diaries(%L)',fid),'forbidden');
    perform pg_temp.sign_in(1);
    s := public.family_transfer(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(3));
    assert s->>'role' = 'admin' and (s->>'pending_transfer_to')::uuid = pg_temp.test_id(3);
    perform pg_temp.sign_in(3);
    assert public.family_accept_transfer(pg_temp.fid(),pg_temp.scope())->>'role' = 'admin';
    perform pg_temp.sign_in(1);
    assert public.family_state()->>'role' = 'guardian';
    assert public.family_leave(pg_temp.fid(),pg_temp.scope(),false)->>'family_id' is null;
    perform pg_temp.sign_in(3);
    assert public.family_state()->>'diary_count' = '0';
    perform pg_temp.expect_error('select public.family_delete_account(pg_temp.fid(),pg_temp.scope(),false,true)','confirmation_required');
    assert public.family_delete_account(pg_temp.fid(),pg_temp.scope(),true,true)->>'status' = 'requested';
    perform pg_temp.expect_error('select public.family_state()','forbidden');
    perform pg_temp.expect_error($q$select public.family_register('다',true,true)$q$,'forbidden');
    perform pg_temp.sign_in(4);
    assert public.family_state()->>'role' = 'admin';
    assert public.family_leave(pg_temp.fid(),pg_temp.scope(),true)->>'family_id' is null;
end;
$$;
set local role service_role;
do $$
declare
    reports jsonb := public.family_pending_reports();
begin
    assert jsonb_array_length(reports) = 2;
    perform public.family_reviewed((reports#>>'{0,id}')::uuid);
    assert jsonb_array_length(public.family_pending_reports()) = 1;
    assert public.family_pending_accounts() @> jsonb_build_array(pg_temp.test_id(3));
end;
$$;
select 'ok 1 - family roles, approval, privacy, changes and removal';
rollback;
