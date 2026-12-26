-- Track whether Google sign-in onboarding (name + college) has been completed.
alter table users add column onboarding_completed boolean not null default true;
alter table users alter column onboarding_completed set default false;
