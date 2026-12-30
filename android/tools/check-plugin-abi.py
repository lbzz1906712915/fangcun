#!/usr/bin/env python3
"""插件 ABI 闸门：热更 DEX 只能引用主包 R8 后仍然保留的类库。

插件是独立 DEX，按类名调用主包里的类；主包开了 R8，只有 proguard-rules.pro 里 keep 住的
包才一定存在。这里读插件编译出的 classes.jar（.class 常量池），把它引用到的每个类按白名单
核对：平台类、插件自己、主包 keep 住的库之外，一律拦下，避免装到手机才崩。
"""
import re
import struct
import sys
import zipfile

# 与 app/proguard-rules.pro 的 -keep 清单一一对应；改一处必须同步另一处。
ALLOWED = (
    'com/lbzz/guard/plugin/',
    'com/lbzz/guard/components/',
    'androidx/compose/',
    'androidx/activity/compose/',
    'kotlinx/coroutines/',
    'kotlin/',
)
FRAMEWORK = (
    'java/', 'javax/', 'android/', 'dalvik/', 'org/json/', 'org/xml/', 'org/w3c/',
    'sun/', 'com/android/',
)
TYPE_RE = re.compile(r'L([A-Za-z0-9_$/]+);')


def u1(data, pos):
    return data[pos], pos + 1


def u2(data, pos):
    return struct.unpack_from('>H', data, pos)[0], pos + 2


def u4(data, pos):
    return struct.unpack_from('>I', data, pos)[0], pos + 4


def class_refs(data):
    """解析一个 .class 的常量池，返回它引用到的类内部名集合。"""
    if data[:4] != b'\xca\xfe\xba\xbe':
        return set()
    _, pos = u4(data, 4)
    count, pos = u2(data, pos)
    utf8 = {}
    classes = []
    descriptors = []
    i = 1
    while i < count:
        tag, pos = u1(data, pos)
        if tag == 1:
            n, pos = u2(data, pos)
            raw = data[pos:pos + n]
            pos += n
            utf8[i] = raw.decode('utf-8', errors='replace')
        elif tag in (3, 4):
            pos += 4
        elif tag in (5, 6):
            pos += 8
            i += 1
        elif tag == 7:
            idx, pos = u2(data, pos)
            classes.append(idx)
        elif tag in (8, 16, 19, 20):
            idx, pos = u2(data, pos)
            if tag == 16:
                descriptors.append(idx)
        elif tag in (9, 10, 11, 17, 18):
            pos += 4
        elif tag == 12:
            _, pos = u2(data, pos)
            desc_idx, pos = u2(data, pos)
            descriptors.append(desc_idx)
        elif tag == 15:
            pos += 3
        else:
            raise ValueError('未知常量池 tag: %d' % tag)
        i += 1

    refs = set()
    for idx in classes:
        name = utf8.get(idx, '')
        if name.startswith('['):
            for m in TYPE_RE.findall(name):
                refs.add(m)
        elif name:
            refs.add(name)
    for idx in descriptors:
        for m in TYPE_RE.findall(utf8.get(idx, '')):
            refs.add(m)
    refs.discard('')
    return refs


def allowed(name, own):
    if name in own:
        return True
    if name.startswith(FRAMEWORK):
        return True
    return any(name.startswith(p) for p in ALLOWED)


def main():
    if len(sys.argv) != 3:
        print('用法: check-plugin-abi.py <classes.jar> <插件 id>', file=sys.stderr)
        return 2
    jar_path, plugin_id = sys.argv[1], sys.argv[2]
    with zipfile.ZipFile(jar_path) as z:
        class_names = [n[:-6] for n in z.namelist() if n.endswith('.class')]
        own = {n.replace('/', '/') for n in class_names}
        bad = {}
        for name in class_names:
            raw = z.read(name + '.class')
            try:
                refs = class_refs(raw)
            except Exception as exc:
                print('%s: 解析 %s 失败：%s' % (plugin_id, name, exc), file=sys.stderr)
                return 1
            for ref in refs:
                if not allowed(ref, own):
                    bad.setdefault(ref, set()).add(name)
    if not bad:
        print('插件 ABI 通过：%s（%d 个类）' % (plugin_id, len(own)))
        return 0
    print('插件 ABI 未通过：%s 引用了主包 R8 不保证保留的类：' % plugin_id, file=sys.stderr)
    for ref in sorted(bad):
        who = sorted(bad[ref])[:3]
        suffix = ' 等' if len(bad[ref]) > 3 else ''
        print('  - %s（来自 %s%s）' % (ref.replace('/', '.'), ', '.join(w.replace('/', '.') for w in who), suffix), file=sys.stderr)
    print('处理办法：改用 ModuleHost / 组件库 / 白名单里的库；确需新增库时先在 app/proguard-rules.pro 加 -keep 并同步本脚本 ALLOWED。', file=sys.stderr)
    return 1


if __name__ == '__main__':
    sys.exit(main())
