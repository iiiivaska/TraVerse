#!/usr/bin/env python3
"""Lexical / AST-level Zero-Hardcode CI Gate for SwiftUI and Jetpack Compose.

Tokenizes Swift and Kotlin sources properly (skipping // comments, nested /* ... */
comments, single/multi-line/raw strings, and character literals), then inspects
call structures and token sequences across line boundaries so indirect assignments
(e.g. `let c = Color(hex: "#111317")`, `val accent = Color(0xFFF5A600)`) and
multiline calls (`Color(\\n red: 0.1, ...)`) are caught reliably with zero false
positives on `Color.clear`, `Color.Transparent`, `0` / `0.dp`, opacity floats,
or comments.
"""

from __future__ import annotations

import argparse
import json
import sys
from dataclasses import dataclass
from pathlib import Path

EXCLUDED_DIRS = frozenset({"generated", ".build", "build", ".gradle", ".git", "node_modules"})

FORBIDDEN_SWIFT_COLORS = frozenset({
    "black",
    "white",
    "gray",
    "blue",
    "red",
    "orange",
    "green",
    "yellow",
    "pink",
    "purple",
    "cyan",
    "mint",
    "teal",
    "indigo",
    "brown",
    "primary",
    "secondary",
})

SWIFT_COLOR_MODIFIERS = frozenset({
    "foregroundColor",
    "foregroundStyle",
    "background",
    "tint",
    "fill",
    "stroke",
    "border",
})

SWIFT_RAW_COLOR_LABELS = frozenset({
    "red",
    "hue",
    "white",
    "hex",
    "cgColor",
    "uiColor",
    "nsColor",
})

SWIFT_STACK_CONSTRUCTORS = frozenset({
    "VStack",
    "HStack",
    "LazyVStack",
    "LazyHStack",
})

SWIFT_FRAME_DIMENSION_LABELS = frozenset({
    "width",
    "height",
    "minWidth",
    "maxWidth",
    "minHeight",
    "maxHeight",
})

FORBIDDEN_KOTLIN_COLORS = frozenset({
    "Black",
    "White",
    "Gray",
    "DarkGray",
    "LightGray",
    "Red",
    "Blue",
    "Green",
    "Yellow",
    "Cyan",
    "Magenta",
})

KOTLIN_UI_CALLS = frozenset({
    "padding",
    "size",
    "width",
    "height",
    "widthIn",
    "heightIn",
    "requiredSize",
    "defaultMinSize",
    "spacedBy",
    "RoundedCornerShape",
    "background",
    "border",
    "shadow",
    "offset",
})


@dataclass(frozen=True)
class Token:
    kind: str  # IDENT, NUMBER, PUNCT
    value: str
    line: int
    col: int


@dataclass(frozen=True)
class Violation:
    path: str
    line: int
    col: int
    rule: str
    message: str

    def format(self) -> str:
        return f"{self.path}:{self.line}:{self.col}: [{self.rule}] {self.message}"


def _is_ident_start(ch: str) -> bool:
    return ch.isalpha() or ch == "_"


def _is_ident_part(ch: str) -> bool:
    return ch.isalnum() or ch == "_"


