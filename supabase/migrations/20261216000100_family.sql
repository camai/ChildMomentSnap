-- The mobile client sees only RPC output. Device-only diaries and drafts never enter these tables.
create schema family_private;
revoke all on schema family_private from public, anon, authenticated, service_role;

create table family_private.profiles (
    user_id uuid primary key references auth.users(id) on delete cascade,
    display_name text not null check (char_length(display_name) between 1 and 40),
    adult_declared_at timestamptz not null default now(),
    terms_accepted_at timestamptz not null default now()
);

-- Existing JWTs remain unusable here until the trusted worker deletes the Auth account.
create table family_private.deletion_requests (
    user_id uuid primary key references auth.users(id) on delete cascade,
    requested_at timestamptz not null default now()
);

create table family_private.families (
    id uuid primary key default gen_random_uuid(),
    scope_version bigint not null default 1,
    pending_transfer_to uuid references family_private.profiles on delete set null
);

-- An adult belongs to one family at a time. Membership has no pending state.
create table family_private.members (
    user_id uuid primary key references family_private.profiles on delete cascade,
    family_id uuid not null references family_private.families on delete cascade,
    role text not null check (role in ('admin', 'guardian', 'viewer')),
    joined_at timestamptz not null default now()
);
create index members_by_family on family_private.members(family_id);
create unique index one_admin on family_private.members(family_id) where role = 'admin';

create table family_private.children (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references family_private.families on delete cascade,
    nickname text not null check (char_length(nickname) between 1 and 40),
    unique (family_id, id)
);
create unique index distinct_nicknames on family_private.children(family_id, lower(nickname));

create table family_private.invites (
    id uuid primary key default gen_random_uuid(),
    family_id uuid not null references family_private.families on delete cascade,
    code_hash bytea not null unique,
    role text not null check (role in ('guardian', 'viewer')),
    expires_at timestamptz not null default (clock_timestamp() + interval '24 hours'),
    accepted_by uuid references family_private.profiles on delete cascade,
    approved_at timestamptz,
    cancelled_at timestamptz
);
create index invites_by_family on family_private.invites(family_id);
create index invites_by_recipient on family_private.invites(accepted_by);

-- Deletion erases the payload. Retain the UUID and version to reject a delayed create.
create table family_private.diaries (
    id uuid primary key,
    family_id uuid not null references family_private.families on delete cascade,
    author_id uuid references family_private.profiles on delete set null,
    recorded_on date,
    created_at_millis bigint,
    content text,
    photo_path text,
    thumbnail_path text,
    revision bigint not null check (revision > 0),
    deleted_at timestamptz,
    unique (family_id, id),
    check (
        (deleted_at is null and author_id is not null and recorded_on is not null and
         created_at_millis is not null and content is not null and
         (content ~ '[^[:space:]]' or photo_path is not null) and
         (photo_path is not null or thumbnail_path is null))
        or
        (deleted_at is not null and recorded_on is null and created_at_millis is null and
         content is null and photo_path is null and thumbnail_path is null)
    )
);
create index diaries_by_date on family_private.diaries(family_id, recorded_on, created_at_millis, id)
    where deleted_at is null;
create index diaries_by_author on family_private.diaries(author_id);
create unique index original_path on family_private.diaries(photo_path) where photo_path is not null;
create unique index preview_path on family_private.diaries(thumbnail_path) where thumbnail_path is not null;

create table family_private.diary_children (
    family_id uuid not null,
    diary_id uuid not null,
    child_id uuid not null,
    primary key (diary_id, child_id),
    foreign key (family_id, diary_id) references family_private.diaries(family_id, id) on delete cascade,
    foreign key (family_id, child_id) references family_private.children(family_id, id) on delete cascade
);

create table family_private.changes (
    user_id uuid not null references family_private.profiles on delete cascade,
    request_id uuid not null,
    diary_id uuid not null references family_private.diaries on delete cascade,
    fingerprint bytea not null,
    revision bigint not null,
    primary key (user_id, request_id)
);
create index changes_by_entry on family_private.changes(diary_id);

create table family_private.hidden (
    user_id uuid not null references family_private.members on delete cascade,
    diary_id uuid not null references family_private.diaries on delete cascade,
    primary key (user_id, diary_id)
);

create table family_private.blocks (
    user_id uuid not null references family_private.members on delete cascade,
    other_id uuid not null references family_private.members on delete cascade,
    primary key (user_id, other_id),
    check (user_id <> other_id)
);

