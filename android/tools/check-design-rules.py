#!/usr/bin/env python3
"""构建前的设计闸门（机械可判，不听解释）。

规则只留能机械判的这几条；判不了的规矩不写进文档，由闸门之外的手段管。
编号与报错文案一致，报错时按编号改。

R1 界面代码不许裸写颜色 `Color(0x…)`，只能取 `FathomColors`
R2 界面代码不许裸写字号 `13.5.sp`，只能取 `FathomText` 或 `MaterialTheme.typography`
R3 Compose 区（`ui/feature/**`、`ui/shell/**`）不许 import `android.widget.*` / `android.view.View`
R4 `:gallery:components` 里每个公开 `@Composable` 必须在 `FathomCatalog.kt` 登记
R5 页面里不许写死 `FathomGlassMist.Black` / `White`，玻璃雾一律跟主题（不传 `mist`）
R6 主题色不许被顶层 `val` 冻结（`FathomColors` 是 getter，存下来就不随主题换色）
R7 每个 `<activity>` 必须声明 `android:configChanges` 且含 `orientation` 与 `screenSize`
   （横竖屏切换只重排、不重建；重建会清空页面状态、用户被弹回首页）
R8 `ui/**` 下公开 `@Composable` 必须在 `FathomCatalog.kt` 登记，或是页面入口
   （`Screen`/`Page`/`App` 结尾），或列在 `tools/design-gate-allowlist.txt`——
   新写的通用小组件先入库，不在页面里自造

覆盖范围：方寸 `app`、AI资产 `gallery`、浏览器 `browser`、扫描 `scan` 四个模块的界面代码与各自 manifest；
组件库模块只查 R4 与 R6。
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
APP_SRC = ROOT / 'app/src/main/java'
GALLERY_SRC = ROOT / 'gallery/src/main/java'
BROWSER_SRC = ROOT / 'browser/src/main/java'
SCAN_SRC = ROOT / 'scan/src/main/java'
COMP = ROOT / 'gallery/components/src/main/java/com/lbzz/guard/components'
# 聆是独立工程，但引用同一份组件库（settings.gradle.kts 里 include(":components") 指到本仓库），
# 闸门口径必须一样，所以把它一起纳入。
MUSIC_SRC = ROOT.parent.parent / 'music/app/src/main/java'
ALLOWLIST = ROOT / 'tools/design-gate-allowlist.txt'

# 四个宿主模块：(源码根, 中文名, 界面代码怎么认)
MODULES = (
    (APP_SRC, '方寸', lambda rel: '/ui/' in rel),
    (GALLERY_SRC, 'AI资产', lambda rel: True),
    (BROWSER_SRC, '浏览器', lambda rel: '/ui/' in rel),
    (SCAN_SRC, '扫描', lambda rel: '/ui/' in rel),
    (MUSIC_SRC, '聆', lambda rel: '/ui/' in rel),
)

# 设计系统本体：主题/字体/动效/token/登记表本身不要求登记（它们就是被页面引用的基础设施）
DESIGN_SYSTEM_FILES = {
    'FathomTheme.kt', 'FathomFonts.kt', 'FathomMotion.kt', 'FathomType.kt',
    'FathomTokens.kt', 'FathomCatalog.kt',
}

MANIFESTS = (
    (ROOT / 'app/src/main/AndroidManifest.xml', '方寸'),
    (ROOT / 'gallery/src/main/AndroidManifest.xml', 'AI资产'),
    (ROOT / 'browser/src/main/AndroidManifest.xml', '浏览器'),
    (ROOT / 'scan/src/main/AndroidManifest.xml', '扫描'),
    (ROOT.parent.parent / 'music/app/src/main/AndroidManifest.xml', '聆'),
)

COLOR = re.compile(r'Color\(0x[0-9A-Fa-f]{6,8}\)')
FONT_SIZE = re.compile(r'\b\d+(?:\.\d+)?\.sp\b')
MIST_LOCK = re.compile(r'FathomGlassMist\.(?:Black|White)\b')
ACTIVITY_TAG = re.compile(r'<activity\b[^>]*>', re.S)
CONFIG_CHANGES = re.compile(r'android:configChanges\s*=\s*"([^"]*)"')
CACHED_COLOR = re.compile(r'^(?:private |internal |public )?val\s+\w+[^=]*=.*FathomColors\.')
# 公开 @Composable：@Composable 之后允许跟注解，再跟可见性修饰与 fun
PUBLIC_COMPOSABLE = re.compile(
    r'@Composable\s*\n(?:\s*@\w+(?:\([^)]*\))?\s*\n)*\s*(?:(private|internal)\s+)?fun\s+(\w+)\s*\(')
PAGE_SUFFIX = ('Screen', 'Page', 'App')
errors = []


def rel(path):
    try:
        return path.relative_to(ROOT).as_posix()
    except ValueError:
        # 聆在隔壁工程：按 AI 资产根目录起算，路径形如 music/app/src/...
        return path.relative_to(ROOT.parent.parent).as_posix()


def check_app():
    """R1 / R2 / R3：四个宿主模块的界面代码。"""
    allowed = load_allowlist()
    for base, label, is_ui in MODULES:
        for path in sorted(base.rglob('*.kt')):
            text = path.read_text(encoding='utf-8')
            r = rel(path)
            in_ui = is_ui(r)
            compose_zone = '/ui/feature/' in r or '/ui/shell/' in r
            # 整文件豁免（存量债，只许减不许增）：R1/R2 不看这一整个文件
            if r in allowed:
                in_ui = False
            for no, line in enumerate(text.splitlines(), 1):
                code = line.split('//')[0]
                if in_ui and COLOR.search(code):
                    errors.append(f'{r}:{no} R1 裸写颜色（{label}），改成 FathomColors.xxx')
                if in_ui and FONT_SIZE.search(code):
                    errors.append(f'{r}:{no} R2 裸写字号（{label}），改成 FathomText.xxx 或 MaterialTheme.typography')
                if compose_zone:
                    stripped = line.strip()
                    if stripped.startswith('import android.widget.') or stripped == 'import android.view.View':
                        errors.append(f'{r}:{no} R3 Compose 区引用原生控件，原生 View 留在 Activity 或自定义 View 层')


def check_glass_mist():
    """R5：玻璃雾面必须跟主题，写死黑雾/白雾一律拦（组件库内部实现除外）。"""
    allowed = load_allowlist()
    for base, label, is_ui in MODULES:
        for path in sorted(base.rglob('*.kt')):
            r = rel(path)
            if not is_ui(r) or r in allowed:
                continue
            for no, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
                code = line.split('//')[0]
                if MIST_LOCK.search(code):
                    errors.append(
                        f'{r}:{no} R5 玻璃雾面写死（{label}）：一律用 Auto 跟主题，'
                        f'浅色白雾、深色黑雾，不要传 FathomGlassMist.Black / White')


def check_catalog():
    """R4：公开 @Composable 必须先进登记表，页面才允许引用。"""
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
                        f'{rel(path)}:{no + 2} R4 组件 {name} 没在 FathomCatalog.kt 登记'
                        f'（新组件先入库，页面才允许引用）')
                break


def load_allowlist():
    """存量豁免清单：每行 `路径:组件名  # 原因`，注释行与空行忽略。"""
    if not ALLOWLIST.exists():
        return set()
    allowed = set()
    for line in ALLOWLIST.read_text(encoding='utf-8').splitlines():
        item = line.split('#')[0].strip()
        if item:
            allowed.add(item)
    return allowed


def ui_composables(text):
    """公开且返回 Unit 的 @Composable（真正的界面组件）；带返回值的（rememberXxx 之类）不算。"""
    for match in PUBLIC_COMPOSABLE.finditer(text):
        visibility, name = match.group(1), match.group(2)
        if visibility:
            continue
        depth, i = 0, match.end() - 1
        while i < len(text):
            if text[i] == '(':
                depth += 1
            elif text[i] == ')':
                depth -= 1
                if depth == 0:
                    break
            i += 1
        tail = text[i + 1:].lstrip()
        if tail.startswith(':'):      # 有返回类型：是状态工厂，不是组件
            continue
        yield name


def check_page_components():
    """R8：页面里不自造通用组件——公开 @Composable 要么已入库，要么是页面入口，要么在豁免清单里。"""
    catalog = (COMP / 'FathomCatalog.kt').read_text(encoding='utf-8')
    allowed = load_allowlist()
    for base, label, is_ui in MODULES:
        for path in sorted(base.rglob('*.kt')):
            r = rel(path)
            if not is_ui(r):
                continue
            for name in ui_composables(path.read_text(encoding='utf-8')):
                if f'"{name}"' in catalog or name.endswith(PAGE_SUFFIX) or f'{r}:{name}' in allowed:
                    continue
                errors.append(
                    f'{r} R8 {label} 的公开组件 {name} 既没在 FathomCatalog.kt 登记、也不是页面入口：'
                    f'通用组件先入库（登记 + FathomSamples 样品），只给本页用的改 private，'
                    f'确认要保留的存量写进 tools/design-gate-allowlist.txt')


def check_color_capture():
    """R6：主题色不许被顶层 val 冻结（2026-11-25 用户报「深色下粗体模型名看不清」）：
    `FathomColors` 是 getter，切主题自动换色；一旦被 `val xxx = FathomColors.yyy` 存下来，
    取的就是初始化那一刻的档位。改成 `get() =`，或者干脆在使用处现取。"""
    for path in sorted(COMP.rglob('*.kt')):
        if 'build' in path.parts:
            continue
        for no, line in enumerate(path.read_text(encoding='utf-8').splitlines(), 1):
            if CACHED_COLOR.search(line) and 'get()' not in line:
                errors.append(
                    f'{rel(path)}:{no} R6 顶层 val 缓存了主题色，切主题不会变；改成 getter 或使用处现取')


def check_orientation():
    """R7：横竖屏切换只重排、不重建 Activity（重建会清空页面状态，把用户弹回首页）。"""
    for path, label in MANIFESTS:
        for tag in ACTIVITY_TAG.findall(path.read_text(encoding='utf-8')):
            match = CONFIG_CHANGES.search(tag)
            declared = set(match.group(1).split('|')) if match else set()
            missing = [name for name in ('orientation', 'screenSize') if name not in declared]
            if missing:
                name = re.search(r'android:name\s*=\s*"([^"]*)"', tag)
                errors.append(
                    f'{rel(path)} R7 {label} 的 activity {name.group(1) if name else "?"} '
                    f'缺 configChanges 的 {" 与 ".join(missing)}：横竖屏切换会重建 Activity、页面状态清空；'
                    f'统一写 orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden')


def main():
    check_app()
    check_glass_mist()
    check_catalog()
    check_page_components()
    check_color_capture()
    check_orientation()
    if errors:
        print('设计闸门未通过：', file=sys.stderr)
        for item in errors:
            print(f'  - {item}', file=sys.stderr)
        print('规则编号与判据见本文件顶部说明；存量豁免在 tools/design-gate-allowlist.txt。', file=sys.stderr)
        return 1
    print('设计闸门通过：R1 颜色 / R2 字号 / R3 Compose 区 / R4 组件登记 / R5 玻璃雾 / R6 主题色'
          ' / R7 横竖屏接续 / R8 页面不自造组件 八项全过')
    return 0


if __name__ == '__main__':
    sys.exit(main())
