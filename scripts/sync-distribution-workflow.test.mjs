import { execFileSync, spawnSync } from 'node:child_process';
import { chmodSync, copyFileSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

const repoRoot = fileURLToPath(new URL('..', import.meta.url));
const workflowPath = path.join(repoRoot, '.github/workflows/sync-distribution.yml');
const workflowSource = readFileSync(workflowPath, 'utf8');
const scriptsDir = path.join(repoRoot, 'scripts');
const SCRIPT_FILES = [
  'sync-distribution-inputs.mjs',
  'resolve-distribution-asset.mjs',
  'verify-preview-apk-version.mjs',
  'sync-distribution-release-notes.mjs',
];

function extractRunBlocks(source) {
  const lines = source.split(/\r?\n/);
  const blocks = [];
  for (let index = 0; index < lines.length; index += 1) {
    const match = /^(\s*)(?:-\s+)?run:\s*\|\s*$/.exec(lines[index]);
    if (!match) continue;
    const baseIndent = match[1].length + (lines[index].trimStart().startsWith('- ') ? 2 : 0);
    const blockLines = [];
    let cursor = index + 1;
    while (cursor < lines.length) {
      const line = lines[cursor];
      if (line.trim() !== '' && line.match(/^ */)[0].length <= baseIndent) break;
      blockLines.push(line);
      cursor += 1;
    }
    const nonEmpty = blockLines.filter((line) => line.trim() !== '');
    const commonIndent = nonEmpty.length
      ? Math.min(...nonEmpty.map((line) => line.match(/^ */)[0].length))
      : baseIndent;
    blocks.push(blockLines.map((line) => line.slice(commonIndent)).join('\n'));
    index = cursor - 1;
  }
  return blocks;
}

function stepRunBlock(stepId) {
  const lines = workflowSource.split(/\r?\n/);
  const stepIndex = lines.findIndex((line) => new RegExp(`^\\s*id: ${stepId}\\s*$`).test(line));
  assert.notEqual(stepIndex, -1, `未找到 id: ${stepId}`);
  let runIndex = -1;
  for (let index = stepIndex + 1; index < lines.length; index += 1) {
    if (/^\s*-\s+name:/.test(lines[index])) break;
    if (/^\s*run:\s*\|\s*$/.test(lines[index])) {
      runIndex = index;
      break;
    }
  }
  assert.notEqual(runIndex, -1, `未找到 ${stepId} 的 run 块`);
  const runIndent = lines[runIndex].match(/^ */)[0].length;
  const blockLines = [];
  for (let index = runIndex + 1; index < lines.length; index += 1) {
    const line = lines[index];
    if (line.trim() !== '' && line.match(/^ */)[0].length <= runIndent) break;
    blockLines.push(line);
  }
  const nonEmpty = blockLines.filter((line) => line.trim() !== '');
  const commonIndent = Math.min(...nonEmpty.map((line) => line.match(/^ */)[0].length));
  return blockLines.map((line) => line.slice(commonIndent)).join('\n');
}

const runBlocks = extractRunBlocks(workflowSource);

// 解析 workflow_dispatch.inputs（仅本文件断言所需的字段；不依赖外部 YAML 库）。
function parseWorkflowInputs(source) {
  const lines = source.split(/\r?\n/);
  const start = lines.findIndex((line) => /^\s{2}workflow_dispatch:\s*$/.test(line));
  assert.notEqual(start, -1, '未找到 workflow_dispatch');
  const inputsStart = lines.findIndex((line, index) => index > start && /^\s{4}inputs:\s*$/.test(line));
  assert.notEqual(inputsStart, -1, '未找到 workflow_dispatch.inputs');
  const parsed = {};
  let current = null;
  let listKey = null;
  for (let index = inputsStart + 1; index < lines.length; index += 1) {
    const line = lines[index];
    if (line.trim() === '' || line.trim().startsWith('#')) continue;
    if (line.match(/^ */)[0].length <= 4) break;
    const inputMatch = /^ {6}([A-Za-z0-9_-]+):\s*$/.exec(line);
    if (inputMatch) {
      current = inputMatch[1];
      parsed[current] = { options: [] };
      listKey = null;
      continue;
    }
    assert.ok(current, `无法归属 inputs 行：${line}`);
    const optionMatch = /^ {10}-\s+(.+)$/.exec(line);
    if (listKey === 'options' && optionMatch) {
      parsed[current].options.push(String(optionMatch[1]).trim().replace(/^['"]|['"]$/g, ''));
      continue;
    }
    const fieldMatch = /^ {8}([a-z-]+):\s*(.*)$/.exec(line);
    if (fieldMatch) {
      const [, key, rawValue] = fieldMatch;
      listKey = rawValue === '' ? key : null;
      if (rawValue !== '') {
        parsed[current][key] = String(rawValue).trim().replace(/^['"]|['"]$/g, '');
      }
    }
  }
  return parsed;
}

// 在临时工作目录里复制 scripts/*.mjs，避免 resolve 步骤写的 dist/ 污染仓库工作区。
function makeSandbox(prefix) {
  const dir = mkdtempSync(path.join(os.tmpdir(), prefix));
  const workDir = path.join(dir, 'work');
  const scriptsCopy = path.join(workDir, 'scripts');
  mkdirSync(scriptsCopy, { recursive: true });
  for (const file of SCRIPT_FILES) {
    copyFileSync(path.join(scriptsDir, file), path.join(scriptsCopy, file));
  }
  return { dir, workDir };
}

function fakeGhScript() {
  return `#!/usr/bin/env bash
set -euo pipefail
if [[ "$1" == "release" && "$2" == "view" && "$3" == "$FAKE_TAG" ]]; then
  if [[ "$*" == *"--json assets"* ]]; then
    printf '%s\\n' "$FAKE_ASSETS"
    exit 0
  fi
  if [[ "$*" == *"--json body"* ]]; then
    cat "$FAKE_BODY_FILE"
    exit 0
  fi
fi
if [[ "$1" == "release" && "$2" == "download" && "$3" == "$FAKE_TAG" ]]; then
  pattern=""
  while [[ $# -gt 0 ]]; do
    if [[ "$1" == "--pattern" ]]; then pattern="$2"; shift 2; else shift; fi
  done
  if [[ "$pattern" != "$FAKE_EXPECTED_ASSET" ]]; then
    echo "unexpected pattern: $pattern" >&2
    exit 1
  fi
  cp "$FAKE_APK_DIR/$pattern" "$(pwd)/dist/$pattern"
  exit 0
fi
echo "unexpected gh invocation: $*" >&2
exit 1
`;
}

function buildApk(apkPath, { versionName, versionCode, notes }) {
  const changelog = JSON.stringify({
    schemaVersion: 1,
    entries: [{ versionName, versionCode, publishedAt: '2026-12-30T10:16:34Z', notes }],
  });
  const script = `
import sys, zipfile
target, changelog = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(target, "w") as zf:
    zf.writestr("AndroidManifest.xml", b"manifest")
    zf.writestr("assets/android_changelog.json", changelog)
`;
  execFileSync('python3', ['-c', script, apkPath, changelog], { stdio: 'pipe' });
}

function runStep(stepId, { workDir, fakeBin, env }) {
  return spawnSync('bash', ['-c', stepRunBlock(stepId)], {
    cwd: workDir,
    env: {
      PATH: `${fakeBin}:${path.dirname(process.execPath)}:${process.env.PATH}`,
      HOME: workDir,
      ...env,
    },
    encoding: 'utf8',
  });
}

test('sync-distribution.yml 的每个 run 块均通过 bash -n 语法检查', () => {
  assert.ok(runBlocks.length >= 3, `应至少提取 3 个 run 块，实际 ${runBlocks.length}`);
  for (const [index, block] of runBlocks.entries()) {
    const result = spawnSync('bash', ['-n'], { input: block, encoding: 'utf8' });
    assert.equal(result.status, 0, `第 ${index + 1} 个 run 块语法错误：\n${result.stderr}\n${block}`);
  }
});

test('workflow 接线：校验、解析资产、校验版本、提取 notes 均调用带测试的脚本', () => {
  assert.match(workflowSource, /id: validate/);
  assert.match(workflowSource, /node scripts\/sync-distribution-inputs\.mjs/);
  assert.match(workflowSource, /id: resolve/);
  assert.match(workflowSource, /node scripts\/resolve-distribution-asset\.mjs/);
  assert.match(
    workflowSource,
    /node scripts\/verify-preview-apk-version\.mjs "dist\/\$\{asset\}" "\$\{SYNC_VERSION\}" "\$\{SYNC_VERSION_CODE\}"/,
  );
  assert.match(
    workflowSource,
    /node scripts\/sync-distribution-release-notes\.mjs dist\/release-body\.md "\$\{SYNC_PLATFORM\}" dist\/release-notes\.md/,
  );
  // release-page-url 来自校验脚本输出，不再固定拼 v<version>（preview 的 v6.7.0 Release 不存在会 404）。
  assert.match(workflowSource, /release-page-url: \$\{\{ steps\.validate\.outputs\.release_page_url \}\}/);
  assert.doesNotMatch(workflowSource, /release-page-url: https:\/\/github\.com\/\$\{\{ github\.repository \}\}\/releases\/tag\/v/);
  // allow-replace 输入存在且默认 false，仅接受 choice 的 false/true，且校验步骤通过 env 接收该输入。
  const workflowInputs = parseWorkflowInputs(workflowSource);
  assert.ok(workflowInputs['allow-replace'], '缺少 workflow_dispatch 输入 allow-replace');
  assert.equal(workflowInputs['allow-replace'].default, 'false');
  assert.deepEqual(workflowInputs['allow-replace'].options, ['false', 'true']);
  assert.match(workflowInputs['allow-replace'].description, /仅 channel=preview/);
  assert.match(workflowSource, /SYNC_ALLOW_REPLACE: \$\{\{ inputs\['allow-replace'\] \}\}/);
  // publish_dist 只透传 validate 步骤校验后的输出，不直接透传原始 inputs。
  assert.match(workflowSource, /^\s*allow-replace:\s*\$\{\{ steps\.validate\.outputs\.allow_replace \}\}\s*$/m);
  assert.doesNotMatch(workflowSource, /allow-replace:\s*\$\{\{\s*inputs/);
  assert.doesNotMatch(workflowSource, /allow-replace:\s*\$\{\{\s*steps\.resolve\.outputs/);
  // 发布动作保持固定 commit 与 channel 透传，且渠道不写死。
  assert.match(workflowSource, /publish-dist@acd68cb6acac594a7a166f3bcc2334653de3160d/);
  assert.match(workflowSource, /channel: \$\{\{ inputs\.channel \}\}/);
  assert.doesNotMatch(workflowSource, /^\s*channel:\s*(preview|stable)\s*$/m);
});

test('校验步骤（真实 YAML run 块）：preview/stable 写 GITHUB_OUTPUT release_page_url，非法输入以 ::error:: 退出', () => {
  const { dir, workDir } = makeSandbox('sync-dist-workflow-validate-');
  try {
    const outputPath = path.join(dir, 'output.txt');
    const base = {
      workDir,
      fakeBin: path.join(dir, 'bin'),
      env: {
        GITHUB_REPOSITORY: 'dick86114/MyToken',
        GITHUB_OUTPUT: outputPath,
      },
    };
    mkdirSync(base.fakeBin, { recursive: true });

    writeFileSync(outputPath, '', 'utf8');
    const preview = runStep('validate', {
      ...base,
      env: {
        ...base.env,
        SYNC_PRODUCT: 'mytoken',
        SYNC_PLATFORM: 'android',
        SYNC_TAG: 'android-preview-6.7.0-1',
        SYNC_CHANNEL: 'preview',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.7.0',
        SYNC_VERSION_CODE: '6707',
      },
    });
    assert.equal(preview.status, 0, `preview validate 失败：\n${preview.stdout}\n${preview.stderr}`);
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-1\n' +
        'allow_replace=false\n',
    );

    writeFileSync(outputPath, '', 'utf8');
    const stable = runStep('validate', {
      ...base,
      env: {
        ...base.env,
        SYNC_PRODUCT: 'mytoken',
        SYNC_PLATFORM: 'android',
        SYNC_TAG: 'v6.6.7',
        SYNC_CHANNEL: 'stable',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.6.7',
        SYNC_VERSION_CODE: '6607',
      },
    });
    assert.equal(stable.status, 0, `stable validate 失败：\n${stable.stdout}\n${stable.stderr}`);
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/v6.6.7\n' +
        'allow_replace=false\n',
    );

    // preview + allow-replace=true（preview 2 替换 preview 1）：通过并输出 allow_replace=true。
    writeFileSync(outputPath, '', 'utf8');
    const previewReplace = runStep('validate', {
      ...base,
      env: {
        ...base.env,
        SYNC_PRODUCT: 'mytoken',
        SYNC_PLATFORM: 'android',
        SYNC_TAG: 'android-preview-6.7.0-2',
        SYNC_CHANNEL: 'preview',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.7.0',
        SYNC_VERSION_CODE: '6707',
        SYNC_ALLOW_REPLACE: 'true',
      },
    });
    assert.equal(
      previewReplace.status,
      0,
      `preview+allow-replace=true validate 失败：\n${previewReplace.stdout}\n${previewReplace.stderr}`,
    );
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-2\n' +
        'allow_replace=true\n',
    );

    // stable + allow-replace=true：validate 步骤以 ::error:: 退出 1 且不写任何输出。
    writeFileSync(outputPath, '', 'utf8');
    const stableReplace = runStep('validate', {
      ...base,
      env: {
        ...base.env,
        SYNC_PRODUCT: 'mytoken',
        SYNC_PLATFORM: 'android',
        SYNC_TAG: 'v6.6.7',
        SYNC_CHANNEL: 'stable',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.6.7',
        SYNC_VERSION_CODE: '6607',
        SYNC_ALLOW_REPLACE: 'true',
      },
    });
    assert.equal(stableReplace.status, 1);
    assert.match(stableReplace.stderr, /::error::channel=stable 不允许 allow-replace=true/);
    assert.equal(readFileSync(outputPath, 'utf8'), '');

    writeFileSync(outputPath, '', 'utf8');
    const bad = runStep('validate', {
      ...base,
      env: {
        ...base.env,
        SYNC_PRODUCT: 'mytoken',
        SYNC_PLATFORM: 'android',
        SYNC_TAG: 'android-preview-6.7.0-1',
        SYNC_CHANNEL: 'stable',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.7.0',
        SYNC_VERSION_CODE: '6707',
      },
    });
    assert.equal(bad.status, 1);
    assert.match(bad.stderr, /::error::只有 channel=preview 才能使用 android-preview- 开头的 tag/);
    assert.equal(readFileSync(outputPath, 'utf8'), '');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('resolve 步骤（真实 YAML run 块）：preview 用 stub gh 下载预览 APK、校验内置 versionCode、剔除预览引用块并写 GITHUB_OUTPUT', () => {
  const { dir, workDir } = makeSandbox('sync-dist-workflow-preview-');
  try {
    const fakeBin = path.join(dir, 'bin');
    const fixtureDir = path.join(dir, 'fixture');
    mkdirSync(fakeBin);
    mkdirSync(fixtureDir);
    buildApk(path.join(fixtureDir, 'MyToken-6.7.0-android-preview.1.apk'), {
      versionName: '6.7.0',
      versionCode: 6707,
      notes: '全新桌面小组件预览版：\n- 条目一\n- 本预览版仅供维护者测试，不会推送给正式用户。',
    });
    const bodyPath = path.join(fixtureDir, 'body.md');
    const previewNotes =
      '全新桌面小组件预览版：\n- 条目一\n- 本预览版仅供维护者测试，不会推送给正式用户。';
    writeFileSync(
      bodyPath,
      '## Android 预览版\n' +
        '> 仅供维护者安装测试，不会通过应用内更新推送给正式用户。\n' +
        '> 下载下方 APK 覆盖安装即可；需与正式版使用同一签名，且 versionCode 不低于当前版本。\n' +
        `${previewNotes}\n`,
      'utf8',
    );
    writeFileSync(path.join(fakeBin, 'gh'), fakeGhScript(), 'utf8');
    chmodSync(path.join(fakeBin, 'gh'), 0o755);
    const statusPath = path.join(dir, 'status.txt');
    writeFileSync(statusPath, '', 'utf8');

    const result = runStep('resolve', {
      workDir,
      fakeBin,
      env: {
        GITHUB_REPOSITORY: 'dick86114/MyToken',
        GITHUB_OUTPUT: statusPath,
        FAKE_TAG: 'android-preview-6.7.0-1',
        FAKE_ASSETS: 'MyToken-6.7.0-android-preview.1.apk',
        FAKE_BODY_FILE: bodyPath,
        FAKE_APK_DIR: fixtureDir,
        FAKE_EXPECTED_ASSET: 'MyToken-6.7.0-android-preview.1.apk',
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'preview',
        SYNC_TAG: 'android-preview-6.7.0-1',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.7.0',
        SYNC_VERSION_CODE: '6707',
      },
    });
    assert.equal(result.status, 0, `resolve 步骤失败：\n${result.stdout}\n${result.stderr}`);
    assert.equal(readFileSync(statusPath, 'utf8'), 'asset=MyToken-6.7.0-android-preview.1.apk\n');
    // 资产匹配脚本日志写 stderr（stdout 只输出资产名），集中体现在 step 日志里。
    assert.match(result.stderr, /匹配资产：MyToken-6\.7\.0-android-preview\.1\.apk/);
    assert.match(result.stdout, /已校验预览 APK 内置更新日志：versionName=6\.7\.0 versionCode=6707/);
    const notes = readFileSync(path.join(workDir, 'dist/release-notes.md'), 'utf8');
    assert.equal(notes, `${previewNotes}\n`);
    assert.doesNotMatch(notes, /Android 预览版|仅供维护者安装测试|下载下方 APK/);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('resolve 步骤（真实 YAML run 块）：preview versionCode 与 APK 内置更新日志不一致时校验失败，不进入 notes 提取', () => {
  const { dir, workDir } = makeSandbox('sync-dist-workflow-preview-bad-');
  try {
    const fakeBin = path.join(dir, 'bin');
    const fixtureDir = path.join(dir, 'fixture');
    mkdirSync(fakeBin);
    mkdirSync(fixtureDir);
    buildApk(path.join(fixtureDir, 'MyToken-6.7.0-android-preview.1.apk'), {
      versionName: '6.7.0',
      versionCode: 6707,
      notes: '预览说明',
    });
    writeFileSync(path.join(fakeBin, 'gh'), fakeGhScript(), 'utf8');
    chmodSync(path.join(fakeBin, 'gh'), 0o755);
    const statusPath = path.join(dir, 'status.txt');
    writeFileSync(statusPath, '', 'utf8');

    const result = runStep('resolve', {
      workDir,
      fakeBin,
      env: {
        GITHUB_REPOSITORY: 'dick86114/MyToken',
        GITHUB_OUTPUT: statusPath,
        FAKE_TAG: 'android-preview-6.7.0-1',
        FAKE_ASSETS: 'MyToken-6.7.0-android-preview.1.apk',
        FAKE_BODY_FILE: path.join(fixtureDir, 'missing-body.md'),
        FAKE_APK_DIR: fixtureDir,
        FAKE_EXPECTED_ASSET: 'MyToken-6.7.0-android-preview.1.apk',
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'preview',
        SYNC_TAG: 'android-preview-6.7.0-1',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.7.0',
        SYNC_VERSION_CODE: '6708',
      },
    });
    assert.notEqual(result.status, 0);
    // node 脚本的 ::error:: 走 stderr，工作流 echo 的 ::error:: 走 stdout（GitHub 日志会合并展示）。
    assert.match(result.stderr, /::error::APK 内置更新日志缺少 versionName=6\.7\.0 且 versionCode=6708 的条目/);
    assert.match(result.stdout, /::error::预览 APK MyToken-6\.7\.0-android-preview\.1\.apk 的 versionName\/versionCode 与补发输入不一致/);
    // 校验在提取 notes 之前失败：从未进入后续步骤；asset 输出在下载前已写入，但步骤失败不会发布。
    assert.equal(readFileSync(statusPath, 'utf8'), 'asset=MyToken-6.7.0-android-preview.1.apk\n');
    assert.equal(existsSync(path.join(workDir, 'dist/release-notes.md')), false);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('resolve 步骤（真实 YAML run 块）：stable 回归——android-v6.6.7 纯文本正文与 mac v6.6.8 资产匹配、notes 字节不变', () => {
  const { dir, workDir } = makeSandbox('sync-dist-workflow-stable-');
  try {
    const fakeBin = path.join(dir, 'bin');
    const fixtureDir = path.join(dir, 'fixture');
    mkdirSync(fakeBin);
    mkdirSync(fixtureDir);
    writeFileSync(path.join(fakeBin, 'gh'), fakeGhScript(), 'utf8');
    chmodSync(path.join(fakeBin, 'gh'), 0o755);

    const plainNotes = '正式版说明：\n- 修复 A\n- 优化 B';
    writeFileSync(path.join(fixtureDir, 'body-android.md'), plainNotes, 'utf8');
    writeFileSync(path.join(fixtureDir, 'MyToken-6.6.7-android.apk'), 'fake-apk', 'utf8');
    const statusAndroid = path.join(dir, 'status-android.txt');
    writeFileSync(statusAndroid, '', 'utf8');
    const androidResult = runStep('resolve', {
      workDir,
      fakeBin,
      env: {
        GITHUB_REPOSITORY: 'dick86114/MyToken',
        GITHUB_OUTPUT: statusAndroid,
        FAKE_TAG: 'android-v6.6.7',
        FAKE_ASSETS: 'MyToken-6.6.7-android.apk',
        FAKE_BODY_FILE: path.join(fixtureDir, 'body-android.md'),
        FAKE_APK_DIR: fixtureDir,
        FAKE_EXPECTED_ASSET: 'MyToken-6.6.7-android.apk',
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'stable',
        SYNC_TAG: 'android-v6.6.7',
        SYNC_ARCH: 'universal',
        SYNC_VERSION: '6.6.7',
        SYNC_VERSION_CODE: '6607',
      },
    });
    assert.equal(androidResult.status, 0, `stable android resolve 失败：\n${androidResult.stdout}\n${androidResult.stderr}`);
    assert.equal(readFileSync(statusAndroid, 'utf8'), 'asset=MyToken-6.6.7-android.apk\n');
    assert.equal(readFileSync(path.join(workDir, 'dist/release-notes.md'), 'utf8'), `${plainNotes}\n`);
    // stable 不执行 preview APK 内置更新日志校验。
    assert.doesNotMatch(androidResult.stdout, /已校验预览 APK 内置更新日志/);

    const macBody = '## Android\n安卓说明\n\n## macOS\nmac 正式说明\n- 条目\n';
    writeFileSync(path.join(fixtureDir, 'body-mac.md'), macBody, 'utf8');
    writeFileSync(path.join(fixtureDir, 'MyToken-6.6.8-arm64.dmg'), 'fake-dmg', 'utf8');
    const statusMac = path.join(dir, 'status-mac.txt');
    writeFileSync(statusMac, '', 'utf8');
    const macResult = runStep('resolve', {
      workDir,
      fakeBin,
      env: {
        GITHUB_REPOSITORY: 'dick86114/MyToken',
        GITHUB_OUTPUT: statusMac,
        FAKE_TAG: 'v6.6.8',
        FAKE_ASSETS: 'MyToken-6.6.8-arm64.dmg\nMyToken.dmg\nSHA256SUMS.txt',
        FAKE_BODY_FILE: path.join(fixtureDir, 'body-mac.md'),
        FAKE_APK_DIR: fixtureDir,
        FAKE_EXPECTED_ASSET: 'MyToken-6.6.8-arm64.dmg',
        SYNC_PLATFORM: 'mac',
        SYNC_CHANNEL: 'stable',
        SYNC_TAG: 'v6.6.8',
        SYNC_ARCH: 'arm64',
        SYNC_VERSION: '6.6.8',
        SYNC_VERSION_CODE: '',
      },
    });
    assert.equal(macResult.status, 0, `stable mac resolve 失败：\n${macResult.stdout}\n${macResult.stderr}`);
    assert.equal(readFileSync(statusMac, 'utf8'), 'asset=MyToken-6.6.8-arm64.dmg\n');
    assert.equal(readFileSync(path.join(workDir, 'dist/release-notes.md'), 'utf8'), 'mac 正式说明\n- 条目\n');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