create table family_private.reports (
    id uuid primary key default gen_random_uuid(),
    reporter_id uuid references family_private.profiles on delete set null,
    user_id uuid references family_private.profiles on delete set null,
    diary_id uuid references family_private.diaries on delete set null,
    reason text not null check (char_length(reason) between 1 and 500),
    submitted_at timestamptz not null default now(),
    reviewed_at timestamptz
);

-- Storage bytes must be erased through the Storage API. Queue work in the same
-- transaction as a replacement or deletion. Unreferenced files cannot be read.
create table family_private.photo_purge (
    path text primary key,
    queued_at timestamptz not null default now()
);

do $privileges$
declare
    item regclass;
begin
    for item in select oid::regclass from pg_class
        where relnamespace = 'family_private'::regnamespace and relkind = 'r'
    loop
        execute format('alter table %s enable row level security', item);
    end loop;
end;
$privileges$;
revoke all on all tables in schema family_private from public, anon, authenticated, service_role;

-- Contact confirmation comes from Auth, never from editable user metadata.
-- Adult declaration is self-attestation. It is not an identity-provider age proof.
create function family_private.active_user()
returns uuid language sql stable security definer set search_path = '' as $$
    select u.id from auth.users u
      where u.id = auth.uid() and u.deleted_at is null and not coalesce(u.is_anonymous, false)
        and (u.email_confirmed_at is not null or u.phone_confirmed_at is not null)
        and (u.banned_until is null or u.banned_until <= now())
        and not exists (select 1 from family_private.deletion_requests q where q.user_id = u.id);
$$;

create function family_private.actor()
returns uuid language plpgsql stable security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
begin
    if me is null or not exists (select 1 from family_private.profiles where user_id = me) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    return me;
end;
$$;

-- Service-side AI eligibility. A registered adult can write alone, a viewer cannot.
create function family_private.can_write(p_user_id uuid)
returns boolean language sql stable security definer set search_path = '' as $$
    select exists (
        select 1 from family_private.profiles p
        join auth.users u on u.id = p.user_id
        left join family_private.members m on m.user_id = p.user_id
        where p.user_id = p_user_id and coalesce(m.role, 'guardian') <> 'viewer'
          and u.deleted_at is null and (u.banned_until is null or u.banned_until <= now())
          and not coalesce(u.is_anonymous, false)
          and (u.email_confirmed_at is not null or u.phone_confirmed_at is not null)
          and not exists (select 1 from family_private.deletion_requests q where q.user_id = u.id)
    );
$$;

-- Serialize role changes and mutations of the same family. Re-read membership
-- after taking the lock so a waiting edit cannot race a revocation.
create function family_private.lock_family(
    allowed text[] default array['admin','guardian','viewer'],
    expected_id uuid default null
)
returns uuid language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid;
begin
    select family_id into fid from family_private.members where user_id = me;
    if fid is null or (expected_id is not null and fid <> expected_id) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    perform 1 from family_private.families where id = fid for update;
    if not found or not exists (
        select 1 from family_private.members
        where family_id = fid and user_id = me and role = any(allowed)
    ) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    return fid;
end;
$$;

create function family_private.check_scope(fid uuid, expected bigint)
returns void language plpgsql set search_path = '' as $$
begin
    if not exists (select 1 from family_private.families
        where id = fid and scope_version = expected) then
        raise exception 'scope_changed';
    end if;
end;
$$;

create function family_private.touch_scope(fid uuid)
returns void language sql set search_path = '' as $$
    update family_private.families set scope_version = scope_version + 1 where id = fid;
$$;

create function family_private.blocked(me uuid, other uuid)
returns boolean language sql stable set search_path = '' as $$
    select exists (select 1 from family_private.blocks b where
        (b.user_id = me and b.other_id = other) or
        (b.user_id = other and b.other_id = me));
$$;

create function family_private.clean_name(value text)
returns text language plpgsql immutable set search_path = '' as $$
declare
    normalized text := btrim(value);
begin
    if normalized is null or char_length(normalized) not between 1 and 40
       or normalized !~ '[^[:space:]]' or normalized ~ '[[:cntrl:]]' then
        raise exception 'invalid_name';
    end if;
    return normalized;
end;
$$;

-- All queries in this function share one snapshot. A pending invite cannot
-- provide a family identifier, names, counts or member data to the recipient.
create function public.family_state()
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
    fid uuid;
    my_role text;
    pending text;
