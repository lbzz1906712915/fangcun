#!/usr/bin/env python3
"""组件库的口径解析（登记表 + token + 源码切片），供检索与文档生成共用。

唯一真相是 `gallery/components/.../FathomCatalog.kt`：闸门读它判定"未登记不许用"，检索与文档也读它，
所以不会出现"文档里有一个、闸门里没有"的分叉。token 取值来自 `FathomTokens.kt`。
"""
import re
import sys
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
COMP = ROOT / 'gallery/components/src/main/java/com/lbzz/guard/components'
CATALOG = COMP / 'FathomCatalog.kt'
TOKENS = COMP / 'FathomTokens.kt'
THEME = COMP / 'FathomTheme.kt'

# 字号槽位的用途口径：给 AI 直接照着选档，键是 MaterialTheme.typography 里的槽位名。
# 槽位在源码里不存在的行不输出，改名的槽位就地补一行。
TYPO_USAGE = {
    'headlineSmall': '页面内的大标题（极少用）',
    'titleLarge': '文档一级标题',
    'titleMedium': '页面顶栏标题（页面里配 `copy(fontWeight = FontWeight.SemiBold)`）',
    'titleSmall': '卡片标题、可收起卡的标头（配 `copy(fontWeight = FontWeight.SemiBold)`）',
    'bodyLarge': '长文阅读页的段落；普通页面正文一律用 bodyMedium',
    'bodyMedium': '正文与说明',
    'bodySmall': '次要信息：路径、时间、计数',
    'labelLarge': '按钮里的字',
    'labelMedium': '分组小标题（配 `copy(fontWeight = FontWeight.SemiBold)`）',
    'labelSmall': '角标：接口方法、状态、档位标记',
}

# 一条登记：从 `FathomComponentEntry(` 到它自己的 `),`（8 空格缩进收尾）。
# 不用一个整块正则抠五个字段——purpose 允许用 `+` 拼接多行，写法一变就漏条目。
# 每条的用法代码：`usage = listOf("FathomButton(", "    text = \"保存\",", ...)`
# 逐行是 Kotlin 字符串字面量，按转义还原成多行代码。
ENTRY_BLOCK = re.compile(r'FathomComponentEntry\((.*?)\n\s{8}\),', re.S)
ENTRY_NAME = re.compile(r'name\s*=\s*"([^"]+)"')
STRING = r'"((?:[^"\\]|\\.)*)"'


def _field(block, key):
    """取一个字符串字段：允许 `"a" + "b"` 跨行拼接，转义照 Kotlin 字面量还原。"""
    match = re.search(rf'\b{key}\s*=\s*((?:\s*{STRING}\s*(?:\+\s*)?)+)', block, re.S)
    if not match:
        return ''
    return ''.join(_unescape(part) for part in re.findall(STRING, match.group(1)))
USAGE_BLOCK = re.compile(r'usage\s*=\s*listOf\((.*?)\n\s{12}\),', re.S)
USAGE_LINE = re.compile(r'^\s*"((?:[^"\\]|\\.)*)",\s*$', re.M)
ESCAPE = re.compile(r'\\(.)')


def _unescape(raw):
    table = {'n': '\n', 't': '\t', '"': '"', "'": "'", '\\': '\\', '$': '$'}
    return ESCAPE.sub(lambda m: table.get(m.group(1), m.group(1)), raw)


def load_usages(text):
    """组件名 → 用法代码行：文档里「组件使用」那段现成代码就是从这儿来的。"""
    out = {}
    for block in ENTRY_BLOCK.findall(text):
        name = ENTRY_NAME.search(block)
        usage = USAGE_BLOCK.search(block)
        if not name or not usage:
            continue
        lines = [_unescape(raw) for raw in USAGE_LINE.findall(usage.group(1))]
        if lines:
            out[name.group(1)] = lines
    return out
TOKEN_OBJ = re.compile(r'object\s+(Fathom\w+)\s*\{(.*?)\n\}', re.S)
TOKEN_VAL = re.compile(r'(?:const\s+)?val\s+(\w+)\s*=\s*([^\n/]+)')
TOKEN_REF = re.compile(r'\b(Fathom(?:Space|Radius|Text|Duration|Breakpoint))\.(\w+)')
ALIAS = re.compile(
    r'^(?:private\s+)?(?:val|const\s+val)\s+(\w+)[^=\n]*=\s*(.+?)'
    r'(?=\n(?:private\s+)?(?:val|const\s+val|@|\S)|\Z)', re.M | re.S)

