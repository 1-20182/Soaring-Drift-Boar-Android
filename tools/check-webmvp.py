#!/usr/bin/env python3
"""
webmvp 前端静态校验（防止再犯低级错误）

检查三件事：
  1. 每个 <script> 块单独过 `node --check`（语法）
  2. 跨块引用：第 2+ 块里出现的标识符，若只在第 1 块里定义 → 报错
     （index.html 有两个 IIFE 块，作用域不共享，这正是「手势失效」的元凶）
  3. 引用了不存在的 DOM id（getElementById / $('xxx')）

用法：python tools/check-webmvp.py
退出码 0 = 通过；非 0 = 有问题（可直接卡在构建前）
"""
import io, os, re, subprocess, sys, tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HTML = os.path.join(ROOT, "app", "src", "main", "assets", "webmvp", "index.html")

s = io.open(HTML, encoding="utf-8").read()
problems = []

# ---------- 1) 逐块语法检查 ----------
blocks = [(m.start(), m.group(1)) for m in re.finditer(r"<script>(.*?)</script>", s, re.S)]
for i, (_, b) in enumerate(blocks):
    p = os.path.join(tempfile.gettempdir(), "webmvp_blk%d.js" % i)
    io.open(p, "w", encoding="utf-8", newline="").write(b)
    r = subprocess.run(["node", "--check", p], capture_output=True, text=True)
    if r.returncode != 0:
        err = (r.stderr or "").strip().splitlines()[:3]
        problems.append("块 %d 语法错误: %s" % (i + 1, " | ".join(err)))

# ---------- 2) 跨块引用 ----------
def defined_names(js):
    names = set()
    for pat in [r"\bfunction\s+([A-Za-z_$][\w$]*)\s*\(",
                r"\b(?:var|let|const)\s+([A-Za-z_$][\w$]*)\s*="]:
        names.update(re.findall(pat, js))
    return names

# 这些名字在块 2 里通过 window.__mfAPI / window.__pfXxx 访问，属于合法跨块通信
CROSS_OK = {"setText", "setHTML", "parse", "fmtTime", "img", "paintPlayer", "esc",
            "paintModeChip", "paintSleepChip", "openSheet", "closeSheet",
            "max", "next", "prev", "scale", "url", "map", "round", "id", "name", "pic", "items"}

if len(blocks) >= 2:
    first_names = defined_names(blocks[0][1]) - CROSS_OK
    for idx in range(1, len(blocks)):
        js = blocks[idx][1]
        for name in sorted(first_names):
            if name in ("var", "let", "const"):
                continue
            # 只在本块被调用、且本块没定义 → 跨域误用
            if re.search(r"\b" + re.escape(name) + r"\s*\(", js) and name not in defined_names(js):
                problems.append("块 %d 引用了块 1 私有的 '%s'（跨 IIFE 不可见）" % (idx + 1, name))

# ---------- 3) 引用了不存在的 id ----------
ids = set(re.findall(r'id="([^"]+)"', s))
for m in re.finditer(r"\$\('([^']+)'\)|getElementById\('([^']+)'\)", s):
    target = m.group(1) or m.group(2)
    if target not in ids and not target.startswith("pf"):
        problems.append("引用了不存在的 id: %s" % target)

if problems:
    print("❌ webmvp 校验未通过：")
    for p in problems:
        print("   -", p)
    sys.exit(1)
print("✅ webmvp 校验通过：%d 个 script 块，语法与跨块引用均正常" % len(blocks))