begin
    if me is null then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    select family_id, role into fid, my_role from family_private.members where user_id = me;
    if fid is null then
        select case when cancelled_at is not null then 'cancelled'
                    when expires_at <= now() then 'expired' else 'accepted' end
          into pending from family_private.invites
          where accepted_by = me and approved_at is null
          order by expires_at desc limit 1;
    end if;

    return jsonb_build_object(
        'user_id', me,
        'profile', (select jsonb_build_object('display_name', display_name)
            from family_private.profiles where user_id = me),
        'family_id', fid, 'role', my_role, 'join_status', pending,
        'scope_version', coalesce((select scope_version from family_private.families where id = fid), 0),
        'pending_transfer_to', (select pending_transfer_to from family_private.families
            where id = fid and (my_role = 'admin' or pending_transfer_to = me)),
        'diary_count', (select count(*) from family_private.diaries d
            where d.family_id = fid and d.deleted_at is null
              and (my_role = 'admin' or not family_private.blocked(me, d.author_id))),
        'children', coalesce((
            select jsonb_agg(jsonb_build_object('id', id, 'nickname', nickname) order by nickname, id)
            from family_private.children where family_id = fid
        ), '[]'::jsonb),
        'members', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', m.user_id, 'display_name', p.display_name, 'role', m.role,
                'blocked', exists(select 1 from family_private.blocks b
                    where b.user_id = me and b.other_id = m.user_id)
            ) order by m.role, m.joined_at, m.user_id)
            from family_private.members m join family_private.profiles p using (user_id)
            where m.family_id = fid
        ), '[]'::jsonb),
        'invites', coalesce((
            select jsonb_agg(jsonb_build_object(
                'id', i.id, 'role', i.role, 'expires_at', i.expires_at,
                'status', case when i.expires_at <= now() then 'expired'
                    when i.accepted_by is null then 'issued' else 'accepted' end,
                'display_name', case when i.expires_at > now() then p.display_name end
            ) order by i.expires_at, i.id)
            from family_private.invites i left join family_private.profiles p on p.user_id = i.accepted_by
            where my_role = 'admin' and i.family_id = fid and i.approved_at is null
              and i.cancelled_at is null and i.expires_at > now() - interval '24 hours'
        ), '[]'::jsonb)
    );
end;
$$;

