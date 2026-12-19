create table mission_control.missions
(
    mission_id      uuid primary key default gen_random_uuid(),
    idempotency_key varchar(255) not null unique,
    mission_name    varchar(150) not null,
    fuel_units      integer not null check (fuel_units > 0),
    check (length(btrim(idempotency_key)) > 0),
    check (length(btrim(mission_name)) > 0)
);

create table mission_control.preparation_attempts
(
    preparation_attempt_id uuid primary key default gen_random_uuid(),
    mission_id             uuid not null unique
        references mission_control.missions (mission_id) on delete cascade,
    status                 varchar(32) not null default 'PENDING',
    reservation_id         uuid,
    rejection_reason       varchar(500),
    check (
        (status in ('PENDING', 'PENDING_RECONCILIATION')
            and reservation_id is null and rejection_reason is null)
            or (status = 'RESOURCES_RESERVED'
            and reservation_id is not null and rejection_reason is null)
            or (status = 'REJECTED'
            and reservation_id is null and rejection_reason is not null)
        )
);
