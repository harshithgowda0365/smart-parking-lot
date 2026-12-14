create table if not exists public.parking_bookings (
    id bigint generated always as identity primary key,
    owner uuid not null,
    registration text not null,
    slot_id text not null check (slot_id ~ '^[BCT][1-5]$'),
    booked_hours integer not null check (booked_hours between 1 and 53687091),
    entered_at timestamp not null,
    exited_at timestamp,
    fee integer check (fee >= 0),
    check ((exited_at is null) = (fee is null)),
    check (exited_at is null or exited_at >= entered_at)
);
create unique index if not exists parking_active_slot
    on public.parking_bookings(slot_id) where exited_at is null;
create unique index if not exists parking_active_registration
    on public.parking_bookings(registration) where exited_at is null;
create index if not exists parking_booking_owner on public.parking_bookings(owner);
create index if not exists parking_booking_exit on public.parking_bookings(exited_at);
alter table public.parking_bookings enable row level security;