def tokenize_source(source: str, lang: str) -> list[Token]:
    """Tokenize Swift or Kotlin source code while stripping comments and string literals."""
    tokens: list[Token] = []
    n = len(source)
    i = 0
    line = 1
    col = 1

    def advance(steps: int = 1) -> None:
        nonlocal i, line, col
        for _ in range(steps):
            if i >= n:
                return
            if source[i] == "\n":
                line += 1
                col = 1
            else:
                col += 1
            i += 1

    while i < n:
        ch = source[i]

        # Whitespace
        if ch in " \t\r\n":
            advance()
            continue

        # Single-line comment
        if ch == "/" and i + 1 < n and source[i + 1] == "/":
            while i < n and source[i] != "\n":
                advance()
            continue

        # Nested block comment /* ... */
        if ch == "/" and i + 1 < n and source[i + 1] == "*":
            depth = 1
            advance(2)
            while i < n and depth > 0:
                if source[i] == "/" and i + 1 < n and source[i + 1] == "*":
                    depth += 1
                    advance(2)
                elif source[i] == "*" and i + 1 < n and source[i + 1] == "/":
                    depth -= 1
                    advance(2)
                else:
                    advance()
            continue

        # Swift raw strings: #"..."#, ##"..."##, #"""..."""#
        if lang == "swift" and ch == "#":
            hash_count = 0
            j = i
            while j < n and source[j] == "#":
                hash_count += 1
                j += 1
            if j < n and source[j] == '"':
                is_triple = source[j : j + 3] == '"""'
                quote_len = 3 if is_triple else 1
                advance(hash_count + quote_len)
                end_seq = ('"""' if is_triple else '"') + ("#" * hash_count)
                while i < n:
                    if source.startswith(end_seq, i):
                        advance(len(end_seq))
                        break
                    advance()
                continue

        # Multi-line string literal """..."""
        if source[i : i + 3] == '"""':
            advance(3)
            while i < n:
                if source[i : i + 3] == '"""':
                    advance(3)
                    break
                if lang == "swift" and source[i] == "\\" and i + 1 < n:
                    advance(2)
                else:
                    advance()
            continue

        # Standard string literal "..."
        if ch == '"':
            advance()
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    advance(2)
                    continue
                if source[i] == '"':
                    advance()
                    break
                advance()
            continue

        # Kotlin character literal 'a' or '\n'
        if lang == "kotlin" and ch == "'":
            advance()
            while i < n:
                if source[i] == "\\" and i + 1 < n:
                    advance(2)
                    continue
                if source[i] == "'":
                    advance()
                    break
                advance()
            continue

        # Backtick identifier (`default`, `in`, etc.)
        if ch == "`":
            start_line, start_col = line, col
            advance()
            buf: list[str] = []
            while i < n and source[i] != "`":
                buf.append(source[i])
                advance()
            if i < n and source[i] == "`":
                advance()
            tokens.append(Token("IDENT", "".join(buf), start_line, start_col))
            continue

        # Number literal (hex 0x..., binary 0b..., float/int with optional underscores & suffix)
        if ch.isdigit():
            start_line, start_col = line, col
            start = i
            if ch == "0" and i + 1 < n and source[i + 1] in "xX":
                advance(2)
                while i < n and (source[i] in "0123456789abcdefABCDEF_"):
                    advance()
                if i < n and source[i] in "uUlL":
                    advance()
            else:
                while i < n and (source[i].isdigit() or source[i] == "_"):
                    advance()
                if (
                    i + 1 < n
                    and source[i] == "."
                    and source[i + 1].isdigit()
                ):
                    advance()
                    while i < n and (source[i].isdigit() or source[i] == "_"):
                        advance()
                if i < n and source[i] in "eE":
                    advance()
                    if i < n and source[i] in "+-":
                        advance()
                    while i < n and (source[i].isdigit() or source[i] == "_"):
                        advance()
                if i < n and source[i] in "fFdDlLuU":
                    advance()
            tokens.append(Token("NUMBER", source[start:i], start_line, start_col))
            continue

        # Identifier
        if _is_ident_start(ch):
            start_line, start_col = line, col
            start = i
            advance()
            while i < n and _is_ident_part(source[i]):
                advance()
            tokens.append(Token("IDENT", source[start:i], start_line, start_col))
            continue

        # Punctuation
        tokens.append(Token("PUNCT", ch, line, col))
        advance()

    return tokens


def _parse_numeric_value(raw: str) -> float | None:
    cleaned = raw.replace("_", "").rstrip("fFdDlLuU")
    if not cleaned:
        return None
    try:
        if cleaned.lower().startswith("0x"):
            return float(int(cleaned, 16))
        return float(cleaned)
    except ValueError:
        return None


def _is_nonzero_number(tok: Token) -> bool:
    if tok.kind != "NUMBER":
        return False
    val = _parse_numeric_value(tok.value)
    return val is not None and val != 0.0


