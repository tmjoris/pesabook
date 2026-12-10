-- Who made the call on a held transfer. The subject of the reviewer's token,
-- so a decision can be traced to a person rather than only to a reason.
alter table transfer
    add column reviewed_by varchar(255) null;
