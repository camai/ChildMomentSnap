-- The current receipt is cleared when a timed-out attempt is replaced. Keep
-- one bit per logical request so the original delivery remains reportable.
-- Successful requests predating the ACK protocol had no separate receipt.
alter table ai_private.requests add column delivered boolean not null default false;
update ai_private.requests set delivered = true where receipt_hash is not null or state = 'succeeded';

create or replace function ai_private.delivery_event(
    p_user_id uuid, p_action text, p_policy_version text, p_monthly_limit integer,
    p_request_id uuid, p_attempt_id uuid, p_reason text,
    p_cost bigint, p_budget bigint, p_alert bigint, p_clock timestamptz default null
) returns jsonb language plpgsql set search_path = '' as $$
declare
    current_request ai_private.requests%rowtype;
    internal_action text := p_action;
    receipt bytea := sha256(uuid_send(p_attempt_id));
    instant timestamptz;
    result jsonb;
begin
    -- Only ACK can reach the original successful-charge transition.
    if p_action = 'succeed' then return jsonb_build_object('code', 'INVALID_REQUEST'); end if;
    perform 1 from family_private.profiles where user_id = p_user_id for update;
    if not found then return jsonb_build_object('code', 'FORBIDDEN'); end if;
    instant := coalesce(p_clock, clock_timestamp());

    if p_action = 'report' then
        if p_request_id is null or p_reason is null
            or p_reason not in ('inaccurate', 'inappropriate', 'privacy', 'other') then
            return jsonb_build_object('code', 'INVALID_REQUEST');
        end if;
        -- Reporting one's own result remains available after consent withdrawal
        -- or loss of family write access. The account itself must still be active.
        if not exists (
            select 1 from auth.users u where u.id = p_user_id
                and u.deleted_at is null and not coalesce(u.is_anonymous, false)
                and (u.email_confirmed_at is not null or u.phone_confirmed_at is not null)
                and (u.banned_until is null or u.banned_until <= now())
                and not exists (
                    select 1 from family_private.deletion_requests q where q.user_id = u.id
                )
        ) then
            return jsonb_build_object('code', 'FORBIDDEN');
        end if;
        if not exists (
            select 1 from ai_private.requests
            where user_id = p_user_id and request_id = p_request_id and delivered
        ) then
            return jsonb_build_object('code', 'NOT_FOUND');
        end if;
        insert into ai_private.reports (user_id, request_id, reason, reported_at)
        values (p_user_id, p_request_id, p_reason, instant)
        on conflict (user_id, request_id) do nothing;
        internal_action := 'status';
    elsif p_action in ('deliver', 'ack') then
        if p_request_id is null or p_attempt_id is null then
            return jsonb_build_object('code', 'INVALID_REQUEST');
        end if;
        if not family_private.can_write(p_user_id) then
            update ai_private.requests
            set state = 'cancelled', attempt_id = null, lease_until = null
            where user_id = p_user_id and state = 'running';
            return jsonb_build_object('code', 'FORBIDDEN');
        end if;
        select * into current_request from ai_private.requests
            where user_id = p_user_id and request_id = p_request_id;
        if not found or current_request.state not in ('running', 'succeeded')
            or (current_request.state = 'running' and (
                current_request.attempt_id <> p_attempt_id or current_request.lease_until <= instant
            )) then
            return jsonb_build_object('code', 'CANCELLED');
        end if;
        if current_request.attempt_policy is distinct from p_policy_version then
            return jsonb_build_object('code', 'CONSENT_REQUIRED');
        end if;

        if p_action = 'deliver' then
            internal_action := 'check';
        else
            if current_request.receipt_hash is distinct from receipt then
                return jsonb_build_object('code', 'CANCELLED');
            end if;
            -- An ACK response can also be lost. Replaying the matching receipt
            -- returns the current balance without another dispatch or charge.
            internal_action := case when current_request.state = 'succeeded'
                then 'status' else 'succeed' end;
        end if;
    end if;

    result := ai_private.transition(
        p_user_id, internal_action, p_policy_version, p_monthly_limit, p_request_id, p_attempt_id,
        p_reason, p_cost, p_budget, p_alert, instant
    );
    if result->>'code' <> 'OK' then return result; end if;

    if p_action = 'start' then
        -- After an expired lease, the same logical request uses a fresh UUID.
        update ai_private.requests set attempt_policy = p_policy_version, receipt_hash = null
            where user_id = p_user_id and request_id = p_request_id;
    elsif p_action = 'deliver' then
        -- Repeating this step cannot extend the deadline.
        update ai_private.requests
        set delivered = true, receipt_hash = receipt, lease_until = instant + interval '120 seconds'
            where user_id = p_user_id and request_id = p_request_id and receipt_hash is null;
    elsif p_action = 'ack' and internal_action = 'status' then
        if result->>'enabled' <> 'true' then return jsonb_build_object('code', 'UNAVAILABLE'); end if;
        if result->>'consented' <> 'true' then return jsonb_build_object('code', 'CONSENT_REQUIRED'); end if;
    end if;
    return result;
end;
$$;

revoke execute on function ai_private.delivery_event from public, anon, authenticated, service_role;
