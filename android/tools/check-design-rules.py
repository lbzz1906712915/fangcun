#!/usr/bin/env python3
"""构建前的设计闸门（机械可判，不听解释）。

规则只有四条，全部是正则/清单比对，不依赖人评审：

1. `app/**/ui/**` 里不许裸写颜色 `Color(0x…)`，只能取 `FathomColors`；
2. `app/**/ui/**` 里不许裸写字号 `13.5.sp`，只能取 `FathomText` 或 `MaterialTheme.typography`；
3. `ui/feature/**`、`ui/shell/**` 属于 Compose 区，不许 import `android.widget.*` / `android.view.View`
   （需要原生 View 的东西留在 MainActivity 或自定义 View 层）；
4. `:gallery:components` 模块里每个公开 `@Composable` 必须在 `FathomCatalog.kt` 登记，
   gallery 目录除外（那是组件库自己的展示页，不供页面引用）；
5. AI资产落地 App 的侧边栏清单不许按 id 过滤文档：服务端列出的每一份都得有入口，
   要换目标页就改 `picked` 的决议，不许 `continue` 掉（幽灵文档就是这么来的）。

为什么是这四条：AI 写界面最容易失控的三处就是自造颜色、自造字号、绕过共享组件；
登记表强制"先入库再使用"，让组件库成为约束而不是装饰。
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP_SRC = ROOT / 'app/src/main/java'
COMP = ROOT / 'gallery/components/src/main/java/com/lbzz/guard/components'
GALLERY_SRC = ROOT / 'gallery/src/main/java'

# 设计系统本体：主题/字体/动效/token/登记表本身不要求登记（它们就是被页面引用的基础设施）
DESIGN_SYSTEM_FILES = {
    'FathomTheme.kt', 'FathomFonts.kt', 'FathomMotion.kt', 'FathomType.kt',
    'FathomTokens.kt', 'FathomCatalog.kt',
}

COLOR = re.compile(r'Color\(0x[0-9A-Fa-f]{6,8}\)')
FONT_SIZE = re.compile(r'\b\d+(?:\.\d+)?\.sp\b')
errors = []


def rel(path):
    return path.relative_to(ROOT).as_posix()


def check_app():
    for path in sorted(APP_SRC.rglob('*.kt')):
        text = path.read_text(encoding='utf-8')
        in_ui = '/ui/' in rel(path)
        compose_zone = '/ui/feature/' in rel(path) or '/ui/shell/' in rel(path)
        for no, line in enumerate(text.splitlines(), 1):
            code = line.split('//')[0]
            if in_ui and COLOR.search(code):
                errors.append(f'{rel(path)}:{no} 裸写颜色，改成 FathomColors.xxx')
            if in_ui and FONT_SIZE.search(code):
                errors.append(f'{rel(path)}:{no} 裸写字号，改成 FathomText.xxx 或 MaterialTheme.typography')
            if compose_zone:
                stripped = line.strip()
                if stripped.startswith('import android.widget.') or stripped == 'import android.view.View':
                    errors.append(f'{rel(path)}:{no} Compose 区引用原生控件，原生 View 留在旧层')


def check_gallery():
    """组件库 App 也是界面代码：裸颜色、裸字号照样不许写。"""
    for path in sorted(GALLERY_SRC.rglob('*.kt')):
        text = path.read_text(encoding='utf-8')
        for no, line in enumerate(text.splitlines(), 1):
            code = line.split('//')[0]
            if COLOR.search(code):
                errors.append(f'{rel(path)}:{no} 裸写颜色，改成 FathomColors.xxx')
            if FONT_SIZE.search(code):
                errors.append(f'{rel(path)}:{no} 裸写字号，改成 FathomText.xxx 或 MaterialTheme.typography')


def check_catalog():
    catalog = (COMP / 'FathomCatalog.kt').read_text(encoding='utf-8')
    for path in sorted(COMP.rglob('*.kt')):
        if 'gallery' in path.parts or path.name in DESIGN_SYSTEM_FILES:
            continue
        lines = path.read_text(encoding='utf-8').splitlines()
        for no, line in enumerate(lines):
            if line.strip() != '@Composable':
                continue
            for probe in lines[no + 1:no + 4]:
                match = re.match(r'\s*(private\s+)?fun\s+(\w+)\s*\(', probe)
                if not match:
                    continue
                if match.group(1):
                    break          # 私有 composable 不要求登记
                name = match.group(2)
                if f'"{name}"' not in catalog:
                    errors.append(
                        f'{rel(path)}:{no + 2} 组件 {name} 没在 FathomCatalog.kt 登记'
                        f'（新组件先入库，页面才允许引用）')
                break


DOC_APP = GALLERY_SRC / 'com/lbzz/componentlibrary/DevDocsApp.kt'
DOC_ID_COMPARE = re.compile(r'\bid\s*[!=]=\s*"')


def check_doc_list():
    """文档清单只许跳过空 id：出现 `id == "某份文档"` 就是把它藏起来了。"""
    text = DOC_APP.read_text(encoding='utf-8')
    start = text.find('optJSONArray("sections")')
    end = text.find('docs = list', start)
    if start < 0 or end < 0:
        errors.append(f'{rel(DOC_APP)} 找不到文档清单的构造块，规则 5 无法校验')
        return
    base = text[:start].count('\n') + 1
    for offset, line in enumerate(text[start:end].splitlines()):
        code = line.split('//')[0]
        if DOC_ID_COMPARE.search(code):
            errors.append(
                f'{rel(DOC_APP)}:{base + offset} 文档清单按 id 过滤：每份文档都要出现在侧边栏，'
                f'换入口请改 picked 的决议')


def main():
    check_app()
    check_gallery()
    check_catalog()
    check_doc_list()
    if errors:
        print('设计闸门未通过：', file=sys.stderr)
        for item in errors:
            print(f'  - {item}', file=sys.stderr)
        print('规则见 gallery/components/README.md 与 tools/check-design-rules.py 顶部说明。', file=sys.stderr)
        return 1
    print('设计闸门通过：颜色/字号/Compose 区/组件登记/文档清单五项全过')
    return 0


if __name__ == '__main__':
    sys.exit(main())
