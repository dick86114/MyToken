# MyToken Docker 版

MyToken 生态的 7×24 自托管服务端：单容器同时提供内嵌 Web 看板、REST API、SSE 实时推送与本地 SQLite 缓存。统一查看多家 AI 中转 / 官方平台的余额、用量、额度与趋势变化。

- **镜像**：`dick86114/mytoken`（`linux/amd64` / `linux/arm64` 多架构）
- **最新镜像版本**：`0.1.9`（`latest` 同步）
- **最新应用版本**：**v6.6.3**（macOS / Android，2026-12-26 发布）
- **源码与文档**：[github.com/dick86114/MyToken](https://github.com/dick86114/MyToken)
- **客户端下载**：[download.ali.idickies.cc/p/mytoken/](https://download.ali.idickies.cc/p/mytoken/)

## 快速开始

```bash
docker run -d --name mytoken \
  -p 127.0.0.1:8080:8080 \
  -v mytoken-data:/data \
  -e MYTOKEN_MASTER_KEY="$(openssl rand -hex 32)" \
  -e MYTOKEN_ADMIN_PASSWORD='请替换为强口令' \
  dick86114/mytoken:latest
```

打开 `http://127.0.0.1:8080` 登录。数据与主密钥持久化在 `/data`；`MYTOKEN_MASTER_KEY` 未设置时首次启动会自动生成 `/data/master.key`（权限 `0600`），丢失该密钥会导致已加密的凭证无法解密，请妥善备份。

> 容器以非 root（UID `65532`）运行；用宿主机目录挂载时请先执行 `sudo chown -R 65532:65532 ./data`。

生产部署（HTTPS 反向代理、仅绑定 `127.0.0.1`）与完整环境变量说明见仓库 [`docker/README.md`](https://github.com/dick86114/MyToken/blob/master/docker/README.md)。

## 功能特性

- **内嵌 Web 看板**：凭证列表采用宽屏「账本行表」布局（0.1.9 起），用量、余额、状态、额度直接可读；支持分组、搜索、过滤、排序与明细面板
- **12 家供应商 Adapter**：真实采集调度器按刷新间隔定时采集，Web / API / SSE 读取路径只访问本地缓存
- **多账号与 Workspace 隔离**：`owner` / `admin` / `member` / `viewer` 角色权限，凭证、告警、Token、分享与偏好数据按 workspace 隔离
- **安全默认值**：凭证 AES-256-GCM 加密存储；管理员 Token 仅保存 SHA-256 哈希，明文只在创建 / 轮换时展示一次；云元数据与链路本地地址恒定拦截
- **可选公开嵌入与徽章**：`/embed` 与 `/badge/*.svg`（默认关闭，可按 Token 与白名单过滤）
- **可选 AI 趋势分析**：在 Web「系统设置 → AI 分析」填写自己的模型配置即可启用；只发送当前筛选范围内的聚合数据，不会自动修改配置或写回数据
- **迁移与备份**：支持备份导出与局域网迁移拉取（带频率与并发限制）

## 常用环境变量

| 变量 | 默认 | 说明 |
| --- | --- | --- |
| `PORT` | `8080` | HTTP 监听端口 |
| `MYTOKEN_DATA_DIR` | `/data` | SQLite 与主密钥所在目录 |
| `MYTOKEN_MASTER_KEY` | 空 | 32 字节主密钥（Hex 或 Base64）；留空则读取 / 生成 `/data/master.key` |
| `MYTOKEN_ADMIN_PASSWORD` | 空 | 默认管理员 `admin` 的启动引导密码（8–72 字节）；留空则首次访问进入初始化流程 |
| `MYTOKEN_COOKIE_SECURE` | `auto` | 会话 Cookie `Secure` 策略：`auto` / `true` / `false` |
| `MYTOKEN_TRUSTED_PROXIES` | 空 | 可信反向代理 CIDR 列表（逗号分隔），仅信任这些来源的 `X-Forwarded-For` |
| `MYTOKEN_EXTENSION_ORIGINS` | 空 | 允许通过同源写守卫的浏览器扩展 Origin 白名单（如 `chrome-extension://&lt;扩展ID>`）；0.1.9 起默认拒绝所有扩展 Origin 的写请求，使用扩展 Docker 刷新时需配置 |
| `MYTOKEN_ALLOW_PRIVATE_UPSTREAM` | `false` | 是否允许 Adapter 与告警 Webhook / SMTP 访问 RFC 1918 私网（本地对接同机 / 局域网 New API 时设为 `true`） |
| `MYTOKEN_LAN_ALLOW_LOOPBACK` | `false` | 迁移拉取是否允许回环目标（仅本机开发 / 测试需要时设为 `true`） |
| `MYTOKEN_EMBED_ENABLED` | `false` | 是否启用公开 `/embed`、`/api/v1/embed/summary` 与 `/badge/*.svg` |
| `MYTOKEN_UPDATE_IMAGE` | `dick86114/mytoken` | 用于左上角版本更新提醒的 Docker Hub 仓库 |

完整变量列表、AI 分析配置与部署说明见 [`docker/README.md`](https://github.com/dick86114/MyToken/blob/master/docker/README.md)。

## 最新应用发布说明 · v6.6.3（2026-12-26）

### macOS

- 新增：首次打开菜单栏弹窗时询问是否开启匿名使用统计（仅弹一次，可在设置中随时开启 / 关闭，不包含账号、密钥、用量等个人信息）
- 新增：菜单栏模式切换左侧的赞赏咖啡入口与微信赞赏码弹窗
- 优化：迁移到 Android 成功后显示成功提示卡片，过期二维码可直接重新生成

### Android

- 新增：匿名使用统计引导弹窗（仅对未开启用户提示一次；同意后跳到设置 → 更新设置并高亮开关，不会自动开启；不包含账号、密钥、用量等个人信息，可随时关闭）

完整发布记录见 [GitHub Releases](https://github.com/dick86114/MyToken/releases)。

## Docker 镜像版本记录

### 0.1.9

- **Web**：凭证列表页重新设计为符合桌面宽屏的「账本行表」布局，移除简洁 / 完整模式切换；每行直接展示用量、余额、状态与额度，支持分组、搜索、过滤、排序与行内展开
- **安全**：新增 `MYTOKEN_EXTENSION_ORIGINS` 白名单，默认拒绝浏览器扩展 Origin 的写请求；登出 / 切换账号时先撤销旧会话，撤销失败不清理 Cookie
- **加固**：云元数据 `192.0.0.0/24` 恒定拦截；登录失败锁定 LRU 不再淘汰仍在锁定中的条目；局域网迁移拉取增加并发上限（每 workspace 1 个、进程级 4 个）

### 0.1.8 及更早

历史镜像标签见 [Docker Hub Tags](https://hub.docker.com/r/dick86114/mytoken/tags)。

## 安全与隐私

- **数据自托管**：SQLite 数据库与主密钥保存在 `/data`，不会上传任何凭证或用量到第三方
- **最小暴露**：管理员 Token 明文仅展示一次、服务端只存哈希；凭证加密后落盘
- **匿名使用统计**：客户端可选功能，默认关闭，不包含账号、密钥、用量等个人信息

## 链接

- GitHub 仓库：https://github.com/dick86114/MyToken
- 发布说明：https://github.com/dick86114/MyToken/releases
- 客户端下载页：https://download.ali.idickies.cc/p/mytoken/
- Docker 部署文档：https://github.com/dick86114/MyToken/blob/master/docker/README.md
