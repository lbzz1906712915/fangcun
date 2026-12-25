-- 方寸自己的库：按模块分 schema，core 只放跨模块的登记表。
create schema if not exists core;
create schema if not exists ledger;

-- 提炼台账：哪个 OpenCode 会话已经提炼过。
create table if not exists ledger.entries (
  session_id   text primary key,
  processed_at timestamptz not null,
  updated_at   timestamptz not null default now()
);

-- 一次性搬数据的登记：做过就不再做，避免旧文件被重复导入。
create table if not exists core.bootstraps (
  name    text primary key,
  done_at timestamptz not null default now()
);
