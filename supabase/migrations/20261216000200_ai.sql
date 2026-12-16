-- Only the authenticated Edge Function can change a quota. Neither request
-- bodies, access tokens, nor generated text enter this schema.
create schema ai_private;
revoke all on schema ai_private from public, anon, authenticated, service_role;

create table ai_private.consents (
    user_id uuid primary key references family_private.profiles on delete cascade,
    policy_version text not null,
    granted_at timestamptz not null
);

create table ai_private.requests (
    user_id uuid not null references family_private.profiles on delete cascade,
    request_id uuid not null,
    state text not null check (state in ('running', 'succeeded', 'failed', 'cancelled')),
    attempt_id uuid,
    lease_until timestamptz,
    succeeded_at timestamptz,
    primary key (user_id, request_id),
    check ((state = 'running') = (attempt_id is not null and lease_until is not null)),
    check ((state = 'succeeded') = (succeeded_at is not null))
);
create index ai_success_month on ai_private.requests(user_id, succeeded_at) where state = 'succeeded';
create index ai_active on ai_private.requests(user_id, lease_until) where state = 'running';

create table ai_private.reports (
    user_id uuid not null,
    request_id uuid not null,
    reason text not null check (reason in ('inaccurate', 'inappropriate', 'privacy', 'other')),
    reported_at timestamptz not null,
    resolved_at timestamptz,
    primary key (user_id, request_id),
    foreign key (user_id, request_id) references ai_private.requests on delete cascade
);

-- A conservative per-call estimate includes attempts which could cost the
-- operator money even if generation fails. Only successes count for the user.
create table ai_private.monthly_cost (
    month_kst date primary key,
    attempts bigint not null,
    estimated_micro_usd bigint not null,
    alert_at timestamptz
);

alter table ai_private.consents enable row level security;
alter table ai_private.requests enable row level security;
alter table ai_private.reports enable row level security;
alter table ai_private.monthly_cost enable row level security;
revoke all on all tables in schema ai_private from public, anon, authenticated, service_role;

-- The clock override is private to allow deterministic boundary tests. The
-- service RPC below samples the database clock after taking the user's lock.
create function ai_private.transition(
    p_user_id uuid, p_action text, p_policy_version text, p_monthly_limit integer,
    p_request_id uuid, p_attempt_id uuid, p_reason text,
    p_cost bigint, p_budget bigint, p_alert bigint, p_clock timestamptz default null
) returns jsonb language plpgsql set search_path = '' as $$
declare
    at_time timestamptz;
    month_kst date;
    month_start timestamptz;
    reset_at timestamptz;
    allowed boolean;
    enabled boolean;
    consented boolean;
    available integer;
    active integer;
    previous ai_private.requests%rowtype;
    code text := 'OK';
