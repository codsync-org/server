create table users (
    id              bigserial primary key,
    google_sub      varchar(64)  not null unique,
    email           varchar(320) not null,
    avatar_url      varchar(500),
    display_name    varchar(80)  not null,
    username        varchar(40)  not null unique,
    college         varchar(160),
    timezone        varchar(64)  not null default 'Asia/Kolkata',
    created_at      timestamptz  not null default now()
);

create table refresh_tokens (
    id          bigserial primary key,
    user_id     bigint not null references users(id) on delete cascade,
    token_hash  varchar(64) not null unique,
    family_id   uuid not null,
    expires_at  timestamptz not null,
    revoked_at  timestamptz,
    created_at  timestamptz not null default now()
);
create index refresh_tokens_user on refresh_tokens(user_id);

-- One linked account per platform per user
create table platform_accounts (
    id              bigserial primary key,
    user_id         bigint not null references users(id) on delete cascade,
    platform        varchar(20) not null,
    handle          varchar(80) not null,
    status          varchar(20) not null default 'PENDING',   -- PENDING, OK, ERROR
    last_error      varchar(300),
    last_synced_at  timestamptz,
    created_at      timestamptz not null default now(),
    unique (user_id, platform)
);

-- Latest snapshot of numbers per account
create table platform_stats (
    account_id          bigint primary key references platform_accounts(id) on delete cascade,
    total_solved        int not null default 0,
    easy_solved         int not null default 0,
    medium_solved       int not null default 0,
    hard_solved         int not null default 0,
    rating              int,
    max_rating          int,
    rank_title          varchar(40),
    contests_attended   int not null default 0,
    updated_at          timestamptz not null default now()
);

create table daily_activity (
    account_id   bigint not null references platform_accounts(id) on delete cascade,
    day          date not null,
    submissions  int not null,
    primary key (account_id, day)
);

create table rating_history (
    account_id    bigint not null references platform_accounts(id) on delete cascade,
    contest_name  varchar(200) not null,
    contest_at    timestamptz not null,
    rating        int not null,
    contest_rank  int,
    primary key (account_id, contest_at, contest_name)
);

create table topic_stats (
    account_id  bigint not null references platform_accounts(id) on delete cascade,
    topic       varchar(80) not null,
    solved      int not null,
    primary key (account_id, topic)
);

-- Aggregated per user; the leaderboard reads from here
create table user_stats (
    user_id            bigint primary key references users(id) on delete cascade,
    total_solved       int not null default 0,
    easy_solved        int not null default 0,
    medium_solved      int not null default 0,
    hard_solved        int not null default 0,
    active_days        int not null default 0,
    current_streak     int not null default 0,
    max_streak         int not null default 0,
    total_contests     int not null default 0,
    leetcode_rating    int,
    codeforces_rating  int,
    codechef_rating    int,
    atcoder_rating     int,
    score              numeric(6,2) not null default 0,
    last_manual_sync   timestamptz,
    updated_at         timestamptz not null default now()
);
create index user_stats_score on user_stats(score desc);
create index user_stats_total on user_stats(total_solved desc);

create table contests (
    id           bigserial primary key,
    platform     varchar(20) not null,
    external_id  varchar(80) not null,
    name         varchar(300) not null,
    url          varchar(500) not null,
    start_at     timestamptz not null,
    end_at       timestamptz not null,
    updated_at   timestamptz not null default now(),
    unique (platform, external_id)
);
create index contests_start on contests(start_at);

create table contest_subscriptions (
    user_id       bigint not null references users(id) on delete cascade,
    contest_id    bigint not null references contests(id) on delete cascade,
    lead_minutes  int[] not null,
    created_at    timestamptz not null default now(),
    primary key (user_id, contest_id)
);

create table notification_settings (
    user_id               bigint primary key references users(id) on delete cascade,
    enabled               boolean not null default true,
    auto_platforms        varchar(20)[] not null default '{}',
    default_lead_minutes  int[] not null default '{60,10}'
);

create table devices (
    id            bigserial primary key,
    user_id       bigint not null references users(id) on delete cascade,
    device_id     varchar(100) not null,
    platform      varchar(10) not null,
    push_token    varchar(200) not null,
    app_version   varchar(30),
    updated_at    timestamptz not null default now(),
    unique (user_id, device_id)
);
create index devices_token on devices(push_token);

-- One row per reminder sent, so a reminder is never sent twice
create table reminder_log (
    user_id       bigint not null references users(id) on delete cascade,
    contest_id    bigint not null references contests(id) on delete cascade,
    lead_minutes  int not null,
    sent_at       timestamptz not null default now(),
    primary key (user_id, contest_id, lead_minutes)
);
