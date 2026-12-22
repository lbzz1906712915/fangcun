#!/usr/bin/env python3
"""生成组件索引 `assets/components.json`（组件本体不写成 md）。

组件的用途/参数/用法/注意事项只在 `FathomCatalog.kt` 一份：守护读这份索引给 AI 检索，
App 组件页与它同一份登记表，所以不会出现「md 里有、组件页里没有」的第二类真相。
界面取值（配色、字号、动效、排布）的硬约束写在技能 `assets/skill/dev-docs/SKILL.md`。

用法：
  python3 tools/gen-component-doc.py            # 写索引
  python3 tools/gen-component-doc.py --check    # 只比对，过期就退出码 1（给闸门用）
  python3 tools/gen-component-doc.py --stdout   # token 取值打到标准输出，不落盘
"""
import json
import os
import pathlib
import sys

import component_doc as cd

ASSETS = pathlib.Path(os.environ.get('GUARD_ASSETS_DIR',
                                     pathlib.Path(__file__).resolve().parents[3] / 'agent' / 'assets'))
INDEX = ASSETS / 'components.json'


def build_index():
    data = cd.render_index()
    return json.dumps(data, ensure_ascii=False, indent=2) + '\n'


def main(argv):
    if '--stdout' in argv:
        for obj, vals in cd.load_tokens().items():
            sys.stdout.write(f"## {obj}\n{', '.join(f'{k}={v}' for k, v in vals.items())}\n\n")
        return 0
    index = build_index()
    if '--check' in argv:
        if not INDEX.is_file() or INDEX.read_text(encoding='utf-8') != index:
            print('派生物与登记表/源码不一致：跑 python3 tools/gen-component-doc.py 重新生成。')
            print(f'  - {INDEX}')
            return 1
        return 0
    INDEX.parent.mkdir(parents=True, exist_ok=True)
    INDEX.write_text(index, encoding='utf-8')
    print(f'{INDEX} ({len(index.encode("utf-8"))}B)')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
