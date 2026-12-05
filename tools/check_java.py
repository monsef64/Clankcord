#!/usr/bin/env python3
"""Syntax-check all Java sources in the app module using javalang.

Not a full compiler check (no android.jar in the sandbox), but catches
syntax errors, mismatched braces, illegal modifiers, bad generics, etc.
"""
import sys
import glob

import javalang

files = sorted(glob.glob("app/src/main/java/**/*.java", recursive=True))
failed = 0
for path in files:
    with open(path, "r", encoding="utf-8") as f:
        src = f.read()
    try:
        javalang.parse.parse(src)
    except (javalang.parser.JavaSyntaxError, javalang.tokenizer.LexerError) as e:
        failed += 1
        desc = getattr(e, "description", str(e))
        at = getattr(e, "at", None)
        pos = ""
        if at is not None:
            pos = f" line {at.line}, col {at.position.column}"
        print(f"FAIL {path}{pos}: {desc}")
    except Exception as e:  # noqa: BLE001
        failed += 1
        print(f"FAIL {path}: {type(e).__name__} {e}")

print(f"Checked {len(files)} files, {failed} failed")
sys.exit(1 if failed else 0)
