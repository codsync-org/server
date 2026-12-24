-- Proving a linked handle belongs to the user: a short code they put in their public profile for a while.
alter table platform_accounts add column verify_code varchar(16);
alter table platform_accounts add column verify_expires_at timestamptz;
alter table platform_accounts add column verified_at timestamptz;