# token 对象的中文口径：生成文档时当表格行首
TOKEN_LABEL = {
    'FathomSpace': '间距',
    'FathomBreakpoint': '断点',
    'FathomRadius': '圆角',
    'FathomText': '字号',
    'FathomDuration': '时长（毫秒）',
}


PARAM_CALL = re.compile(r'FathomParam\((.*?)\)', re.S)
QUOTED = re.compile(r'(?:(\w+)\s*=\s*)?"((?:[^"\\]|\\.)*)"')


def _params(block):
    """参数逐条：位置参数是 name、type，具名参数是 default、note。"""
    out = []
    for call in PARAM_CALL.findall(block):
        positional, named = [], {}
        for m in QUOTED.finditer(call):
            value = _unescape(m.group(2))
            if m.group(1):
                named[m.group(1)] = value
            else:
                positional.append(value)
        if not positional:
            continue
        out.append({
            'name': positional[0],
            'type': positional[1] if len(positional) > 1 else '',
            'default': named.get('default', ''),
            'note': named.get('note', ''),
        })
    return out


def load_entries():
    text = CATALOG.read_text(encoding='utf-8')
    out = []
    usages = load_usages(text)
    for block in ENTRY_BLOCK.findall(text):
        name = _field(block, 'name')
        if not name:
            continue
        source = _field(block, 'source')
        rel = source.replace('$SOURCE_ROOT/', '').lstrip('/')
        if not rel.startswith('gallery/components/'):
            rel = f'gallery/components/src/main/java/com/lbzz/guard/components/{rel}'
        out.append({'name': name, 'zh': _field(block, 'zh'), 'purpose': _field(block, 'purpose'),
                    'params': _field(block, 'params'), 'usage': usages.get(name, []),
                    'arguments': _params(block), 'rel': rel, 'source': ROOT / rel})
    return out


def load_tokens():
    tokens = {}
    text = TOKENS.read_text(encoding='utf-8')
    for obj, body in TOKEN_OBJ.findall(text):
        vals = {}
        for key, raw in TOKEN_VAL.findall(body):
            val = raw.strip().rstrip(';')
            if not val:
                continue
            if obj == 'FathomText' and val.endswith('f'):
                try:
                    if float(val[:-1]) >= 10:
                        val = val[:-1] + 'sp'
                except ValueError:
                    pass
            vals[key] = val.replace('.dp', 'dp').replace('.sp', 'sp')
        if vals:
            tokens[obj] = vals
    return tokens


def read_source(path):
    try:
        return path.read_text(encoding='utf-8')
    except OSError:
        return ''


TYPO_ROW = re.compile(r'^\s{4}(\w+)\s*=\s*TextStyle\((.*?)\),\s*$', re.M)
SPAN = re.compile(r'fontSize\s*=\s*(?:FathomText\.(\w+)|([\d]+(?:\.\d+)?))\.sp')
LINE_H = re.compile(r'lineHeight\s*=\s*([\d]+(?:\.\d+)?)\.sp')
WEIGHT = re.compile(r'fontWeight\s*=\s*FontWeight\.(\w+)')


def load_typography():
    """从 `FathomTheme.kt` 的 typography 块取每档字号的实值，避免文档写死一份数字。"""
    text = read_source(THEME)
    start = text.find('Typography(')
    if start < 0:
        return []
    block = text[start:text.find('\n)', start)]
    tokens = load_tokens().get('FathomText', {})
    out = []
    for slot, body in TYPO_ROW.findall(block):
        size = SPAN.search(body)
        if not size:
            continue
        size_val = tokens.get(size.group(1), '') if size.group(1) else size.group(2) + 'sp'
        size_val = size_val or (size.group(2) or '') + 'sp'
        line = LINE_H.search(body)
        weight = WEIGHT.search(body)
        out.append({
            'slot': slot,
            'size': size_val,
            'line': (line.group(1) + 'sp') if line else '',
            'weight': weight.group(1) if weight else '',
            'usage': TYPO_USAGE.get(slot, ''),
        })
    return out


