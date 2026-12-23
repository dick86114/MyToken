# currency-format-v1.json

`currency-format-v1.json` 是 macOS、Android、Chrome 扩展与 Docker（Web/badge）共享的币种识别与未知单位紧凑格式契约，机器可读，各端测试直接读取并断言本端实现与之保持一致。

约定摘要（详细规则与测试向量以 JSON 为准）：

- **规范化**：币种码先 `trim`，ASCII 大小写不敏感（实现内部统一按大写比较）。
- **已知币种/单位**：
  - 符号/别名映射（`symbols`）：`CNY/RMB/¥/￥/人民币/元 → ¥`、`USD/$/US$ → $`、`EUR/€ → €`、`GBP/£ → £`、`JPY → JP¥`、`HKD → HK$`。
  - ISO-4217 三字母币种码（`^[A-Z]{3}$`，含 `AUD/CAD/CHF/SGD` 等）按金额格式显示。
  - 无符号已知码（如 `单位`）显示为 `CODE + 空格 + 金额`，不进入紧凑格式。
  - 空串/纯空白/null 不是未知单位，保留各端既有空币种回退（macOS 为 `元`，其余为裸金额），不得紧凑化。
- **未知单位**（如 `积分`）主数值使用紧凑 `k/M/B/T` 且不带单位：`<1000` 最多两位小数、`≥1000` 一位小数，half-up 舍入，去尾零；尾数舍入到 `1000` 进一级，`999.95B → 1T`、`1000B → 1T`；负数舍入后为 0 输出 `"0"`。精确值/提示/无障碍保留原始单位。
- **单位去重**：`unitDeduplication.rule` 规定 trim + 大小写不敏感 + ASCII 词边界/单字符 CJK 边界，`hkd`/`HKD` 不重复追加，`分` 不会误吞 `积分` 里的 `分`，`积分` 在 `剩余积分` 中视为已含单位。

修改本文件时，必须同步更新四端实现与本端读取本契约的测试（见各端 `CurrencyFormattingContractTest` / `format.test.ts` / `NumberFormattingTest` / `badge_format_test.go` 等）。
