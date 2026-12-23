import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

import { extractReleaseNotes } from './sync-distribution-release-notes.mjs';

const scriptPath = fileURLToPath(new URL('./sync-distribution-release-notes.mjs', import.meta.url));

// 实际 v6.5.8 主 Release 正文（Android 在前、macOS 在后）。
const RELEASE_BODY_V658 =
  '## Android\n' +
  '正式版：P2/P3 整改完成，新增国内分发源优先更新。新增：接入阿里云国内分发源（download.ali.idickies.cc），macOS 与 Android 正式版优先从国内源检查更新，失败自动回退 GitHub 直连/镜像；更新包强制 SHA-256 校验。修复与加固：完成 macOS、Android、扩展、Docker 与跨端契约的 P2/P3 整改，包括凭证存储与传输安全、明文 HTTP 保存确认、更新校验与稳定性优化。\n' +
  '\n' +
  '## macOS\n' +
  '正式版：P2/P3 整改完成，新增国内分发源优先更新。新增：接入阿里云国内分发源（download.ali.idickies.cc），macOS 与 Android 正式版优先从国内源检查更新，失败自动回退 GitHub 直连/镜像；更新包强制 SHA-256 校验。修复与加固：完成 macOS、Android、扩展、Docker 与跨端契约的 P2/P3 整改，包括凭证存储与传输安全、明文 HTTP 保存确认、更新校验与稳定性优化。\n';

// 已发布 manifest 中 platform=mac / android 的 notes 字段（均为纯文本 + 单个换行）。
const PUBLISHED_NOTES =
  '正式版：P2/P3 整改完成，新增国内分发源优先更新。新增：接入阿里云国内分发源（download.ali.idickies.cc），macOS 与 Android 正式版优先从国内源检查更新，失败自动回退 GitHub 直连/镜像；更新包强制 SHA-256 校验。修复与加固：完成 macOS、Android、扩展、Docker 与跨端契约的 P2/P3 整改，包括凭证存储与传输安全、明文 HTTP 保存确认、更新校验与稳定性优化。\n';

// 等价正文：macOS 在前、Android 在后。
const RELEASE_BODY_MACOS_FIRST =
  '## macOS\n' +
  PUBLISHED_NOTES.trimEnd() +
  '\n\n## Android\n' +
  PUBLISHED_NOTES.trimEnd() +
  '\n';

// 旧版兼容 Release android-v6.5.8 的纯文本正文（无平台标题、末尾无换行）。
const LEGACY_PLAIN_BODY = PUBLISHED_NOTES.trimEnd();

function assertNoOuterWhitespaceAndSingleTrailingNewline(notes) {
  assert.equal(notes.endsWith('\n'), true);
  assert.equal(notes.endsWith('\n\n'), false);
  assert.equal(notes.startsWith('\n'), false);
  assert.equal(notes.startsWith(' '), false);
  assert.equal(/\s$/.test(notes.slice(0, -1)), false);
}

test('真实 v6.5.8 正文（Android 在前、macOS 在后）提取结果与已发布 manifest notes 完全一致', () => {
  const macNotes = extractReleaseNotes(RELEASE_BODY_V658, 'mac');
  const androidNotes = extractReleaseNotes(RELEASE_BODY_V658, 'android');
  assert.equal(macNotes, PUBLISHED_NOTES);
  assert.equal(androidNotes, PUBLISHED_NOTES);
  assertNoOuterWhitespaceAndSingleTrailingNewline(macNotes);
  assertNoOuterWhitespaceAndSingleTrailingNewline(androidNotes);
});

test('macOS 在前、Android 在后的等价正文提取结果与已发布 manifest notes 完全一致', () => {
  assert.equal(extractReleaseNotes(RELEASE_BODY_MACOS_FIRST, 'mac'), PUBLISHED_NOTES);
  assert.equal(extractReleaseNotes(RELEASE_BODY_MACOS_FIRST, 'android'), PUBLISHED_NOTES);
});

test('无平台标题的旧版纯文本正文（android-v6.5.8）trim 后补单个换行', () => {
  const notes = extractReleaseNotes(LEGACY_PLAIN_BODY, 'android');
  assert.equal(notes, PUBLISHED_NOTES);
  assert.equal(extractReleaseNotes(`\n\n${LEGACY_PLAIN_BODY}\n\n`, 'mac'), PUBLISHED_NOTES);
});

test('有平台标题但缺少目标平台段时抛错', () => {
  assert.throws(
    () => extractReleaseNotes('## macOS\n只写 macOS\n', 'android'),
    /缺少 ## Android 段/,
  );
  assert.throws(
    () => extractReleaseNotes('## Android\n只写 Android\n', 'mac'),
    /缺少 ## macOS 段/,
  );
  assert.throws(() => extractReleaseNotes('## Android\n只写 Android\n', 'mac'), /缺少/);
});

