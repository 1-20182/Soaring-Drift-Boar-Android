#!/usr/bin/env python3
"""
架构解耦工具：检测 service→ui 反向依赖
用途：在不安装 detekt 的情况下快速扫描架构违规
使用：python3 detect-arch-violation.py /path/to/android/project
"""
import sys
import os
import re
from pathlib import Path

def scan_service_imports_ui(repo: str):
    """检测 service/ 目录下是否 import ui/ 层"""
    base = Path(repo) / "app/src/main/java"
    if not base.exists():
        print(f"ERROR: {base} not found")
        return 1

    violations = []
    service_dirs = list(base.rglob("service"))
    if not service_dirs:
        print("No service/ directory found, skipping scan")
        return 0

    for service_dir in service_dirs:
        for kt_file in service_dir.rglob("*.kt"):
            with open(kt_file, 'r') as f:
                content = f.read()
            # 查找 import com.xxx.ui.xxx
            for match in re.finditer(r'^import\s+(com\.\w+\.app\.ui\.\S+)', content, re.MULTILINE):
                line_num = content[:match.start()].count('\n') + 1
                violations.append({
                    'file': str(kt_file.relative_to(repo)),
                    'line': line_num,
                    'import': match.group(1)
                })

    if violations:
        print(f"❌ 发现 {len(violations)} 个架构违规（service→ui 反向依赖）：")
        for v in violations:
            print(f"  {v['file']}:{v['line']} — import {v['import']}")
        print("\n修复方案：用 ComponentName 字符串方式代替类引用")
        print("  修改前: val intent = Intent(this, PlayerActivity::class.java)")
        print("  修改后: val intent = Intent().apply {")
        print("              component = ComponentName(this, \"com.xxx.app.ui.PlayerActivity\")")
        print("          }")
        return 1
    else:
        print("✅ 无架构违规：service/ 层未 import ui/ 层")
        return 0

if __name__ == "__main__":
    repo = sys.argv[1] if len(sys.argv) > 1 else "."
    sys.exit(scan_service_imports_ui(repo))
