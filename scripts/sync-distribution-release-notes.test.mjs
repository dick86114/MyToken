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

// 预览版 Release 正文（release-android.yml 的 preview 模板：`## Android 预览版` + 两行维护者引用提示 + release_notes）。
// 样例对应已发布的 android-preview-6.7.0-1。
const PREVIEW_ANDROID_NOTES =
  '全新桌面小组件预览版：\n' +
  '- 桌面小组件完全重做：单凭证组件升级为「信号卡」——12 格点阵一眼看出用量（≥80% 变琥珀、≥95% 变红），顶部主题色细线；余额/积分卡总额居中显示，充值/赠金构成小字放右下角。\n' +
  '- 总览组件改为极简行样式：每个凭证一行/一格（logo、别名、周期图标与百分比、倒计时、细条），最多显示 6 项，超出显示 +N。\n' +
  '- 尺寸自动随桌面大小调整排版；主题跟随手机系统深浅色与 App 主题家族。\n' +
  '- 右上角刷新图标：点击立即刷新，刷新中显示进度环，失败显示红点与提示；配置页支持深色模式、保存后立即生效。\n' +
  '- 修复之前点击刷新无反应、拖拽改变大小不重排、配置页打不开、Android 10/11 刷新失败、失败后一直显示正在获取等问题。\n' +
  '- 本预览版仅供维护者测试，不会推送给正式用户。\n';

const PREVIEW_BODY =
  '## Android 预览版\n' +
  '> 仅供维护者安装测试，不会通过应用内更新推送给正式用户。\n' +
  '> 下载下方 APK 覆盖安装即可；需与正式版使用同一签名，且 versionCode 不低于当前版本。\n' +
  PREVIEW_ANDROID_NOTES;

const PREVIEW_MACOS_NOTES = 'macOS 预览版说明\n- 仅供测试\n';
const PREVIEW_MACOS_BODY =
  '## macOS 预览版\n' +
  '> 仅供维护者安装测试，不会通过应用内更新推送给正式用户。\n' +
  '> 下载下方安装包覆盖安装即可。\n' +
  PREVIEW_MACOS_NOTES;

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

test('预览版正文（## Android 预览版 + 维护者引用块）剔除标题与引用块，只保留 release_notes 正文', () => {
  const notes = extractReleaseNotes(PREVIEW_BODY, 'android');
  assert.equal(notes, PREVIEW_ANDROID_NOTES);
  assertNoOuterWhitespaceAndSingleTrailingNewline(notes);
  assert.equal(notes.includes('Android 预览版'), false);
  assert.equal(notes.includes('仅供维护者安装测试'), false);
  assert.equal(notes.includes('下载下方 APK'), false);
  // 正文末行本身的「本预览版仅供维护者测试」是 release_notes，必须保留。
  assert.equal(notes.includes('- 本预览版仅供维护者测试，不会推送给正式用户。'), true);
});

test('预览版正文仅包含 Android 预览版段时，提取 mac 报错而不回退到整段 trim', () => {
  assert.throws(() => extractReleaseNotes(PREVIEW_BODY, 'mac'), /缺少 ## macOS 段/);
});

test('预览版正文为空或只有维护者引用块时报错', () => {
  assert.throws(
    () => extractReleaseNotes('## Android 预览版\n> 仅供维护者安装测试。\n> 下载下方 APK。\n', 'android'),
    /预览版 段内容为空/,
  );
  assert.throws(() => extractReleaseNotes('## Android 预览版\n\n', 'android'), /预览版 段内容为空/);
});

test('预览版 macOS 段可独立提取，且与 Android 预览版标题互为段边界', () => {
  assert.equal(extractReleaseNotes(PREVIEW_MACOS_BODY, 'mac'), PREVIEW_MACOS_NOTES);
  const combined =
    '## Android 预览版\n' +
    '> 仅供维护者安装测试。\n' +
    '安卓正文\n\n' +
    '## macOS 预览版\n' +
    '> 仅供维护者安装测试。\n' +
    'mac 正文\n';
  assert.equal(extractReleaseNotes(combined, 'android'), '安卓正文\n');
  assert.equal(extractReleaseNotes(combined, 'mac'), 'mac 正文\n');
});

test('预览版正文中 release_notes 自带的 > 引用保留，只剔除标题后的前导引用块', () => {
  const body =
    '## Android 预览版\n' +
    '> 仅供维护者安装测试。\n' +
    '> 下载下方 APK。\n' +
    '更新说明：\n' +
    '> 应用内引用提示\n' +
    '- 条目\n';
  assert.equal(
    extractReleaseNotes(body, 'android'),
    '更新说明：\n> 应用内引用提示\n- 条目\n',
  );
});

test('预览版标题匹配兼容大小写、前后空白与 CRLF', () => {
  const body = '  ##   android   预览版  \r\n> 维护者说明\r\n正文第一行\r\n\r\n正文第二行\r\n';
  assert.equal(extractReleaseNotes(body, 'android'), '正文第一行\n\n正文第二行\n');
});

test('stable 正式平台段与 preview 标题共存时仍按各自平台提取且 stable 行为不回归', () => {
  const body =
    '## Android\n' + PUBLISHED_NOTES.trimEnd() + '\n\n' +
    PREVIEW_BODY + '\n' +
    '## macOS\n' + PUBLISHED_NOTES.trimEnd() + '\n';
  assert.equal(extractReleaseNotes(body, 'android'), PUBLISHED_NOTES);
  assert.equal(extractReleaseNotes(body, 'mac'), PUBLISHED_NOTES);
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

    writeFileSync(bodyPath, PREVIEW_BODY, 'utf8');
    execFileSync(process.execPath, [scriptPath, bodyPath, 'android', notesPath], { stdio: 'pipe' });
    const previewBytes = readFileSync(notesPath);
    assert.deepEqual(previewBytes, Buffer.from(PREVIEW_ANDROID_NOTES, 'utf8'));
    assert.equal(previewBytes.at(-1), 0x0a);
    assert.notEqual(previewBytes.at(-2), 0x0a);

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
