import { execFileSync } from 'node:child_process';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

import {
  normalizeAllowReplace,
  parsePreviewTag,
  resolveReleasePageUrl,
  validateSyncInputs,
} from './sync-distribution-inputs.mjs';

const scriptPath = fileURLToPath(new URL('./sync-distribution-inputs.mjs', import.meta.url));

const STABLE_ANDROID = {
  product: 'mytoken',
  platform: 'android',
  tag: 'v6.6.7',
  channel: 'stable',
  arch: 'universal',
  version: '6.6.7',
  versionCode: '6607',
};

const STABLE_MAC = {
  product: 'mytoken',
  platform: 'mac',
  tag: 'v6.6.8',
  channel: 'stable',
  arch: 'arm64',
  version: '6.6.8',
  versionCode: '',
};

const PREVIEW_ANDROID = {
  product: 'mytoken',
  platform: 'android',
  tag: 'android-preview-6.7.0-1',
  channel: 'preview',
  arch: 'universal',
  version: '6.7.0',
  versionCode: '6707',
};

test('stable 输入校验保持既有行为（android / mac 通过）', () => {
  assert.deepEqual(validateSyncInputs(STABLE_ANDROID), { previewIteration: null });
  assert.deepEqual(validateSyncInputs(STABLE_MAC), { previewIteration: null });
  // 非 preview 的其他 channel（例如 beta）不触达 preview 规则。
  assert.deepEqual(validateSyncInputs({ ...STABLE_ANDROID, channel: 'beta' }), {
    previewIteration: null,
  });
});

test('stable 既有输入校验不放宽', () => {
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, product: 'Bad Product' }), /product 格式非法/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, platform: 'windows' }), /platform 只能是 mac 或 android/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, channel: 'Bad Channel' }), /channel 格式非法/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, version: '6.6' }), /version 必须形如 6.5.8/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, tag: '-v6.6.7' }), /tag 格式非法/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, tag: 'v6.6.7/../../' }), /tag 格式非法/);
  assert.throws(() => validateSyncInputs({ ...STABLE_MAC, arch: 'universal' }), /mac 平台的 arch/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, arch: 'arm64' }), /android 平台的 arch/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, versionCode: '' }), /version-code 必须是正整数/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, versionCode: '0' }), /version-code 必须是正整数/);
  assert.throws(() => validateSyncInputs({ ...STABLE_ANDROID, versionCode: 'abc' }), /version-code 必须是正整数/);
});

test('preview 输入校验通过并解析 iteration', () => {
  assert.deepEqual(validateSyncInputs(PREVIEW_ANDROID), { previewIteration: 1 });
  assert.deepEqual(
    validateSyncInputs({ ...PREVIEW_ANDROID, tag: 'android-preview-6.7.0-12' }),
    { previewIteration: 12 },
  );
});

test('preview 要求 platform=android、tag 前缀与格式、tag 内版本与 inputs.version 一致', () => {
  assert.throws(
    () => validateSyncInputs({ ...PREVIEW_ANDROID, platform: 'mac', arch: 'arm64', tag: 'android-preview-6.7.0-1' }),
    /channel=preview 仅支持 platform=android/,
  );
  // mac 平台即使 arch 合法也必须拒绝。
  assert.throws(
    () => validateSyncInputs({ ...STABLE_MAC, channel: 'preview', tag: 'android-preview-6.6.8-1' }),
    /channel=preview 仅支持 platform=android/,
  );
  for (const tag of [
    'v6.7.0',
    'android-v6.7.0',
    'android-preview-6.7.0',
    'android-preview-6.7.0-0',
    'android-preview-6.7.0-01',
    'android-preview-6.7.0-1-extra',
    'android-preview-6.7-1',
    'Android-preview-6.7.0-1',
  ]) {
    assert.throws(
      () => validateSyncInputs({ ...PREVIEW_ANDROID, tag }),
      /channel=preview 时 tag 必须形如 android-preview-<version>-<iteration>/,
      `tag 应被拒绝：${tag}`,
    );
  }
  assert.throws(
    () => validateSyncInputs({ ...PREVIEW_ANDROID, version: '6.7.1' }),
    /tag 中的版本 6.7.0 必须与 version=6.7.1 一致/,
  );
  assert.throws(
    () => validateSyncInputs({ ...PREVIEW_ANDROID, versionCode: '0' }),
    /version-code 必须是正整数/,
  );
});

