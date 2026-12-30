#!/usr/bin/env node
// 校验手动补发国内分发源（sync-distribution.yml）的输入，并解析国内分发源清单里的发布页 URL。
// 零依赖，供工作流与本地测试共用。CLI 读取 SYNC_* / GITHUB_REPOSITORY 环境变量，并把
// release_page_url 与 allow_replace 写入 GITHUB_OUTPUT；未设置 GITHUB_OUTPUT 时打印到 stdout。

import { appendFileSync, realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

export const PREVIEW_TAG_RE = /^android-preview-([0-9]+\.[0-9]+\.[0-9]+)-([1-9][0-9]*)$/;

const PRODUCT_RE = /^[a-z0-9][a-z0-9_-]{0,31}$/;
const CHANNEL_RE = /^[a-z0-9][a-z0-9_-]{0,31}$/;
const VERSION_RE = /^[0-9]+\.[0-9]+\.[0-9]+$/;
const TAG_RE = /^[A-Za-z0-9][A-Za-z0-9._-]*$/;
const POSITIVE_INT_RE = /^[1-9][0-9]*$/;

export function parsePreviewTag(tag) {
  if (typeof tag !== 'string') return null;
  const match = PREVIEW_TAG_RE.exec(tag);
  if (!match) return null;
  return { version: match[1], iteration: Number(match[2]) };
}

// allow-replace 只接受字面量 ''/false/true（空视为 false，即默认行为）；拒绝 yes/1/TRUE 等其它值。
export function normalizeAllowReplace(value) {
  const raw = value ?? '';
  if (raw === '' || raw === 'false') return false;
  if (raw === 'true') return true;
  throw new Error(`allow-replace 只能是 true 或 false（收到：${String(raw)}）`);
}

export function validateSyncInputs(inputs) {
  const product = inputs.product ?? '';
  const platform = inputs.platform ?? '';
  const tag = inputs.tag ?? '';
  const channel = inputs.channel ?? '';
  const arch = inputs.arch ?? '';
  const version = inputs.version ?? '';
  const versionCode = inputs.versionCode ?? '';
  const allowReplace = normalizeAllowReplace(inputs.allowReplace);

  if (!PRODUCT_RE.test(product)) {
    throw new Error('product 格式非法');
  }
  if (platform !== 'mac' && platform !== 'android') {
    throw new Error('platform 只能是 mac 或 android');
  }
  if (!CHANNEL_RE.test(channel)) {
    throw new Error('channel 格式非法');
  }
  if (!VERSION_RE.test(version)) {
    throw new Error('version 必须形如 6.5.8');
  }
  if (!TAG_RE.test(tag)) {
    throw new Error('tag 格式非法');
  }
  if (platform === 'mac') {
    if (arch !== 'arm64' && arch !== 'x86_64') {
      throw new Error('mac 平台的 arch 只能是 arm64 或 x86_64');
    }
  } else {
    if (arch !== 'universal') {
      throw new Error('android 平台的 arch 必须是 universal');
    }
    if (!POSITIVE_INT_RE.test(versionCode)) {
      throw new Error('platform=android 时 version-code 必须是正整数');
    }
  }

  let previewIteration = null;
  if (channel === 'preview') {
    if (platform !== 'android') {
      throw new Error('channel=preview 仅支持 platform=android');
    }
    const parsed = parsePreviewTag(tag);
    if (!parsed) {
      throw new Error(
        'channel=preview 时 tag 必须形如 android-preview-<version>-<iteration>（例如 android-preview-6.7.0-1）',
      );
    }
    if (parsed.version !== version) {
      throw new Error(`channel=preview 时 tag 中的版本 ${parsed.version} 必须与 version=${version} 一致`);
    }
    previewIteration = parsed.iteration;
  } else if (tag.startsWith('android-preview-')) {
    throw new Error('只有 channel=preview 才能使用 android-preview- 开头的 tag');
  }

  // 仅 preview 允许替换同版本预览包（例如 preview 2 替换 preview 1）；stable/beta 等通道传 true 一律拒绝。
  if (allowReplace && channel !== 'preview') {
    throw new Error(`channel=${channel} 不允许 allow-replace=true（仅 channel=preview 可替换同版本预览包）`);
  }

  return { previewIteration };
}

// stable 保持 releases/tag/v<version>（与自动发布 release-page-url 完全一致）；
// preview 的正式 v<version> Release 可能并不存在（例如仅发预览版），因此指向实际的 preview tag。
export function resolveReleasePageUrl({ channel, repository, tag, version }) {
  if (!repository) {
    throw new Error('缺少仓库名（GITHUB_REPOSITORY）');
  }
  if (channel === 'preview') {
    return `https://github.com/${repository}/releases/tag/${tag}`;
  }
  return `https://github.com/${repository}/releases/tag/v${version}`;
}

function main(env) {
  const inputs = {
    product: env.SYNC_PRODUCT ?? '',
    platform: env.SYNC_PLATFORM ?? '',
    tag: env.SYNC_TAG ?? '',
    channel: env.SYNC_CHANNEL ?? '',
    arch: env.SYNC_ARCH ?? '',
    version: env.SYNC_VERSION ?? '',
    versionCode: env.SYNC_VERSION_CODE ?? '',
    allowReplace: env.SYNC_ALLOW_REPLACE ?? '',
  };
  const { previewIteration } = validateSyncInputs(inputs);
  const allowReplace = normalizeAllowReplace(inputs.allowReplace);
  const releasePageUrl = resolveReleasePageUrl({
    channel: inputs.channel,
    repository: env.GITHUB_REPOSITORY ?? '',
    tag: inputs.tag,
    version: inputs.version,
  });

  const outputs = [`release_page_url=${releasePageUrl}`, `allow_replace=${allowReplace}`];
  if (env.GITHUB_OUTPUT) {
    appendFileSync(env.GITHUB_OUTPUT, `${outputs.join('\n')}\n`, 'utf8');
  } else {
    process.stdout.write(`${outputs.join('\n')}\n`);
  }
  if (previewIteration !== null) {
    console.log(
      `预览版输入校验通过：platform=${inputs.platform} version=${inputs.version} iteration=${previewIteration} tag=${inputs.tag}`,
    );
  } else {
    console.log(`输入校验通过：platform=${inputs.platform} channel=${inputs.channel} version=${inputs.version}`);
  }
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
    main(process.env);
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    console.error(`::error::${message}`);
    process.exit(1);
  }
}