def _extract_call_args(tokens: list[Token], open_idx: int) -> tuple[list[list[Token]], int] | None:
    """Given index of '(' token, return (top-level arg slices, close_idx)."""
    if open_idx >= len(tokens) or tokens[open_idx].value != "(":
        return None
    args: list[list[Token]] = []
    current: list[Token] = []
    depth_paren = 1
    depth_brace = 0
    depth_bracket = 0
    i = open_idx + 1
    while i < len(tokens):
        tok = tokens[i]
        if tok.kind == "PUNCT":
            if tok.value == "(":
                depth_paren += 1
            elif tok.value == ")":
                depth_paren -= 1
                if depth_paren == 0:
                    if current:
                        args.append(current)
                    return args, i
            elif tok.value == "{":
                depth_brace += 1
            elif tok.value == "}":
                depth_brace = max(0, depth_brace - 1)
            elif tok.value == "[":
                depth_bracket += 1
            elif tok.value == "]":
                depth_bracket = max(0, depth_bracket - 1)
            elif tok.value == "," and depth_paren == 1 and depth_brace == 0 and depth_bracket == 0:
                args.append(current)
                current = []
                i += 1
                continue
        current.append(tok)
        i += 1
    return None


def _split_swift_arg(arg: list[Token]) -> tuple[str | None, list[Token]]:
    """Split Swift argument into (optional_label, value_tokens)."""
    if len(arg) >= 2 and arg[0].kind == "IDENT" and arg[1].kind == "PUNCT" and arg[1].value == ":":
        return arg[0].value, arg[2:]
    return None, arg


def _split_kotlin_arg(arg: list[Token]) -> tuple[str | None, list[Token]]:
    """Split Kotlin argument into (optional_name, value_tokens)."""
    if len(arg) >= 2 and arg[0].kind == "IDENT" and arg[1].kind == "PUNCT" and arg[1].value == "=":
        return arg[0].value, arg[2:]
    return None, arg


def _is_standalone_nonzero_number(val_tokens: list[Token]) -> Token | None:
    if len(val_tokens) == 1 and _is_nonzero_number(val_tokens[0]):
        return val_tokens[0]
    if (
        len(val_tokens) == 2
        and val_tokens[0].kind == "PUNCT"
        and val_tokens[0].value in ("+", "-")
        and _is_nonzero_number(val_tokens[1])
    ):
        return val_tokens[1]
    return None


