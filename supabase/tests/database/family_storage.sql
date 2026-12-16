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
    select pg_temp.test_id(n), case when n < 7 then now() end from generate_series(1, 4) n;

set local role anon;
do $$
begin
    perform pg_temp.expect_error('select public.family_state()', '42501');
    perform pg_temp.expect_error('select public.family_pending_accounts()', '42501');
end;
$$;
set local role authenticated;

-- Metadata-only fixtures exercise RLS. The Storage API and bytes on disk are
-- verified separately. Never use these inserts to create real files.
do $$
declare
    s jsonb;
    i jsonb;
    fid uuid;
    child uuid;
    entry uuid := pg_temp.test_id(500);
    request uuid := pg_temp.test_id(501);
    prefix text;
    photo text;
    thumb text;
    upload_sql text;
    save_sql text;
    affected int;
begin
    perform pg_temp.sign_in(1);
    perform public.family_register('가',true,true);
    s := public.family_create(array['하나']);
    fid := (s->>'family_id')::uuid;
    child := (s#>>'{children,0,id}')::uuid;
    prefix := fid::text || '/' || pg_temp.test_id(1)::text || '/' || entry::text || '/' || request::text || '/';
    photo := prefix || 'photo.jpg';
    thumb := prefix || 'thumb.jpg';
    upload_sql := format($q$insert into storage.objects(bucket_id,name,owner_id)
        values ('family-photos',%L,auth.uid()::text)$q$,photo);
    save_sql := format($q$select public.family_save(%L,1,%L,%L,0,'2024-02-29',42,'',array[%L::uuid],%L,%L)$q$,
        fid,entry,request,child,photo,thumb);
    perform pg_temp.expect_error(save_sql,'missing_photo');
    perform set_config('storage.operation','storage.object.sign_upload_url',true);
    perform pg_temp.expect_error(upload_sql,'42501');
    perform set_config('storage.operation','storage.object.upload',true);
    perform pg_temp.expect_error(replace(upload_sql,'photo.jpg','../../photo.jpg'),'42501');
    perform pg_temp.expect_error(replace(upload_sql,'photo.jpg','audio.wav'),'42501');
    perform pg_temp.expect_error(replace(upload_sql,pg_temp.test_id(1)::text,pg_temp.test_id(2)::text),'42501');
    execute upload_sql;
    execute replace(upload_sql,photo,thumb);
    perform set_config('storage.operation','storage.object.get_authenticated',true);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform pg_temp.expect_error(replace(save_sql,photo,thumb),'invalid_photo');
    execute save_sql;
    assert (select count(*) from storage.objects where name in (photo,thumb)) = 2;
    perform set_config('storage.operation','storage.object.sign',true);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform set_config('storage.operation','storage.object.list',true);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform set_config('storage.operation','storage.object.upload_update',true);
    update storage.objects set name = name where bucket_id = 'family-photos' and name = photo;
    get diagnostics affected = row_count;
    assert affected = 0;

    i := public.family_invite(pg_temp.fid(),2);
    perform pg_temp.sign_in(2);
    perform public.family_register('나',true,true);
    perform public.family_accept(i->>'code');
    perform set_config('storage.operation','storage.object.get_authenticated',true);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform pg_temp.sign_in(1);
    perform public.family_approve((i->>'id')::uuid,2);
    perform pg_temp.sign_in(2);
    assert (select count(*) from storage.objects where name in (photo,thumb)) = 2;
    perform set_config('storage.operation','storage.object.upload',true);
    perform pg_temp.expect_error(replace(replace(upload_sql,pg_temp.test_id(1)::text,
        pg_temp.test_id(2)::text),entry::text,gen_random_uuid()::text),'42501');
    perform public.family_block(pg_temp.test_id(1),true);
    perform set_config('storage.operation','storage.object.get_authenticated',true);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform public.family_block(pg_temp.test_id(1),false);
    assert (select count(*) from storage.objects where name in (photo,thumb)) = 2;

    perform pg_temp.sign_in(3);
    perform public.family_register('다',true,true);
    perform public.family_create(array['하나']);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform pg_temp.sign_in(1);
    s := public.family_member(pg_temp.fid(),pg_temp.scope(),pg_temp.test_id(2),'remove');
    perform pg_temp.sign_in(2);
    assert not exists (select 1 from storage.objects where name in (photo,thumb));

    perform pg_temp.sign_in(1);
    perform public.family_save(fid,(s->>'scope_version')::bigint,entry,pg_temp.test_id(502),1,
        '2024-02-29',42,'사진 설명',array[child],photo,thumb);
    assert (select count(*) from storage.objects where name in (photo,thumb)) = 2;
    perform public.family_delete(fid,entry,pg_temp.test_id(503),2);
    perform pg_temp.expect_error(save_sql,'deleted');
    assert not exists (select 1 from storage.objects where name in (photo,thumb));
    perform set_config('storage.operation','storage.object.upload',true);
    perform pg_temp.expect_error(replace(upload_sql,request::text,pg_temp.test_id(504)::text),'42501');
    -- A successful upload with no final save must also be removed after departure.
    execute replace(replace(upload_sql,request::text,pg_temp.test_id(505)::text),entry::text,pg_temp.test_id(506)::text);
    perform public.family_delete_account(pg_temp.fid(),pg_temp.scope(),true,true);
    perform set_config('family.photo',photo,true);
    perform set_config('family.thumb',thumb,true);
end;
$$;
set local role service_role;
do $$
declare
    paths jsonb := public.family_pending_photos();
begin
    assert paths @> jsonb_build_array(current_setting('family.photo'), current_setting('family.thumb'));
    assert jsonb_array_length(paths) >= 3;
    assert not (public.family_pending_accounts() @> jsonb_build_array(pg_temp.test_id(1)));
    assert public.family_pending_photos() @> paths;
end;
$$;
select 'ok 1 - family photo access, ownership, revocation and purge queue';
rollback;
