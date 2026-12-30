-- AI 流水日汇总：原始流水只留 7 天，超过后并入日汇总表，长期统计仍可查。
create table if not exists ai.memory_usage_daily (
  day  date not null,
  file text not null,
  tool text not null default '',
  hits bigint not null default 0,
  primary key (day, file, tool)
);

create table if not exists ai.gate_events_daily (
  day    date not null,
  kind   text not null,
  tool   text not null default '',
  denies bigint not null default 0,
  primary key (day, kind, tool)
);
