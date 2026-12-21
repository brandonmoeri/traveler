-- Login throttling: failed sign-ins in a row, and the lock they lead to (decision #6).
alter table users add column failed_logins integer not null default 0;
alter table users add column locked_until timestamp(6) with time zone;
