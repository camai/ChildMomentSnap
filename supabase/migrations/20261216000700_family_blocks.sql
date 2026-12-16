-- A block belongs to two accounts. Replacing either family membership must
-- preserve it, including when an admin approves a new invitation later.
alter table family_private.blocks
    drop constraint blocks_user_id_fkey,
    drop constraint blocks_other_id_fkey,
    add constraint blocks_user_id_fkey foreign key (user_id)
        references family_private.profiles(user_id) on delete cascade,
    add constraint blocks_other_id_fkey foreign key (other_id)
        references family_private.profiles(user_id) on delete cascade;

-- The primary key already indexes the account that initiated the block.
create index blocks_by_other on family_private.blocks(other_id);
