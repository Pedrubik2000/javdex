import argparse
import ast
import io
import re
import subprocess
import sys
import tokenize
from pathlib import Path

HERE = Path.cwd()
CAP = 400
EXTS = {".py", ".js", ".html", ".css", ".kt", ".kts", ".java", ".cmd", ".bat", ".xml", ".ps1"}
SKIP = ("vendor/", "build/", "gradle/")
NO_WINDOW = getattr(subprocess, "CREATE_NO_WINDOW", 0)
JS_KEYWORDS = {"return", "typeof", "case", "do", "else", "in", "of", "new", "delete", "void", "throw", "yield", "await", "instanceof"}
REGEX_AFTER = set("(,=:[!&|?{};+-*%<>~^")
PS_COMMENTS = ("$t = $null; $e = $null; $s = [IO.File]::ReadAllText($args[0]); "
               "[Management.Automation.Language.Parser]::ParseInput($s, [ref]$t, [ref]$e) | Out-Null; "
               "if ($e) { exit 3 }; $t | Where-Object { $_.Kind -eq 'Comment' -and $_.Text -notmatch '^#requires' } | "
               "ForEach-Object { '{0} {1}' -f $_.Extent.StartOffset, $_.Extent.EndOffset }")


def files():
    out = subprocess.run(["git", "ls-files", "."], cwd=HERE, capture_output=True, text=True, check=True,
                         creationflags=NO_WINDOW).stdout
    return [p for p in out.splitlines() if Path(p).suffix in EXTS and not any(s in p for s in SKIP)]


def ps_spans(path, src):
    r = subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", f"& {{ {PS_COMMENTS} }} '{path}'"],
                       capture_output=True, text=True, creationflags=NO_WINDOW)
    if r.returncode:
        raise SystemExit(f"{path}: PowerShell parse failed")
    bom = 1 if src.startswith("﻿") else 0
    return [(int(a) + bom, int(b) + bom) for a, b in (l.split() for l in r.stdout.splitlines() if l.strip())]


def c_spans(src, start=0, end=None, line=True, regex=False, kotlin=False, until_brace=False):
    spans, i, n, depth, prev = [], start, len(src) if end is None else end, 0, ""
    while i < n:
        c = src[i]
        two = src[i:i + 2]
        if two == "/*":
            j = src.find("*/", i + 2, n)
            j = n if j < 0 else j + 2
            spans.append((i, j))
            i = j
            continue
        if line and two == "//":
            j = src.find("\n", i, n)
            j = n if j < 0 else j
            spans.append((i, j))
            i = j
            continue
        if kotlin and src.startswith('"""', i):
            i = skip_string(src, i + 3, '"""', spans, kotlin)
            prev = "a"
            continue
        if c in "\"'" or (c == "`" and not kotlin):
            i = skip_string(src, i + 1, c, spans, kotlin or c == "`")
            prev = "a"
            continue
        if regex and c == "/" and (prev == "" or prev in REGEX_AFTER or prev in JS_KEYWORDS):
            i = skip_regex(src, i + 1)
            prev = "a"
            continue
        if until_brace:
            if c == "{":
                depth += 1
            elif c == "}":
                if depth == 0:
                    return spans, i + 1
                depth -= 1
        if c.isalnum() or c in "_$":
            j = i
            while j < n and (src[j].isalnum() or src[j] in "_$"):
                j += 1
            prev = src[i:j]
            i = j
            continue
        if not c.isspace():
            prev = c
        i += 1
    return spans, i


def skip_string(src, i, quote, spans, templated):
    n = len(src)
    while i < n:
        if src.startswith(quote, i):
            j = i + len(quote)
            while len(quote) == 3 and j < n and src[j] == '"':
                j += 1
            return j
        if src[i] == "\\" and len(quote) == 1:
            i += 2
            continue
        if templated and src.startswith("${", i):
            inner, i = c_spans(src, i + 2, regex=True, until_brace=True, kotlin=quote != "`")
            spans.extend(inner)
            continue
        i += 1
    return n


def skip_regex(src, i):
    n, cls = len(src), False
    while i < n and src[i] != "\n":
        c = src[i]
        if c == "\\":
            i += 2
            continue
        if c == "[":
            cls = True
        elif c == "]":
            cls = False
        elif c == "/" and not cls:
            i += 1
            while i < n and src[i].isalpha():
                i += 1
            return i
        i += 1
    return i


def html_spans(src):
    spans, pos = [], 0
    for m in re.finditer(r"<!--.*?-->|<(script|style)\b[^>]*>(.*?)</\1>", src, re.S | re.I):
        if m.group(1) is None:
            spans.append(m.span())
        elif m.group(1).lower() == "script":
            spans += c_spans(src, m.start(2), m.end(2), regex=True)[0]
        else:
            spans += c_spans(src, m.start(2), m.end(2), line=False)[0]
    return spans


