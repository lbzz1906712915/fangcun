-- 子机归档会话转存到主机：只存轮次摘要（用户消息 + 最终回复），供主机记忆精炼。
create schema if not exists archive;

create table if not exists archive.session_imports (
  session_id         text primary key,
  source_device_id   text not null default '',
  source_device_name text not null default '',
  title              text not null default '',
  agent              text not null default '',
  updated_at         text not null default '',
  time_created       bigint not null default 0,
  time_updated       bigint not null default 0,
  message_count      integer not null default 0,
  messages           jsonb not null default '[]'::jsonb,
  total_chars        integer not null default 0,
  imported_at        timestamptz not null default now()
);