test('非 preview 通道拒绝 android-preview- 开头的 tag', () => {
  assert.throws(
    () => validateSyncInputs({ ...STABLE_ANDROID, tag: 'android-preview-6.7.0-1', version: '6.7.0', versionCode: '6707' }),
    /只有 channel=preview 才能使用 android-preview- 开头的 tag/,
  );
  assert.throws(
    () => validateSyncInputs({ ...STABLE_MAC, tag: 'android-preview-6.6.8-1' }),
    /只有 channel=preview 才能使用 android-preview- 开头的 tag/,
  );
});

test('allow-replace：preview 可为 true/false，默认（空）视为 false', () => {
  assert.deepEqual(validateSyncInputs({ ...PREVIEW_ANDROID, allowReplace: '' }), { previewIteration: 1 });
  assert.deepEqual(validateSyncInputs({ ...PREVIEW_ANDROID, allowReplace: 'false' }), { previewIteration: 1 });
  assert.deepEqual(validateSyncInputs({ ...PREVIEW_ANDROID, allowReplace: 'true' }), { previewIteration: 1 });
  assert.deepEqual(validateSyncInputs(PREVIEW_ANDROID), { previewIteration: 1 });
  // 预览版第 2 次测试替换同版本第 1 次：tag iteration=2、version 不变。
  assert.deepEqual(
    validateSyncInputs({
      ...PREVIEW_ANDROID,
      tag: 'android-preview-6.7.0-2',
      allowReplace: 'true',
    }),
    { previewIteration: 2 },
  );
  assert.equal(normalizeAllowReplace(''), false);
  assert.equal(normalizeAllowReplace(undefined), false);
  assert.equal(normalizeAllowReplace('false'), false);
  assert.equal(normalizeAllowReplace('true'), true);
});

test('allow-replace=true 在非 preview 通道（stable/beta/rc）一律拒绝', () => {
  assert.throws(
    () => validateSyncInputs({ ...STABLE_ANDROID, allowReplace: 'true' }),
    /channel=stable 不允许 allow-replace=true（仅 channel=preview 可替换同版本预览包）/,
  );
  assert.throws(
    () => validateSyncInputs({ ...STABLE_ANDROID, channel: 'beta', allowReplace: 'true' }),
    /channel=beta 不允许 allow-replace=true（仅 channel=preview 可替换同版本预览包）/,
  );
  assert.throws(
    () => validateSyncInputs({ ...STABLE_ANDROID, channel: 'rc', allowReplace: 'true' }),
    /channel=rc 不允许 allow-replace=true（仅 channel=preview 可替换同版本预览包）/,
  );
  assert.throws(
    () => validateSyncInputs({ ...STABLE_MAC, allowReplace: 'true' }),
    /channel=stable 不允许 allow-replace=true（仅 channel=preview 可替换同版本预览包）/,
  );
  // 非 preview 通道显式传 false 与默认空值仍通过，行为不变。
  assert.deepEqual(validateSyncInputs({ ...STABLE_ANDROID, allowReplace: 'false' }), {
    previewIteration: null,
  });
  assert.deepEqual(validateSyncInputs({ ...STABLE_ANDROID, channel: 'beta', allowReplace: '' }), {
    previewIteration: null,
  });
});

test('allow-replace 只接受 true/false/空，任意通道的其它值都拒绝', () => {
  for (const bad of ['yes', 'no', '1', '0', 'TRUE', 'FALSE', 'true ', ' true', 'on', 'off', 'allow']) {
    for (const base of [STABLE_ANDROID, PREVIEW_ANDROID]) {
      assert.throws(
        () => validateSyncInputs({ ...base, allowReplace: bad }),
        /allow-replace 只能是 true 或 false/,
        `allowReplace=${JSON.stringify(bad)} 应被拒绝（channel=${base.channel}）`,
      );
    }
  }
});