def analyze_swift(tokens: list[Token], rel_path: str) -> list[Violation]:
    violations: list[Violation] = []
    n = len(tokens)

    for i, tok in enumerate(tokens):
        prev_tok = tokens[i - 1] if i > 0 else None
        next_tok = tokens[i + 1] if i + 1 < n else None

        # 1. #colorLiteral(...)
        if tok.kind == "PUNCT" and tok.value == "#" and next_tok and next_tok.value == "colorLiteral":
            violations.append(
                Violation(
                    rel_path,
                    tok.line,
                    tok.col,
                    "swift-raw-color-init",
                    "Hardcoded #colorLiteral is forbidden; use theme.colors.*",
                )
            )
            continue

        if tok.kind != "IDENT":
            continue

        # 2. UIColor(...) / NSColor(...)
        if tok.value in ("UIColor", "NSColor") and next_tok and next_tok.value == "(":
            violations.append(
                Violation(
                    rel_path,
                    tok.line,
                    tok.col,
                    "swift-raw-color-init",
                    f"Hardcoded {tok.value}(...) is forbidden; use theme.colors.*",
                )
            )
            continue

        # 3. Color(...) raw initializers & Color.<systemColor> (including SwiftUI.Color)
        if tok.value == "Color":
            if next_tok and next_tok.value == "(":
                parsed = _extract_call_args(tokens, i + 1)
                if parsed is not None:
                    args, _ = parsed
                    labels = {_split_swift_arg(a)[0] for a in args}
                    if labels & SWIFT_RAW_COLOR_LABELS:
                        violations.append(
                            Violation(
                                rel_path,
                                tok.line,
                                tok.col,
                                "swift-raw-color-init",
                                "Hardcoded Color(...) initializer is forbidden; use theme.colors.*",
                            )
                        )
            elif next_tok and next_tok.value == "." and i + 2 < n and tokens[i + 2].kind == "IDENT":
                member = tokens[i + 2].value
                if member in FORBIDDEN_SWIFT_COLORS:
                    violations.append(
                        Violation(
                            rel_path,
                            tok.line,
                            tok.col,
                            "swift-raw-system-color",
                            f"Hardcoded Color.{member} is forbidden (only Color.clear is allowed); use theme.colors.*",
                        )
                    )

        # 4. Implicit system colors inside SwiftUI color modifiers: .foregroundColor(.black), .background(.white)
        if (
            prev_tok
            and prev_tok.value == "."
            and tok.value in SWIFT_COLOR_MODIFIERS
            and next_tok
            and next_tok.value == "("
        ):
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    _, val_tokens = _split_swift_arg(arg)
                    if (
                        len(val_tokens) >= 2
                        and val_tokens[0].value == "."
                        and val_tokens[1].kind == "IDENT"
                        and val_tokens[1].value in FORBIDDEN_SWIFT_COLORS
                    ):
                        violations.append(
                            Violation(
                                rel_path,
                                val_tokens[1].line,
                                val_tokens[1].col,
                                "swift-raw-system-color",
                                f"Hardcoded .{val_tokens[1].value} in .{tok.value}(...) is forbidden; use theme.colors.*",
                            )
                        )

        # 5. Raw fonts: Font.system(...), Font.custom(...), .font(.system(...)), .font(.custom(...)), UIFont(...)
        if tok.value == "Font" and next_tok and next_tok.value == "." and i + 2 < n:
            method = tokens[i + 2].value
            if method in ("system", "custom") and i + 3 < n and tokens[i + 3].value == "(":
                violations.append(
                    Violation(
                        rel_path,
                        tok.line,
                        tok.col,
                        "swift-raw-font",
                        f"Hardcoded Font.{method}(...) is forbidden; use theme.typography.*.font",
                    )
                )
        elif (
            prev_tok
            and prev_tok.value == "."
            and tok.value == "font"
            and next_tok
            and next_tok.value == "("
        ):
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    _, val_tokens = _split_swift_arg(arg)
                    if (
                        len(val_tokens) >= 3
                        and val_tokens[0].value == "."
                        and val_tokens[1].value in ("system", "custom")
                        and val_tokens[2].value == "("
                    ):
                        violations.append(
                            Violation(
                                rel_path,
                                val_tokens[1].line,
                                val_tokens[1].col,
                                "swift-raw-font",
                                f"Hardcoded .font(.{val_tokens[1].value}(...)) is forbidden; use theme.typography.*.font",
                            )
                        )
        elif tok.value == "UIFont" and next_tok and (next_tok.value == "(" or next_tok.value == "."):
            violations.append(
                Violation(
                    rel_path,
                    tok.line,
                    tok.col,
                    "swift-raw-font",
                    "Hardcoded UIFont constructor is forbidden; use theme.typography.*",
                )
            )

        # 6. Raw layout literals: .padding(16), .cornerRadius(12), RoundedRectangle(cornerRadius: 12), VStack(spacing: 8), .frame(width: 44)
        if prev_tok and prev_tok.value == "." and tok.value == "padding" and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    _, val_tokens = _split_swift_arg(arg)
                    num_tok = _is_standalone_nonzero_number(val_tokens)
                    if num_tok is not None:
                        violations.append(
                            Violation(
                                rel_path,
                                num_tok.line,
                                num_tok.col,
                                "swift-raw-layout-literal",
                                f"Hardcoded .padding({num_tok.value}) is forbidden (only 0 allowed); use theme.metrics.*",
                            )
                        )

        if prev_tok and prev_tok.value == "." and tok.value == "cornerRadius" and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    _, val_tokens = _split_swift_arg(arg)
                    num_tok = _is_standalone_nonzero_number(val_tokens)
                    if num_tok is not None:
                        violations.append(
                            Violation(
                                rel_path,
                                num_tok.line,
                                num_tok.col,
                                "swift-raw-layout-literal",
                                f"Hardcoded .cornerRadius({num_tok.value}) is forbidden; use theme.metrics.radius*",
                            )
                        )

        if tok.value == "RoundedRectangle" and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    label, val_tokens = _split_swift_arg(arg)
                    if label == "cornerRadius":
                        num_tok = _is_standalone_nonzero_number(val_tokens)
                        if num_tok is not None:
                            violations.append(
                                Violation(
                                    rel_path,
                                    num_tok.line,
                                    num_tok.col,
                                    "swift-raw-layout-literal",
                                    f"Hardcoded RoundedRectangle(cornerRadius: {num_tok.value}) is forbidden; use theme.metrics.radius*",
                                )
                            )

        if tok.value in SWIFT_STACK_CONSTRUCTORS and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    label, val_tokens = _split_swift_arg(arg)
                    if label == "spacing":
                        num_tok = _is_standalone_nonzero_number(val_tokens)
                        if num_tok is not None:
                            violations.append(
                                Violation(
                                    rel_path,
                                    num_tok.line,
                                    num_tok.col,
                                    "swift-raw-layout-literal",
                                    f"Hardcoded {tok.value}(spacing: {num_tok.value}) is forbidden; use theme.metrics.spacing*",
                                )
                            )

        if prev_tok and prev_tok.value == "." and tok.value == "frame" and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                for arg in args:
                    label, val_tokens = _split_swift_arg(arg)
                    if label in SWIFT_FRAME_DIMENSION_LABELS:
                        num_tok = _is_standalone_nonzero_number(val_tokens)
                        if num_tok is not None:
                            violations.append(
                                Violation(
                                    rel_path,
                                    num_tok.line,
                                    num_tok.col,
                                    "swift-raw-layout-literal",
                                    f"Hardcoded .frame({label}: {num_tok.value}) is forbidden; use theme.metrics.*",
                                )
                            )

    return violations


