#!/usr/bin/env node
// 从 GitHub Release 正文中提取单平台发布说明，输出与自动发布 notes 文件一致的格式：
// 纯 notes（不含平台标题）+ 单个换行符（\n）。零依赖，供 sync-distribution.yml 与本地验证使用。
//
// 用法：node scripts/sync-distribution-release-notes.mjs <Release 正文文件> <mac|android> <输出文件>

import { readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const PLATFORM_HEADINGS = {
  mac: 'macOS',
  android: 'Android',
};

// 平台标题：兼容大小写与标题前后空白；要求 `##` 后紧跟空白，避免误匹配 `###`。
const PLATFORM_HEADING_RE = /^[ \t]*##[ \t]+(macOS|Android)[ \t]*$/i;
// 二级标题是平台段结束边界；`##` 后不是空白（如 `###`）时不算边界。
const LEVEL2_HEADING_RE = /^[ \t]*##[ \t]/;

export function extractReleaseNotes(body, platform) {
  const label = PLATFORM_HEADINGS[platform];
  if (!label) {
    throw new Error(`不支持的平台 "${platform}"，只能是 mac 或 android`);
  }
  const normalized = (typeof body === 'string' ? body : '').replace(/\r\n?/g, '\n');
  const lines = normalized.split('\n');
  const expected = label.toLowerCase();

  let platformHeadingIndex = -1;
  for (let index = 0; index < lines.length; index += 1) {
    const match = PLATFORM_HEADING_RE.exec(lines[index]);
    if (!match) continue;
    if (match[1].toLowerCase() === expected) {
      platformHeadingIndex = index;
      break;
    }
  }
  const hasPlatformHeading = lines.some((line) => PLATFORM_HEADING_RE.test(line));

  if (!hasPlatformHeading) {
    // 旧版纯文本正文（例如 android-v6.5.8）：整体 trim 后补单个换行。
    const trimmed = normalized.trim();
    if (!trimmed) {
      throw new Error('Release 正文为空，无法生成发布说明');
    }
    return `${trimmed}\n`;
  }

  if (platformHeadingIndex === -1) {
    throw new Error(`Release 正文包含平台分段标题，但缺少 ## ${label} 段`);
  }

  let endIndex = lines.length;
  for (let index = platformHeadingIndex + 1; index < lines.length; index += 1) {
    if (LEVEL2_HEADING_RE.test(lines[index])) {
      endIndex = index;
      break;
    }
  }
  const section = lines.slice(platformHeadingIndex + 1, endIndex).join('\n').trim();
  if (!section) {
    throw new Error(`Release 正文的 ## ${label} 段内容为空`);
  }
  return `${section}\n`;
}

function main(argv) {
  const [inputPath, platform, outputPath] = argv;
  if (!inputPath || !platform || !outputPath) {
    throw new Error('用法：sync-distribution-release-notes.mjs <正文文件> <mac|android> <输出文件>');
  }
  const body = readFileSync(inputPath, 'utf8');
  const notes = extractReleaseNotes(body, platform);
  writeFileSync(outputPath, notes, 'utf8');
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
    main(process.argv.slice(2));
  } catch (error) {
    const message = error instanceof Error ? error.message : String(error);
    console.error(`::error::无法从 Release 正文提取发布说明：${message}`);
    process.exit(1);
  }
}