def locate(text, name):
    """返回 (起始行, KDoc 之后的签名, 函数体)。找不到实现返回 None（说明登记表已漂）。"""
    m = re.search(
        rf'\n((?:@\w+(?:\([^)]*\))?\s*(?:\n\s*)?)*(?:fun|class|object)\s+{re.escape(name)}\s*(?:@\w+\s*)*(?:constructor\s*)?\()',
        text,
    )
    if not m:
        return None
    start = m.start(1)
    kdoc_start = text.rfind('/**', 0, start)
    kdoc = ''
    if kdoc_start > -1 and kdoc_start > text.rfind('*/', 0, start):
        kdoc = text[kdoc_start:start]
    depth, i = 0, m.end() - 1
    while i < len(text):
        if text[i] == '(':
            depth += 1
        elif text[i] == ')':
            depth -= 1
            if depth == 0:
                break
        i += 1
    signature = text[m.start(1):i + 1].strip()
    body = text[i + 1:]
    end = body.find('\n}')
    body = body[:end if end > 0 else 1200]
    return text[:m.start(1)].count('\n') + 1, signature, body, kdoc


def kdoc_summary(kdoc):
    """KDoc 的第一段，做文档里的一句话说明。"""
    if not kdoc:
        return ''
    body = kdoc.strip().removeprefix('/**').removesuffix('*/')
    lines = []
    for raw in body.splitlines():
        line = raw.strip().lstrip('*').strip()
        if not line:
            if lines:
                break
            continue
        if line.startswith('@'):
            break
        lines.append(line)
    return ' '.join(lines)


def file_aliases(text):
    """文件顶层 val 别名，如 `private val CardShape = RoundedCornerShape(FathomRadius.card)`。"""
    return {m.group(1): m.group(2) for m in ALIAS.finditer(text)}


def used_tokens(file_text, *texts):
    tokens = load_tokens()
    aliases = file_aliases(file_text) if file_text else {}
    found = []
    for text in texts:
        found.extend(TOKEN_REF.findall(text))
    for text in texts:  # 组件体引用的文件级别名，展开一层
        for name, expr in aliases.items():
            if re.search(rf'\b{re.escape(name)}\b', text):
                found.extend(TOKEN_REF.findall(expr))
    seen, out = set(), []
    for obj, key in found:
        if (obj, key) in seen:
            continue
        seen.add((obj, key))
        val = tokens.get(obj, {}).get(key)
        out.append(f'{obj}.{key}' + (f' = {val}' if val else ''))
    return out


USAGE_MD = """
## 怎么查

| 查什么 | 去哪查 |
| --- | --- |
| 间距／圆角／字号／字距／时长／断点真值 | `gallery/components/src/main/java/com/lbzz/guard/components/FathomTokens.kt` |
| 颜色与主题 | 同目录 `FathomTheme.kt` |
| 一个组件的用途／参数／签名／实际取值 | `python3 tools/component-lookup.py <关键词>`，或 `--name FathomCard` |
| 全部组件一行一个 | 同一脚本不带参数；`FathomCatalog.kt` 是登记真相，本文档由它生成 |
| 真实观感与摆法 | `gallery/FathomSamples.kt` |
| 硬规则 | `tools/check-design-rules.py`、`tools/gen-component-doc.py --check` |

只取命中的那一个组件，不整篇读；token 真值以 `FathomTokens.kt` 为准，取值不抄到别处。

## 归属

- 组件库是公共组件的唯一归属与验收标准；其他 App 只引用，不复制、不另包一层。
- 调试里改的组件落回这里并重新登记，宿主 App 只保留接线。

## 入库四步

实现 → 在 `FathomCatalog.kt` 登记 → 在 `FathomSamples.kt` 摆可点样品 → 页面收敛调用；少一步就是半成品。

## 草稿口径

- 每个可见元素都落到已登记组件；库里没有的按钮、卡片、开关不自造。
- 只引 token 名：`FathomSpace.xl`、`FathomText.body`、`FathomRadius.card`；不写自造 hex，不写 dp／sp 字面量。
- 草稿要能点、能滚、能拖，不用动画冒充，不摆常驻无限循环动画。
- 异步数据未返回一律显示加载态；接口失败与尚未加载分开显示，不拿默认值（`false`／`0`／空串）当业务状态。
- 每个节点标映射：组件名 + 关键参数 + 数据字段 + 空值／加载态。
- HTML 草稿与 `*-spec.md` 写 `~/AI/.tmp/`，文件名带项目名；用户确认前不改正式 App。

## 排布

- **默认按平板做，再降级到手机**：除非当次明确说「不考虑平板」，每个页面都要出手机与平板两种排布；只做手机＝这页没做完。
- 宽度用 `BoxWithConstraints` 读实际可用宽度：`FathomBreakpoint.tablet`（600dp）起并排，更宽的并排内容用 `FathomBreakpoint.threeColumn`（750dp）；不读设备型号，不写 `600.dp`/`750.dp` 字面量。
- 列数由宽度算：彼此独立的并列单元在平板并排成列（余额页三家供应商＝平板三列、手机单列）。
- 每列要有最大宽（余额页单段 720dp、三列总宽 1080dp），不把手机那行拉满整屏。
- 平板只换容器（列数、间距、是否常驻侧栏），不另写一份页面或第二套卡片。
- 交互等价：手机上能做的平板上都要能点到，平板才有的常驻栏不许是唯一入口。
"""


