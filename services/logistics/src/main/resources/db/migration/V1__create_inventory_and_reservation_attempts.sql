create table logistics.inventory_items (
    sku varchar(64) primary key,
    available_quantity integer not null check (available_quantity >= 0)
);

create table logistics.reservation_attempts (
    attempt_id uuid primary key,
    mission_id uuid not null,
    fuel_sku varchar(64) not null,
    quantity integer not null check (quantity > 0),
    rejection_reason varchar(500)
);

create table logistics.reservations (
    reservation_id uuid primary key default gen_random_uuid(),
    attempt_id uuid not null unique references logistics.reservation_attempts (attempt_id)
);