def analyze_kotlin(tokens: list[Token], rel_path: str) -> list[Violation]:
    violations: list[Violation] = []
    n = len(tokens)

    for i, tok in enumerate(tokens):
        prev_tok = tokens[i - 1] if i > 0 else None
        next_tok = tokens[i + 1] if i + 1 < n else None

        # 1. Raw .dp / .sp numeric literals anywhere in non-Generated Kotlin UI code (0.dp / 0.sp allowed)
        if (
            tok.kind == "NUMBER"
            and next_tok
            and next_tok.value == "."
            and i + 2 < n
            and tokens[i + 2].kind == "IDENT"
            and tokens[i + 2].value in ("dp", "sp")
        ):
            if _is_nonzero_number(tok):
                unit = tokens[i + 2].value
                violations.append(
                    Violation(
                        rel_path,
                        tok.line,
                        tok.col,
                        "kotlin-raw-dimension-literal",
                        f"Hardcoded {tok.value}.{unit} is forbidden (only 0.{unit} allowed); use LocalTvTheme.current.metrics/typography",
                    )
                )
            continue

        if tok.kind != "IDENT":
            continue

        # 2. Color(0x...) / Color(red = ...) and Color.Black / Color.White / etc. (including qualified Color)
        if tok.value == "Color":
            if next_tok and next_tok.value == "(":
                parsed = _extract_call_args(tokens, i + 1)
                if parsed is not None:
                    args, _ = parsed
                    is_raw = False
                    for arg in args:
                        name, val_tokens = _split_kotlin_arg(arg)
                        if name in ("red", "green", "blue", "color"):
                            is_raw = True
                            break
                        if any(t.kind == "NUMBER" for t in val_tokens):
                            is_raw = True
                            break
                    if is_raw:
                        violations.append(
                            Violation(
                                rel_path,
                                tok.line,
                                tok.col,
                                "kotlin-raw-color-init",
                                "Hardcoded Color(...) literal is forbidden; use LocalTvTheme.current.colors.*",
                            )
                        )
            elif next_tok and next_tok.value == "." and i + 2 < n and tokens[i + 2].kind == "IDENT":
                member = tokens[i + 2].value
                if member in FORBIDDEN_KOTLIN_COLORS:
                    violations.append(
                        Violation(
                            rel_path,
                            tok.line,
                            tok.col,
                            "kotlin-raw-system-color",
                            f"Hardcoded Color.{member} is forbidden (only Color.Transparent/Unspecified allowed); use LocalTvTheme.current.colors.*",
                        )
                    )

        # 3. parseColor(...)
        if tok.value == "parseColor" and next_tok and next_tok.value == "(":
            violations.append(
                Violation(
                    rel_path,
                    tok.line,
                    tok.col,
                    "kotlin-raw-color-init",
                    "Hardcoded parseColor(...) is forbidden; use LocalTvTheme.current.colors.*",
                )
            )

        # 4. TextStyle(fontSize = ...) / FontFamily(...)
        if tok.value == "TextStyle" and next_tok and next_tok.value == "(":
            parsed = _extract_call_args(tokens, i + 1)
            if parsed is not None:
                args, _ = parsed
                arg_names = {_split_kotlin_arg(a)[0] for a in args}
                if arg_names & {"fontSize", "lineHeight", "letterSpacing", "fontFamily"}:
                    violations.append(
                        Violation(
                            rel_path,
                            tok.line,
                            tok.col,
                            "kotlin-raw-font",
                            "Hardcoded TextStyle(...) sizing/font is forbidden; use LocalTvTheme.current.typography.*",
                        )
                    )
        elif tok.value == "FontFamily" and next_tok and next_tok.value == "(":
            violations.append(
                Violation(
                    rel_path,
                    tok.line,
                    tok.col,
                    "kotlin-raw-font",
                    "Hardcoded FontFamily(...) is forbidden; use LocalTvTheme.current.typography.*",
                )
            )

    return violations


