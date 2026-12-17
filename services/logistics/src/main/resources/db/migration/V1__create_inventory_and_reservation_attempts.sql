create table logistics.inventory_items (
    sku text primary key,
    available_quantity integer not null check (available_quantity >= 0)
);

create table logistics.reservation_attempts (
    attempt_id uuid primary key,
    mission_id uuid not null,
    fuel_sku text not null,
    quantity integer not null check (quantity > 0),
    rejection_reason text
);

create table logistics.reservations (
    reservation_id uuid primary key default gen_random_uuid(),
    attempt_id uuid not null unique references logistics.reservation_attempts (attempt_id)
);
