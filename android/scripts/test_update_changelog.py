#!/usr/bin/env python3
"""android/scripts/update_changelog.py 的单元测试（仅标准库 unittest）。"""

from __future__ import annotations

import contextlib
import importlib.util
import io
import json
import os
import re
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SCRIPT_PATH = Path(__file__).with_name("update_changelog.py")
SPEC = importlib.util.spec_from_file_location("update_changelog", SCRIPT_PATH)
assert SPEC and SPEC.loader
update_changelog_module = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(update_changelog_module)

FIXED_TIME = "2026-12-28T00:00:00Z"


class UpdateChangelogScriptTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory(prefix="update-changelog-test-")
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.output = self.root / "assets" / "android_changelog.json"
        self.notes = self.root / "notes.md"

    def write_notes(self, text: str, *, newline: str = "\n") -> Path:
        self.notes.write_bytes(text.replace("\n", newline).encode("utf-8"))
        return self.notes

    def run_update(
        self,
        *,
        version: str = "6.6.5",
        code: int = 6605,
        notes: str = "- 新增：更新后更新日志弹窗\n- 修复：滚动异常",
        published_at: str | None = FIXED_TIME,
        max_entries: int = 20,
        notes_path: Path | None = None,
    ) -> dict:
        if notes_path is None:
            notes_path = self.write_notes(notes)
        return update_changelog_module.update_changelog(
            version=version,
            version_code=code,
            notes_file=notes_path,
            output=self.output,
            published_at=published_at,
            max_entries=max_entries,
        )

    def read_output(self) -> dict:
        return json.loads(self.output.read_text(encoding="utf-8"))

    def assert_no_temp_files(self) -> None:
        leftovers = [p.name for p in self.output.parent.iterdir() if p.name.endswith(".tmp")]
        self.assertEqual([], leftovers)

    def test_first_write_creates_schema_v1_document(self) -> None:
        self.run_update()
        self.assertTrue(self.output.is_file())
        document = self.read_output()
        self.assertEqual(1, document["schemaVersion"])
        self.assertEqual(1, len(document["entries"]))
        entry = document["entries"][0]
        self.assertEqual("6.6.5", entry["versionName"])
        self.assertEqual(6605, entry["versionCode"])
        self.assertEqual(FIXED_TIME, entry["publishedAt"])
        self.assertEqual("- 新增：更新后更新日志弹窗\n- 修复：滚动异常", entry["notes"])
        raw = self.output.read_text(encoding="utf-8")
        self.assertIn("新增：更新后更新日志弹窗", raw)  # ensure_ascii=False
        self.assertNotIn("\\u", raw)
        self.assertTrue(raw.endswith("\n"))
        self.assert_no_temp_files()

    def test_new_versions_sort_descending_and_keep_old_entries(self) -> None:
        self.run_update(version="6.6.4", code=6604, notes="- 修复：旧问题")
        self.run_update(version="6.6.6", code=6606, notes="- 新增：未来版本")
        self.run_update(version="6.6.5", code=6605, notes="- 优化：中间版本")
        document = self.read_output()
        self.assertEqual(
            [6606, 6605, 6604],
            [entry["versionCode"] for entry in document["entries"]],
        )
        self.assertEqual(
            ["6.6.6", "6.6.5", "6.6.4"],
            [entry["versionName"] for entry in document["entries"]],
        )

    def test_repeated_run_is_byte_identical_and_replaces_same_version(self) -> None:
        self.run_update()
        first = self.output.read_bytes()
        self.run_update()
        self.assertEqual(first, self.output.read_bytes())

        self.run_update(notes="- 修复：替换后的说明")
        document = self.read_output()
        self.assertEqual(1, len(document["entries"]))
        self.assertEqual("- 修复：替换后的说明", document["entries"][0]["notes"])

        # 同 versionName 但 versionCode 变化时也替换，不产生重名条目。
        self.run_update(version="6.6.5", code=6606, notes="- 修复：重发同版本")
        document = self.read_output()
        self.assertEqual(1, len(document["entries"]))
        self.assertEqual(6606, document["entries"][0]["versionCode"])

    def test_truncates_to_max_entries_keeping_newest(self) -> None:
        existing = {
            "schemaVersion": 1,
            "entries": [
                {
                    "versionName": f"6.0.{index}",
                    "versionCode": 6000 + index,
                    "publishedAt": FIXED_TIME,
                    "notes": f"- 更新：第 {index} 条",
                }
                for index in range(25)
            ],
        }
        self.output.parent.mkdir(parents=True, exist_ok=True)
        self.output.write_text(json.dumps(existing, ensure_ascii=False), encoding="utf-8")

        self.run_update(version="6.6.5", code=6605)
        document = self.read_output()
        self.assertEqual(20, len(document["entries"]))
        codes = [entry["versionCode"] for entry in document["entries"]]
        self.assertEqual(6605, codes[0])
        self.assertEqual(sorted(codes, reverse=True), codes)
        self.assertNotIn(6000, codes)

        self.run_update(version="6.6.6", code=6606, max_entries=3)
        document = self.read_output()
        self.assertEqual([6606, 6605, 6024], [e["versionCode"] for e in document["entries"]])

    def test_invalid_parameters_rejected_and_existing_file_untouched(self) -> None:
        self.run_update()
        original = self.output.read_bytes()

        bad_versions = ["6.6", "6.6.5.1", "v6.6.5", "6.6.x", ""]
        for version in bad_versions:
            with self.subTest(version=version), self.assertRaises(
                update_changelog_module.ChangelogError
            ):
                self.run_update(version=version)

        bad_codes: list[object] = [0, -1, "abc", "6605.0", "06605", 2_100_000_001]
        for code in bad_codes:
            with self.subTest(code=code), self.assertRaises(
                update_changelog_module.ChangelogError
            ):
                self.run_update(code=code)  # type: ignore[arg-type]

        with self.assertRaises(update_changelog_module.ChangelogError):
            self.run_update(max_entries=0)

        self.assertEqual(original, self.output.read_bytes())

    def test_chinese_notes_and_crlf_are_normalized(self) -> None:
        notes_path = self.write_notes(
            "  第一行中文\r\n第二行：表情 ☕\r\n第三行  ",
            newline="\n",
        )
        # 直接写入 CRLF / CR 混合内容，确认统一为 LF。
        notes_path.write_bytes("第一行中文\r\n第二行：表情 ☕\r第三行".encode("utf-8"))
        self.run_update(notes_path=notes_path)
        document = self.read_output()
        self.assertEqual("第一行中文\n第二行：表情 ☕\n第三行", document["entries"][0]["notes"])
        self.assertNotIn("\r", self.output.read_text(encoding="utf-8"))

    def test_missing_or_empty_notes_rejected(self) -> None:
        original_parent = self.output.parent
        with self.assertRaises(update_changelog_module.ChangelogError):
            self.run_update(notes_path=self.root / "missing.md")
        for text in ["", "   \n\t\r\n"]:
            notes_path = self.write_notes(text)
            with self.subTest(text=repr(text)), self.assertRaises(
                update_changelog_module.ChangelogError
            ):
                self.run_update(notes_path=notes_path)
        self.assertFalse(original_parent.exists())

    def test_corrupt_existing_output_rejected_and_left_untouched(self) -> None:
        self.output.parent.mkdir(parents=True, exist_ok=True)
        corrupt_payloads = [
            "",
            "not json",
            json.dumps([]),
            json.dumps({"schemaVersion": 2, "entries": []}),
            json.dumps({"schemaVersion": 1, "entries": {}}),
            json.dumps({"schemaVersion": 1, "entries": [{"versionName": "6.6.4"}]}),
            json.dumps(
                {
                    "schemaVersion": 1,
                    "entries": [
                        {
                            "versionName": "6.6.4",
                            "versionCode": True,
                            "notes": "x",
                        }
                    ],
                }
            ),
        ]
        for payload in corrupt_payloads:
            with self.subTest(payload=payload[:40]):
                self.output.write_text(payload, encoding="utf-8")
                before = self.output.read_bytes()
                with self.assertRaises(update_changelog_module.ChangelogError):
                    self.run_update()
                self.assertEqual(before, self.output.read_bytes())

    def test_published_at_default_and_validation(self) -> None:
        self.run_update(published_at=None)
        document = self.read_output()
        published = document["entries"][0]["publishedAt"]
        self.assertRegex(published, r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$")

        for raw in [
            "",
            "   ",
            "2026-12-28\nT00:00:00Z",
            "not-a-date",
            "2026-12-28",
            "2026-12-28T00:00:00",
            "2026-13-01T00:00:00Z",
            "2026-12-28T25:00:00Z",
            "2026-12-28T00:00:00+99:99",
        ]:
            with self.subTest(raw=raw), self.assertRaises(
                update_changelog_module.ChangelogError
            ):
                self.run_update(published_at=raw)

        self.run_update(published_at=" 2026-12-29T08:00:00Z ")
        self.assertEqual("2026-12-29T08:00:00Z", self.read_output()["entries"][0]["publishedAt"])
        self.run_update(published_at="2026-12-29T08:00:00+08:00")
        self.assertEqual(
            "2026-12-29T08:00:00+08:00", self.read_output()["entries"][0]["publishedAt"]
        )
        self.run_update(published_at="2026-12-29T08:00:00.123Z")
        self.assertEqual(
            "2026-12-29T08:00:00.123Z", self.read_output()["entries"][0]["publishedAt"]
        )

    def test_existing_entry_without_published_at_is_preserved(self) -> None:
        existing = {
            "schemaVersion": 1,
            "entries": [
                {
                    "versionName": "6.6.4",
                    "versionCode": 6604,
                    "notes": "- 修复：旧条目",
                }
            ],
        }
        self.output.parent.mkdir(parents=True, exist_ok=True)
        self.output.write_text(json.dumps(existing), encoding="utf-8")
        self.run_update(version="6.6.5", code=6605)
        document = self.read_output()
        old = [e for e in document["entries"] if e["versionCode"] == 6604][0]
        self.assertNotIn("publishedAt", old)
        self.assertEqual("- 修复：旧条目", old["notes"])

    def test_atomic_write_removes_temp_on_failure_and_keeps_original(self) -> None:
        self.run_update()
        original = self.output.read_bytes()
        with mock.patch.object(
            update_changelog_module.os,
            "replace",
            side_effect=OSError("simulated rename failure"),
        ):
            with self.assertRaises(OSError):
                self.run_update(notes="- 修复：不应写入")
        self.assertEqual(original, self.output.read_bytes())
        self.assert_no_temp_files()

    def test_truncation_dropping_new_version_is_rejected_and_original_untouched(self) -> None:
        existing = {
            "schemaVersion": 1,
            "entries": [
                {
                    "versionName": f"9.0.{index}",
                    "versionCode": 7000 + index,
                    "publishedAt": FIXED_TIME,
                    "notes": f"- 更新：更高版本 {index}",
                }
                for index in range(20)
            ],
        }
        self.output.parent.mkdir(parents=True, exist_ok=True)
        self.output.write_text(json.dumps(existing, ensure_ascii=False), encoding="utf-8")
        original = self.output.read_bytes()

        # 写入低 versionCode 时会在 20 条截断中被挤掉：必须报错而不是发出无日志版本。
        with self.assertRaises(update_changelog_module.ChangelogError) as raised:
            self.run_update(version="6.6.5", code=6605, max_entries=20)
        self.assertIn("6.6.5", str(raised.exception))
        self.assertEqual(original, self.output.read_bytes())
        self.assert_no_temp_files()

        self.write_notes("- 新增：低版本日志")
        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = update_changelog_module.main(
                [
                    "--version",
                    "6.6.5",
                    "--version-code",
                    "6605",
                    "--notes-file",
                    str(self.notes),
                    "--output",
                    str(self.output),
                    "--published-at",
                    FIXED_TIME,
                ]
            )
        self.assertEqual(2, code)
        self.assertIn("不在结果中", stderr.getvalue())
        self.assertEqual(original, self.output.read_bytes())

    def test_main_reports_os_errors_clearly_with_nonzero_exit(self) -> None:
        self.write_notes("- 新增：命令行")
        args = [
            "--version",
            "6.6.5",
            "--version-code",
            "6605",
            "--notes-file",
            str(self.notes),
            "--output",
            str(self.output),
            "--published-at",
            FIXED_TIME,
        ]

        # 模拟磁盘满：临时文件创建失败。
        stdout, stderr = io.StringIO(), io.StringIO()
        with mock.patch.object(
            update_changelog_module.tempfile,
            "mkstemp",
            side_effect=OSError("No space left on device"),
        ):
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                code = update_changelog_module.main(args)
        self.assertEqual(2, code)
        self.assertIn("写入更新日志失败", stderr.getvalue())
        self.assertIn("No space left on device", stderr.getvalue())
        self.assertFalse(self.output.exists())

        # 模拟只读目录/重命名失败：保留原文件、临时文件清理、非零退出。
        self.run_update()
        original = self.output.read_bytes()
        stdout, stderr = io.StringIO(), io.StringIO()
        with mock.patch.object(
            update_changelog_module.os,
            "replace",
            side_effect=OSError("Read-only file system"),
        ):
            with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
                code = update_changelog_module.main(args)
        self.assertEqual(2, code)
        self.assertIn("写入更新日志失败", stderr.getvalue())
        self.assertIn("Read-only file system", stderr.getvalue())
        self.assertEqual(original, self.output.read_bytes())
        self.assert_no_temp_files()

    def test_cli_main_returns_zero_and_exit_codes(self) -> None:
        self.write_notes("- 新增：命令行")
        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = update_changelog_module.main(
                [
                    "--version",
                    "6.6.5",
                    "--version-code",
                    "6605",
                    "--notes-file",
                    str(self.notes),
                    "--output",
                    str(self.output),
                    "--published-at",
                    FIXED_TIME,
                ]
            )
        self.assertEqual(0, code)
        self.assertIn("6.6.5", stdout.getvalue())
        self.assertEqual("", stderr.getvalue())

        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = update_changelog_module.main(
                [
                    "--version",
                    "bad",
                    "--version-code",
                    "6605",
                    "--notes-file",
                    str(self.notes),
                    "--output",
                    str(self.output),
                ]
            )
        self.assertEqual(2, code)
        self.assertIn("versionName", stderr.getvalue())
        self.assertEqual(1, len(self.read_output()["entries"]))

        # 非法 --published-at 也返回 2 且不改动文件。
        stdout, stderr = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(stdout), contextlib.redirect_stderr(stderr):
            code = update_changelog_module.main(
                [
                    "--version",
                    "6.6.5",
                    "--version-code",
                    "6605",
                    "--notes-file",
                    str(self.notes),
                    "--output",
                    str(self.output),
                    "--published-at",
                    "2026-12-28T00:00:00",
                ]
            )
        self.assertEqual(2, code)
        self.assertIn("published-at", stderr.getvalue())
        self.assertEqual(1, len(self.read_output()["entries"]))

        # argparse 对缺失必填参数返回 2。
        with contextlib.redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit) as raised:
                update_changelog_module.main([])
        self.assertEqual(2, raised.exception.code)


if __name__ == "__main__":
    unittest.main()
