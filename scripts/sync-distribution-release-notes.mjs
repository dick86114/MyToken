#!/usr/bin/env node
// 从 GitHub Release 正文中提取单平台发布说明，输出与自动发布 notes 文件一致的格式：
// 纯 notes（不含平台标题）+ 单个换行符（\n）。零依赖，供 sync-distribution.yml 与本地验证使用。
//
// 用法：node scripts/sync-distribution-release-notes.mjs <Release 正文文件> <mac|android> <输出文件>
//
// 兼容三种 Release 正文：
// 1. 正式版平台分段：`## macOS` / `## Android`，取目标平台段（现有行为不变）。
// 2. 预览版平台分段：`## Android 预览版` / `## macOS 预览版`（release-android.yml 的 preview 正文）。
//    平台标题与紧随其后的维护者引用块（`> 仅供维护者…`、`> 下载下方 APK…`）不属于用户可见的发布说明，
//    提取时连同标题一起剔除，只保留其后的 release_notes 正文。
// 3. 无任何平台标题/预览版标题的旧版纯文本正文：整体 trim 后补单个换行。

import { readFileSync, realpathSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

const PLATFORM_HEADINGS = {
  mac: 'macOS',
  android: 'Android',
};

// 稳定版平台标题：兼容大小写与标题前后空白；要求 `##` 后紧跟空白，避免误匹配 `###`。
// 平台段边界只认平台标题（`## macOS` / `## Android`），段内其他 `##` / `###` 标题原样保留。
const PLATFORM_HEADING_RE = /^[ \t]*##[ \t]+(macOS|Android)[ \t]*$/i;
// 预览版平台标题：`## Android 预览版`（及未来的 `## macOS 预览版`），同样兼容大小写与前后空白。
// 必须与稳定版标题区分，避免 `## Android` 的段边界误切预览版正文。
const PREVIEW_PLATFORM_HEADING_RE = /^[ \t]*##[ \t]+(macOS|Android)[ \t]+预览版[ \t]*$/i;
// 维护者引用块行（例如 `> 仅供维护者安装测试…`）。
const BLOCKQUOTE_LINE_RE = /^[ \t]*>/;

function findHeadingIndex(lines, pattern, expected) {
  for (let index = 0; index < lines.length; index += 1) {
    const match = pattern.exec(lines[index]);
    if (!match) continue;
    if (match[1].toLowerCase() === expected) return index;
  }
  return -1;
}

function isAnyPlatformHeading(line) {
  return PLATFORM_HEADING_RE.test(line) || PREVIEW_PLATFORM_HEADING_RE.test(line);
}

function findSectionEnd(lines, headingIndex) {
  for (let index = headingIndex + 1; index < lines.length; index += 1) {
    if (isAnyPlatformHeading(lines[index])) return index;
  }
  return lines.length;
}

// 预览版正文在平台标题下紧跟维护者说明引用块；从第一个非空、非引用行开始才是 release_notes。
// 只剔除标题后连续的前导引用块（引用块之间可有空行），正文中间出现的 `>` 引用原样保留。
function findContentStart(lines, headingIndex, endIndex) {
  let index = headingIndex + 1;
  // 跳过标题后的空行。
  while (index < endIndex && lines[index].trim() === '') index += 1;
  // 剔除前导引用块及其后空行。
  while (index < endIndex && BLOCKQUOTE_LINE_RE.test(lines[index])) {
    index += 1;
    while (index < endIndex && lines[index].trim() === '') index += 1;
  }
  return index;
}

export function extractReleaseNotes(body, platform) {
  const label = PLATFORM_HEADINGS[platform];
  if (!label) {
    throw new Error(`不支持的平台 "${platform}"，只能是 mac 或 android`);
  }
  const normalized = (typeof body === 'string' ? body : '').replace(/\r\n?/g, '\n');
  const lines = normalized.split('\n');
  const expected = label.toLowerCase();

  const platformHeadingIndex = findHeadingIndex(lines, PLATFORM_HEADING_RE, expected);
  const previewHeadingIndex = findHeadingIndex(lines, PREVIEW_PLATFORM_HEADING_RE, expected);
  const hasAnyPlatformHeading = lines.some((line) => isAnyPlatformHeading(line));

  if (platformHeadingIndex === -1 && previewHeadingIndex === -1) {
    if (hasAnyPlatformHeading) {
      throw new Error(`Release 正文包含平台分段标题，但缺少 ## ${label} 段`);
    }
    // 旧版纯文本正文（例如 android-v6.5.8）：整体 trim 后补单个换行。
    const trimmed = normalized.trim();
    if (!trimmed) {
      throw new Error('Release 正文为空，无法生成发布说明');
    }
    return `${trimmed}\n`;
  }

  if (platformHeadingIndex !== -1) {
    // 稳定版平台段：与既有行为一致，只按平台标题切段并保留段内全部内容。
    const endIndex = findSectionEnd(lines, platformHeadingIndex);
    const section = lines.slice(platformHeadingIndex + 1, endIndex).join('\n').trim();
    if (!section) {
      throw new Error(`Release 正文的 ## ${label} 段内容为空`);
    }
    return `${section}\n`;
  }

  // 预览版平台段：剔除维护者引用块，只保留 release_notes 正文。
  // 注意：同一正文若同时含稳定版 `## Android` 与预览版 `## Android 预览版`，优先取稳定版段（上面的分支）。
  const endIndex = findSectionEnd(lines, previewHeadingIndex);
  const contentStart = findContentStart(lines, previewHeadingIndex, endIndex);
  const section = lines.slice(contentStart, endIndex).join('\n').trim();
  if (!section) {
    throw new Error(`Release 正文的 ## ${label} 预览版 段内容为空`);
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
