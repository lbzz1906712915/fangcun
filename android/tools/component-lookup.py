#!/usr/bin/env python3
"""组件库检索：一次只把一个组件的口径交给 AI，不整篇塞文档。

清单与取值都来自 `component_doc`（登记表 + 源码），和构建闸门同源。

用法：
  python3 tools/component-lookup.py                # 清单：名字 + 一句话用途
  python3 tools/component-lookup.py 开关 双击       # 关键词检索（多词任一命中）
  python3 tools/component-lookup.py --name FathomCard  # 只取这一个的完整口径
  python3 tools/component-lookup.py --list-tokens   # token 取值表

查不到就明说没有，并给四步入库；不在页面里临时发明组件。
"""
import sys

import component_doc as cd


def show(entry):
    text = cd.read_source(entry['source'])
    hit = cd.locate(text, entry['name'])
    print(f"### {entry['name']}")
    if entry.get('groupZh'):
        print(f"- 分组：{entry['groupZh']}")
    print(f"- 用途：{entry['purpose']}")
    print(f"- 参数：{entry['params']}")
    if not hit:
        print(f'- 源码：{entry["rel"]}（没找到 `fun {entry["name"]}`，登记表与实现已漂，先修）')
        return
    line, signature, body, kdoc = hit
    print(f'- 源码：{entry["rel"]}:{line}')
    summary = cd.kdoc_summary(kdoc)
    if summary and summary not in entry['purpose']:
        print(f'- 说明：{summary}')
    tk = cd.used_tokens(text, signature, body)
    if tk:
        print(f"- 取值：{', '.join(tk)}")
    print('```kotlin')
    print(signature)
    print('```')
    notes = entry.get('notes') or []
    if notes:
        print('注意事项：')
        for line in notes:
            print(f'- {line}')


def main(argv):
    entries = cd.load_entries()
    if not entries:
        print('登记表解析失败：FathomCatalog.kt 没有可以认出的条目。', file=sys.stderr)
        return 2

    if '--help' in argv or '-h' in argv:
        print(__doc__.strip())
        return 0

    if '--list-tokens' in argv:
        for obj, vals in cd.load_tokens().items():
            print(f'## {obj}')
            print(', '.join(f'{k}={v}' for k, v in vals.items()))
            print()
        return 0

    if '--name' in argv:
        i = argv.index('--name')
        want = argv[i + 1] if len(argv) > i + 1 else ''
        hits = [e for e in entries if e['name'].lower() == want.lower()]
        if not hits:
            near = [e['name'] for e in entries if want.lower() in e['name'].lower()]
            print(f'没有登记名为 `{want}` 的组件。' + ('相近：' + ', '.join(near) if near else ''))
            return 1
        show(hits[0])
        return 0

    words = [a for a in argv if not a.startswith('-')]
    if not words:
        for key, zh in cd.load_groups():
            members = [e for e in entries if e['group'] == key]
            if not members:
                continue
            print(f'## {zh}（{len(members)}）')
            for e in members:
                print(f"- **{e['name']}** — {e['purpose']}")
            print()
        print(f'共 {len(entries)} 个。取某个的完整口径：`--name <组件名>`。')
        return 0

    hits = [e for e in entries
            if any(w.lower() in (e['name'] + e['purpose'] + e['params']).lower() for w in words)]
    if not hits:
        print('组件库里没有匹配项。缺组件按四步入库：实现 → FathomCatalog 登记 → 画廊摆样品 → 页面收敛调用。')
        return 1
    if len(hits) == 1:
        show(hits[0])
        return 0
    for e in hits:
        print(f"- **{e['name']}** — {e['purpose']}（参数：{e['params']}）")
    print(f'\n命中 {len(hits)} 个。取完整口径：`--name <组件名>`。')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
