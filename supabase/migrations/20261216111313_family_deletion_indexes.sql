-- Bound foreign-key lookups when a family, member, diary or child is removed.
-- The diary_children primary key serves diary-first reads, not child-first reads.
create index diary_children_family_child_idx on family_private.diary_children (family_id, child_id);
create index diary_children_family_diary_idx on family_private.diary_children (family_id, diary_id);
create index families_pending_transfer_idx on family_private.families (pending_transfer_to);
create index hidden_diary_idx on family_private.hidden (diary_id);
create index reports_diary_idx on family_private.reports (diary_id);
create index reports_reporter_idx on family_private.reports (reporter_id);
create index reports_user_idx on family_private.reports (user_id);
