create table events (
    id uuid primary key,
    topic text not null,
    payload jsonb not null,
    created timestamptz not null default clock_timestamp()
);
create table outbox (
    event_id uuid primary key references events,
    sent timestamptz,
    routed timestamptz
);
create index pending_outbox on outbox(event_id) where sent is null;
create table delivery (
    id uuid primary key default gen_random_uuid(),
    event_id uuid not null references events,
    subscriber text not null,
    state text not null default 'READY' check(state in ('READY','SENDING','RETRY','DEAD','SENT')),
    due timestamptz not null default clock_timestamp(),
    lease uuid,
    attempts int not null default 0,
    replays int not null default 0,
    updated timestamptz not null default clock_timestamp(),
    unique(event_id, subscriber)
);
create index due_work on delivery(due,id) where state in ('READY','SENDING','RETRY');
create index recent_delivery on delivery(updated desc);
create table history (
    id bigint generated always as identity primary key,
    delivery_id uuid not null references delivery,
    worker text not null,
    outcome text not null,
    elapsed_ms bigint not null,
    recorded timestamptz not null default clock_timestamp()
);
create index trace on history(delivery_id,id);
