-- A provider result only reserves a slot. Charge the user when the app confirms
-- receipt of that exact response. Do not store the response, even temporarily.
alter table ai_private.requests
    add column attempt_policy text,
    add column receipt_hash bytea;

create function ai_private.delivery_event(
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

    if p_action in ('deliver', 'ack') then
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
        update ai_private.requests set receipt_hash = receipt, lease_until = instant + interval '120 seconds'
            where user_id = p_user_id and request_id = p_request_id and receipt_hash is null;
    elsif p_action = 'ack' and internal_action = 'status' then
        if result->>'enabled' <> 'true' then return jsonb_build_object('code', 'UNAVAILABLE'); end if;
        if result->>'consented' <> 'true' then return jsonb_build_object('code', 'CONSENT_REQUIRED'); end if;
    end if;
    return result;
end;
$$;

revoke execute on function ai_private.delivery_event from public, anon, authenticated, service_role;

create or replace function public.ai_draft_event(
    p_user_id uuid, p_action text, p_policy_version text, p_monthly_limit integer,
    p_request_id uuid, p_attempt_id uuid, p_reason text, p_cost bigint, p_budget bigint, p_alert bigint
) returns jsonb language sql security definer set search_path = '' as $$
    select ai_private.delivery_event(
        p_user_id, p_action, p_policy_version, p_monthly_limit, p_request_id, p_attempt_id,
        p_reason, p_cost, p_budget, p_alert
    );
$$;
revoke execute on function public.ai_draft_event from public, anon, authenticated;
grant execute on function public.ai_draft_event to service_role;
