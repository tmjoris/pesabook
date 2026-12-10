-- The review queue is read a page at a time by seeking past (created_at, id),
-- so the index carries id as a tie breaker and the seek never sorts.
create index transfer_status_created_id_idx on transfer (status, created_at desc, id desc);
drop index transfer_status_created_idx;
