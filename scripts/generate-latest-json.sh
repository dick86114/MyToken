#!/usr/bin/env bash
# 生成 Android 应用内更新清单 latest.json（随 GitHub Release 上传）。
# 依赖：sha256sum 或 shasum，以及 python3（用于 JSON 转义）。
set -euo pipefail

usage() {
  cat <<'EOF'
用法：
  scripts/generate-latest-json.sh \
    --version 6.2.4 \
    --version-code 624 \
    --apk android/build/dist/MyToken-6.2.4-android.apk \
    --output android/build/dist/latest.json \
    --notes-file release-notes.md

必填参数：
  --version <versionName>     形如 6.2.4
  --version-code <整数>       必须与 APK 的 versionCode 一致
  --apk <路径>                已构建的 APK
  --output <路径>             输出的 latest.json

可选参数：
  --notes <文本>              发布说明（单行/短文本）
  --notes-file <路径>         从文件读取发布说明（优先于 --notes）
  --repo <owner/repo>         默认 dick86114/MyToken
  --tag <tag>                 默认 v<version>
  --published-at <ISO8601>    默认当前 UTC 时间
  --mandatory                 mandatory 置为 true（默认 false）
  -h, --help                  显示本帮助

示例：
  scripts/generate-latest-json.sh --version 6.2.4 --version-code 624 \
    --apk dist/MyToken-6.2.4-android.apk --output dist/latest.json \
    --notes "修复更新检测"
EOF
}

repo="dick86114/MyToken"
version=""
version_code=""
apk=""
output=""
notes=""
notes_file=""
tag=""
published_at=""
mandatory="false"

die() {
  echo "错误：$*" >&2
  exit 1
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version) version="${2:?缺少 --version 的值}"; shift 2 ;;
    --version-code) version_code="${2:?缺少 --version-code 的值}"; shift 2 ;;
    --apk) apk="${2:?缺少 --apk 的值}"; shift 2 ;;
    --output) output="${2:?缺少 --output 的值}"; shift 2 ;;
    --notes) notes="${2:?缺少 --notes 的值}"; shift 2 ;;
    --notes-file) notes_file="${2:?缺少 --notes-file 的值}"; shift 2 ;;
    --repo) repo="${2:?缺少 --repo 的值}"; shift 2 ;;
    --tag) tag="${2:?缺少 --tag 的值}"; shift 2 ;;
    --published-at) published_at="${2:?缺少 --published-at 的值}"; shift 2 ;;
    --mandatory) mandatory="true"; shift ;;
    -h|--help) usage; exit 0 ;;
    *) die "未知参数：$1（使用 --help 查看用法）" ;;
  esac
done

[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "versionName 必须形如 6.2.4"
[[ "$version_code" =~ ^[1-9][0-9]*$ ]] || die "versionCode 必须是正整数"
[[ -f "$apk" ]] || die "找不到 APK：$apk"
[[ -n "$output" ]] || die "必须指定 --output"
if [[ -n "$notes_file" ]]; then
  [[ -f "$notes_file" ]] || die "找不到发布说明文件：$notes_file"
  notes="$(cat "$notes_file")"
fi

tag="${tag:-v$version}"
published_at="${published_at:-$(date -u +%Y-%m-%dT%H:%M:%SZ)}"
apk_name="$(basename "$apk")"
apk_url="https://github.com/${repo}/releases/download/${tag}/${apk_name}"

if command -v sha256sum >/dev/null 2>&1; then
  sha256="$(sha256sum "$apk" | awk '{print $1}')"
elif command -v shasum >/dev/null 2>&1; then
  sha256="$(shasum -a 256 "$apk" | awk '{print $1}')"
else
  die "需要 sha256sum 或 shasum 计算安装包校验值"
fi

[[ "$sha256" =~ ^[0-9a-f]{64}$ ]] || die "计算出的 sha256 格式异常：$sha256"

mkdir -p "$(dirname "$output")"

VERSION="$version" \
VERSION_CODE="$version_code" \
APK_URL="$apk_url" \
SHA256="$sha256" \
RELEASE_NOTES="$notes" \
PUBLISHED_AT="$published_at" \
MANDATORY="$mandatory" \
python3 - "$output" <<'PY'
import json
import os
import sys

payload = {
    "versionName": os.environ["VERSION"],
    "versionCode": int(os.environ["VERSION_CODE"]),
    "apkUrl": os.environ["APK_URL"],
    "sha256": os.environ["SHA256"],
    "releaseNotes": os.environ.get("RELEASE_NOTES", ""),
    "publishedAt": os.environ["PUBLISHED_AT"],
    "mandatory": os.environ.get("MANDATORY", "false") == "true",
}
with open(sys.argv[1], "w", encoding="utf-8") as handle:
    json.dump(payload, handle, ensure_ascii=False, indent=2)
    handle.write("\n")
PY

echo "已生成 ${output}"
echo "  versionName : ${version}"
echo "  versionCode : ${version_code}"
echo "  apkUrl      : ${apk_url}"
echo "  sha256      : ${sha256}"
