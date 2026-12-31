-- Store unique Apple user identifier (`sub`) for Sign in with Apple.
alter table users add column apple_sub varchar(128) unique;
