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

# 一条登记：从 `FathomComponentEntry(` 到它自己的 `),`（8 空格缩进收尾）。
# 不用一个整块正则抠五个字段——purpose 允许用 `+` 拼接多行，写法一变就漏条目。
# 每条的用法代码：`usage = listOf("FathomButton(", "    text = \"保存\",", ...)`
# 逐行是 Kotlin 字符串字面量，按转义还原成多行代码。
ENTRY_BLOCK = re.compile(r'FathomComponentEntry\((.*?)\n\s{8}\),', re.S)
ENTRY_NAME = re.compile(r'name\s*=\s*"([^"]+)"')
ENTRY_GROUP = re.compile(r'group\s*=\s*FathomGroup\.(\w+)')
# 分组枚举：`Action("按钮与操作"),` —— 声明顺序就是组件页从上到下的顺序
GROUP_ENUM = re.compile(r'^\s{4}(\w+)\("([^"]+)"\),$', re.M)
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


def _notes(block):
    """注意事项逐条：notes = listOf("…", "…")；没有这一段就是空。"""
    match = re.search(r'notes\s*=\s*listOf\((.*?)\n\s{12}\),', block, re.S)
    if not match:
        return []
    return [_unescape(part) for part in re.findall(STRING, match.group(1))]


def load_groups(text=None):
    """分组表：[(key, 中文名)]，顺序取枚举声明顺序。"""
    text = text if text is not None else CATALOG.read_text(encoding='utf-8')
    return GROUP_ENUM.findall(text)


def load_entries():
    text = CATALOG.read_text(encoding='utf-8')
    groups = dict(load_groups(text))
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
        group = ENTRY_GROUP.search(block)
        group = group.group(1) if group else ''
        out.append({'name': name, 'zh': _field(block, 'zh'), 'purpose': _field(block, 'purpose'),
                    'params': _field(block, 'params'), 'usage': usages.get(name, []),
                    'arguments': _params(block), 'notes': _notes(block),
                    'group': group, 'groupZh': groups.get(group, ''),
                    'rel': rel, 'source': ROOT / rel})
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


def locate(text, name):
    """返回 (起始行, KDoc 之后的签名, 函数体)。找不到实现返回 None（说明登记表已漂）。"""
    m = re.search(
        rf'\n((?:@\w+(?:\([^)]*\))?\s*(?:\n\s*)?)*(?:fun|class|object)\s+(?:[\w.]+\.)?{re.escape(name)}\s*(?:@\w+\s*)*(?:constructor\s*)?\()',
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
            'group': e['group'],
            'groupZh': e['groupZh'],
            'purpose': e['purpose'],
            'params': e['params'],
            'usage': '\n'.join(e['usage']),
            'arguments': e['arguments'],
            'notes': e['notes'],
            'tokens': used_tokens(text, signature, body) if hit else [],
            'summary': kdoc_summary(kdoc) if hit else '',
            'source': e['rel'],
        })
    # 分组总览：先看有哪些组、每组几个，再按组取组件
    groups = []
    for key, zh in load_groups():
        names = [i['name'] for i in items if i['group'] == key]
        if names:
            groups.append({'key': key, 'zh': zh, 'count': len(names), 'names': names})
    return {'ok': True, 'groups': groups, 'components': items}