# 每个组件的用法红线：从开发规范与工程细则里归拢到组件名下，页面照这条写就不会踩坑。
NOTES = {
    'FathomReorderGrid': [
        '形态：宫格只排卡片，不带页头与工具区；「完成」这类退出入口放宿主顶栏，编辑态也由宿主持有',
        '长按任意卡片进编辑态：整块轻微抖动、卡片内的控件暂时点不到；点任意卡片退出编辑',
        '平板传 columns = 3；手机传 1（单列竖排，column 只用来记原位置，不参与排布）',
        '落点：先按横坐标判列（列容器自己登记 bounds，空列也算），再在列内按压住的卡或竖向最近卡定位；只按最近卡挑会让空列永远落不进去',
        '顺序与列都由宿主持久化（id + column），组件不写偏好；跨列拖动时列跟随目标列',
        '被拖的卡 zIndex 抬到最上层，位移只在图层里改，不触发重新布局',
        '组件不滚动：放进宿主的滚动容器里；编辑态宿主应关掉该容器的滚动，否则拖动会被当成滚动',
        '抖动以 State 下传、在 graphicsLayer 里读，不在组合期读值，避免整页跟着无限动画按帧重组',
    ],
    'FathomToggleSwitch': [
        '别用 Material3 `Switch`：它的轨道 `requiredSize(52×32dp)`，`Modifier.size` 压不下去。',
        '轨道 38×22dp 基准，乘当前 `fontScale`；滑块内边距 2dp，位移走 `Motion.spatialDp` 弹簧。',
        '`onCheckedChange` 传 `null` 表示只显示状态、不可点按（整行已有点按入口时用）。',
        '设置页开关行、首页开关、定时任务行三处都走它。',
    ],
    'FathomSwitchRow': [
        '整行可点，右侧只显示状态；开关本身别再挂点击，交给 `FathomToggleSwitch(onCheckedChange = null)`。',
    ],
    'FathomSlider': [
        '设置页字号滑条用它，形态与取值见「字体」一节。',
        '拖动只更新本地预览，`onValueChangeFinished` 才落盘并重建；边拖边重建会打断手势。',
    ],
    'FathomNoticeHost': [
        '结果统一用屏下一句提示：正在检查／已是最新／失败原因／已下载；停留约 2.6 秒自动退场。',
        '进页面不重复弹旧状态；`android.widget.Toast` 一律禁用，设计闸门会拦。',
        '挂在页面根 `Box` 的 `BottomCenter`，不嵌在卡片里。',
    ],
    'rememberFathomNotice': [
        '每页一个宿主，`rememberFathomNotice()` 拿到 `show`；跨页共用要提到外层，别各页各造一个。',
    ],
    'FathomPullRefresh': [
        '收尾只归用户主动下拉那一次；切页、`onResume`、回包触发的刷新不碰 `finishRefresh()`。',
        '同一请求在飞不叠请求，挂补读标记，落地后串一次强制重读，期间保持下拉态。',
        '强制重读不清空旧值：卡头显「更新中…」，进度条用 indeterminate。',
        '触发距离 56dp 不乘系数；兜底收尾 75 秒，须大于上游最慢耗时。',
    ],
    'WorkingOrb': [
        '只在「正在干活」时挂，跑完 `setRunning(false)` 或 `freeze()`，不做常驻无限动画。',
        '浅色模式整球单色黑；停止钮保持语义红，不跟主题走。',
        '列表滚动时由 `ScrollPause` 停帧，滚动帧预算优先给列表。',
    ],
    'Composer': [
        '发送前先处理 IME 组合态再发送和清空；发送后立即整体清空会抹掉随后上屏的内容。',
        '「发出旧内容／首字截断／发送后又冒字」先查 IME composition 时序，不先归因网络。',
        '超过两行在框内自滚，顶部压渐隐提示上面还有内容（同一套 `FathomOverflowFade`）。',
    ],
    'FathomOverflowFade': [
        '信息流、输入框、限高卡片统一用它，页面里不要再自己拼 `Brush.verticalGradient`。',
        '容器是圆角时先 `clip` 再压渐隐，否则四个角会露出直角遮罩。',
        '滚到头（`canScrollBackward` 为 false）就不画，遮罩不许一直挂着。',
        '输入框用带 `scrollState` 的 `BasicTextField`（`TextFieldState` + `TextFieldLineLimits.MultiLine`），滚动位置直接读，不测量也不猜光标。',
        '输入框上/下边缘按它自己的 `ScrollState` 决定：`value > 0` 淡上沿、`value < maxValue` 淡下沿。',
        '输入框用 `strength = 0.9f`：底色是卡面灰，六成浓度肉眼几乎看不出边缘糊了。',
        '渐隐带要比内边距长（输入框 16dp 对 12dp 内边距）：只铺在粉饰区等于卡面叠卡面，画的看不见。',
        '边缘渐隐只看“首/末一项真的越出视口”，不要用 `canScrollForward` 判：它把内边距和键盘动画余量也算进去，底边会一直糊着。',
    ],
    'MarkdownView': [
        '表格同列等宽、有格线，格内换行不破版。',
        '正文只走主题字号与行高，不在渲染里另设字族。',
    ],
    'DocArticle': [
        '文档页正文交给它渲染，页面不再自己切分段落与样式。',
    ],
    'FathomDrawer': [
        '形态：把手悬浮在面板外沿，不占列宽——展开时贴正文那侧、收起时贴屏幕边，全程不参与布局；不要用行布局给它留位，否则收起后正文左边缘还会空出一条',
        '开合：toggle = Handle 时入口就是这块把手，三横线＝展开、转 90° 成三竖线＝收起，点击走 onToggle（宿主在这里翻转 visible）；不给 onToggle 时，展开态点它按 onDismiss 处理',
        '手机：本体是浮层（遮罩＋平移，盖在正文之上），visible 初值给 false 默认收起，不占正文宽度；点遮罩收起',
        '平板：docked = true + Handle，visible 初值给 true——默认展开、与正文同一层级（正文让出这一栏），没有遮罩；点把手收起后这一栏完全让出来，正文立刻铺满',
        '宽度：唯一口径是 FathomDrawerWidth.of(屏宽)，手机 160dp、平板 200dp；不按屏宽比例算，也不写死。页内右侧目录（End）同口径',
        '页头让位：把手展开收起都压在正文最左，所以两端页头都要让 FathomDrawerHandleWidth + FathomSpace.sm（40 + 8dp），标题落在把手右边；不要只给手机让',
        '结构：面板＝content（占满剩余高度，列表自己 fillMaxSize）+ 底部动作行；抽屉本体不带标题，要不要标题由 content 决定；顶部不显示 App 标题',
        '底部动作行只有一种形态：onSettings 钉在左下角，footerActions 在右侧同一行。图标 22dp（FathomDrawerActionIconSize）、点区 38dp（FathomDrawerActionSize）、整行左右各 16dp（FathomSpace.xl）；没有分隔线、没有别的底色、也不是整行可点，点击只落在各自图标区。onSettings 为 null 时整行不出现（页内目录这类侧栏就是这样）',
        '内边距：面板底色铺满整屏，内容让开状态栏与手势条；手机档再让开底部手势条，平板任务栏是自动隐藏的、不让',
        '重排：平板开合会改右侧正文宽度，文字重新换行、每行高度都变，旧的像素偏移对不上，内容会往上跳一截。宿主必须锚定——跟随中重新落到底、翻历史时把贴顶那一项放回视口顶，宽度变化期间再轻微淡出当过渡；手机是浮层、正文宽度不变，没有这个问题',
        '归属：侧栏属于它所在那一侧模块。方寸里它属于聊天页，要挂在页内部，滑到工具页时跟着一起走；别挂到外壳上，否则别的页也会浮着它',
        '右侧页内目录：side = End + External（开关放页头右端），不传 onSettings，所以没有底部动作行',
        '把手画法：横向 40dp（FathomDrawerHandleWidth）、竖向 38dp；靠面板的那一侧不描线，外侧三条边从左端渐隐，和侧栏看起来是一整块，不要加整圈 border。描边弧线的半径必须跟 clip 的圆角（FathomRadius.pill）对齐、只内缩半个描边；按 min(宽,高)/2 算会把弧画大，右上右下两角就露出线外',
        '两种入口都保留，但新页面一律用 Handle；External（页面自己顶栏放按钮）只留给还没迁的老页面',
        '页面里不要手写 scrim + slideInHorizontally，直接用这个组件',
    ],
    'ExpandableCard': [
        '空段不摆空卡：没有入参／出参／示例就不出这一张。',
    ],
    'FathomCard': [
        '卡内不再叠 Material 卡；需要内凹块用 `FathomColors.CardInner`。',
    ],
}


