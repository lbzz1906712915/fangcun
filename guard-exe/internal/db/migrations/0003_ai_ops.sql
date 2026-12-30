-- AI 链路运行数据与派生索引：只存流水、统计和可重建索引，正文仍是 Agent 仓库文件。
create schema if not exists ai;

-- 记忆命中流水（原 assets/state/memory-usage.jsonl）
create table if not exists ai.memory_usage (
  id          bigserial primary key,
  file        text not null,
  at          date not null default current_date,
  tool        text not null default '',
  recorded_at timestamptz not null default now()
);
create index if not exists memory_usage_file_at_idx on ai.memory_usage (file, at);
create index if not exists memory_usage_at_idx on ai.memory_usage (at);

-- 入口闸拒绝流水（原 loop-fuse.log 的 deny 行）
create table if not exists ai.gate_events (
  id          bigserial primary key,
  session_id  text not null default '',
  tool        text not null default '',
  target      text not null default '',
  reason      text not null default '',
  kind        text not null default 'deny',
  recorded_at timestamptz not null default now()
);
create index if not exists gate_events_kind_idx on ai.gate_events (kind, recorded_at desc);

-- 记忆目录派生索引：从 knowledge/*.md frontmatter 生成，可整表重建，不存正文
create table if not exists ai.memory_index (
  file        text primary key,
  name        text not null default '',
  description text not null default '',
  type        text not null default '',
  layer       text not null default '',
  aliases     text not null default '',
  updated     text not null default '',
  synced_at   timestamptz not null default now()
);
create index if not exists memory_index_layer_idx on ai.memory_index (layer);

-- 组件目录派生索引：从 assets/components.json 生成，可整表重建
create table if not exists ai.component_index (
  name       text primary key,
  zh         text not null default '',
  grp        text not null default '',
  group_zh   text not null default '',
  purpose    text not null default '',
  params     text not null default '',
  source     text not null default '',
  synced_at  timestamptz not null default now()
);
create index if not exists component_index_group_idx on ai.component_index (grp);
