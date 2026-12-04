#!/usr/bin/env python3
"""
从 Kotlin 源码剥离注释，生成"除注释外完全一致"的副本。

只删除：行注释 //…到行尾、块注释 /* … */（含 KDoc）。
绝不删除：字符串字面量（含三引号）与字符串模板 ${…} 内部的任何字符——
包括形如 "*∕*"、"image∕*" 这类字符串内容里的注释样符号。

实现要点：用单一栈维护"离开当前字符串/模板后应回到的状态"。
正确性锚点：剥离结果必须能被 Kotlin 编译器原样编译；再次剥离必须幂等。
"""
import sys, os, glob, argparse

def strip(src: str) -> str:
    out = []
    i, n = 0, len(src)
    state = 'NORMAL'      # NORMAL / STRING / CHAR / TEMPLATE / LINE / BLOCK
    triple = False        # STRING 状态是否为三引号字符串
    ret_stack = []        # 离开 STRING/CHAR/TEMPLATE 后回到的状态
    guard = 0

    while i < n:
        guard += 1
        if guard > n * 4 + 1000:
            raise RuntimeError(f"strip stuck: i={i} state={state} char={src[i:i+20]!r}")
        c = src[i]
        _old_i = i

        if state == 'NORMAL':
            if src.startswith('//', i):
                state = 'LINE'; out.append('  '); i += 2; continue
            if src.startswith('/*', i):
                state = 'BLOCK'; out.append('  '); i += 2; continue
            if src.startswith('"""', i):
                triple = True; state = 'STRING'; out.append('"""'); i += 3; continue
            if c == '"':
                triple = False; state = 'STRING'; out.append(c); i += 1; continue
            if c == "'":
                state = 'CHAR'; out.append(c); i += 1; continue
            out.append(c); i += 1

        elif state == 'LINE':
            if c == '\n':
                state = 'NORMAL'; out.append('\n')
            else:
                out.append(' ')
            i += 1

        elif state == 'BLOCK':
            if src.startswith('*/', i):
                state = 'NORMAL'; out.append('  '); i += 2; continue
            out.append('\n' if c == '\n' else ' '); i += 1

        elif state == 'STRING':
            if triple:
                if src.startswith('"""', i):
                    state = ret_stack.pop()[0] if ret_stack else 'NORMAL'
                    out.append('"""'); i += 3; continue
            else:
                if c == '"':
                    state = ret_stack.pop()[0] if ret_stack else 'NORMAL'
                    out.append(c); i += 1; continue
            if src.startswith('${', i):
                ret_stack.append(('STRING', triple))
                state = 'TEMPLATE'; out.append('${'); i += 2; continue
            if c == '\\':
                out.append(src[i:i + 2]); i += 2; continue
            out.append(c); i += 1

        elif state == 'CHAR':
            if c == '\\':
                out.append(src[i:i + 2]); i += 2; continue
            if c == "'":
                state = ret_stack.pop()[0] if ret_stack else 'NORMAL'
                out.append(c); i += 1; continue
            out.append(c); i += 1

        elif state == 'TEMPLATE':
            # 模板表达式内部是 Kotlin 代码：注释要剥离，字符串/字符照常进入但记录返回点。
            if src.startswith('//', i):
                ret_stack.append(('TEMPLATE', None)); state = 'LINE'
                out.append('  '); i += 2; continue
            if src.startswith('/*', i):
                ret_stack.append(('TEMPLATE', None)); state = 'BLOCK'
                out.append('  '); i += 2; continue
            if src.startswith('"""', i):
                ret_stack.append(('TEMPLATE', None)); triple = True
                state = 'STRING'; out.append('"""'); i += 3; continue
            if c == '"':
                ret_stack.append(('TEMPLATE', None)); triple = False
                state = 'STRING'; out.append(c); i += 1; continue
            if c == "'":
                ret_stack.append(('TEMPLATE', None)); state = 'CHAR'
                out.append(c); i += 1; continue
            if c == '{':
                ret_stack.append(('TEMPLATE', None)); out.append(c); i += 1; continue
            if c == '}':
                out.append(c); i += 1
                if ret_stack:
                    prev, _ = ret_stack.pop()
                    if prev == 'TEMPLATE':
                        # 闭合 ${...}，回到承载它的字符串；再取该字符串记录的返回状态
                        if ret_stack and ret_stack[-1][0] == 'STRING':
                            _, was_triple = ret_stack.pop()
                            triple = was_triple
                            state = 'STRING'
                        else:
                            state = 'NORMAL'
                    elif prev == 'STRING':
                        state = 'STRING'
                    else:
                        state = prev
                else:
                    state = 'NORMAL'
                continue
            out.append(c); i += 1

    return ''.join(out)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--src', default='app/src/main/java')
    ap.add_argument('--out', default='app/src/main/java-nocomments')
    ap.add_argument('--check', action='store_true')
    args = ap.parse_args()

    files = sorted(glob.glob(args.src + '/**/*.kt', recursive=True))
    if not files:
        print('没有找到 .kt 文件:', args.src); return 1
    for f in files:
        rel = os.path.relpath(f, args.src)
        s = open(f, encoding='utf-8').read()
        t = strip(s)
        assert strip(t) == t, '剥离不幂等: ' + rel
        if not args.check:
            dst = os.path.join(args.out, rel)
            os.makedirs(os.path.dirname(dst), exist_ok=True)
            open(dst, 'w', encoding='utf-8', newline='\n').write(t)
    print(('校验通过' if args.check else '已生成'), len(files), '个文件')
    return 0

if __name__ == '__main__':
    sys.exit(main())
