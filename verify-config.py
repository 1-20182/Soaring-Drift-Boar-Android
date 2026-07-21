#!/usr/bin/env python3
"""
Harness 配置验证脚本（模板版本）
用途：在不安装 Android SDK / Gradle 的情况下验证 Harness 配置文件正确性
使用：python3 verify-config.py /path/to/android/project
"""
import sys
import os
import re
import yaml

def main():
    repo = sys.argv[1] if len(sys.argv) > 1 else "."
    if not os.path.isdir(repo):
        print(f"ERROR: {repo} is not a directory")
        sys.exit(1)

    PASS = 0
    FAIL = 0

    def check(name, condition, detail=""):
        nonlocal PASS, FAIL
        status = "PASS" if condition else "FAIL"
        print(f"[{status}] {name}" + (f" — {detail}" if detail else ""))
        if condition: PASS += 1
        else: FAIL += 1

    print("=" * 60)
    print("Harness Configuration Verification")
    print("=" * 60)

    # 1. detekt.yml
    print("\n--- detekt.yml ---")
    detekt_path = os.path.join(repo, "config/detekt/detekt.yml")
    if os.path.exists(detekt_path):
        with open(detekt_path, 'r') as f:
            data = yaml.safe_load(f)
        check("YAML syntax valid", data is not None)
        complexity = list(data.get("complexity", {}).keys())
        check("LongMethod exists", "LongMethod" in complexity)
        check("CyclomaticComplexMethod (correct name)", "CyclomaticComplexMethod" in complexity)
        check("no deprecated ComplexMethod", "ComplexMethod" not in complexity)
        fi = data.get("style", {}).get("ForbiddenImport", {})
        check("ForbiddenImport active", fi.get("active") is True)
        check("uses imports list", "imports" in fi and "forbiddenImports" not in fi)
        check("MaxLineLength: 120", data.get("style", {}).get("MaxLineLength", {}).get("maxLineLength") == 120)
    else:
        check("detekt.yml exists", False, f"not found at {detekt_path}")

    # 2. ci.yml
    print("\n--- ci.yml ---")
    ci_path = os.path.join(repo, ".github/workflows/ci.yml")
    if os.path.exists(ci_path):
        with open(ci_path, 'r') as f:
            ci_data = yaml.safe_load(f)
        check("YAML syntax valid", ci_data is not None)
        on_config = ci_data.get("on", ci_data.get(True, {}))
        check("triggers on push", "push" in on_config)
        check("triggers on PR", "pull_request" in on_config)
        steps = ci_data.get("jobs", {}).get("check", {}).get("steps", [])
        step_names = [s.get("name", s.get("uses", "")) for s in steps]
        check("has detekt step", any("detekt" in str(n).lower() for n in step_names))
        check("has assembleDebug step", any("编译" in str(n) or "assembleDebug" in str(s.get("run","")) for n,s in zip(step_names,steps)))
    else:
        check("ci.yml exists", False, f"not found at {ci_path}")

    # 3. AGENTS.md
    print("\n--- AGENTS.md ---")
    agents_path = os.path.join(repo, "AGENTS.md")
    if os.path.exists(agents_path):
        with open(agents_path, 'r') as f:
            agents = f.read()
        line_count = len(agents.strip().split('\n'))
        check(f"≤100 lines ({line_count})", line_count <= 100)
        check("has architecture boundaries", "架构边界" in agents or "架构" in agents)
        check("has file size limits", "30KB" in agents or "45KB" in agents)
        check("has mechanical checks", "机械化检查" in agents or "detekt" in agents)
    else:
        check("AGENTS.md exists", False)

    # 4. build.gradle.kts
    print("\n--- build.gradle.kts ---")
    root_gradle_path = os.path.join(repo, "build.gradle.kts")
    if os.path.exists(root_gradle_path):
        with open(root_gradle_path, 'r') as f:
            root_gradle = f.read()
        check("has detekt plugin", "io.gitlab.arturbosch.detekt" in root_gradle)
        check("detekt version 1.23.7", "1.23.7" in root_gradle)
    else:
        check("build.gradle.kts exists", False)

    app_gradle_path = os.path.join(repo, "app/build.gradle.kts")
    if os.path.exists(app_gradle_path):
        with open(app_gradle_path, 'r') as f:
            app_gradle = f.read()
        check("has detekt plugin in app", 'id("io.gitlab.arturbosch.detekt")' in app_gradle)
        check("has detekt config block", "detekt {" in app_gradle)
        check("has baseline conditional", "baselineFile.exists" in app_gradle)
        check("buildUponDefaultConfig", "buildUponDefaultConfig" in app_gradle)
    else:
        check("app/build.gradle.kts exists", False)

    # 5. gradlew
    print("\n--- gradlew ---")
    gradlew_path = os.path.join(repo, "gradlew")
    check("gradlew exists", os.path.exists(gradlew_path))
    if os.path.exists(gradlew_path):
        check("gradlew executable", os.access(gradlew_path, os.X_OK))

    # Summary
    print("\n" + "=" * 60)
    print(f"Results: {PASS} passed, {FAIL} failed")
    print("=" * 60)
    sys.exit(0 if FAIL == 0 else 1)

if __name__ == "__main__":
    main()
