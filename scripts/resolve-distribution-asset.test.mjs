import { execFileSync } from 'node:child_process';
import test from 'node:test';
import assert from 'node:assert/strict';
import { fileURLToPath } from 'node:url';

import {
  getAssetCandidates,
  selectDistributionAsset,
} from './resolve-distribution-asset.mjs';

const scriptPath = fileURLToPath(new URL('./resolve-distribution-asset.mjs', import.meta.url));

function runCli(env, stdin) {
  return execFileSync(process.execPath, [scriptPath], {
    env: { PATH: process.env.PATH, ...env },
    input: stdin,
    encoding: 'utf8',
    stdio: ['pipe', 'pipe', 'pipe'],
  });
}

const STABLE_ANDROID = {
  platform: 'android',
  channel: 'stable',
  tag: 'v6.6.7',
  version: '6.6.7',
  arch: 'universal',
};

const PREVIEW_ANDROID = {
  platform: 'android',
  channel: 'preview',
  tag: 'android-preview-6.7.0-1',
  version: '6.7.0',
  arch: 'universal',
};

test('stable 候选保持既有：android.apk 优先，仅缺失时回退 -android-debug.apk', () => {
  assert.deepEqual(getAssetCandidates(STABLE_ANDROID), [
    'MyToken-6.6.7-android.apk',
    'MyToken-6.6.7-android-debug.apk',
  ]);
  assert.equal(
    selectDistributionAsset(['latest.json', 'MyToken-6.6.7-android.apk', 'MyToken-6.6.7-android-debug.apk'], STABLE_ANDROID),
    'MyToken-6.6.7-android.apk',
  );
  assert.equal(
    selectDistributionAsset(['MyToken-6.6.7-android-debug.apk'], STABLE_ANDROID),
    'MyToken-6.6.7-android-debug.apk',
  );
});

test('stable 绝不匹配 preview 资产，也不做子串/交叉版本匹配', () => {
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.7.0-android-preview.1.apk'], STABLE_ANDROID),
    /未找到 6.6.7 对应的 android 安装包资产/,
  );
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.6.7-android-preview.1.apk', 'MyToken-6.6.70-android.apk'], STABLE_ANDROID),
    /未找到 6.6.7 对应的 android 安装包资产/,
  );
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.6.7-android-preview.1-debug.apk'], STABLE_ANDROID),
    /未找到 6.6.7 对应的 android 安装包资产/,
  );
});

test('非 preview 通道即使传入 preview tag 也报错', () => {
  assert.throws(
    () => getAssetCandidates({ ...STABLE_ANDROID, tag: 'android-preview-6.6.7-1' }),
    /只有 channel=preview 才能使用 android-preview- 开头的 tag/,
  );
});

test('preview 按 tag 指定的 iteration 匹配带签名资产，缺失时才回退 -debug.apk', () => {
  assert.deepEqual(getAssetCandidates(PREVIEW_ANDROID), [
    'MyToken-6.7.0-android-preview.1.apk',
    'MyToken-6.7.0-android-preview.1-debug.apk',
  ]);
  // 真实 android-preview-6.7.0-1 资产。
  assert.equal(
    selectDistributionAsset(['MyToken-6.7.0-android-preview.1.apk'], PREVIEW_ANDROID),
    'MyToken-6.7.0-android-preview.1.apk',
  );
  assert.equal(
    selectDistributionAsset(
      ['MyToken-6.7.0-android-preview.1-debug.apk'],
      PREVIEW_ANDROID,
    ),
    'MyToken-6.7.0-android-preview.1-debug.apk',
  );
  assert.equal(
    selectDistributionAsset(
      ['MyToken-6.7.0-android-preview.1-debug.apk', 'MyToken-6.7.0-android-preview.1.apk'],
      PREVIEW_ANDROID,
    ),
    'MyToken-6.7.0-android-preview.1.apk',
  );
});

test('preview 存在多个 iteration 资产时以 tag 指定的 iteration 为准', () => {
  const assets = [
    'MyToken-6.7.0-android-preview.1.apk',
    'MyToken-6.7.0-android-preview.2.apk',
    'MyToken-6.7.0-android-preview.2-debug.apk',
  ];
  assert.equal(selectDistributionAsset(assets, PREVIEW_ANDROID), 'MyToken-6.7.0-android-preview.1.apk');
  assert.equal(
    selectDistributionAsset(
      ['MyToken-6.7.0-android-preview.1.apk', 'MyToken-6.7.0-android-preview.2.apk'],
      { ...PREVIEW_ANDROID, tag: 'android-preview-6.7.0-2' },
    ),
    'MyToken-6.7.0-android-preview.2.apk',
  );
  // tag 指定的 iteration 资产不存在时，即使存在其他 iteration 也报错，不跨 iteration 回退。
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.7.0-android-preview.1.apk'], { ...PREVIEW_ANDROID, tag: 'android-preview-6.7.0-2' }),
    /未找到 6.7.0 对应的 android 安装包资产/,
  );
});