test('平台标题匹配兼容大小写与前后空白，且不把 ### 作为段边界', () => {
  const body =
    '  ##   macos   \n' +
    '第一行\n' +
    '### 修复项\n' +
    '细节\n' +
    '## ANDROID\n' +
    '安卓说明\n';
  assert.equal(
    extractReleaseNotes(body, 'mac'),
    '第一行\n### 修复项\n细节\n',
  );
  assert.equal(extractReleaseNotes(body, 'android'), '安卓说明\n');
});

test('平台段内保留 Markdown 二级/三级标题，不把其他 ## 标题当作段边界', () => {
  const body =
    '## Android\n' +
    '安卓开头\n\n' +
    '## 更新内容\n' +
    '- 新增国内分发源\n\n' +
    '### 修复项\n' +
    '- 修复更新校验\n\n' +
    '## macOS\n' +
    'macOS 开头\n\n' +
    '## 更新内容\n' +
    '- mac 新增\n\n' +
    '### 修复项\n' +
    '- mac 修复\n';
  const expectedAndroid =
    '安卓开头\n\n## 更新内容\n- 新增国内分发源\n\n### 修复项\n- 修复更新校验\n';
  const expectedMac =
    'macOS 开头\n\n## 更新内容\n- mac 新增\n\n### 修复项\n- mac 修复\n';
  const androidNotes = extractReleaseNotes(body, 'android');
  const macNotes = extractReleaseNotes(body, 'mac');
  assert.equal(androidNotes, expectedAndroid);
  assert.equal(macNotes, expectedMac);
  assert.deepEqual(Buffer.from(androidNotes, 'utf8'), Buffer.from(expectedAndroid, 'utf8'));
  assert.deepEqual(Buffer.from(macNotes, 'utf8'), Buffer.from(expectedMac, 'utf8'));
  assertNoOuterWhitespaceAndSingleTrailingNewline(androidNotes);
  assertNoOuterWhitespaceAndSingleTrailingNewline(macNotes);
});

test('平台段在下一个平台标题处结束，两个先后顺序均正确', () => {
  const androidThenMac =
    '## Android\n安卓正文\n\n## 更新内容\n- 安卓条目\n\n' +
    '## macOS\nmac 正文\n\n### 修复项\n- mac 条目\n';
  assert.equal(
    extractReleaseNotes(androidThenMac, 'android'),
    '安卓正文\n\n## 更新内容\n- 安卓条目\n',
  );
  assert.equal(extractReleaseNotes(androidThenMac, 'mac'), 'mac 正文\n\n### 修复项\n- mac 条目\n');

  const macThenAndroid =
    '## macOS\nmac 正文\n\n## 更新内容\n- mac 条目\n\n' +
    '## Android\n安卓正文\n\n### 修复项\n- 安卓条目\n';
  assert.equal(extractReleaseNotes(macThenAndroid, 'mac'), 'mac 正文\n\n## 更新内容\n- mac 条目\n');
  assert.equal(
    extractReleaseNotes(macThenAndroid, 'android'),
    '安卓正文\n\n### 修复项\n- 安卓条目\n',
  );
});

test('CRLF 正文与多余首尾空白行会被规范为单个换行结尾', () => {
  const body = '## macOS\r\n\r\n  说明文本  \r\n\r\n\r\n## Android\r\n安卓\r\n';
  assert.equal(extractReleaseNotes(body, 'mac'), '说明文本\n');
  assert.equal(extractReleaseNotes(body, 'android'), '安卓\n');
});

test('正文为空、目标段为空或平台非法时报错', () => {
  assert.throws(() => extractReleaseNotes('', 'mac'), /正文为空/);
  assert.throws(() => extractReleaseNotes('  \n\n', 'android'), /正文为空/);
  assert.throws(() => extractReleaseNotes('## macOS\n\n\n## Android\n安卓\n', 'mac'), /内容为空/);
  assert.throws(() => extractReleaseNotes('正文', 'ios'), /不支持的平台/);
});

test('CLI 写出字节精确的 notes 文件；缺段时以 ::error:: 退出 1', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'sync-dist-notes-'));
  try {
    const bodyPath = path.join(dir, 'body.md');
    const notesPath = path.join(dir, 'notes.md');
    writeFileSync(bodyPath, RELEASE_BODY_V658, 'utf8');
    execFileSync(process.execPath, [scriptPath, bodyPath, 'mac', notesPath], { stdio: 'pipe' });
    const notesBytes = readFileSync(notesPath);
    assert.deepEqual(notesBytes, Buffer.from(PUBLISHED_NOTES, 'utf8'));
    assert.equal(notesBytes.at(-1), 0x0a);
    assert.notEqual(notesBytes.at(-2), 0x0a);

    writeFileSync(bodyPath, '## Android\n只有安卓\n', 'utf8');
    let failure;
    try {
      execFileSync(process.execPath, [scriptPath, bodyPath, 'mac', notesPath], { stdio: 'pipe' });
    } catch (error) {
      failure = error;
    }
    assert.ok(failure, '缺少 macOS 段时应退出非 0');
    assert.equal(failure.status, 1);
    assert.match(String(failure.stderr), /::error::.*缺少 ## macOS 段/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