test('parsePreviewTag 只接受正整数 iteration 与 x.y.z 版本', () => {
  assert.deepEqual(parsePreviewTag('android-preview-6.7.0-1'), { version: '6.7.0', iteration: 1 });
  assert.equal(parsePreviewTag('android-preview-6.7.0-0'), null);
  assert.equal(parsePreviewTag('v6.7.0'), null);
  assert.equal(parsePreviewTag(null), null);
});

test('release-page-url：stable 保持 v<version>，preview 指向实际 preview tag', () => {
  assert.equal(
    resolveReleasePageUrl({ channel: 'stable', repository: 'dick86114/MyToken', tag: 'v6.6.7', version: '6.6.7' }),
    'https://github.com/dick86114/MyToken/releases/tag/v6.6.7',
  );
  assert.equal(
    resolveReleasePageUrl({ channel: 'beta', repository: 'dick86114/MyToken', tag: 'v6.6.7', version: '6.6.7' }),
    'https://github.com/dick86114/MyToken/releases/tag/v6.6.7',
  );
  assert.equal(
    resolveReleasePageUrl({ channel: 'mac', repository: 'dick86114/MyToken', tag: 'v6.6.8', version: '6.6.8' }),
    'https://github.com/dick86114/MyToken/releases/tag/v6.6.8',
  );
  assert.equal(
    resolveReleasePageUrl({
      channel: 'preview',
      repository: 'dick86114/MyToken',
      tag: 'android-preview-6.7.0-1',
      version: '6.7.0',
    }),
    'https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-1',
  );
  assert.throws(() => resolveReleasePageUrl({ channel: 'preview', repository: '', tag: 'x', version: '1.0.0' }), /仓库名/);
});

