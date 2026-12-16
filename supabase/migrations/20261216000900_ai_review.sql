-- The operator sees an opaque case number. Keep the owner/request key private
-- for duplicate suppression and for cascading erasure with the profile.
alter table ai_private.reports
    add column report_id uuid not null default gen_random_uuid() unique;

create index ai_reports_pending on ai_private.reports(reported_at, report_id)
    where resolved_at is null;

create function public.ai_pending_reports(p_limit integer default 100)
returns jsonb language sql stable security definer set search_path = '' as $$
    select coalesce(jsonb_agg(pending order by pending.reported_at, pending.report_id), '[]'::jsonb)
    from (
        select report_id, reason, reported_at
        from ai_private.reports
        where resolved_at is null
        order by reported_at, report_id
        limit least(greatest(coalesce(p_limit, 100), 1), 500)
    ) pending;
$$;

create function public.ai_reviewed(p_report_id uuid)
returns void language sql security definer set search_path = '' as $$
    update ai_private.reports set resolved_at = clock_timestamp()
    where report_id = p_report_id and resolved_at is null;
$$;

revoke execute on function public.ai_pending_reports(integer), public.ai_reviewed(uuid)
    from public, anon, authenticated, service_role;
grant execute on function public.ai_pending_reports(integer), public.ai_reviewed(uuid)
    to service_role;