create function public.family_register(p_display_name text, p_adult boolean, p_terms boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
begin
    if me is null then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    if p_adult is not true or p_terms is not true then
        raise exception 'confirmation_required';
    end if;
    -- An accepted account cannot be renamed between preview and approval.
    insert into family_private.profiles(user_id, display_name)
        values (me, family_private.clean_name(p_display_name)) on conflict (user_id) do nothing;
    return public.family_state();
end;
$$;

create function family_private.ensure_free_account(me uuid)
returns void language plpgsql set search_path = '' as $$
begin
    perform 1 from family_private.profiles where user_id = me for update;
    if not found or exists (select 1 from family_private.members where user_id = me) then
        raise exception 'already_connected';
    end if;
    if exists (select 1 from family_private.invites where accepted_by = me
            and cancelled_at is null and approved_at is null and expires_at > clock_timestamp()) then
        raise exception 'approval_pending';
    end if;
end;
$$;

create function public.family_create(p_nicknames text[])
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid;
begin
    perform family_private.ensure_free_account(me);
    if coalesce(cardinality(p_nicknames), 0) = 0 then
        raise exception 'child_required';
    end if;
    insert into family_private.families default values returning id into fid;
    insert into family_private.members(user_id, family_id, role) values (me, fid, 'admin');
    insert into family_private.children(family_id, nickname)
        select fid, family_private.clean_name(n) from unnest(p_nicknames) n;
    return public.family_state();
end;
$$;

create function public.family_add_child(p_nickname text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
begin
    insert into family_private.children(family_id, nickname)
        values (fid, family_private.clean_name(p_nickname));
    perform family_private.touch_scope(fid);
    return public.family_state();
end;
$$;

create function public.family_invite(p_scope_version bigint, p_role text default 'viewer')
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
    secret text := replace(gen_random_uuid()::text, '-', '');
    invitation family_private.invites;
begin
    perform family_private.check_scope(fid, p_scope_version);
    if p_role is null or p_role not in ('guardian', 'viewer') then
        raise exception 'invalid_role';
    end if;
    insert into family_private.invites(family_id, code_hash, role)
        values (fid, sha256(convert_to(secret, 'UTF8')), p_role) returning * into invitation;
    return jsonb_build_object('id', invitation.id, 'code', secret,
        'role', invitation.role, 'expires_at', invitation.expires_at);
end;
$$;

create function family_private.require_live_invite(invitation family_private.invites)
returns void language plpgsql set search_path = '' as $$
begin
    if invitation.id is null then
        raise exception 'invite_invalid';
    elsif invitation.cancelled_at is not null then
        raise exception 'invite_cancelled';
    elsif invitation.approved_at is not null then
        raise exception 'invite_used';
    elsif invitation.expires_at <= clock_timestamp() then
        raise exception 'invite_expired';
    end if;
end;
$$;

create function public.family_accept(p_code text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    digest bytea := sha256(convert_to(lower(btrim(p_code)), 'UTF8'));
    invitation family_private.invites;
begin
    perform 1 from family_private.families f
        join family_private.invites i on i.family_id = f.id
        where i.code_hash = digest for update of f;
    select * into invitation from family_private.invites where code_hash = digest for update;
    perform family_private.require_live_invite(invitation);
    if invitation.accepted_by is not null then
        raise exception 'invite_used';
    end if;
    perform family_private.ensure_free_account(me);
    update family_private.invites set accepted_by = me where id = invitation.id;
    return public.family_state();
end;
$$;

create function public.family_cancel(p_invite_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
begin
    update family_private.invites set cancelled_at = clock_timestamp()
        where id = p_invite_id and family_id = fid and approved_at is null and cancelled_at is null;
    if not found then raise exception 'invite_invalid'; end if;
    return public.family_state();
end;
$$;

create function public.family_approve(p_invite_id uuid, p_scope_version bigint)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
    invitation family_private.invites;
begin
    select * into invitation from family_private.invites
        where id = p_invite_id and family_id = fid for update;
    perform family_private.require_live_invite(invitation);
    if invitation.accepted_by is null then raise exception 'not_accepted'; end if;
    perform family_private.check_scope(fid, p_scope_version);
    perform 1 from family_private.profiles where user_id = invitation.accepted_by for update;
    if not found or exists(select 1 from family_private.members where user_id = invitation.accepted_by) then
        raise exception 'already_connected';
    end if;
    perform family_private.require_live_invite(invitation);
    insert into family_private.members(user_id, family_id, role)
        values (invitation.accepted_by, fid, invitation.role);
    update family_private.invites set approved_at = clock_timestamp() where id = invitation.id;
    perform family_private.touch_scope(fid);
    return public.family_state();
end;
$$;

-- The bucket is private. Do not issue signed URLs, enumerate objects, overwrite
-- existing bytes, or allow a client to delete a file another device still sees.
insert into storage.buckets(id, name, public, file_size_limit, allowed_mime_types)
    values ('family-photos', 'family-photos', false, 12582912, array['image/jpeg']);

create function family_private.may_upload(path text)
returns boolean language plpgsql stable security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
    fid uuid;
    parts text[] := string_to_array(path, '/');
    uuid_text constant text := '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$';
begin
    select family_id into fid from family_private.members
        where user_id = me and role in ('admin','guardian');
    if fid is null or path is null or cardinality(parts) <> 5 or parts[1] <> fid::text
       or parts[2] <> me::text or parts[3] !~ uuid_text or parts[4] !~ uuid_text
       or parts[5] not in ('photo.jpg', 'thumb.jpg') then
        return false;
    end if;
    return not exists (
        select 1 from family_private.diaries d where d.id = parts[3]::uuid
          and (d.family_id <> fid or d.author_id is distinct from me or d.deleted_at is not null)
    ) and not exists (
        select 1 from family_private.changes c where c.user_id = me and c.request_id = parts[4]::uuid
    ) and not exists (select 1 from family_private.photo_purge q where q.path = may_upload.path);
end;
$$;

create function family_private.may_download(path text)
returns boolean language sql stable security definer set search_path = '' as $$
    select exists (
        select 1 from family_private.diaries d
        join family_private.members m on m.family_id = d.family_id
        where m.user_id = family_private.active_user() and d.deleted_at is null
          and (d.photo_path = path or d.thumbnail_path = path)
          and not family_private.blocked(m.user_id, d.author_id)
    );
$$;

-- storage.operation is set by the Storage API for each request. Older local
-- stacks do not expose allow_only_operation(). Deny missing operation names.
create policy family_private_upload on storage.objects for insert to authenticated
with check (
    bucket_id = 'family-photos'
    and current_setting('storage.operation', true) in ('object.upload', 'storage.object.upload')
    and owner_id = (select auth.uid())::text
    and family_private.may_upload(name)
);
create policy family_private_download on storage.objects for select to authenticated
using (
    bucket_id = 'family-photos'
    and current_setting('storage.operation', true)
        in ('object.get_authenticated', 'storage.object.get_authenticated')
    and family_private.may_download(name)
);

create function family_private.queue_old_photos()
returns trigger language plpgsql set search_path = '' as $$
begin
    if old.photo_path is not null and (tg_op = 'DELETE' or old.photo_path is distinct from new.photo_path) then
        insert into family_private.photo_purge(path) values (old.photo_path) on conflict do nothing;
    end if;
    if old.thumbnail_path is not null and
       (tg_op = 'DELETE' or old.thumbnail_path is distinct from new.thumbnail_path) then
        insert into family_private.photo_purge(path) values (old.thumbnail_path) on conflict do nothing;
    end if;
    return null;
end;
$$;
create trigger retire_photos after update or delete on family_private.diaries
    for each row execute function family_private.queue_old_photos();

create function family_private.check_photo(
    proposed text, previous text, expected text, me uuid
)
returns void language plpgsql set search_path = '' as $$
begin
    if proposed is null or proposed = previous then return; end if;
    if proposed is distinct from expected then raise exception 'invalid_photo'; end if;
    perform pg_advisory_xact_lock(hashtextextended(proposed, 0));
    if not exists (
        select 1 from storage.objects o
        where o.bucket_id = 'family-photos' and o.name = proposed and o.owner_id = me::text
          and o.created_at > clock_timestamp() - interval '24 hours'
    ) or exists (select 1 from family_private.photo_purge where path = proposed) then
        raise exception 'missing_photo';
    end if;
end;
$$;

-- Invoke with the server key only. The worker removes each returned path via
-- Storage.remove(). Entries fall off the queue once the object is gone.
create function public.family_pending_photos(p_limit integer default 100)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    candidate text;
    n integer := least(greatest(p_limit, 1), 500);
begin
    delete from family_private.photo_purge q where not exists
        (select 1 from storage.objects o where o.bucket_id = 'family-photos' and o.name = q.path);
    -- Sweep abandoned uploads, including uploads racing the owner's departure.
    for candidate in
        select o.name from storage.objects o where o.bucket_id = 'family-photos'
          and (o.created_at <= clock_timestamp() - interval '24 hours'
               or not exists (select 1 from family_private.members m
                    where m.user_id::text = o.owner_id and m.family_id::text = split_part(o.name, '/', 1)))
          and not exists (select 1 from family_private.photo_purge q where q.path = o.name)
          and not exists (select 1 from family_private.diaries d
             where d.photo_path = o.name or d.thumbnail_path = o.name)
        order by o.created_at limit n
    loop
        if pg_try_advisory_xact_lock(hashtextextended(candidate, 0)) and not exists (
            select 1 from family_private.diaries d where d.photo_path = candidate or d.thumbnail_path = candidate
        ) then
            insert into family_private.photo_purge(path) values (candidate) on conflict do nothing;
        end if;
    end loop;
    return coalesce((select jsonb_agg(q.path) from
        (select path from family_private.photo_purge order by queued_at, path limit n) q), '[]'::jsonb);
end;
$$;

create function public.family_diaries(p_family_id uuid)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
begin
    if not exists (select 1 from family_private.members
        where user_id = me and family_id = p_family_id) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    return coalesce((
        select jsonb_agg(jsonb_build_object(
            'id', d.id, 'author_id', d.author_id, 'author_name', p.display_name,
            'recorded_on', d.recorded_on, 'created_at_millis', d.created_at_millis,
            'content', d.content, 'photo_path', d.photo_path, 'thumbnail_path', d.thumbnail_path,
            'revision', d.revision,
            'child_ids', (select jsonb_agg(c.child_id order by c.child_id)
                from family_private.diary_children c where c.diary_id = d.id),
            'hidden', exists (select 1 from family_private.hidden h
                where h.user_id = me and h.diary_id = d.id)
        ) order by d.recorded_on desc, d.created_at_millis desc, d.id desc)
        from family_private.diaries d join family_private.profiles p on p.user_id = d.author_id
        where d.family_id = p_family_id and d.deleted_at is null
          and not family_private.blocked(me, d.author_id)
    ), '[]'::jsonb);
end;
$$;

create function family_private.change_result(d family_private.diaries)
returns jsonb language sql immutable set search_path = '' as $$
    select jsonb_build_object('id', d.id, 'revision', d.revision, 'deleted', d.deleted_at is not null);
$$;

-- Acknowledgements contain no personal content. A delayed ACK must never
-- represent a newer revision as the result of an earlier edit.
create function family_private.replay(
    me uuid, request uuid, digest bytea, current_entry family_private.diaries
)
returns jsonb language plpgsql stable set search_path = '' as $$
declare
    previous family_private.changes;
begin
    select * into previous from family_private.changes where user_id = me and request_id = request;
    if not found then return null; end if;
    if previous.fingerprint <> digest or current_entry.id is distinct from previous.diary_id then
        raise exception 'request_reused';
    end if;
    if previous.revision <> current_entry.revision then
        if current_entry.deleted_at is not null then raise exception 'deleted'; end if;
        raise exception 'revision_conflict';
    end if;
    return family_private.change_result(current_entry);
end;
$$;

create function public.family_save(
    p_family_id uuid, p_scope_version bigint, p_id uuid, p_request_id uuid, p_revision bigint,
    p_recorded_on date, p_created_at_millis bigint, p_content text, p_child_ids uuid[],
    p_photo_path text default null, p_thumbnail_path text default null
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family(array['admin','guardian'], p_family_id);
    entry family_private.diaries;
    ids uuid[];
    digest bytea;
    prior jsonb;
    prefix text := fid::text || '/' || me::text || '/' || p_id::text || '/' || p_request_id::text || '/';
begin
    if p_family_id is null or p_id is null or p_request_id is null or p_revision is null then
        raise exception 'invalid_request';
    end if;
    select * into entry from family_private.diaries where id = p_id;
    if found and (entry.family_id <> fid or entry.author_id is distinct from me) then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    if entry.deleted_at is not null then raise exception 'deleted'; end if;

    select array_agg(distinct child order by child) into ids from unnest(p_child_ids) child;
    digest := sha256(convert_to(jsonb_build_array(
        'save', fid, p_id, p_revision, p_recorded_on, p_created_at_millis, p_content,
        ids, p_photo_path, p_thumbnail_path
    )::text, 'UTF8'));
    prior := family_private.replay(me, p_request_id, digest, entry);
    if prior is not null then return prior; end if;
    if p_revision <> coalesce(entry.revision, 0) then raise exception 'revision_conflict'; end if;
    perform family_private.check_scope(fid, p_scope_version);
    if ids is null or cardinality(ids) <> (
        select count(*) from family_private.children where family_id = fid and id = any(ids)
    ) then
        raise exception 'invalid_children';
    end if;
    if p_recorded_on is null or not isfinite(p_recorded_on) or p_created_at_millis is null
       or p_created_at_millis < 0 or p_content is null
       or (p_photo_path is null and (p_content !~ '[^[:space:]]' or p_thumbnail_path is not null)) then
        raise exception 'invalid_diary';
    end if;
    perform family_private.check_photo(p_photo_path, entry.photo_path, prefix || 'photo.jpg', me);
    perform family_private.check_photo(p_thumbnail_path, entry.thumbnail_path, prefix || 'thumb.jpg', me);
    if entry.photo_path is distinct from p_photo_path and p_thumbnail_path is not null
        and p_thumbnail_path = entry.thumbnail_path then
        raise exception 'invalid_photo';
    end if;
    if entry.id is null then
        insert into family_private.diaries(
            id, family_id, author_id, recorded_on, created_at_millis, content, photo_path, thumbnail_path, revision
        ) values (p_id, fid, me, p_recorded_on, p_created_at_millis, p_content, p_photo_path, p_thumbnail_path, 1)
        returning * into entry;
        perform family_private.touch_scope(fid);
    else
        if p_created_at_millis <> entry.created_at_millis then raise exception 'immutable_creation_time'; end if;
        update family_private.diaries set recorded_on = p_recorded_on, content = p_content,
            photo_path = p_photo_path, thumbnail_path = p_thumbnail_path, revision = revision + 1
            where id = p_id returning * into entry;
        delete from family_private.diary_children where diary_id = p_id;
    end if;
    insert into family_private.diary_children(family_id, diary_id, child_id)
        select fid, p_id, child from unnest(ids) child;
    insert into family_private.changes(user_id, request_id, diary_id, fingerprint, revision)
        values (me, p_request_id, p_id, digest, entry.revision);
    return family_private.change_result(entry);
end;
$$;

create function family_private.retire(fid uuid, me uuid, entry_id uuid)
returns void language plpgsql set search_path = '' as $$
begin
    with retired as (
        update family_private.diaries set recorded_on = null, created_at_millis = null,
            content = null, photo_path = null, thumbnail_path = null,
            deleted_at = clock_timestamp(), revision = revision + 1
        where family_id = fid and author_id = me and deleted_at is null
          and (entry_id is null or id = entry_id)
        returning id
    ), removed as (
        delete from family_private.diary_children where diary_id in (select id from retired)
    )
    delete from family_private.hidden where diary_id in (select id from retired);
end;
$$;

create function public.family_delete(p_family_id uuid, p_id uuid, p_request_id uuid, p_revision bigint)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family(array['admin','guardian'], p_family_id);
    entry family_private.diaries;
    digest bytea := sha256(convert_to(jsonb_build_array('delete', fid, p_id, p_revision)::text, 'UTF8'));
    prior jsonb;
begin
    if p_family_id is null or p_request_id is null then raise exception 'invalid_request'; end if;
    select * into entry from family_private.diaries where id = p_id and family_id = fid and author_id = me;
    if not found then raise exception 'forbidden' using errcode = '42501'; end if;
    prior := family_private.replay(me, p_request_id, digest, entry);
    if prior is not null then return prior; end if;
    if entry.deleted_at is not null then raise exception 'deleted'; end if;
    if p_revision is distinct from entry.revision then raise exception 'revision_conflict'; end if;
    perform family_private.retire(fid, me, p_id);
    perform family_private.touch_scope(fid);
    select * into entry from family_private.diaries where id = p_id;
    insert into family_private.changes(user_id, request_id, diary_id, fingerprint, revision)
        values (me, p_request_id, p_id, digest, entry.revision);
    return family_private.change_result(entry);
end;
$$;

create function public.family_hide(p_id uuid, p_hidden boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family();
begin
    if p_hidden is null or not exists (
        select 1 from family_private.diaries d where d.id = p_id and d.family_id = fid
          and d.deleted_at is null and not family_private.blocked(me, d.author_id)
    ) then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_hidden then
        insert into family_private.hidden(user_id, diary_id) values (me, p_id) on conflict do nothing;
    else
        delete from family_private.hidden where user_id = me and diary_id = p_id;
    end if;
    return jsonb_build_object('ok', true);
end;
$$;

create function public.family_block(p_user_id uuid, p_blocked boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family();
begin
    if p_user_id = me or p_blocked is null or not exists (
        select 1 from family_private.members where family_id = fid and user_id = p_user_id
    ) then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_blocked then
        insert into family_private.blocks(user_id, other_id) values (me, p_user_id) on conflict do nothing;
    else
        delete from family_private.blocks where user_id = me and other_id = p_user_id;
    end if;
    perform family_private.touch_scope(fid);
    return jsonb_build_object('ok', true);
end;
$$;

create function public.family_report(p_user_id uuid, p_id uuid, p_reason text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family();
begin
    if p_user_id = me or not exists (
        select 1 from family_private.members where family_id = fid and user_id = p_user_id
    ) then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_id is not null and not exists (
        select 1 from family_private.diaries d where d.family_id = fid and d.id = p_id
          and d.author_id = p_user_id and d.deleted_at is null and not family_private.blocked(me, d.author_id)
    ) then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_reason is null or p_reason !~ '[^[:space:]]' or char_length(p_reason) > 500 then
        raise exception 'invalid_reason';
    end if;
    insert into family_private.reports(reporter_id, user_id, diary_id, reason)
        values (me, p_user_id, p_id, btrim(p_reason));
    return jsonb_build_object('ok', true);
end;
$$;

-- Leaving or losing membership removes only that person's shared copies.
-- Closing a space is a separate action, available only to its current admin.
create function family_private.detach(fid uuid, target uuid)
returns void language plpgsql set search_path = '' as $$
begin
    perform family_private.retire(fid, target, null);
    delete from family_private.changes where user_id = target;
    update family_private.families set pending_transfer_to = null where id = fid and pending_transfer_to = target;
    delete from family_private.members where user_id = target and family_id = fid;
    perform family_private.touch_scope(fid);
end;
$$;

create function public.family_member(p_user_id uuid, p_role text)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
begin
    if p_role is null or p_role not in ('viewer', 'guardian', 'remove') then
        raise exception 'invalid_role';
    end if;
    if not exists (select 1 from family_private.members where user_id = p_user_id
        and family_id = fid and role <> 'admin') then
        raise exception 'forbidden' using errcode = '42501';
    end if;
    if p_role = 'remove' then
        perform family_private.detach(fid, p_user_id);
    else
        if p_role <> 'guardian' then
            update family_private.families set pending_transfer_to = null
                where id = fid and pending_transfer_to = p_user_id;
        end if;
        update family_private.members set role = p_role where family_id = fid and user_id = p_user_id;
        perform family_private.touch_scope(fid);
    end if;
    return public.family_state();
end;
$$;

create function public.family_transfer(p_user_id uuid)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family(array['admin']);
begin
    -- The current admin can withdraw a proposal by passing null.
    if p_user_id is not null and not exists (select 1 from family_private.members
        where user_id = p_user_id and family_id = fid and role = 'guardian') then
        raise exception 'guardian_required';
    end if;
    update family_private.families set pending_transfer_to = p_user_id where id = fid;
    return public.family_state();
end;
$$;

create function public.family_accept_transfer()
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.actor();
    fid uuid := family_private.lock_family(array['guardian']);
begin
    update family_private.families set pending_transfer_to = null where id = fid and pending_transfer_to = me;
    if not found then raise exception 'no_transfer'; end if;
    update family_private.members set role = 'guardian' where family_id = fid and role = 'admin';
    update family_private.members set role = 'admin' where family_id = fid and user_id = me;
    update family_private.invites set cancelled_at = clock_timestamp()
        where family_id = fid and approved_at is null and cancelled_at is null;
    perform family_private.touch_scope(fid);
    return public.family_state();
end;
$$;

create function family_private.leave_space(fid uuid, me uuid, close_space boolean)
returns void language plpgsql set search_path = '' as $$
begin
    if exists (select 1 from family_private.members where family_id = fid and user_id = me and role = 'admin') then
        if close_space is not true then raise exception 'transfer_or_close_required'; end if;
        delete from family_private.families where id = fid;
    else
        if close_space is not false then raise exception 'forbidden' using errcode = '42501'; end if;
        perform family_private.detach(fid, me);
    end if;
end;
$$;

create function public.family_leave(p_close boolean)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    fid uuid := family_private.lock_family();
begin
    perform family_private.leave_space(fid, family_private.actor(), p_close);
    return public.family_state();
end;
$$;

create function public.family_delete_account(p_confirm boolean, p_close boolean default false)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    me uuid := family_private.active_user();
    fid uuid;
begin
    if me is null then raise exception 'forbidden' using errcode = '42501'; end if;
    if p_confirm is not true then raise exception 'confirmation_required'; end if;
    select family_id into fid from family_private.members where user_id = me;
    if fid is not null then
        perform family_private.lock_family(expected_id => fid);
    end if;
    perform 1 from family_private.profiles where user_id = me for update;
    if fid is distinct from (select family_id from family_private.members where user_id = me) then
        raise exception 'scope_changed';
    end if;
    if fid is not null then
        perform family_private.leave_space(fid, me, p_close);
    end if;
    insert into family_private.deletion_requests(user_id) values (me);
    delete from family_private.profiles where user_id = me;
    return jsonb_build_object('status', 'requested');
end;
$$;

-- Auth admin deletion is a service operation. Wait until the Storage API has
-- removed objects owned by this user, otherwise Auth can reject the deletion.
create function public.family_pending_accounts(p_limit integer default 100)
returns jsonb language sql stable security definer set search_path = '' as $$
    select coalesce(jsonb_agg(q.user_id), '[]'::jsonb) from (
        select r.user_id from family_private.deletion_requests r
        where not exists (select 1 from storage.objects o
            where o.bucket_id = 'family-photos' and o.owner_id = r.user_id::text)
        order by r.requested_at limit least(greatest(p_limit, 1), 500)
    ) q;
$$;

create function public.family_pending_reports(p_limit integer default 100)
returns jsonb language sql stable security definer set search_path = '' as $$
    select coalesce(jsonb_agg(q), '[]'::jsonb) from (
        select id, user_id, diary_id, reason, submitted_at from family_private.reports
        where reviewed_at is null order by submitted_at limit least(greatest(p_limit, 1), 500)
    ) q;
$$;

create function public.family_reviewed(p_report_id uuid)
returns void language sql security definer set search_path = '' as $$
    update family_private.reports set reviewed_at = clock_timestamp()
        where id = p_report_id and reviewed_at is null;
$$;

-- Expose only the RPCs below. Supabase projects can have explicit grants in
-- addition to PostgreSQL's default PUBLIC execute grant.
revoke execute on all functions in schema family_private from public, anon, authenticated, service_role;
grant usage on schema family_private to authenticated;
grant execute on function family_private.may_upload(text), family_private.may_download(text) to authenticated;

revoke execute on function
    public.family_state, public.family_register, public.family_create, public.family_add_child,
    public.family_invite, public.family_accept, public.family_approve, public.family_cancel,
    public.family_diaries, public.family_save, public.family_delete, public.family_hide,
    public.family_block, public.family_report, public.family_member, public.family_transfer,
    public.family_accept_transfer, public.family_leave, public.family_delete_account,
    public.family_pending_photos, public.family_pending_accounts, public.family_pending_reports,
    public.family_reviewed
from public, anon, authenticated, service_role;

grant execute on function
    public.family_state, public.family_register, public.family_create, public.family_add_child,
    public.family_invite, public.family_accept, public.family_approve, public.family_cancel,
    public.family_diaries, public.family_save, public.family_delete, public.family_hide,
    public.family_block, public.family_report, public.family_member, public.family_transfer,
    public.family_accept_transfer, public.family_leave, public.family_delete_account
to authenticated;

grant execute on function
    public.family_pending_photos, public.family_pending_accounts, public.family_pending_reports,
    public.family_reviewed
to service_role;
