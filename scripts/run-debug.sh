#!/bin/bash
set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/.." && pwd)"
derived_path="$repo_root/.build/debug-derived"
app_path="$derived_path/Build/Products/Debug/MyToken.app"

cd "$repo_root"
xcodegen generate

# 没有可用签名身份的机器上，签名构建会因缺少 provisioning profile 失败；
# 此时改用未签名构建并跳过 codesign 校验，其余流程保持一致。
if security find-identity -v -p codesigning 2>/dev/null \
  | grep -qE '^[[:space:]]*[0-9]+\) [0-9A-Fa-f]{40} "'; then
  xcodebuild \
    -project RoutinUsage.xcodeproj \
    -scheme RoutinUsage \
    -configuration Debug \
    -derivedDataPath "$derived_path" \
    build
  codesign --verify --deep --strict "$app_path"
else
  echo "未找到代码签名身份，使用 CODE_SIGNING_ALLOWED=NO 构建并跳过 codesign 校验。"
  xcodebuild \
    -project RoutinUsage.xcodeproj \
    -scheme RoutinUsage \
    -configuration Debug \
    -derivedDataPath "$derived_path" \
    CODE_SIGNING_ALLOWED=NO \
    build
fi

pkill -x MyToken 2>/dev/null || true
open -n "$app_path"
