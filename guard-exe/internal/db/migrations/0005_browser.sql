-- 浏览器书签：多设备共用库里的同一份清单，旧的 browser-bookmarks.json 首次读取时导入。
create schema if not exists browser;

create table if not exists browser.bookmarks (
  id         text primary key,
  url        text not null,
  title      text not null default '',
  sort_order double precision not null default 0,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create index if not exists browser_bookmarks_sort_idx on browser.bookmarks (sort_order, created_at, id);
