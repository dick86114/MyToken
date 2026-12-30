#!/usr/bin/env node
// 校验 Android 预览 APK 内置更新日志（assets/android_changelog.json）中的 versionName / versionCode
// 与手动补发输入一致。
//
// 为什么读 APK 内置更新日志：preview Release 由 release-android.yml 在构建前写入内置更新日志，
// 但 preview 不提交发版 commit，tag 指向的是 master 当前提交（其 build.gradle.kts 仍是上一个正式版的
// versionCode/versionName），因此不能用 `git show <tag>:android/app/build.gradle.kts` 校验本次预览包。
// 预览 Release 也不上传 latest.json。APK 内置更新日志是当前唯一可靠的版本来源。
// 旧版预览包（例如 android-preview-6.6.4-2）没有该内置文件：跳过校验并输出 ::warning::，不阻断补发。
//
// 用法：node scripts/verify-preview-apk-version.mjs <APK 文件> <version> <version-code>

import { execFileSync } from 'node:child_process';
import { readFileSync, realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';

export const EMBEDDED_CHANGELOG_PATH = 'assets/android_changelog.json';

export function verifyEmbeddedChangelog(jsonText, version, versionCode) {
  const codeText = String(versionCode ?? '');
  if (!/^[1-9][0-9]*$/.test(codeText)) {
    throw new Error(`versionCode 必须是正整数：${versionCode}`);
  }
  const expectedCode = Number(codeText);
  let document;
  try {
    document = JSON.parse(String(jsonText ?? ''));
  } catch (error) {
    const detail = error instanceof Error ? error.message : String(error);
    throw new Error(`APK 内置更新日志不是合法 JSON：${detail}`);
  }
  const entries = document && typeof document === 'object' ? document.entries : null;
  if (!Array.isArray(entries)) {
    throw new Error('APK 内置更新日志缺少 entries 数组');
  }
  const matched = entries.find(
    (entry) =>
      entry &&
      typeof entry === 'object' &&
      entry.versionName === version &&
      entry.versionCode === expectedCode,
  );
  if (!matched) {
    const sameVersion = entries
      .filter((entry) => entry && typeof entry === 'object' && entry.versionName === version)
      .map((entry) => entry.versionCode);
    const detail = sameVersion.length ? `（同 versionName 的 versionCode：${sameVersion.join(', ')}）` : '';
    throw new Error(
      `APK 内置更新日志缺少 versionName=${version} 且 versionCode=${expectedCode} 的条目${detail}`,
    );
  }
  return matched;
}

// 返回 APK 内置更新日志文本；旧版预览 APK 没有该文件时返回 null。
export function readApkChangelog(apkPath) {
  let listing;
  try {
    listing = execFileSync('unzip', ['-Z1', apkPath], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'pipe'],
    });
  } catch (error) {
    const detail = error instanceof Error ? error.message : String(error);
    throw new Error(`无法读取 APK 文件 ${apkPath}（unzip 失败）：${detail}`);
  }
  if (!listing.split(/\r?\n/).includes(EMBEDDED_CHANGELOG_PATH)) {
    return null;
  }
  try {
    return execFileSync('unzip', ['-p', apkPath, EMBEDDED_CHANGELOG_PATH], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'pipe'],
      maxBuffer: 16 * 1024 * 1024,
    });
  } catch (error) {
    const detail = error instanceof Error ? error.message : String(error);
    throw new Error(`无法从 APK ${apkPath} 读取 ${EMBEDDED_CHANGELOG_PATH}：${detail}`);
  }
}

function main(argv) {
  const [apkPath, version, versionCode] = argv;
  if (!apkPath || !version || !versionCode) {
    throw new Error('用法：verify-preview-apk-version.mjs <APK 文件> <version> <version-code>');
  }
  const changelog = readApkChangelog(apkPath);
  if (changelog === null) {
    console.log(
      `::warning::预览 APK 未内置 ${EMBEDDED_CHANGELOG_PATH}（旧版预览包），跳过 versionName/versionCode 一致性校验；仅按 tag、输入与资产名校验`,
    );
    return;
  }
  const entry = verifyEmbeddedChangelog(changelog, version, versionCode);
  console.log(`已校验预览 APK 内置更新日志：versionName=${entry.versionName} versionCode=${entry.versionCode}`);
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
    console.error(`::error::${message}`);
    process.exit(1);
  }
}