def chars(lines, row, byte_col):
    return len(lines[row - 1].encode("utf-8")[:byte_col].decode("utf-8"))


def py_spans(src):
    lines = src.splitlines(keepends=True)
    offs = [0]
    for ln in lines:
        offs.append(offs[-1] + len(ln))
    at = lambda row, col: offs[row - 1] + col
    spans = [(at(*t.start), at(*t.end)) for t in tokenize.generate_tokens(io.StringIO(src).readline)
             if t.type == tokenize.COMMENT and not (t.start == (1, 0) and t.string.startswith("#!"))]
    for node in ast.walk(ast.parse(src)):
        body = getattr(node, "body", None)
        if isinstance(node, (ast.Module, ast.ClassDef, ast.FunctionDef, ast.AsyncFunctionDef)) and body \
                and isinstance(body[0], ast.Expr) and isinstance(body[0].value, ast.Constant) \
                and isinstance(body[0].value.value, str):
            d = body[0]
            a, b = at(d.lineno, chars(lines, d.lineno, d.col_offset)), at(d.end_lineno, chars(lines, d.end_lineno, d.end_col_offset))
            spans.append((a, b))
            if len(body) == 1:
                spans.append((b, "pass"))
    return spans


def spans_of(path, src):
    ext = Path(path).suffix
    if ext == ".py":
        return py_spans(src)
    if ext == ".js":
        return c_spans(src, regex=True)[0]
    if ext in (".kt", ".kts"):
        return c_spans(src, kotlin=True)[0]
    if ext == ".java":
        return c_spans(src)[0]
    if ext == ".ps1":
        return ps_spans(HERE / path, src)
    if ext == ".css":
        return c_spans(src, line=False)[0]
    if ext in (".html", ".xml"):
        return html_spans(src) if ext == ".html" else [m.span() for m in re.finditer(r"<!--.*?-->", src, re.S)]
    return [m.span() for m in re.finditer(r"(?im)^[ \t@]*(rem\b|::).*$", src)]


def strip(src, spans):
    out, last = [], 0
    for a, b in sorted(spans, key=lambda s: (s[0], isinstance(s[1], str))):
        out.append(src[last:max(last, a)])
        if isinstance(b, str):
            out.append(b)
        else:
            out.append("\0\n" * src.count("\n", max(last, a), b) + "\0")
            last = max(last, b)
        last = max(last, a)
    out.append(src[last:])
    orig, new = src.split("\n"), "".join(out).split("\n")
    cr = lambda o: "\r" if o.endswith("\r") else ""
    return "\n".join(l.replace("\0", "").rstrip() + cr(o) if l.replace("\0", "").strip() else l
                     for o, l in zip(orig, new) if l.replace("\0", "").strip() or ("\0" not in l and not o.strip()))


def read_baseline():
    b = HERE / "slop.baseline"
    if not b.exists():
        return {}
    rows = (l.rsplit(" ", 1) for l in b.read_text("utf-8").splitlines())
    return {r[0]: int(r[1]) for r in rows if len(r) == 2 and r[1].isdigit()}


def main():
    global HERE
    ap = argparse.ArgumentParser(description="Gate for one project folder: no comments in code, files at most 400 lines "
                                 "(a file already over the cap in <folder>/slop.baseline may not grow). Exit 1 on a failure.")
    ap.add_argument("folder", nargs="?", default=".", help="project folder inside a git checkout (default: here)")
    ap.add_argument("--strip", action="store_true", help="delete every comment and docstring in place")
    ap.add_argument("--baseline", action="store_true", help="rewrite slop.baseline from today's line counts")
    a = ap.parse_args()
    HERE = Path(a.folder).resolve()
    base, now, errors = read_baseline(), {}, []
    for p in files():
        f = HERE / p
        src = f.read_bytes().decode("utf-8")
        found = spans_of(p, src)
        if a.strip and found:
            src = strip(src, found)
            f.write_bytes(src.encode("utf-8"))
            found = spans_of(p, src)
        for s in found:
            if not isinstance(s[1], str):
                errors.append(f"{p}:{src.count(chr(10), 0, s[0]) + 1}: comment: no comments in code, the why goes in the commit message")
        lines = len(src.splitlines())
        if lines > CAP:
            now[p] = lines
            if lines > base.get(p, CAP):
                errors.append(f"{p}: {lines} lines, allowed {base.get(p, CAP)}: split it by what it does, never into a Foo2")
    if a.baseline:
        (HERE / "slop.baseline").write_text("".join(f"{p} {n}\n" for p, n in sorted(now.items())), "utf-8")
    print("\n".join(errors) or "ok")
    return 1 if errors and not a.baseline else 0


if __name__ == "__main__":
    sys.exit(main())
