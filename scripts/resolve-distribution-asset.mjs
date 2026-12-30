#!/usr/bin/env node
// 从 GitHub Release 资产列表中选出手动补发国内分发源要下载的安装包。
// 零依赖，供 sync-distribution.yml 的 resolve 步骤与本地测试共用。
//
// 候选规则：
// - mac：MyToken-<version>-<arch>.dmg → MyToken.dmg（不变）
// - android 非 preview：MyToken-<version>-android.apk → MyToken-<version>-android-debug.apk（不变，
//   绝不匹配 preview 资产）
// - android preview：从 tag（android-preview-<version>-<iteration>）解析 iteration，
//   依次匹配 MyToken-<version>-android-preview.<iter>.apk → -android-preview.<iter>-debug.apk。
//   同一 Release 存在多个 iteration 资产时，以 tag 指定的 iteration 为准。
//
// CLI 从 stdin 读取每行一个资产名，命中后仅向 stdout 输出资产名（日志写 stderr）。

import { readFileSync, realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

import { parsePreviewTag } from './sync-distribution-inputs.mjs';

export function getAssetCandidates({ platform, channel, tag, version, arch }) {
  if (channel !== 'preview' && typeof tag === 'string' && tag.startsWith('android-preview-')) {
    throw new Error('只有 channel=preview 才能使用 android-preview- 开头的 tag');
  }
  if (platform === 'mac') {
    if (channel === 'preview') {
      throw new Error('channel=preview 仅支持 platform=android');
    }
    return [`MyToken-${version}-${arch}.dmg`, 'MyToken.dmg'];
  }
  if (platform !== 'android') {
    throw new Error('platform 只能是 mac 或 android');
  }
  if (channel === 'preview') {
    const parsed = parsePreviewTag(tag);
    if (!parsed) {
      throw new Error(
        'channel=preview 时 tag 必须形如 android-preview-<version>-<iteration>（例如 android-preview-6.7.0-1）',
      );
    }
    if (parsed.version !== version) {
      throw new Error(`channel=preview 时 tag 中的版本 ${parsed.version} 必须与 version=${version} 一致`);
    }
    return [
      `MyToken-${version}-android-preview.${parsed.iteration}.apk`,
      `MyToken-${version}-android-preview.${parsed.iteration}-debug.apk`,
    ];
  }
  return [`MyToken-${version}-android.apk`, `MyToken-${version}-android-debug.apk`];
}

export function selectDistributionAsset(assetNames, options) {
  const candidates = getAssetCandidates(options);
  const names = (Array.isArray(assetNames) ? assetNames : [])
    .map((name) => String(name).trim())
    .filter(Boolean);
  for (const candidate of candidates) {
    if (names.includes(candidate)) return candidate;
  }
  const available = names.length ? names.join(', ') : '（无资产）';
  throw new Error(
    `Release ${options.tag} 中未找到 ${options.version} 对应的 ${options.platform} 安装包资产；候选：${candidates.join(' / ')}；Release 资产：${available}`,
  );
}

function main(env, stdin) {
  const asset = selectDistributionAsset(stdin.split(/\r?\n/), {
    platform: env.SYNC_PLATFORM ?? '',
    channel: env.SYNC_CHANNEL ?? '',
    tag: env.SYNC_TAG ?? '',
    version: env.SYNC_VERSION ?? '',
    arch: env.SYNC_ARCH ?? '',
  });
  process.stderr.write(`匹配资产：${asset}\n`);
  process.stdout.write(`${asset}\n`);
}

const isMain = (() => {
  if (!process.argv[1]) return false;
  try {
    return realpathSync(process.argv[1]) === realpathSync(fileURLToPath(import.meta.url));
  } catch {
    return path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
  }
})();

if (isMain) {
  try {
    main(process.env, readFileSync(0, 'utf8'));
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    console.error(`::error::${message}`);
    process.exit(1);
  }
}
