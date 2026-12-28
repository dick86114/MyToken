#!/usr/bin/env python3
"""把发版说明写入 Android 离线内置更新日志 asset（schema v1）。

用法示例：
    python3 android/scripts/update_changelog.py \
        --version 6.6.5 --version-code 6605 \
        --notes-file "$RUNNER_TEMP/android-release-notes.md" \
        --output android/app/src/main/assets/android_changelog.json

只依赖 Python 3 标准库；写入使用同目录临时文件 + os.replace 原子替换。
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
from datetime import datetime, timezone
from pathlib import Path

SCHEMA_VERSION = 1
DEFAULT_MAX_ENTRIES = 20
MAX_VERSION_CODE = 2_100_000_000
VERSION_RE = re.compile(r"^[0-9]+\.[0-9]+\.[0-9]+$")
ISO8601_RE = re.compile(
    r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$"
)


class ChangelogError(Exception):
    """参数、输入文件或既有更新日志不合法时抛出，由 CLI 转成清晰的错误信息。"""


def parse_args(argv: list[str] | None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="更新 Android 离线内置更新日志 android_changelog.json（schema v1）",
    )
    parser.add_argument("--version", required=True, help="版本名，例如 6.6.5")
    parser.add_argument("--version-code", required=True, help="正整数 versionCode，例如 6605")
    parser.add_argument("--notes-file", required=True, help="发布说明 Markdown 文件路径")
    parser.add_argument("--output", required=True, help="输出 android_changelog.json 路径")
    parser.add_argument(
        "--published-at",
        default=None,
        help="发布时间（ISO 8601，默认当前 UTC）",
    )
    parser.add_argument(
        "--max-entries",
        type=int,
        default=DEFAULT_MAX_ENTRIES,
        help=f"最多保留条目数（默认 {DEFAULT_MAX_ENTRIES}）",
    )
    return parser.parse_args(argv)


def validate_version(value: str) -> str:
    version = value.strip()
    if not VERSION_RE.match(version):
        raise ChangelogError(f"versionName 必须形如 6.6.5，实际为: {value!r}")
    return version


def validate_version_code(value: str | int) -> int:
    text = str(value).strip()
    if not re.match(r"^[1-9][0-9]*$", text):
        raise ChangelogError(f"versionCode 必须是正整数，实际为: {value!r}")
    code = int(text)
    if code > MAX_VERSION_CODE:
        raise ChangelogError(f"versionCode 不能超过 {MAX_VERSION_CODE}，实际为: {code}")
    return code


def validate_max_entries(value: int) -> int:
    if value < 1:
        raise ChangelogError(f"--max-entries 必须是正整数，实际为: {value}")
    return value


def read_notes(path: Path) -> str:
    if not path.is_file():
        raise ChangelogError(f"发布说明文件不存在: {path}")
    try:
        raw = path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as exc:
        raise ChangelogError(f"无法读取发布说明文件 {path}: {exc}") from exc
    normalized = raw.replace("\r\n", "\n").replace("\r", "\n").strip()
    if not normalized:
        raise ChangelogError(f"发布说明为空，拒绝生成无日志的更新日志: {path}")
    return normalized


def resolve_published_at(raw: str | None) -> str:
    if raw is None:
        return datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    value = raw.strip()
    if not value or "\n" in value or "\r" in value:
        raise ChangelogError(f"--published-at 不能为空或包含换行: {raw!r}")
    if not ISO8601_RE.match(value):
        raise ChangelogError(
            f"--published-at 必须是带时区的 ISO-8601 时间（如 2026-12-28T00:00:00Z）: {raw!r}"
        )
    try:
        parsed = datetime.fromisoformat(value[:-1] + "+00:00" if value.endswith("Z") else value)
    except ValueError as exc:
        raise ChangelogError(f"--published-at 不是合法的 ISO-8601 时间: {raw!r} ({exc})") from exc
    if parsed.tzinfo is None:
        raise ChangelogError(f"--published-at 必须包含时区: {raw!r}")
    return value


def validate_entry(entry: object, index: int) -> dict:
    if not isinstance(entry, dict):
        raise ChangelogError(f"既有更新日志第 {index + 1} 条不是对象")
    version_name = entry.get("versionName")
    version_code = entry.get("versionCode")
    notes = entry.get("notes")
    published_at = entry.get("publishedAt")
    if not isinstance(version_name, str) or not version_name.strip():
        raise ChangelogError(f"既有更新日志第 {index + 1} 条缺少 versionName")
    if (
        not isinstance(version_code, int)
        or isinstance(version_code, bool)
        or version_code <= 0
    ):
        raise ChangelogError(f"既有更新日志第 {index + 1} 条 versionCode 非法")
    if not isinstance(notes, str):
        raise ChangelogError(f"既有更新日志第 {index + 1} 条 notes 不是字符串")
    if published_at is not None and not isinstance(published_at, str):
        raise ChangelogError(f"既有更新日志第 {index + 1} 条 publishedAt 不是字符串")
    result = {
        "versionName": version_name.strip(),
        "versionCode": version_code,
        "publishedAt": (published_at or "").strip(),
        "notes": notes,
    }
    if not result["publishedAt"]:
        result.pop("publishedAt")
    return result


def load_existing(output: Path) -> list[dict]:
    if not output.exists():
        return []
    try:
        raw = output.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError) as exc:
        raise ChangelogError(f"无法读取既有更新日志 {output}: {exc}") from exc
    if not raw.strip():
        raise ChangelogError(f"既有更新日志为空或损坏: {output}")
    try:
        document = json.loads(raw)
    except json.JSONDecodeError as exc:
        raise ChangelogError(f"既有更新日志不是合法 JSON（{output}）: {exc}") from exc
    if not isinstance(document, dict):
        raise ChangelogError(f"既有更新日志根节点必须是对象: {output}")
    if document.get("schemaVersion") != SCHEMA_VERSION:
        raise ChangelogError(
            f"既有更新日志 schemaVersion 必须为 {SCHEMA_VERSION}: {output}"
        )
    entries = document.get("entries")
    if not isinstance(entries, list):
        raise ChangelogError(f"既有更新日志 entries 必须是数组: {output}")
    return [validate_entry(entry, index) for index, entry in enumerate(entries)]


def build_document(
    existing: list[dict],
    version_name: str,
    version_code: int,
    published_at: str,
    notes: str,
    max_entries: int,
) -> dict:
    # 同 versionCode 或同 versionName 都替换，避免重发同版本产生重复条目。
    kept = [
        entry
        for entry in existing
        if entry["versionCode"] != version_code and entry["versionName"] != version_name
    ]
    kept.append(
        {
            "versionName": version_name,
            "versionCode": version_code,
            "publishedAt": published_at,
            "notes": notes,
        }
    )
    kept.sort(key=lambda entry: (-entry["versionCode"], entry["versionName"]))
    entries = kept[:max_entries]
    if not any(
        entry["versionCode"] == version_code and entry["versionName"] == version_name
        for entry in entries
    ):
        raise ChangelogError(
            f"截断到 {max_entries} 条后当前版本 {version_name} / {version_code} 不在结果中，"
            f"拒绝生成缺少当前版本日志的更新日志（已有更高 versionCode 条目过多）"
        )
    return {
        "schemaVersion": SCHEMA_VERSION,
        "entries": entries,
    }


def write_atomic(output: Path, document: dict) -> None:
    output.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(document, ensure_ascii=False, indent=2) + "\n"
    fd, temp_name = tempfile.mkstemp(
        prefix=f".{output.name}.",
        suffix=".tmp",
        dir=str(output.parent),
    )
    temp_path = Path(temp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(payload)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(temp_path, output)
    except BaseException:
        try:
            temp_path.unlink(missing_ok=True)
        except OSError:
            pass
        raise


def update_changelog(
    *,
    version: str,
    version_code: int | str,
    notes_file: Path,
    output: Path,
    published_at: str | None = None,
    max_entries: int = DEFAULT_MAX_ENTRIES,
) -> dict:
    version_name = validate_version(version)
    code = validate_version_code(version_code)
    limit = validate_max_entries(max_entries)
    notes = read_notes(notes_file)
    timestamp = resolve_published_at(published_at)
    existing = load_existing(output)
    document = build_document(
        existing=existing,
        version_name=version_name,
        version_code=code,
        published_at=timestamp,
        notes=notes,
        max_entries=limit,
    )
    write_atomic(output, document)
    return document


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        document = update_changelog(
            version=args.version,
            version_code=args.version_code,
            notes_file=Path(args.notes_file),
            output=Path(args.output),
            published_at=args.published_at,
            max_entries=args.max_entries,
        )
    except ChangelogError as exc:
        print(f"update_changelog.py: error: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        print(
            f"update_changelog.py: error: 写入更新日志失败（请检查输出目录权限或磁盘空间）: {exc}",
            file=sys.stderr,
        )
        return 2
    print(
        f"已写入 {args.output}：{len(document['entries'])} 条（当前版本 "
        f"{args.version} / {args.version_code}）"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
