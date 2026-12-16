-- Auth removal can finish before a phone reconnects. Keep only a digest of
-- a fresh 32-byte device secret, with no reference to the user or the family.
create table family_private.deletion_receipts (
    receipt_hash bytea primary key check (octet_length(receipt_hash) = 32),
    received_at timestamptz not null default clock_timestamp()
);
create index deletion_receipts_by_time on family_private.deletion_receipts(received_at);
alter table family_private.deletion_receipts enable row level security;
revoke all on family_private.deletion_receipts from public, anon, authenticated, service_role;

create function public.family_request_deletion(
    p_family_id uuid, p_scope_version bigint, p_confirm boolean, p_close boolean, p_receipt text
)
returns jsonb language plpgsql security definer set search_path = '' as $$
declare
    result jsonb;
begin
    if p_receipt is null or octet_length(p_receipt) <> 64 or
        p_receipt collate "C" !~ '^[0-9a-f]{64}$' then
        raise exception 'invalid_receipt';
    end if;

    -- A duplicate must roll back the entire deletion, including a space closure.
    result := public.family_delete_account(p_family_id, p_scope_version, p_confirm, p_close);
    insert into family_private.deletion_receipts(receipt_hash)
        values (sha256(decode(p_receipt, 'hex'))) on conflict do nothing;
    if not found then raise exception 'receipt_reused'; end if;
    return result;
end;
$$;

-- The original session can no longer authenticate. This is proof of acceptance
-- only, not of completion of the Storage or Auth cleanup.
create function public.family_deletion_received(p_receipt text)
returns jsonb language plpgsql stable security definer set search_path = '' as $$
begin
    if p_receipt is null or octet_length(p_receipt) <> 64 or
        p_receipt collate "C" !~ '^[0-9a-f]{64}$' then
        return jsonb_build_object('received', false);
    end if;
    return jsonb_build_object('received', exists (
        select 1 from family_private.deletion_receipts
        where receipt_hash = sha256(decode(p_receipt, 'hex'))
            and received_at > statement_timestamp() - interval '720 hours'
    ));
end;
$$;

-- Piggyback on the service worker's existing POST without changing its list of IDs.
alter function public.family_pending_accounts(integer) set schema family_private;
revoke all on function family_private.family_pending_accounts(integer)
    from public, anon, authenticated, service_role;
create function public.family_pending_accounts(p_limit integer default 100)
returns jsonb language plpgsql security definer set search_path = '' as $$
begin
    delete from family_private.deletion_receipts
        where received_at <= statement_timestamp() - interval '720 hours';
    return family_private.family_pending_accounts(p_limit);
end;
$$;

revoke all on function public.family_request_deletion, public.family_deletion_received,
    public.family_pending_accounts from public, anon, authenticated, service_role;
grant execute on function public.family_request_deletion to authenticated;
grant execute on function public.family_deletion_received to anon, authenticated;
grant execute on function public.family_pending_accounts to service_role;
