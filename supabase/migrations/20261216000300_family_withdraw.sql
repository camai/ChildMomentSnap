-- Cancel a first share when the client cannot tell whether family_save committed.
-- Both operations hold the same family lock. A withdrawal has its own request ID.
create function public.family_withdraw(p_family_id uuid, p_id uuid, p_request_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family(array['admin', 'guardian'], p_family_id);
    entry family_private.diaries;
    digest bytea := sha256(convert_to(jsonb_build_array('withdraw', fid, p_id)::text, 'UTF8'));
    prior jsonb;
begin
    if p_family_id is null or p_id is null or p_request_id is null then
        raise exception 'invalid_request';
    end if;
    select * into entry from family_private.diaries where id = p_id;
    if found and (entry.family_id <> fid or entry.author_id is distinct from me) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    prior := family_private.replay(me, p_request_id, digest, entry);
    if prior is not null then return prior; end if;

    if entry.id is null then
        -- No visible entry existed. Do not invalidate the family's current scope.
        insert into family_private.diaries(id, family_id, author_id, revision, deleted_at)
        values (p_id, fid, me, 1, clock_timestamp())
        on conflict (id) do nothing returning * into entry;
        if not found then raise exception 'forbidden' using errcode = '42501'; end if;
    elsif entry.deleted_at is null then
        -- Another device may have edited the first share while its ACK was lost.
        if entry.revision <> 1 then raise exception 'revision_conflict'; end if;
        perform family_private.retire(fid, me, p_id);
        perform family_private.touch_scope(fid);
        select * into strict entry from family_private.diaries where id = p_id;
    end if;

    -- Include uploads completed before family_save. A later upload racing this
    -- transaction is unreadable and will be swept by family_pending_photos.
    insert into family_private.photo_purge(path)
    select o.name from storage.objects o
    where o.bucket_id = 'family-photos' and o.owner_id = me::text
      and o.name like fid::text || '/' || me::text || '/' || p_id::text || '/%'
    on conflict do nothing;

    insert into family_private.changes(user_id, request_id, diary_id, fingerprint, revision)
    values (me, p_request_id, p_id, digest, entry.revision);
    return family_private.change_result(entry);
end;
$$;

revoke execute on function public.family_withdraw(uuid, uuid, uuid)
    from public, anon, authenticated, service_role;
grant execute on function public.family_withdraw(uuid, uuid, uuid) to authenticated;
