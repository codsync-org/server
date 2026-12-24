-- Guests use the app without Google sign-in. They can link Google later and keep their data.
alter table users alter column google_sub drop not null;
alter table users alter column email drop not null;
alter table users add column is_guest boolean not null default false;
