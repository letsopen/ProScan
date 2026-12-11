#!/usr/bin/env bash
#
# 构建签名 Release APK，重命名为 Pro.Scan.<versionName>.apk，并发布到 GitHub Releases。
#
# 必填环境变量：
#   PROSCAN_STORE_PASSWORD   密钥库密码（PKCS12 下通常与 key 密码相同）
#   PROSCAN_KEY_ALIAS        密钥别名
# 选填环境变量：
#   PROSCAN_STORE_FILE       密钥库路径，默认 key/default
#   PROSCAN_KEY_PASSWORD     key 密码，默认与 store 密码相同
#   GITHUB_TOKEN / GH_TOKEN  具备 repo 权限的 Token；未设置时只产出 APK，不发布
#   REPO_SLUG                默认 letsopen/ProScan
#   ANDROID_HOME             用于校验产物的 SDK 路径，默认 /opt/android
#
# 用法：
#   PROSCAN_STORE_PASSWORD=*** PROSCAN_KEY_ALIAS=*** GITHUB_TOKEN=*** ./scripts/release.sh
#
set -euo pipefail

ROOT_DIR=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$ROOT_DIR"

# 若存在 .release.env（已在 .gitignore 中），自动读取本地凭据
if [ -f "$ROOT_DIR/.release.env" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$ROOT_DIR/.release.env"
  set +a
fi

GRADLE_FILE="app/build.gradle"
VERSION_NAME=$(sed -n 's/.*versionName "\([^"]*\)".*/\1/p' "$GRADLE_FILE" | head -1)
VERSION_CODE=$(sed -n 's/.*versionCode \([0-9]\+\).*/\1/p' "$GRADLE_FILE" | head -1)
if [ -z "$VERSION_NAME" ] || [ -z "$VERSION_CODE" ]; then
  echo "无法从 $GRADLE_FILE 读取版本号" >&2
  exit 1
fi

TAG="v${VERSION_NAME}"
APK_NAME="Pro.Scan.${VERSION_NAME}.apk"
DIST_DIR="dist"
REPO_SLUG=${REPO_SLUG:-letsopen/ProScan}
ANDROID_HOME=${ANDROID_HOME:-/opt/android}

: "${PROSCAN_STORE_PASSWORD:?请设置 PROSCAN_STORE_PASSWORD}"
: "${PROSCAN_KEY_ALIAS:?请设置 PROSCAN_KEY_ALIAS}"
: "${PROSCAN_STORE_FILE:=key/default}"
: "${PROSCAN_KEY_PASSWORD:=$PROSCAN_STORE_PASSWORD}"
export PROSCAN_STORE_FILE PROSCAN_STORE_PASSWORD PROSCAN_KEY_ALIAS PROSCAN_KEY_PASSWORD

echo "==> 构建 v${VERSION_NAME} (versionCode ${VERSION_CODE})"
./gradlew --console=plain :app:assembleRelease

mkdir -p "$DIST_DIR"
APK_PATH="app/build/outputs/apk/release/app-release.apk"
cp "$APK_PATH" "$DIST_DIR/$APK_NAME"

AAPT=$(ls "$ANDROID_HOME"/build-tools/*/aapt 2>/dev/null | sort -V | tail -1 || true)
if [ -n "$AAPT" ]; then
  BADGING=$("$AAPT" dump badging "$DIST_DIR/$APK_NAME" | head -1)
  echo "==> 产物校验：$BADGING"
  case "$BADGING" in
    *"versionName='${VERSION_NAME}'"*) ;;
    *) echo "版本号不匹配，终止" >&2; exit 1 ;;
  esac
fi

APKSIGNER=$(ls "$ANDROID_HOME"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1 || true)
if [ -n "$APKSIGNER" ]; then
  "$APKSIGNER" verify --print-certs "$DIST_DIR/$APK_NAME" | head -2
fi

SHA=$(sha256sum "$DIST_DIR/$APK_NAME" | awk '{print $1}')
echo "==> 产物：$DIST_DIR/$APK_NAME"
echo "==> SHA-256：$SHA"

TOKEN=${GITHUB_TOKEN:-${GH_TOKEN:-}}
if [ -z "$TOKEN" ]; then
  echo "==> 未设置 GITHUB_TOKEN，跳过 GitHub Release 发布"
  exit 0
fi

echo "==> 创建 GitHub Release ${TAG}"
NOTES_FILE="$DIST_DIR/release-notes.md"
if [ ! -f "$NOTES_FILE" ]; then
  {
    echo "## Pro Scan ${VERSION_NAME}"
    echo
    echo "versionCode \`${VERSION_CODE}\`"
    echo
    echo "### 本次更新"
    echo
    git log -1 --pretty=%B | sed '/^$/d'
  } > "$NOTES_FILE"
fi

PAYLOAD="$DIST_DIR/release-payload.json"
TAG="$TAG" VERSION_NAME="$VERSION_NAME" SHA="$SHA" APK_NAME="$APK_NAME" \
NOTES_FILE="$NOTES_FILE" REPO_SLUG="$REPO_SLUG" \
python3 - "$PAYLOAD" <<'PY'
import json, os, sys
notes = open(os.environ["NOTES_FILE"], encoding="utf-8").read()
payload = {
    "tag_name": os.environ["TAG"],
    "target_commitish": "main",
    "name": f"Pro Scan {os.environ['VERSION_NAME']}",
    "body": notes,
    "draft": False,
    "prerelease": False,
}
json.dump(payload, open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False)
PY

API="https://api.github.com/repos/${REPO_SLUG}"
RELEASE_ID=$(
  curl -sS -X POST \
    -H "Authorization: Bearer ${TOKEN}" \
    -H "Accept: application/vnd.github+json" \
    -H "X-GitHub-Api-Version: 2022-11-28" \
    --data @"$PAYLOAD" \
    "${API}/releases" |
  python3 -c "import sys,json;d=json.load(sys.stdin);print(d.get('id') or '')"
)

if [ -z "$RELEASE_ID" ]; then
  echo "==> Release 创建失败或其已存在，尝试复用同 Tag 的 Release"
  RELEASE_ID=$(
    curl -sS -H "Authorization: Bearer ${TOKEN}" -H "Accept: application/vnd.github+json" \
      "${API}/releases/tags/${TAG}" |
    python3 -c "import sys,json;d=json.load(sys.stdin);print(d.get('id') or '')"
  )
fi

if [ -z "$RELEASE_ID" ]; then
  echo "无法创建或找到 Release ${TAG}" >&2
  exit 1
fi

echo "==> 上传 ${APK_NAME}"
curl -sS -X POST \
  -H "Authorization: Bearer ${TOKEN}" \
  -H "Accept: application/vnd.github+json" \
  -H "Content-Type: application/vnd.android.package-archive" \
  --data-binary @"$DIST_DIR/$APK_NAME" \
  "${API}/releases/${RELEASE_ID}/assets?name=${APK_NAME}" |
python3 -c "import sys,json;d=json.load(sys.stdin);print('上传完成：', d.get('browser_download_url', d))"

echo "==> 完成：https://github.com/${REPO_SLUG}/releases/tag/${TAG}"