begin
    -- Serialize retries, finalization, cancellation and revocation for one account.
    perform 1 from family_private.profiles where user_id = p_user_id for update;
    if not found then return jsonb_build_object('code', 'FORBIDDEN'); end if;

    at_time := coalesce(p_clock, clock_timestamp());
    month_kst := date_trunc('month', at_time at time zone 'Asia/Seoul')::date;
    month_start := month_kst::timestamp at time zone 'Asia/Seoul';
    reset_at := (month_kst + interval '1 month') at time zone 'Asia/Seoul';
    allowed := family_private.can_write(p_user_id);
    enabled := allowed and coalesce(
        char_length(p_policy_version) between 1 and 128 and p_monthly_limit > 0
        and p_cost > 0 and p_budget >= p_cost and p_alert between 1 and p_budget,
        false
    );

    if p_action in ('revoke', 'consent') then
        if p_action = 'consent' and not enabled then
            return jsonb_build_object('code', case when allowed then 'UNAVAILABLE' else 'FORBIDDEN' end);
        end if;
        if p_action = 'revoke' or not exists (
            select 1 from ai_private.consents where user_id = p_user_id and policy_version = p_policy_version
        ) then
            delete from ai_private.consents where user_id = p_user_id;
            update ai_private.requests set state = 'cancelled', attempt_id = null, lease_until = null
                where user_id = p_user_id and state = 'running';
            if p_action = 'consent' then
                insert into ai_private.consents values (p_user_id, p_policy_version, at_time);
            end if;
        end if;
    end if;
    consented := enabled and exists (
        select 1 from ai_private.consents where user_id = p_user_id and policy_version = p_policy_version
    );
    select greatest(0, coalesce(p_monthly_limit, 0) - count(*)) into available
    from ai_private.requests
    where user_id = p_user_id and state = 'succeeded'
      and succeeded_at >= month_start and succeeded_at < reset_at;

    if p_action in ('start', 'check', 'succeed', 'fail', 'cancel', 'report') then
        if p_request_id is null then return jsonb_build_object('code','INVALID_REQUEST'); end if;
        select * into previous from ai_private.requests
        where user_id = p_user_id and request_id = p_request_id;

        if p_action = 'report' then
            if previous.state is distinct from 'succeeded' then code := 'NOT_FOUND';
            elsif p_reason is null or p_reason not in ('inaccurate', 'inappropriate', 'privacy', 'other') then
                code := 'INVALID_REQUEST';
            else
                insert into ai_private.reports (user_id, request_id, reason, reported_at)
                values (p_user_id, p_request_id, p_reason, at_time) on conflict do nothing;
            end if;
        elsif previous.state = 'succeeded' then
            code := 'ALREADY_COMPLETED';
        elsif p_action = 'cancel' then
            -- A cancellation may arrive before the generation request.
            insert into ai_private.requests (user_id, request_id, state)
            values (p_user_id, p_request_id, 'cancelled')
            on conflict (user_id, request_id) do update
                set state = 'cancelled', attempt_id = null, lease_until = null;
        elsif previous.state = 'cancelled' then
            code := 'CANCELLED';
        elsif p_attempt_id is null then
            code := 'INVALID_REQUEST';
        elsif p_action = 'fail' then
            -- A late error from a timed-out attempt must not release its replacement.
            update ai_private.requests set state = 'failed', attempt_id = null, lease_until = null
                where user_id = p_user_id and request_id = p_request_id
                  and attempt_id = p_attempt_id and state = 'running';
        elsif not allowed then code := 'FORBIDDEN';
        elsif not enabled then code := 'UNAVAILABLE';
        elsif not consented then code := 'CONSENT_REQUIRED';
        elsif p_action = 'start' then
            select count(*) into active from ai_private.requests
            where user_id = p_user_id and state = 'running' and lease_until > at_time;
            if previous.state = 'running' and previous.lease_until > at_time then code := 'IN_PROGRESS';
            elsif available = 0 then code := 'LIMIT_REACHED';
            elsif active >= available then code := 'IN_PROGRESS';
            else
                insert into ai_private.monthly_cost as m values
                    (month_kst, 1, p_cost, case when p_cost >= p_alert then at_time end)
                on conflict on constraint monthly_cost_pkey do update set
                    attempts = m.attempts + 1,
                    estimated_micro_usd = m.estimated_micro_usd + p_cost,
                    alert_at = coalesce(m.alert_at,
                        case when m.estimated_micro_usd + p_cost >= p_alert then at_time end)
                where m.estimated_micro_usd + p_cost <= p_budget;
                if found then
                    insert into ai_private.requests (user_id, request_id, state, attempt_id, lease_until)
                    values (p_user_id, p_request_id, 'running', p_attempt_id, at_time + interval '30 seconds')
                    on conflict (user_id, request_id) do update set
                        state = 'running', attempt_id = excluded.attempt_id, lease_until = excluded.lease_until;
                else
                    code := 'UNAVAILABLE';
                end if;
            end if;
        elsif previous.state is distinct from 'running' or previous.attempt_id is distinct from p_attempt_id
              or previous.lease_until <= at_time then
            code := 'CANCELLED';
        elsif p_action = 'succeed' then
            -- Use the month at successful completion even if generation crossed midnight.
            if available = 0 then
                code := 'LIMIT_REACHED';
            else
                update ai_private.requests
                set state = 'succeeded', succeeded_at = at_time, attempt_id = null, lease_until = null
                where user_id = p_user_id and request_id = p_request_id;
                available := available - 1;
            end if;
        end if;
    elsif p_action is null or p_action not in ('status', 'consent', 'revoke') then
        code := 'INVALID_REQUEST';
    end if;

    return jsonb_build_object(
        'code', code, 'enabled', enabled, 'consented', consented,
        'remaining', case when enabled then available else 0 end, 'resetAt', reset_at
    );
end;
$$;

create function public.ai_draft_event(
    p_user_id uuid, p_action text, p_policy_version text, p_monthly_limit integer,
    p_request_id uuid, p_attempt_id uuid, p_reason text, p_cost bigint, p_budget bigint, p_alert bigint
) returns jsonb language sql security definer set search_path = '' as $$
    select ai_private.transition(
        p_user_id, p_action, p_policy_version, p_monthly_limit, p_request_id, p_attempt_id,
        p_reason, p_cost, p_budget, p_alert
    );
$$;
revoke execute on all functions in schema ai_private from public, anon, authenticated, service_role;
revoke execute on function public.ai_draft_event from public, anon, authenticated, service_role;
grant execute on function public.ai_draft_event to service_role;