def scan_file(file_path: Path, display_root: Path | None = None) -> list[Violation]:
    suffix = file_path.suffix.lower()
    if suffix == ".swift":
        lang = "swift"
    elif suffix in (".kt", ".kts"):
        # Skip Gradle build scripts (*.gradle.kts)
        if file_path.name.endswith(".gradle.kts"):
            return []
        lang = "kotlin"
    else:
        return []

    source = file_path.read_text(encoding="utf-8")
    rel_path = (
        str(file_path.relative_to(display_root))
        if display_root is not None and file_path.is_relative_to(display_root)
        else str(file_path)
    )
    tokens = tokenize_source(source, lang)
    if lang == "swift":
        return analyze_swift(tokens, rel_path)
    return analyze_kotlin(tokens, rel_path)


def _is_excluded_path(path: Path) -> bool:
    return any(part.lower() in EXCLUDED_DIRS for part in path.parts)


def collect_target_files(targets: list[Path]) -> list[Path]:
    files: list[Path] = []
    for target in targets:
        if _is_excluded_path(target):
            continue
        if target.is_file():
            files.append(target)
        elif target.is_dir():
            for p in sorted(target.rglob("*")):
                if not p.is_file():
                    continue
                rel_parts = p.relative_to(target).parts
                if any(part.lower() in EXCLUDED_DIRS for part in rel_parts):
                    continue
                if p.suffix.lower() in (".swift", ".kt"):
                    files.append(p)
    return files


def scan_paths(targets: list[Path]) -> tuple[int, list[Violation]]:
    files = collect_target_files(targets)
    all_violations: list[Violation] = []
    cwd = Path.cwd().resolve()
    for fpath in files:
        resolved = fpath.resolve()
        display_root = cwd if resolved.is_relative_to(cwd) else resolved.parent
        all_violations.extend(scan_file(resolved, display_root=display_root))
    return len(files), all_violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="AST-level Zero-Hardcode CI Gate for SwiftUI and Jetpack Compose."
    )
    parser.add_argument(
        "paths",
        nargs="+",
        type=Path,
        help="Files or directories to scan (Generated/ directories are skipped automatically).",
    )
    parser.add_argument("--json", action="store_true", help="Output violations as JSON.")
    args = parser.parse_args(argv)

    missing = [str(p) for p in args.paths if not p.exists()]
    if missing:
        print(f"check_zero_hardcode: path(s) not found: {', '.join(missing)}", file=sys.stderr)
        return 2

    scanned_count, violations = scan_paths(args.paths)

    if args.json:
        print(
            json.dumps(
                {
                    "scannedFiles": scanned_count,
                    "violationCount": len(violations),
                    "violations": [
                        {
                            "path": v.path,
                            "line": v.line,
                            "col": v.col,
                            "rule": v.rule,
                            "message": v.message,
                        }
                        for v in violations
                    ],
                },
                indent=2,
            )
        )
    elif violations:
        print(
            f"ZERO-HARDCODE GATE FAILED: {len(violations)} violation(s) across {scanned_count} file(s):",
            file=sys.stderr,
        )
        for v in violations:
            print(f"  - {v.format()}", file=sys.stderr)
    else:
        print(f"check_zero_hardcode: PASS (0 violations across {scanned_count} file(s))")

    return 1 if violations else 0


if __name__ == "__main__":
    raise SystemExit(main())