test('preview 绝不匹配 stable 资产名，tag 格式/版本不一致报错', () => {
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.7.0-android.apk', 'MyToken-6.7.0-android-debug.apk'], PREVIEW_ANDROID),
    /未找到 6.7.0 对应的 android 安装包资产/,
  );
  assert.throws(
    () => selectDistributionAsset(['MyToken-6.7.0-android-preview.2.apk'], { ...PREVIEW_ANDROID, tag: 'android-preview-6.7.0-1' }),
    /未找到 6.7.0 对应的 android 安装包资产/,
  );
  assert.throws(
    () => getAssetCandidates({ ...PREVIEW_ANDROID, tag: 'v6.7.0' }),
    /channel=preview 时 tag 必须形如 android-preview-<version>-<iteration>/,
  );
  assert.throws(
    () => getAssetCandidates({ ...PREVIEW_ANDROID, version: '6.7.1' }),
    /tag 中的版本 6.7.0 必须与 version=6.7.1 一致/,
  );
});

test('preview 仅支持 android', () => {
  assert.throws(
    () => getAssetCandidates({ platform: 'mac', channel: 'preview', tag: 'android-preview-6.7.0-1', version: '6.7.0', arch: 'arm64' }),
    /channel=preview 仅支持 platform=android/,
  );
});

test('mac 候选保持既有：MyToken-<version>-<arch>.dmg 优先回退 MyToken.dmg', () => {
  const opts = { platform: 'mac', channel: 'stable', tag: 'v6.6.8', version: '6.6.8', arch: 'arm64' };
  assert.deepEqual(getAssetCandidates(opts), ['MyToken-6.6.8-arm64.dmg', 'MyToken.dmg']);
  assert.equal(
    selectDistributionAsset(['MyToken.dmg', 'MyToken-6.6.8-arm64.dmg', 'SHA256SUMS.txt'], opts),
    'MyToken-6.6.8-arm64.dmg',
  );
  assert.equal(selectDistributionAsset(['MyToken.dmg'], opts), 'MyToken.dmg');
  // v6.6.8 真实 Release 为 arm64 资产。
  assert.equal(
    selectDistributionAsset(['MyToken-6.6.8-arm64.dmg', 'MyToken.dmg', 'SHA256SUMS.txt'], opts),
    'MyToken-6.6.8-arm64.dmg',
  );
});

test('CLI 仅向 stdout 输出命中资产名；无匹配时以 ::error:: 退出 1', () => {
  assert.equal(
    runCli(
      {
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'preview',
        SYNC_TAG: 'android-preview-6.7.0-1',
        SYNC_VERSION: '6.7.0',
        SYNC_ARCH: 'universal',
      },
      'latest.json\nMyToken-6.7.0-android-preview.1.apk\n',
    ),
    'MyToken-6.7.0-android-preview.1.apk\n',
  );
  assert.equal(
    runCli(
      {
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'stable',
        SYNC_TAG: 'android-v6.6.7',
        SYNC_VERSION: '6.6.7',
        SYNC_ARCH: 'universal',
      },
      'MyToken-6.6.7-android.apk\n',
    ),
    'MyToken-6.6.7-android.apk\n',
  );
  let failure;
  try {
    runCli(
      {
        SYNC_PLATFORM: 'android',
        SYNC_CHANNEL: 'stable',
        SYNC_TAG: 'v6.6.7',
        SYNC_VERSION: '6.6.7',
        SYNC_ARCH: 'universal',
      },
      'MyToken-6.7.0-android-preview.1.apk\n',
    );
  } catch (error) {
    failure = error;
  }
  assert.ok(failure, 'stable 无匹配资产时应退出非 0');
  assert.equal(failure.status, 1);
  assert.match(String(failure.stderr), /::error::Release v6\.6\.7 中未找到 6\.6\.7 对应的 android 安装包资产/);
  assert.equal(failure.stdout, '');
});
