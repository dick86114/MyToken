import { execFileSync } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

import {
  verifyEmbeddedChangelog,
} from './verify-preview-apk-version.mjs';

const scriptPath = fileURLToPath(new URL('./verify-preview-apk-version.mjs', import.meta.url));

const CHANGELOG_6707 = JSON.stringify({
  schemaVersion: 1,
  entries: [
    { versionName: '6.7.0', versionCode: 6707, publishedAt: '2026-12-30T10:16:34Z', notes: '预览说明' },
    { versionName: '6.6.7', versionCode: 6607, publishedAt: '2026-12-29T19:09:24Z', notes: '正式说明' },
  ],
});

// 用 Python 标准库 zipfile 生成测试 APK；Ubuntu runner 默认无 zip 命令，Python 3 必定存在。
function buildApk(dir, changelogText) {
  const apkPath = path.join(dir, 'test.apk');
  const script = `
import sys, zipfile
target, changelog = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(target, "w") as zf:
    zf.writestr("AndroidManifest.xml", b"manifest")
    if changelog != "-":
        zf.writestr("assets/android_changelog.json", changelog)
`;
  execFileSync('python3', ['-c', script, apkPath, changelogText ?? '-'], { stdio: 'pipe' });
  return apkPath;
}

function runCli(args) {
  return execFileSync(process.execPath, [scriptPath, ...args], { encoding: 'utf8', stdio: ['pipe', 'pipe', 'pipe'] });
}

test('内置更新日志含 versionName 与 versionCode 匹配条目时通过并返回条目', () => {
  const entry = verifyEmbeddedChangelog(CHANGELOG_6707, '6.7.0', '6707');
  assert.equal(entry.versionName, '6.7.0');
  assert.equal(entry.versionCode, 6707);
  assert.equal(entry.notes, '预览说明');
});

test('versionCode 不一致或 versionName 不一致时报错并列出同版本条目', () => {
  assert.throws(
    () => verifyEmbeddedChangelog(CHANGELOG_6707, '6.7.0', '6708'),
    /缺少 versionName=6\.7\.0 且 versionCode=6708 的条目（同 versionName 的 versionCode：6707）/,
  );
  assert.throws(
    () => verifyEmbeddedChangelog(CHANGELOG_6707, '6.7.1', '6707'),
    /缺少 versionName=6\.7\.1 且 versionCode=6707 的条目$/,
  );
  // 只有 versionCode 相同但 versionName 不同的条目也不算匹配。
  assert.throws(
    () => verifyEmbeddedChangelog(CHANGELOG_6707, '6.7.1', '6607'),
    /缺少 versionName=6\.7\.1 且 versionCode=6607 的条目/,
  );
});

test('内置更新日志非法 JSON、缺 entries、versionCode 非法时报错', () => {
  assert.throws(() => verifyEmbeddedChangelog('not json', '6.7.0', '6707'), /不是合法 JSON/);
  assert.throws(() => verifyEmbeddedChangelog('{"schemaVersion":1}', '6.7.0', '6707'), /缺少 entries 数组/);
  assert.throws(() => verifyEmbeddedChangelog(CHANGELOG_6707, '6.7.0', '0'), /versionCode 必须是正整数/);
});

test('CLI 校验 APK：匹配时退出 0；versionCode 不一致退出 1', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'verify-preview-apk-'));
  try {
    const apkPath = buildApk(dir, CHANGELOG_6707);
    const output = runCli([apkPath, '6.7.0', '6707']);
    assert.match(output, /已校验预览 APK 内置更新日志：versionName=6\.7\.0 versionCode=6707/);

    let failure;
    try {
      execFileSync(process.execPath, [scriptPath, apkPath, '6.7.0', '6708'], { stdio: 'pipe' });
    } catch (error) {
      failure = error;
    }
    assert.ok(failure, 'versionCode 不一致应退出非 0');
    assert.equal(failure.status, 1);
    assert.match(String(failure.stderr), /::error::.*versionCode=6708/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('旧版预览 APK 无内置更新日志时输出 ::warning:: 并退出 0（不阻断补发）', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'verify-preview-apk-old-'));
  try {
    const apkPath = buildApk(dir, null);
    const output = runCli([apkPath, '6.6.4', '6604']);
    assert.match(output, /::warning::预览 APK 未内置 assets\/android_changelog\.json/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('非 zip / 不存在的 APK 文件报错并退出 1', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'verify-preview-apk-bad-'));
  try {
    let failure;
    try {
      execFileSync(process.execPath, [scriptPath, path.join(dir, 'missing.apk'), '6.7.0', '6707'], { stdio: 'pipe' });
    } catch (error) {
      failure = error;
    }
    assert.ok(failure, '缺失 APK 应退出非 0');
    assert.equal(failure.status, 1);
    assert.match(String(failure.stderr), /::error::/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