test('CLI 写 GITHUB_OUTPUT（preview 的 release_page_url 指向 preview tag，stable 指向 v<version>）', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'sync-dist-inputs-'));
  try {
    const outputPath = path.join(dir, 'output.txt');
    const baseEnv = {
      PATH: process.env.PATH,
      GITHUB_REPOSITORY: 'dick86114/MyToken',
      GITHUB_OUTPUT: outputPath,
    };
    writeFileSync(outputPath, '', 'utf8');
    const previewEnv = {
      ...baseEnv,
      SYNC_PRODUCT: 'mytoken',
      SYNC_PLATFORM: 'android',
      SYNC_TAG: 'android-preview-6.7.0-1',
      SYNC_CHANNEL: 'preview',
      SYNC_ARCH: 'universal',
      SYNC_VERSION: '6.7.0',
      SYNC_VERSION_CODE: '6707',
    };
    execFileSync(process.execPath, [scriptPath], { env: previewEnv, stdio: 'pipe' });
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-1\n' +
        'allow_replace=false\n',
    );

    writeFileSync(outputPath, '', 'utf8');
    const stableEnv = {
      ...baseEnv,
      SYNC_PRODUCT: 'mytoken',
      SYNC_PLATFORM: 'android',
      SYNC_TAG: 'v6.6.7',
      SYNC_CHANNEL: 'stable',
      SYNC_ARCH: 'universal',
      SYNC_VERSION: '6.6.7',
      SYNC_VERSION_CODE: '6607',
    };
    execFileSync(process.execPath, [scriptPath], { env: stableEnv, stdio: 'pipe' });
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/v6.6.7\n' +
        'allow_replace=false\n',
    );
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('CLI allow_replace 输出：preview+true 为 true，preview+false/空为 false，stable/beta+true 与非法值退出 1 且不写 GITHUB_OUTPUT', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'sync-dist-inputs-allow-'));
  try {
    const outputPath = path.join(dir, 'output.txt');
    const baseEnv = {
      PATH: process.env.PATH,
      GITHUB_REPOSITORY: 'dick86114/MyToken',
      GITHUB_OUTPUT: outputPath,
      SYNC_PRODUCT: 'mytoken',
      SYNC_PLATFORM: 'android',
      SYNC_ARCH: 'universal',
    };
    const previewEnv = {
      ...baseEnv,
      SYNC_TAG: 'android-preview-6.7.0-2',
      SYNC_CHANNEL: 'preview',
      SYNC_VERSION: '6.7.0',
      SYNC_VERSION_CODE: '6707',
    };
    const runCli = (env) => {
      writeFileSync(outputPath, '', 'utf8');
      try {
        execFileSync(process.execPath, [scriptPath], { env, stdio: 'pipe' });
        return null;
      } catch (error) {
        return error;
      }
    };

    assert.equal(runCli({ ...previewEnv, SYNC_ALLOW_REPLACE: 'true' }), null);
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-2\n' +
        'allow_replace=true\n',
    );

    assert.equal(runCli({ ...previewEnv, SYNC_ALLOW_REPLACE: 'false' }), null);
    assert.equal(
      readFileSync(outputPath, 'utf8'),
      'release_page_url=https://github.com/dick86114/MyToken/releases/tag/android-preview-6.7.0-2\n' +
        'allow_replace=false\n',
    );

    assert.equal(runCli({ ...previewEnv, SYNC_ALLOW_REPLACE: '' }), null);
    assert.match(readFileSync(outputPath, 'utf8'), /^allow_replace=false$/m);
    // 未设置 SYNC_ALLOW_REPLACE 与空值等价（默认 false）。
    {
      const { SYNC_ALLOW_REPLACE: _omitted, ...withoutAllow } = previewEnv;
      assert.equal(runCli(withoutAllow), null);
      assert.match(readFileSync(outputPath, 'utf8'), /^allow_replace=false$/m);
    }

    const stableEnv = {
      ...baseEnv,
      SYNC_TAG: 'v6.6.7',
      SYNC_CHANNEL: 'stable',
      SYNC_VERSION: '6.6.7',
      SYNC_VERSION_CODE: '6607',
    };
    const stableTrue = runCli({ ...stableEnv, SYNC_ALLOW_REPLACE: 'true' });
    assert.ok(stableTrue, 'stable+allow-replace=true 应退出非 0');
    assert.equal(stableTrue.status, 1);
    assert.match(String(stableTrue.stderr), /::error::channel=stable 不允许 allow-replace=true/);
    assert.equal(readFileSync(outputPath, 'utf8'), '');

    const betaTrue = runCli({ ...stableEnv, SYNC_CHANNEL: 'beta', SYNC_ALLOW_REPLACE: 'true' });
    assert.ok(betaTrue, 'beta+allow-replace=true 应退出非 0');
    assert.equal(betaTrue.status, 1);
    assert.match(String(betaTrue.stderr), /::error::channel=beta 不允许 allow-replace=true/);
    assert.equal(readFileSync(outputPath, 'utf8'), '');

    for (const bad of ['yes', '1', 'TRUE']) {
      const invalid = runCli({ ...previewEnv, SYNC_ALLOW_REPLACE: bad });
      assert.ok(invalid, `SYNC_ALLOW_REPLACE=${bad} 应退出非 0`);
      assert.equal(invalid.status, 1);
      assert.match(String(invalid.stderr), /::error::allow-replace 只能是 true 或 false/);
      assert.equal(readFileSync(outputPath, 'utf8'), '');
    }
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('CLI 校验失败时以 ::error:: 退出 1 且不写 GITHUB_OUTPUT', () => {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'sync-dist-inputs-fail-'));
  try {
    const outputPath = path.join(dir, 'output.txt');
    writeFileSync(outputPath, '', 'utf8');
    let failure;
    try {
      execFileSync(process.execPath, [scriptPath], {
        env: {
          PATH: process.env.PATH,
          GITHUB_REPOSITORY: 'dick86114/MyToken',
          GITHUB_OUTPUT: outputPath,
          SYNC_PRODUCT: 'mytoken',
          SYNC_PLATFORM: 'android',
          SYNC_TAG: 'android-preview-6.7.0-1',
          SYNC_CHANNEL: 'stable',
          SYNC_ARCH: 'universal',
          SYNC_VERSION: '6.7.0',
          SYNC_VERSION_CODE: '6707',
        },
        stdio: 'pipe',
      });
    } catch (error) {
      failure = error;
    }
    assert.ok(failure, 'stable 使用 preview tag 时应退出非 0');
    assert.equal(failure.status, 1);
    assert.match(String(failure.stderr), /::error::只有 channel=preview 才能使用 android-preview- 开头的 tag/);
    assert.equal(readFileSync(outputPath, 'utf8'), '');
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
