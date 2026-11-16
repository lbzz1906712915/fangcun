#!/usr/bin/env python3
"""生成两份派生物（组件库组件本体不再写成 md）：

1. `assets/Document/设计规范.md` —— 前言（人写）+ token 表 + 字体口径 + 排布/流程；
2. `assets/components.json` —— 组件索引，守护读它给 AI 检索（组件页与它同一份登记表）。

组件的用途/参数/用法只在 `FathomCatalog.kt` 与本索引里各一份：文档不再抄一遍，
所以不会出现「md 里有、组件页里没有」的第二类真相。

用法：
  python3 tools/gen-component-doc.py            # 写两份派生物
  python3 tools/gen-component-doc.py --check    # 只比对，过期就退出码 1（给闸门用）
  python3 tools/gen-component-doc.py --stdout   # 设计规范打到标准输出，不落盘
"""
import json
import os
import pathlib
import sys

import component_doc as cd

ASSETS = pathlib.Path(os.environ.get('GUARD_ASSETS_DIR',
                                     pathlib.Path(__file__).resolve().parents[4] / 'assets'))
DOC = pathlib.Path(os.environ.get('GUARD_DOCUMENT_DIR', ASSETS / 'Document'))
RULES = DOC / '设计规范.md'
INDEX = ASSETS / 'components.json'
PREAMBLE = DOC / '_设计规范-前言.md'


def build_rules():
    preamble = PREAMBLE.read_text(encoding='utf-8') if PREAMBLE.is_file() else ''
    return cd.render_rules(preamble)


def build_index():
    data = cd.render_index()
    return json.dumps(data, ensure_ascii=False, indent=2) + '\n'


def main(argv):
    rules = build_rules()
    index = build_index()
    if '--stdout' in argv:
        sys.stdout.write(rules)
        return 0
    if '--check' in argv:
        stale = []
        if not RULES.is_file() or RULES.read_text(encoding='utf-8') != rules:
            stale.append(str(RULES))
        if not INDEX.is_file() or INDEX.read_text(encoding='utf-8') != index:
            stale.append(str(INDEX))
        if stale:
            print('派生物与登记表/源码不一致：跑 python3 tools/gen-component-doc.py 重新生成。')
            for item in stale:
                print(f'  - {item}')
            return 1
        return 0
    RULES.parent.mkdir(parents=True, exist_ok=True)
    RULES.write_text(rules, encoding='utf-8')
    INDEX.write_text(index, encoding='utf-8')
    print(f'{RULES} ({len(rules.encode("utf-8"))}B)')
    print(f'{INDEX} ({len(index.encode("utf-8"))}B)')
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
