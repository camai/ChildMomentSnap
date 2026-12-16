-- Confirmations from a previous screen may refer to the same role in an entirely different family.
begin;
set local plpgsql.check_asserts = on;
select '1..1';
create function pg_temp.denied(statement text) returns void language plpgsql as $$
begin
    begin
        execute statement;
    exception when others then
        if sqlerrm in ('scope_changed', 'forbidden') then return; end if;
        raise;
    end;
    raise exception 'confirmation should have been denied';
end;
$$;
insert into auth.users(id,email_confirmed_at)
values ('c76f9546-8621-4aae-84e7-d628b77909f1',now());
set local role authenticated;
do $$
declare
    old_family uuid;
    new_family uuid;
    state jsonb;
    version bigint;
begin
    perform set_config('request.jwt.claim.sub','c76f9546-8621-4aae-84e7-d628b77909f1',true);
    perform public.family_register('테스트',true,true);
    state := public.family_create(array['가']);
    old_family := (state->>'family_id')::uuid;
    version := (state->>'scope_version')::bigint;
    perform public.family_leave(old_family,version,true);
    state := public.family_create(array['나']);
    new_family := (state->>'family_id')::uuid;
    assert old_family <> new_family and (state->>'scope_version')::bigint = version;
    perform pg_temp.denied(format('select public.family_invite(%L,%L)',old_family,version));
    perform pg_temp.denied(format('select public.family_leave(%L,%L,true)',old_family,version));
    perform pg_temp.denied(format('select public.family_delete_account(%L,%L,true,true)',old_family,version));
    perform pg_temp.denied('select public.family_delete_account(null,0,true,false)');
    perform public.family_add_child(new_family,version,'다');
    perform pg_temp.denied(format('select public.family_leave(%L,%L,true)',new_family,version));
    perform pg_temp.denied(format('select public.family_delete_account(%L,%L,true,true)',new_family,version));
    state := public.family_state();
    assert (state->>'family_id')::uuid = new_family;
    assert jsonb_array_length(state->'children') = 2;
    assert jsonb_array_length(state->'invites') = 0;
    perform public.family_leave(new_family,(state->>'scope_version')::bigint,true);
    assert public.family_delete_account(null,0,true,false)->>'status' = 'requested';
end;
$$;
select 'ok 1 - reject another family or a stale scope before a destructive operation';
rollback;