def render_rules(preamble=''):
    """设计规范：前言（人写）+ token 表 + 字体口径 + 排布/流程。组件本体不在这里，见 render_index。"""
    tokens = load_tokens()
    lines = ['# 设计规范', '']
    if preamble.strip():
        lines += [preamble.strip(), '']
    lines += ['## Token', '', '| 类别 | 取值 |', '| --- | --- |']
    for obj, vals in tokens.items():
        if obj == 'FathomText':
            sizes = {k: v for k, v in vals.items()
                     if k not in ('trackingTight', 'trackingNormal', 'lineHeight')}
            others = {k: v for k, v in vals.items() if k not in sizes}
            rows = [('字号', sizes), ('字距/行高', others)]
        else:
            rows = [(TOKEN_LABEL.get(obj, obj), vals)]
        for label, group in rows:
            if group:
                lines.append(f"| {label} | {', '.join(f'{k}={v}' for k, v in group.items())} |")
    lines += ['', '## 字体', '']
    lines += [
        '正文是 Inter，代码与路径用等宽的 IBM Plex Mono；两套 ttf 都内置在安装包里'
        '（`gallery/components/src/main/res/font/`），不走接口取、离线可用、开屏不闪字形。'
        '中文由系统字体补齐——要中英字形完全一致就把字族整 App 切到「系统字体」。',
        '',
        '字族可以整 App 换（Inter / 系统 / 衬线 / 等宽），换的只是字形：下表这十档的字号、行高、字重不变，'
        '页面因此不用为字族写任何分支。',
        '',
        '| 槽位 | 字号 | 行高 | 字重 | 用在哪 |',
        '| --- | --- | --- | --- | --- |',
    ]
    for row in load_typography():
        lines.append(f"| `{row['slot']}` | {row['size']} | {row['line']} | {row['weight']} | {row['usage']} |")
    lines += [
        '',
        '- 页面只取 `MaterialTheme.typography.<槽位>`：不写 `fontSize`、`lineHeight`、`letterSpacing`，也不写 `fontFamily`。',
        '- 代码、路径、端口、计数加 `copy(fontFamily = FathomFonts.Mono)`；界面字族由 `LocalFathomFontFamily` 统一提供，页面不参与。',
        '- 字号整体缩放落在资源层 `Configuration.fontScale`：最终倍率 = 系统档位 × App 倍率（`GuardSettings.scaled`），'
        'Compose、原生 View、WebView 一起换；页面不要自己再缩放一次。',
        '- App 倍率是连续滑条，值取 `GuardSettings.MIN_FONT_SCALE..MAX_FONT_SCALE`（0.9–1.3），按 5% 取整，不另写死数字；'
        '设置项形态是一行标题 + 右侧实时百分比 + 下面一条滑条。',
        '- 加新字族：ttf 放 `gallery/components/src/main/res/font/`，在 `FathomFonts` 里按字重声明 `FontFamily`，'
        '再在字体页的选项表里加一项。',
    ]
    lines += ['', *USAGE_MD.strip().splitlines(), '']
    return '\n'.join(lines).rstrip() + '\n'


def render_index():
    """组件索引（JSON）：守护照着给 AI 查，字段与 App 组件页同一份登记表。"""
    items = []
    for e in load_entries():
        text = read_source(e['source'])
        hit = locate(text, e['name'])
        kdoc = hit[3] if hit else ''
        signature = hit[1] if hit else ''
        body = hit[2] if hit else ''
        items.append({
            'name': e['name'],
            'zh': e['zh'],
            'purpose': e['purpose'],
            'params': e['params'],
            'usage': '\n'.join(e['usage']),
            'arguments': e['arguments'],
            'notes': NOTES.get(e['name'], []),
            'tokens': used_tokens(text, signature, body) if hit else [],
            'summary': kdoc_summary(kdoc) if hit else '',
            'source': e['rel'],
        })
    return {'ok': True, 'components': items}
