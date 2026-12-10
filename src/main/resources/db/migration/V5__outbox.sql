-- Events about transfers, written in the same transaction as the transfer.
-- A relay publishes them to Kafka afterwards. Writing to Kafka directly from
-- the request would either publish an event for a transfer that then rolled
-- back, or commit a transfer whose event was never sent.
create table outbox_event (
    id            uuid primary key,
    aggregate_id  uuid         not null,
    event_type    varchar(64)  not null,
    payload       text         not null,
    created_at    timestamptz  not null default now(),
    published_at  timestamptz  null
);

-- The relay only ever asks for what has not been sent yet, oldest first.
create index outbox_unpublished_idx on outbox_event (created_at) where published_at is null;
